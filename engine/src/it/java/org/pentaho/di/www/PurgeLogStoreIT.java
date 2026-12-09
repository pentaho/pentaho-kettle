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
import org.pentaho.di.trans.Trans;
import org.pentaho.di.trans.TransConfiguration;
import org.pentaho.di.trans.TransExecutionConfiguration;
import org.pentaho.di.trans.TransMeta;

import java.io.File;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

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
  private static final String CLUSTER_AUTH = "cluster:cluster";
  private static final String ADMIN_AUTH = "adminuser:adminpass";
  private static final String OPS_AUTH = "opsuser:opspass";

  private static int port;
  private static File tempPwdFile;
  private static WebServer webServer;
  private static TransformationMap transformationMap;
  private static JobMap jobMap;
  private static SocketRepository socketRepository;

  @BeforeClass
  public static void startRealCarteServer() throws Exception {
    KettleEnvironment.init( false );
    KettleLogStore.init( 5000, 60 );

    port = findFreePort();
    tempPwdFile = Files.createTempFile( "carte-purge-it-", ".pwd" ).toFile();
    tempPwdFile.deleteOnExit();
    String pwdContent =
      "cluster: cluster\n"
        + "adminuser: adminpass,Administrator\n"
        + "opsuser: opspass,Ops\n";
    Files.write( tempPwdFile.toPath(), pwdContent.getBytes( StandardCharsets.UTF_8 ) );

    SlaveServer slaveServer = new SlaveServer( "carte-it", HOST, String.valueOf( port ), "", "" );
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
      new ArrayList<SlaveServerDetection>(),
      HOST,
      port,
      false,
      tempPwdFile.getAbsolutePath() );
  }

  @AfterClass
  public static void stopRealCarteServer() {
    System.clearProperty( Const.KETTLE_CARTE_PURGE_LOG_STORE_ROLES );
    if ( webServer != null ) {
      webServer.stopServer();
    }
    if ( socketRepository != null ) {
      socketRepository.closeAll();
    }
    if ( tempPwdFile != null && tempPwdFile.exists() ) {
      tempPwdFile.delete();
    }
  }

  @Before
  public void setUp() {
    System.clearProperty( Const.KETTLE_CARTE_PURGE_LOG_STORE_ROLES );
    if ( !KettleLogStore.isInitialized() ) {
      KettleLogStore.init( 5000, 60 );
    }
    KettleLogStore.getAppender().clear();
  }

  @After
  public void tearDown() {
    System.clearProperty( Const.KETTLE_CARTE_PURGE_LOG_STORE_ROLES );
    if ( KettleLogStore.isInitialized() ) {
      KettleLogStore.getAppender().clear();
    }
  }

  private static final String PURGE_PATH = "/kettle/purgeLogStore/";

  @Test
  public void testRoleAuthorizationAndConfiguration() throws Exception {
    appendLine( "it-auth-1", "protected log line", System.currentTimeMillis() );

    // Default (property unset): cluster (no role) and opsuser (Ops) are denied; adminuser (Administrator) succeeds
    HttpResponse clusterDenied = sendRequest( "POST", PURGE_PATH + "?xml=Y", CLUSTER_AUTH, null );
    assertEquals( HttpServletResponseCode.FORBIDDEN, clusterDenied.status );
    assertTrue( clusterDenied.body.contains( "<result>ERROR</result>" ) );
    assertFalse( KettleLogStore.getAppender().getBuffer( "it-auth-1", false ).toString().isEmpty() );

    HttpResponse opsDenied = sendRequest( "POST", PURGE_PATH + "?xml=Y", OPS_AUTH, null );
    assertEquals( HttpServletResponseCode.FORBIDDEN, opsDenied.status );
    assertTrue( opsDenied.body.contains( "<result>ERROR</result>" ) );

    HttpResponse adminAllowed = sendRequest( "POST", PURGE_PATH + "?xml=Y", ADMIN_AUTH, null );
    assertEquals( HttpServletResponseCode.OK, adminAllowed.status );
    assertTrue( adminAllowed.body.contains( "<result>OK</result>" ) );
    assertTrue( KettleLogStore.getAppender().getBuffer( "it-auth-1", false ).toString().isEmpty() );

    // Custom role: KETTLE_CARTE_PURGE_LOG_STORE_ROLES=Ops -> adminuser denied, opsuser allowed
    System.setProperty( Const.KETTLE_CARTE_PURGE_LOG_STORE_ROLES, "Ops" );
    appendLine( "it-auth-2", "ops log line", System.currentTimeMillis() );

    HttpResponse adminCustomDenied = sendRequest( "POST", PURGE_PATH + "?xml=Y", ADMIN_AUTH, null );
    assertEquals( HttpServletResponseCode.FORBIDDEN, adminCustomDenied.status );

    HttpResponse opsCustomAllowed = sendRequest( "POST", PURGE_PATH + "?xml=Y", OPS_AUTH, null );
    assertEquals( HttpServletResponseCode.OK, opsCustomAllowed.status );
    assertTrue( opsCustomAllowed.body.contains( "<result>OK</result>" ) );

    // Wildcard "*": disables role restriction and allows any authenticated user (cluster)
    System.setProperty( Const.KETTLE_CARTE_PURGE_LOG_STORE_ROLES, "*" );
    appendLine( "it-auth-3", "wildcard log line", System.currentTimeMillis() );

    HttpResponse wildcardAllowed = sendRequest( "POST", PURGE_PATH + "?xml=Y", CLUSTER_AUTH, null );
    assertEquals( HttpServletResponseCode.OK, wildcardAllowed.status );
    assertTrue( wildcardAllowed.body.contains( "<result>OK</result>" ) );

    // Empty property: fails closed (even Administrator is denied)
    System.setProperty( Const.KETTLE_CARTE_PURGE_LOG_STORE_ROLES, "   " );
    HttpResponse emptyDenied = sendRequest( "POST", PURGE_PATH + "?xml=Y", ADMIN_AUTH, null );
    assertEquals( HttpServletResponseCode.FORBIDDEN, emptyDenied.status );
  }

  @Test
  public void testHttpMethodsCrossOriginInputValidationAndHtmlResponse() throws Exception {
    for ( String method : new String[] { "GET", "HEAD", "PUT", "DELETE" } ) {
      HttpResponse methodResp = sendRequest( method, PURGE_PATH + "?xml=Y", ADMIN_AUTH, null );
      assertEquals( "Method " + method + " should return 405",
        HttpServletResponseCode.METHOD_NOT_ALLOWED, methodResp.status );
      assertEquals( "POST", methodResp.allowHeader );
    }

    // Cross-origin POST -> 403 Forbidden
    HttpResponse crossOrigin = sendRequest(
      "POST", PURGE_PATH + "?xml=Y", ADMIN_AUTH, "https://evil.example" );
    assertEquals( HttpServletResponseCode.FORBIDDEN, crossOrigin.status );

    // Same-origin POST -> 200 OK
    HttpResponse sameOrigin = sendRequest(
      "POST", PURGE_PATH + "?xml=Y", ADMIN_AUTH, "http://" + HOST + ":" + port );
    assertEquals( HttpServletResponseCode.OK, sameOrigin.status );
    assertTrue( sameOrigin.body.contains( "<result>OK</result>" ) );

    // Invalid olderThanMinutes and XSS payload -> 400 Bad Request, raw value not reflected
    HttpResponse negativeParam = sendRequest(
      "POST", PURGE_PATH + "?olderThanMinutes=-5&xml=Y", ADMIN_AUTH, null );
    assertEquals( HttpServletResponseCode.BAD_REQUEST, negativeParam.status );
    assertFalse( negativeParam.body.contains( "-5" ) );

    HttpResponse xssParam = sendRequest(
      "POST", PURGE_PATH + "?olderThanMinutes=%3Cscript%3Ealert(1)%3C/script%3E", ADMIN_AUTH, null );
    assertEquals( HttpServletResponseCode.BAD_REQUEST, xssParam.status );
    assertFalse( xssParam.body.contains( "<script>" ) );

    // HTML response format
    HttpResponse htmlResp = sendRequest( "POST", PURGE_PATH, ADMIN_AUTH, null );
    assertEquals( HttpServletResponseCode.OK, htmlResp.status );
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

    HttpResponse ageResp = sendRequest(
      "POST", PURGE_PATH + "?olderThanMinutes=2&xml=Y", ADMIN_AUTH, null );
    assertEquals( HttpServletResponseCode.OK, ageResp.status );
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

    HttpResponse channelResp = sendRequest(
      "POST", PURGE_PATH + "?id=" + parentId + "&xml=Y", ADMIN_AUTH, null );
    assertEquals( HttpServletResponseCode.OK, channelResp.status );
    assertTrue( KettleLogStore.getAppender().getBuffer( parentId, false ).toString().isEmpty() );
    assertTrue( KettleLogStore.getAppender().getBuffer( childId, false ).toString().isEmpty() );

    // Subsequent log line from active child is still visible via parent channel lookup
    appendLine( childId, "after purge active line", System.currentTimeMillis() );
    assertTrue( KettleLogStore.getAppender().getBuffer( parentId, false ).toString()
      .contains( "after purge active line" ) );
  }

  @Test
  public void testPeriodicLogStoreExpirationAndConcurrentStatusPolling() throws Exception {
    // 1. Verify real KettleLogStore background cleaner (default 10s interval) expires old lines automatically
    long twoMinutesAgo = System.currentTimeMillis() - TimeUnit.MINUTES.toMillis( 2 );
    appendLine( "it-auto-expire", "expired line", twoMinutesAgo );
    assertFalse( KettleLogStore.getAppender().getBuffer( "it-auto-expire", false ).toString().isEmpty() );

    KettleLogStore.getInstance().replaceLogCleaner( 1 );
    try {
      long deadline = System.currentTimeMillis() + 15_000L;
      while ( System.currentTimeMillis() < deadline
        && KettleLogStore.getAppender().getBuffer( "it-auto-expire", false ).length() > 0 ) {
        Thread.sleep( 100L );
      }
      assertEquals( 0, KettleLogStore.getAppender().getBuffer( "it-auto-expire", false ).length() );
    } finally {
      KettleLogStore.getInstance().replaceLogCleaner( 60 );
    }

    // 2. Verify concurrent /kettle/status/?xml=Y polling with real TransformationMap churn produces zero HTTP 500s
    ExecutorService pool = Executors.newFixedThreadPool( 6 );
    CountDownLatch startLatch = new CountDownLatch( 1 );
    AtomicInteger http500Count = new AtomicInteger( 0 );
    AtomicInteger http200Count = new AtomicInteger( 0 );
    List<Future<?>> futures = new ArrayList<Future<?>>();

    try {
      for ( int w = 0; w < 4; w++ ) {
        futures.add( pool.submit( new Callable<Void>() {
          @Override
          public Void call() throws Exception {
            startLatch.await();
            for ( int i = 0; i < 20; i++ ) {
              HttpResponse statusResp = sendRequest( "GET", "/kettle/status/?xml=Y", CLUSTER_AUTH, null );
              if ( statusResp.status == HttpServletResponseCode.OK ) {
                http200Count.incrementAndGet();
              } else {
                http500Count.incrementAndGet();
              }
            }
            return null;
          }
        } ) );
      }

      for ( int c = 0; c < 2; c++ ) {
        final int workerId = c;
        futures.add( pool.submit( new Callable<Void>() {
          @Override
          public Void call() throws Exception {
            startLatch.await();
            for ( int i = 0; i < 25; i++ ) {
              String name = "it-churn-" + workerId + "-" + i;
              String id = "id-" + workerId + "-" + i;
              TransMeta meta = new TransMeta();
              meta.setName( name );
              Trans trans = new Trans( meta );
              TransConfiguration transConfig = new TransConfiguration( meta, new TransExecutionConfiguration() );
              transformationMap.addTransformation( name, id, trans, transConfig );
              CarteObjectEntry entry = new CarteObjectEntry( name, id );
              transformationMap.getTransformation( entry );
              transformationMap.removeTransformation( entry );
            }
            return null;
          }
        } ) );
      }

      startLatch.countDown();
      for ( Future<?> f : futures ) {
        f.get( 15, TimeUnit.SECONDS );
      }
      assertEquals( "Concurrent /kettle/status polling should produce zero non-200 errors", 0, http500Count.get() );
      assertEquals( 80, http200Count.get() );
    } finally {
      pool.shutdownNow();
    }
  }

  private static void appendLine( String channelId, String text, long timestamp ) {
    LogMessage msg = new LogMessage( text, channelId, LogLevel.BASIC );
    KettleLogStore.getAppender().addLogggingEvent( new KettleLoggingEvent( msg, timestamp, LogLevel.BASIC ) );
  }

  private static int findFreePort() throws IOException {
    try ( ServerSocket socket = new ServerSocket( 0 ) ) {
      return socket.getLocalPort();
    }
  }

  private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
    .followRedirects( HttpClient.Redirect.NEVER )
    .connectTimeout( Duration.ofSeconds( 5 ) )
    .build();

  private static HttpResponse sendRequest( String method, String path, String userPass, String originHeader )
    throws IOException, InterruptedException {
    HttpRequest.Builder builder = HttpRequest.newBuilder()
      .uri( URI.create( "http://" + HOST + ":" + port + path ) )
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

  private static final class HttpServletResponseCode {
    static final int OK = 200;
    static final int BAD_REQUEST = 400;
    static final int FORBIDDEN = 403;
    static final int METHOD_NOT_ALLOWED = 405;
  }
}
