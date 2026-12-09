/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.di.www;

import jakarta.servlet.http.HttpServletResponse;
import org.eclipse.jetty.server.ServerConnector;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.pentaho.di.cluster.SlaveServer;
import org.pentaho.di.core.Const;
import org.pentaho.di.core.KettleEnvironment;
import org.pentaho.di.core.logging.KettleLogStore;
import org.pentaho.di.core.logging.KettleLoggingEvent;
import org.pentaho.di.core.logging.LogChannel;
import org.pentaho.di.core.logging.LogLevel;
import org.pentaho.di.core.logging.LogMessage;
import org.pentaho.di.core.logging.LoggingObjectType;
import org.pentaho.di.core.logging.LoggingRegistry;
import org.pentaho.di.core.logging.SimpleLoggingObject;
import org.pentaho.di.job.Job;
import org.pentaho.di.job.JobConfiguration;
import org.pentaho.di.job.JobExecutionConfiguration;
import org.pentaho.di.job.JobMeta;
import org.pentaho.di.job.entries.special.JobEntrySpecial;
import org.pentaho.di.job.entry.JobEntryCopy;
import org.pentaho.di.trans.Trans;
import org.pentaho.di.trans.TransConfiguration;
import org.pentaho.di.trans.TransExecutionConfiguration;
import org.pentaho.di.trans.TransMeta;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Real-runtime integration tests (no mocks) for standalone Carte {@code /kettle/purgeLogStore},
 * role-based authorization via {@code kettle.pwd} and {@code KETTLE_CARTE_PURGE_LOG_STORE_ROLES},
 * periodic log-store expiration, and concurrent status polling + purge resilience.
 */
public class PurgeLogStoreIT {

  private static final String HOST = "127.0.0.1";
  private static final String HTTP_POST = "POST";
  private static final String QUERY_XML = "xml=Y";
  private static final String RESULT_OK = "<result>OK</result>";
  private static final String RESULT_ERROR = "<result>ERROR</result>";
  private static final String ROLE_OPS = "Ops";
  private static final String CLUSTER_AUTH = "cluster:cluster";
  private static final String ADMIN_AUTH = "adminuser:adminpass";
  private static final String OPS_AUTH = "opsuser:opspass";

  private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
    .followRedirects( HttpClient.Redirect.NEVER )
    .connectTimeout( Duration.ofSeconds( 5 ) )
    .build();

  private static int port;
  private static Path tempPwdPath;
  private static WebServer webServer;
  private static TransformationMap transformationMap;
  private static JobMap jobMap;
  private static SocketRepository socketRepository;

  @BeforeClass
  public static void startRealCarteServer() throws Exception {
    KettleEnvironment.init( false );
    KettleLogStore.init( 5000, 60 );

    Path targetDir = Paths.get( "target" );
    Files.createDirectories( targetDir );
    tempPwdPath = Files.createTempFile( targetDir, "carte-purge-it-", ".pwd" );
    String pwdContent =
      "cluster: cluster\n"
        + "adminuser: adminpass,Administrator\n"
        + "opsuser: opspass," + ROLE_OPS + "\n";
    Files.write( tempPwdPath, pwdContent.getBytes( StandardCharsets.UTF_8 ) );

    SlaveServer slaveServer = new SlaveServer( "carte-it", HOST, "0", "", "" );
    SlaveServerConfig config = new SlaveServerConfig();
    config.setSlaveServer( slaveServer );
    config.setObjectTimeoutMinutes( 60 );

    transformationMap = new TransformationMap();
    transformationMap.setSlaveServerConfig( config );
    jobMap = new JobMap();
    jobMap.setSlaveServerConfig( config );
    socketRepository = new SocketRepository( new LogChannel( "PurgeLogStoreIT" ) );

    CarteSingleton carteSingleton = CarteSingleton.getInstance();
    carteSingleton.setTransformationMap( transformationMap );
    carteSingleton.setJobMap( jobMap );
    carteSingleton.setSocketRepository( socketRepository );

    webServer = new WebServer(
      new LogChannel( "PurgeLogStoreIT" ),
      transformationMap,
      jobMap,
      socketRepository,
      new ArrayList<>(),
      HOST,
      0,
      false,
      tempPwdPath.toAbsolutePath().toString() );
    port = ( (ServerConnector) webServer.getServer().getConnectors()[0] ).getLocalPort();
    assertTrue( "Jetty should bind an ephemeral port", port > 0 );
  }

  @AfterClass
  public static void stopRealCarteServer() throws IOException {
    System.clearProperty( Const.KETTLE_CARTE_PURGE_LOG_STORE_ROLES );
    if ( webServer != null ) {
      webServer.stopServer();
    }
    if ( socketRepository != null ) {
      socketRepository.closeAll();
    }
    if ( tempPwdPath != null ) {
      Files.deleteIfExists( tempPwdPath );
    }
  }

  @Before
  public void setUp() {
    System.clearProperty( Const.KETTLE_CARTE_PURGE_LOG_STORE_ROLES );
    if ( !KettleLogStore.isInitialized() ) {
      KettleLogStore.init( 5000, 60 );
    }
    KettleLogStore.getAppender().clear();
    clearTransformationMap();
  }

  @After
  public void tearDown() {
    System.clearProperty( Const.KETTLE_CARTE_PURGE_LOG_STORE_ROLES );
    if ( KettleLogStore.isInitialized() ) {
      KettleLogStore.getAppender().clear();
    }
    clearTransformationMap();
  }

  private static void clearTransformationMap() {
    if ( transformationMap != null ) {
      for ( CarteObjectEntry entry : new ArrayList<>( transformationMap.getTransformationObjects() ) ) {
        transformationMap.removeTransformation( entry );
      }
    }
    if ( jobMap != null ) {
      for ( CarteObjectEntry entry : new ArrayList<>( jobMap.getJobObjects() ) ) {
        jobMap.removeJob( entry );
      }
    }
  }

  @Test
  public void testRoleAuthorizationAndConfiguration() throws Exception {
    appendLine( "it-auth-1", "protected log line", System.currentTimeMillis() );

    // Default (property unset): cluster (no role) and opsuser (Ops) are denied; adminuser (Administrator) succeeds
    HttpResponse clusterDenied = sendPurgeRequest( HTTP_POST, QUERY_XML, CLUSTER_AUTH, null );
    assertEquals( HttpServletResponse.SC_FORBIDDEN, clusterDenied.status );
    assertTrue( clusterDenied.body.contains( RESULT_ERROR ) );
    assertFalse( KettleLogStore.getAppender().getBuffer( "it-auth-1", false ).toString().isEmpty() );

    HttpResponse opsDenied = sendPurgeRequest( HTTP_POST, QUERY_XML, OPS_AUTH, null );
    assertEquals( HttpServletResponse.SC_FORBIDDEN, opsDenied.status );
    assertTrue( opsDenied.body.contains( RESULT_ERROR ) );

    HttpResponse adminAllowed = sendPurgeRequest( HTTP_POST, QUERY_XML, ADMIN_AUTH, null );
    assertEquals( HttpServletResponse.SC_OK, adminAllowed.status );
    assertTrue( adminAllowed.body.contains( RESULT_OK ) );
    assertTrue( KettleLogStore.getAppender().getBuffer( "it-auth-1", false ).toString().isEmpty() );

    // Custom role: KETTLE_CARTE_PURGE_LOG_STORE_ROLES=Ops -> adminuser denied, opsuser allowed
    System.setProperty( Const.KETTLE_CARTE_PURGE_LOG_STORE_ROLES, ROLE_OPS );
    appendLine( "it-auth-2", "ops log line", System.currentTimeMillis() );

    HttpResponse adminCustomDenied = sendPurgeRequest( HTTP_POST, QUERY_XML, ADMIN_AUTH, null );
    assertEquals( HttpServletResponse.SC_FORBIDDEN, adminCustomDenied.status );

    HttpResponse opsCustomAllowed = sendPurgeRequest( HTTP_POST, QUERY_XML, OPS_AUTH, null );
    assertEquals( HttpServletResponse.SC_OK, opsCustomAllowed.status );
    assertTrue( opsCustomAllowed.body.contains( RESULT_OK ) );

    // Wildcard "*": disables role restriction and allows any authenticated user (cluster)
    System.setProperty( Const.KETTLE_CARTE_PURGE_LOG_STORE_ROLES, "*" );
    appendLine( "it-auth-3", "wildcard log line", System.currentTimeMillis() );

    HttpResponse wildcardAllowed = sendPurgeRequest( HTTP_POST, QUERY_XML, CLUSTER_AUTH, null );
    assertEquals( HttpServletResponse.SC_OK, wildcardAllowed.status );
    assertTrue( wildcardAllowed.body.contains( RESULT_OK ) );

    // Empty property: fails closed (even Administrator is denied)
    System.setProperty( Const.KETTLE_CARTE_PURGE_LOG_STORE_ROLES, "   " );
    HttpResponse emptyDenied = sendPurgeRequest( HTTP_POST, QUERY_XML, ADMIN_AUTH, null );
    assertEquals( HttpServletResponse.SC_FORBIDDEN, emptyDenied.status );
  }

  @Test
  public void testHttpMethodsCrossOriginInputValidationAndHtmlResponse() throws Exception {
    for ( String method : new String[] { "GET", "HEAD", "PUT", "DELETE" } ) {
      HttpResponse methodResp = sendPurgeRequest( method, QUERY_XML, ADMIN_AUTH, null );
      assertEquals( "Method " + method + " should return 405",
        HttpServletResponse.SC_METHOD_NOT_ALLOWED, methodResp.status );
      assertEquals( HTTP_POST, methodResp.allowHeader );
    }

    // Cross-origin POST -> 403 Forbidden
    HttpResponse crossOrigin = sendPurgeRequest(
      HTTP_POST, QUERY_XML, ADMIN_AUTH, "https://evil.example" );
    assertEquals( HttpServletResponse.SC_FORBIDDEN, crossOrigin.status );

    // Same-origin POST -> 200 OK
    HttpResponse sameOrigin = sendPurgeRequest(
      HTTP_POST, QUERY_XML, ADMIN_AUTH, "http://" + HOST + ":" + port );
    assertEquals( HttpServletResponse.SC_OK, sameOrigin.status );
    assertTrue( sameOrigin.body.contains( RESULT_OK ) );

    // Invalid olderThanMinutes and XSS payload -> 400 Bad Request, raw value not reflected
    HttpResponse negativeParam = sendPurgeRequest(
      HTTP_POST, "olderThanMinutes=-5&xml=Y", ADMIN_AUTH, null );
    assertEquals( HttpServletResponse.SC_BAD_REQUEST, negativeParam.status );
    assertFalse( negativeParam.body.contains( "-5" ) );

    HttpResponse xssParam = sendPurgeRequest(
      HTTP_POST, "olderThanMinutes=%3Cscript%3Ealert(1)%3C/script%3E", ADMIN_AUTH, null );
    assertEquals( HttpServletResponse.SC_BAD_REQUEST, xssParam.status );
    assertFalse( xssParam.body.contains( "<script>" ) );

    // HTML response format
    HttpResponse htmlResp = sendPurgeRequest( HTTP_POST, null, ADMIN_AUTH, null );
    assertEquals( HttpServletResponse.SC_OK, htmlResp.status );
    assertNotNull( htmlResp.contentType );
    assertTrue( htmlResp.contentType.toLowerCase().contains( "text/html" ) );
    assertTrue( htmlResp.contentType.toLowerCase().contains( "utf-8" ) );
    assertTrue( htmlResp.body.contains( "<HTML>" ) );
    assertTrue( htmlResp.body.contains( GetStatusServlet.CONTEXT_PATH ) );
  }

  @Test
  public void testPurgeModesAndActiveChannelPreservation() throws Exception {
    long now = System.currentTimeMillis();
    long fiveMinutesAgo = now - TimeUnit.MINUTES.toMillis( 5 );
    appendLine( "it-age-old", "old buffered line", fiveMinutesAgo );
    appendLine( "it-age-new", "recent buffered line", now );

    HttpResponse ageResp = sendPurgeRequest(
      HTTP_POST, "olderThanMinutes=2&xml=Y", ADMIN_AUTH, null );
    assertEquals( HttpServletResponse.SC_OK, ageResp.status );
    assertTrue( KettleLogStore.getAppender().getBuffer( "it-age-old", false ).toString().isEmpty() );
    assertTrue( KettleLogStore.getAppender().getBuffer( "it-age-new", false ).toString()
      .contains( "recent buffered line" ) );

    // Channel purge preserves LoggingRegistry hierarchy so active children continue logging
    LoggingRegistry registry = LoggingRegistry.getInstance();
    SimpleLoggingObject parentObj = new SimpleLoggingObject( "active-parent", LoggingObjectType.TRANS, null );
    String parentId = registry.registerLoggingSource( parentObj );
    parentObj.setLogChannelId( parentId );
    SimpleLoggingObject childObj = new SimpleLoggingObject( "active-step", LoggingObjectType.STEP, parentObj );
    String childId = registry.registerLoggingSource( childObj );
    assertTrue( registry.getLogChannelChildren( parentId ).contains( childId ) );

    appendLine( parentId, "before purge parent", now );
    appendLine( childId, "before purge child", now );

    HttpResponse channelResp = sendPurgeRequest(
      HTTP_POST, "id=" + parentId + "&xml=Y", ADMIN_AUTH, null );
    assertEquals( HttpServletResponse.SC_OK, channelResp.status );
    assertTrue( KettleLogStore.getAppender().getBuffer( parentId, false ).toString().isEmpty() );
    assertTrue( KettleLogStore.getAppender().getBuffer( childId, false ).toString().isEmpty() );

    // Subsequent log line from active child is still visible via parent channel lookup
    appendLine( childId, "after purge active line", System.currentTimeMillis() );
    assertTrue( KettleLogStore.getAppender().getBuffer( parentId, false ).toString()
      .contains( "after purge active line" ) );
  }

  @Test
  public void testPeriodicLogStoreExpiration() throws Exception {
    long twoMinutesAgo = System.currentTimeMillis() - TimeUnit.MINUTES.toMillis( 2 );
    appendLine( "it-auto-expire", "expired line", twoMinutesAgo );
    assertFalse( KettleLogStore.getAppender().getBuffer( "it-auto-expire", false ).toString().isEmpty() );

    KettleLogStore.getInstance().replaceLogCleaner( 1 );
    try {
      CountDownLatch pollInterval = new CountDownLatch( 1 );
      long deadline = System.currentTimeMillis() + 25_000L;
      while ( System.currentTimeMillis() < deadline
        && KettleLogStore.getAppender().getBuffer( "it-auto-expire", false ).length() > 0 ) {
        if ( pollInterval.await( 100L, TimeUnit.MILLISECONDS ) ) {
          break;
        }
      }
      assertEquals( 0, KettleLogStore.getAppender().getBuffer( "it-auto-expire", false ).length() );
    } finally {
      KettleLogStore.getInstance().replaceLogCleaner( 60 );
    }
  }

  @Test
  public void testConcurrentStatusPollingDuringMapChurn() throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool( 6 );
    AtomicBoolean pollingActive = new AtomicBoolean( true );
    CountDownLatch churnStarted = new CountDownLatch( 2 );
    AtomicInteger httpErrorCount = new AtomicInteger( 0 );
    AtomicInteger http200Count = new AtomicInteger( 0 );
    AtomicInteger observedNonEmptyStatus = new AtomicInteger( 0 );
    AtomicInteger churnIterations = new AtomicInteger( 0 );
    List<Future<?>> pollerFutures = new ArrayList<>();
    List<Future<?>> churnFutures = new ArrayList<>();

    try {
      for ( int c = 0; c < 2; c++ ) {
        final int workerId = c;
        churnFutures.add( pool.submit( () -> {
          runChurnWorker( workerId, pollingActive, churnStarted, churnIterations );
          return null;
        } ) );
      }

      assertTrue( "Churn workers should populate TransformationMap before pollers start",
        churnStarted.await( 5, TimeUnit.SECONDS ) );

      for ( int w = 0; w < 4; w++ ) {
        pollerFutures.add( pool.submit( () -> {
          runStatusPoller( http200Count, httpErrorCount, observedNonEmptyStatus );
          return null;
        } ) );
      }

      for ( Future<?> f : pollerFutures ) {
        f.get( 20, TimeUnit.SECONDS );
      }
      pollingActive.set( false );
      for ( Future<?> f : churnFutures ) {
        f.get( 10, TimeUnit.SECONDS );
      }

      assertEquals( "Concurrent /kettle/status polling should produce zero non-200 errors", 0, httpErrorCount.get() );
      assertEquals( 80, http200Count.get() );
      assertTrue( "Churn workers should have mutated TransformationMap during polling", churnIterations.get() > 0 );
      assertTrue( "Status responses should overlap with live TransformationMap entries",
        observedNonEmptyStatus.get() > 0 );
    } finally {
      pollingActive.set( false );
      pool.shutdownNow();
    }
  }

  @Test
  public void testCartePurgeTimerRemovesExpiredObjectsAndJobStatusWorksById() throws Exception {
    Date twoMinutesAgo = Date.from( Instant.now().minus( Duration.ofMinutes( 2 ) ) );

    TransMeta transMeta = new TransMeta();
    transMeta.setName( "it-expired-trans" );
    Trans trans = new Trans( transMeta ) {
      @Override
      public Date getLogDate() {
        return twoMinutesAgo;
      }
    };
    trans.execute( null );
    trans.waitUntilFinished();
    assertTrue( trans.isFinished() );
    String transId = "it-expired-trans-id";
    transformationMap.addTransformation(
      transMeta.getName(), transId, trans, new TransConfiguration( transMeta, new TransExecutionConfiguration() ) );

    JobMeta jobMeta = new JobMeta();
    jobMeta.setName( "it-expired-job" );
    JobEntrySpecial startEntry = new JobEntrySpecial( "Start", true, false );
    JobEntryCopy startCopy = new JobEntryCopy( startEntry );
    startCopy.setDrawn();
    jobMeta.addJobEntry( startCopy );
    Job job = new Job( null, jobMeta ) {
      @Override
      public Date getLogDate() {
        return twoMinutesAgo;
      }
    };
    String jobId = "it-expired-job-id";
    job.setContainerObjectId( jobId );
    job.start();
    job.waitUntilFinished();
    assertTrue( job.isFinished() );
    jobMap.addJob( jobMeta.getName(), jobId, job, new JobConfiguration( jobMeta, new JobExecutionConfiguration() ) );

    // Verify /kettle/jobStatus/ works with id+name and with id-only, and /kettle/status/ lists both
    HttpResponse jobStatusByNameResp = sendRequest(
      "GET", GetJobStatusServlet.CONTEXT_PATH, "xml=Y&id=" + jobId + "&name=" + jobMeta.getName(), CLUSTER_AUTH, null );
    assertEquals( "Unexpected jobStatus response: " + jobStatusByNameResp.body,
      HttpServletResponse.SC_OK, jobStatusByNameResp.status );
    SlaveServerJobStatus parsedByName = SlaveServerJobStatus.fromXML( jobStatusByNameResp.body );
    assertEquals( jobMeta.getName(), parsedByName.getJobName() );
    assertEquals( jobId, parsedByName.getId() );
    assertTrue( parsedByName.isFinished() );

    HttpResponse jobStatusByIdResp = sendRequest(
      "GET", GetJobStatusServlet.CONTEXT_PATH, "xml=Y&id=" + jobId, CLUSTER_AUTH, null );
    assertEquals( HttpServletResponse.SC_OK, jobStatusByIdResp.status );
    SlaveServerJobStatus parsedById = SlaveServerJobStatus.fromXML( jobStatusByIdResp.body );
    assertEquals( jobId, parsedById.getId() );
    assertTrue( parsedById.isFinished() );

    HttpResponse beforePurge = sendRequest( "GET", GetStatusServlet.CONTEXT_PATH, QUERY_XML, CLUSTER_AUTH, null );
    assertEquals( HttpServletResponse.SC_OK, beforePurge.status );
    assertTrue( beforePurge.body.contains( "it-expired-trans" ) );
    assertTrue( beforePurge.body.contains( "it-expired-job" ) );

    SlaveServerConfig purgeConfig = new SlaveServerConfig();
    purgeConfig.setObjectTimeoutMinutes( 1 );
    ScheduledExecutorService purgeScheduler = CarteSingleton.installPurgeTimer(
      purgeConfig, new LogChannel( "PurgeLogStoreIT" ), transformationMap, jobMap, 50L, 100L );
    assertNotNull( purgeScheduler );
    try {
      CountDownLatch waitLatch = new CountDownLatch( 1 );
      long deadline = System.currentTimeMillis() + 5_000L;
      while ( System.currentTimeMillis() < deadline
        && ( !transformationMap.getTransformationObjects().isEmpty() || !jobMap.getJobObjects().isEmpty() ) ) {
        HttpResponse statusPoll = sendRequest( "GET", GetStatusServlet.CONTEXT_PATH, QUERY_XML, CLUSTER_AUTH, null );
        assertEquals( HttpServletResponse.SC_OK, statusPoll.status );
        if ( waitLatch.await( 100L, TimeUnit.MILLISECONDS ) ) {
          break;
        }
      }
      assertTrue( "Expired transformation should be purged by CartePurgeTimer",
        transformationMap.getTransformationObjects().isEmpty() );
      assertTrue( "Expired job should be purged by CartePurgeTimer",
        jobMap.getJobObjects().isEmpty() );

      HttpResponse afterPurge = sendRequest( "GET", GetStatusServlet.CONTEXT_PATH, QUERY_XML, CLUSTER_AUTH, null );
      assertEquals( HttpServletResponse.SC_OK, afterPurge.status );
      assertFalse( afterPurge.body.contains( "it-expired-trans" ) );
      assertFalse( afterPurge.body.contains( "it-expired-job" ) );
    } finally {
      purgeScheduler.shutdownNow();
    }
  }

  private static void runChurnWorker( int workerId, AtomicBoolean pollingActive, CountDownLatch churnStarted,
                                      AtomicInteger churnIterations ) {
    final int poolSize = 4;
    String[] names = new String[poolSize];
    Trans[] transPool = new Trans[poolSize];
    TransConfiguration[] configPool = new TransConfiguration[poolSize];
    for ( int i = 0; i < poolSize; i++ ) {
      names[i] = "it-churn-" + workerId + "-" + i;
      TransMeta meta = new TransMeta();
      meta.setName( names[i] );
      transPool[i] = new Trans( meta );
      configPool[i] = new TransConfiguration( meta, new TransExecutionConfiguration() );
    }

    int seq = 0;
    List<CarteObjectEntry> liveBatch = new ArrayList<>();
    try {
      while ( pollingActive.get() ) {
        int slot = seq % poolSize;
        String id = "id-" + workerId + "-" + seq;
        seq++;
        transformationMap.addTransformation( names[slot], id, transPool[slot], configPool[slot] );
        liveBatch.add( new CarteObjectEntry( names[slot], id ) );
        if ( seq == 1 ) {
          churnStarted.countDown();
        }
        if ( liveBatch.size() > 3 ) {
          CarteObjectEntry oldest = liveBatch.remove( 0 );
          transformationMap.getTransformation( oldest );
          transformationMap.removeTransformation( oldest );
        }
        churnIterations.incrementAndGet();
        LockSupport.parkNanos( 100_000L );
      }
    } finally {
      for ( CarteObjectEntry remaining : liveBatch ) {
        transformationMap.removeTransformation( remaining );
      }
      for ( Trans trans : transPool ) {
        String channelId = trans.getLogChannelId();
        if ( channelId != null ) {
          KettleLogStore.discardLines( channelId, false );
        }
      }
    }
  }

  private static void runStatusPoller( AtomicInteger http200Count, AtomicInteger httpErrorCount,
                                       AtomicInteger observedNonEmptyStatus )
    throws IOException, InterruptedException {
    for ( int i = 0; i < 20; i++ ) {
      HttpResponse statusResp = sendRequest( "GET", GetStatusServlet.CONTEXT_PATH, QUERY_XML, CLUSTER_AUTH, null );
      if ( statusResp.status == HttpServletResponse.SC_OK ) {
        http200Count.incrementAndGet();
        if ( statusResp.body.contains( "<transstatus>" ) ) {
          observedNonEmptyStatus.incrementAndGet();
        }
      } else {
        httpErrorCount.incrementAndGet();
      }
    }
  }

  private static void appendLine( String channelId, String text, long timestamp ) {
    LogMessage msg = new LogMessage( text, channelId, LogLevel.BASIC );
    KettleLogStore.getAppender().addLogggingEvent( new KettleLoggingEvent( msg, timestamp, LogLevel.BASIC ) );
  }

  private static HttpResponse sendPurgeRequest( String method, String query, String userPass, String originHeader )
    throws IOException, InterruptedException {
    return sendRequest( method, PurgeLogStoreServlet.CONTEXT_PATH, query, userPass, originHeader );
  }

  private static HttpResponse sendRequest( String method, String contextPath, String query,
                                           String userPass, String originHeader )
    throws IOException, InterruptedException {
    StringBuilder uriBuilder = new StringBuilder( "http://" )
      .append( HOST ).append( ':' ).append( port )
      .append( contextPath ).append( '/' );
    if ( query != null && !query.isEmpty() ) {
      uriBuilder.append( '?' ).append( query );
    }
    HttpRequest.Builder builder = HttpRequest.newBuilder()
      .uri( URI.create( uriBuilder.toString() ) )
      .timeout( Duration.ofSeconds( 5 ) )
      .method( method, HttpRequest.BodyPublishers.noBody() );
    if ( userPass != null ) {
      String encoded = Base64.getEncoder().encodeToString( userPass.getBytes( StandardCharsets.UTF_8 ) );
      builder.header( "Authorization", "Basic " + encoded );
    }
    if ( originHeader != null ) {
      builder.header( "Origin", originHeader );
    }
    java.net.http.HttpResponse<String> resp =
      HTTP_CLIENT.send( builder.build(), java.net.http.HttpResponse.BodyHandlers.ofString( StandardCharsets.UTF_8 ) );
    return new HttpResponse(
      resp.statusCode(),
      resp.headers().firstValue( "Content-Type" ).orElse( null ),
      resp.headers().firstValue( "Allow" ).orElse( null ),
      resp.body() == null ? "" : resp.body() );
  }

  private static final class HttpResponse {
    final int status;
    final String contentType;
    final String allowHeader;
    final String body;

    HttpResponse( int status, String contentType, String allowHeader, String body ) {
      this.status = status;
      this.contentType = contentType;
      this.allowHeader = allowHeader;
      this.body = body;
    }
  }
}
