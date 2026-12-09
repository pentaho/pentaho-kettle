/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.di.www;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.InOrder;
import org.pentaho.di.core.Const;
import org.pentaho.di.core.logging.KettleLogStore;
import org.pentaho.di.core.logging.KettleLoggingEvent;
import org.pentaho.di.core.logging.LogLevel;
import org.pentaho.di.core.logging.LogMessage;
import org.pentaho.di.core.logging.LoggingBuffer;
import org.pentaho.di.core.logging.LoggingObjectType;
import org.pentaho.di.core.logging.LoggingRegistry;
import org.pentaho.di.core.logging.SimpleLoggingObject;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class PurgeLogStoreServletTest {

  private PurgeLogStoreServlet servlet;

  @Before
  public void setUp() {
    KettleLogStore.init( 1000, 60 );
    KettleLogStore.getAppender().clear();
    servlet = new PurgeLogStoreServlet( new TransformationMap(), new JobMap() );
    servlet.setJettyMode( true );
  }

  @After
  public void tearDown() {
    System.clearProperty( Const.KETTLE_CARTE_PURGE_LOG_STORE_ROLES );
    if ( KettleLogStore.isInitialized() ) {
      KettleLogStore.getAppender().clear();
    }
  }

  private static HttpServletRequest mockRequest( String xml, String id, String olderThanMinutes ) {
    HttpServletRequest req = mock( HttpServletRequest.class );
    when( req.getContextPath() ).thenReturn( PurgeLogStoreServlet.CONTEXT_PATH );
    when( req.getParameter( "xml" ) ).thenReturn( xml );
    when( req.getParameter( "id" ) ).thenReturn( id );
    when( req.getParameter( "olderThanMinutes" ) ).thenReturn( olderThanMinutes );
    when( req.isUserInRole( "Admin" ) ).thenReturn( true );
    return req;
  }

  private static void appendLine( String channelId, String text, long timestamp ) {
    LogMessage msg = new LogMessage( text, channelId, LogLevel.BASIC );
    KettleLogStore.getAppender().addLogggingEvent( new KettleLoggingEvent( msg, timestamp, LogLevel.BASIC ) );
  }

  @Test
  public void testPurgeAllXml() throws Exception {
    long now = System.currentTimeMillis();
    appendLine( "ch-1", "line 1", now );
    appendLine( "ch-2", "line 2", now );
    assertEquals( 2, KettleLogStore.getAppender().size() );

    StringWriter out = new StringWriter();
    HttpServletResponse resp = mock( HttpServletResponse.class );
    when( resp.getWriter() ).thenReturn( new PrintWriter( out ) );

    servlet.doPost( mockRequest( "Y", null, null ), resp );

    InOrder order = inOrder( resp );
    order.verify( resp ).setStatus( HttpServletResponse.SC_OK );
    order.verify( resp ).setContentType( "text/xml" );
    order.verify( resp ).setCharacterEncoding( Const.XML_ENCODING );
    order.verify( resp ).getWriter();
    assertTrue( out.toString().contains( "<result>OK</result>" ) );
    assertTrue( out.toString().contains( "2" ) );
    assertTrue( KettleLogStore.getAppender().getBuffer( "ch-1", false ).toString().isEmpty() );
    assertTrue( KettleLogStore.getAppender().getBuffer( "ch-2", false ).toString().isEmpty() );
  }

  @Test
  public void testPurgeAllHtml() throws Exception {
    appendLine( "ch-html", "line html", System.currentTimeMillis() );

    StringWriter out = new StringWriter();
    HttpServletResponse resp = mock( HttpServletResponse.class );
    when( resp.getWriter() ).thenReturn( new PrintWriter( out ) );

    servlet.doPost( mockRequest( null, null, null ), resp );

    InOrder order = inOrder( resp );
    order.verify( resp ).setStatus( HttpServletResponse.SC_OK );
    order.verify( resp ).setContentType( "text/html" );
    order.verify( resp ).setCharacterEncoding( Const.XML_ENCODING );
    order.verify( resp ).getWriter();
    assertTrue( out.toString().contains( "<HTML>" ) );
    assertTrue( KettleLogStore.getAppender().getBuffer( "ch-html", false ).toString().isEmpty() );
  }

  @Test
  public void testPurgeOlderThanMinutesKeepsRecentLines() throws Exception {
    long now = System.currentTimeMillis();
    long tenMinutesAgo = now - TimeUnit.MINUTES.toMillis( 10 );
    appendLine( "ch-old", "old line", tenMinutesAgo );
    appendLine( "ch-new", "new line", now );
    assertEquals( 2, KettleLogStore.getAppender().size() );

    StringWriter out = new StringWriter();
    HttpServletResponse resp = mock( HttpServletResponse.class );
    when( resp.getWriter() ).thenReturn( new PrintWriter( out ) );

    servlet.doPost( mockRequest( "Y", null, "5" ), resp );

    verify( resp ).setStatus( HttpServletResponse.SC_OK );
    assertTrue( out.toString().contains( "<result>OK</result>" ) );
    LoggingBuffer appender = KettleLogStore.getAppender();
    assertTrue( appender.getBuffer( "ch-old", false ).toString().isEmpty() );
    assertTrue( appender.getBuffer( "ch-new", false ).toString().contains( "new line" ) );
  }

  @Test
  public void testPurgeByChannelIdPreservesRegistryHierarchy() throws Exception {
    LoggingRegistry registry = LoggingRegistry.getInstance();
    SimpleLoggingObject parent = new SimpleLoggingObject( "parent-job", LoggingObjectType.JOB, null );
    String parentId = registry.registerLoggingSource( parent );
    parent.setLogChannelId( parentId );
    SimpleLoggingObject child = new SimpleLoggingObject( "child-step", LoggingObjectType.STEP, parent );
    String childId = registry.registerLoggingSource( child );

    long now = System.currentTimeMillis();
    appendLine( parentId, "parent line", now );
    appendLine( childId, "child line", now );
    appendLine( "ch-keep", "keep line", now );

    StringWriter out = new StringWriter();
    HttpServletResponse resp = mock( HttpServletResponse.class );
    when( resp.getWriter() ).thenReturn( new PrintWriter( out ) );

    servlet.doPost( mockRequest( "Y", parentId, null ), resp );

    verify( resp ).setStatus( HttpServletResponse.SC_OK );
    assertTrue( out.toString().contains( "<result>OK</result>" ) );
    assertTrue( KettleLogStore.getAppender().getBuffer( parentId, false ).toString().isEmpty() );
    assertTrue( KettleLogStore.getAppender().getBuffer( childId, false ).toString().isEmpty() );
    assertTrue( KettleLogStore.getAppender().getBuffer( "ch-keep", false ).toString().contains( "keep line" ) );
    // Active channel hierarchy must remain registered so subsequent logging still resolves under parentId
    assertNotNull( registry.getLoggingObject( parentId ) );
    assertNotNull( registry.getLoggingObject( childId ) );
  }

  @Test
  public void testInvalidOlderThanMinutesReturnsBadRequest() throws Exception {
    StringWriter out = new StringWriter();
    HttpServletResponse resp = mock( HttpServletResponse.class );
    when( resp.getWriter() ).thenReturn( new PrintWriter( out ) );

    servlet.doPost( mockRequest( "Y", null, "-5" ), resp );

    verify( resp ).setStatus( HttpServletResponse.SC_BAD_REQUEST );
    assertTrue( out.toString().contains( "<result>ERROR</result>" ) );
  }

  @Test
  public void testHtmlErrorDoesNotReflectRawInput() throws Exception {
    StringWriter out = new StringWriter();
    HttpServletResponse resp = mock( HttpServletResponse.class );
    when( resp.getWriter() ).thenReturn( new PrintWriter( out ) );

    servlet.doPost( mockRequest( null, null, "<script>alert(1)</script>" ), resp );

    verify( resp ).setStatus( HttpServletResponse.SC_BAD_REQUEST );
    assertFalse( out.toString().contains( "<script>" ) );
    assertTrue( out.toString().contains( "Invalid olderThanMinutes" ) );
  }

  @Test
  public void testGetHeadPutDeleteRejectedWithMethodNotAllowed() throws Exception {
    appendLine( "ch-safe", "must remain", System.currentTimeMillis() );

    for ( int i = 0; i < 4; i++ ) {
      StringWriter out = new StringWriter();
      HttpServletResponse resp = mock( HttpServletResponse.class );
      when( resp.getWriter() ).thenReturn( new PrintWriter( out ) );
      HttpServletRequest req = mockRequest( "Y", null, null );

      if ( i == 0 ) {
        servlet.doGet( req, resp );
      } else if ( i == 1 ) {
        servlet.doHead( req, resp );
      } else if ( i == 2 ) {
        servlet.doPut( req, resp );
      } else {
        servlet.doDelete( req, resp );
      }

      verify( resp ).setHeader( "Allow", "POST" );
      verify( resp ).setStatus( HttpServletResponse.SC_METHOD_NOT_ALLOWED );
      assertTrue( out.toString().contains( "<result>ERROR</result>" ) );
    }
    assertEquals( 1, KettleLogStore.getAppender().size() );
  }

  @Test
  public void testCrossOriginPostRejectedAndSameOriginAllowed() throws Exception {
    appendLine( "ch-origin", "line", System.currentTimeMillis() );

    HttpServletRequest crossOriginReq = mockRequest( "Y", null, null );
    when( crossOriginReq.getHeader( "Origin" ) ).thenReturn( "https://evil.example.com" );
    when( crossOriginReq.getScheme() ).thenReturn( "http" );
    when( crossOriginReq.getServerName() ).thenReturn( "localhost" );
    when( crossOriginReq.getServerPort() ).thenReturn( 8080 );

    StringWriter outForbidden = new StringWriter();
    HttpServletResponse respForbidden = mock( HttpServletResponse.class );
    when( respForbidden.getWriter() ).thenReturn( new PrintWriter( outForbidden ) );

    servlet.doPost( crossOriginReq, respForbidden );
    verify( respForbidden ).setStatus( HttpServletResponse.SC_FORBIDDEN );
    assertEquals( 1, KettleLogStore.getAppender().size() );

    HttpServletRequest sameOriginReq = mockRequest( "Y", null, null );
    when( sameOriginReq.getHeader( "Origin" ) ).thenReturn( "http://localhost:8080" );
    when( sameOriginReq.getScheme() ).thenReturn( "http" );
    when( sameOriginReq.getServerName() ).thenReturn( "localhost" );
    when( sameOriginReq.getServerPort() ).thenReturn( 8080 );

    StringWriter outOk = new StringWriter();
    HttpServletResponse respOk = mock( HttpServletResponse.class );
    when( respOk.getWriter() ).thenReturn( new PrintWriter( outOk ) );

    servlet.doPost( sameOriginReq, respOk );
    verify( respOk ).setStatus( HttpServletResponse.SC_OK );
    assertTrue( KettleLogStore.getAppender().getBuffer( "ch-origin", false ).toString().isEmpty() );
  }

  @Test
  public void testJettyModeNonMatchingContextPathReturnsEarly() throws Exception {
    HttpServletRequest req = mock( HttpServletRequest.class );
    when( req.getContextPath() ).thenReturn( "/other/path" );
    HttpServletResponse resp = mock( HttpServletResponse.class );

    servlet.doPost( req, resp );

    verify( resp, never() ).getWriter();
  }

  @Test
  public void testUninitializedLogStoreReturnsServerError() throws Exception {
    KettleLogStore.getInstance().reset();
    StringWriter out = new StringWriter();
    HttpServletResponse resp = mock( HttpServletResponse.class );
    when( resp.getWriter() ).thenReturn( new PrintWriter( out ) );

    try {
      servlet.doPost( mockRequest( "Y", null, null ), resp );
      verify( resp ).setStatus( HttpServletResponse.SC_INTERNAL_SERVER_ERROR );
      assertTrue( out.toString().contains( "<result>ERROR</result>" ) );
    } finally {
      KettleLogStore.init( 1000, 60 );
    }
  }

  @Test
  public void testMetadataMethods() {
    PurgeLogStoreServlet defaultServlet = new PurgeLogStoreServlet();
    assertEquals( PurgeLogStoreServlet.CONTEXT_PATH, defaultServlet.getContextPath() );
    assertTrue( defaultServlet.getService().startsWith( PurgeLogStoreServlet.CONTEXT_PATH ) );
    assertFalse( defaultServlet.toString().isEmpty() );
  }

  @Test
  public void testMalformedOriginHttpsDefaultPortAndIoExceptionHandled() throws Exception {
    // Malformed Origin header -> 403 Forbidden
    HttpServletRequest malformedReq = mockRequest( "Y", null, null );
    when( malformedReq.getHeader( "Origin" ) ).thenReturn( "not a valid uri ://" );
    StringWriter outMalformed = new StringWriter();
    HttpServletResponse respMalformed = mock( HttpServletResponse.class );
    when( respMalformed.getWriter() ).thenReturn( new PrintWriter( outMalformed ) );
    servlet.doPost( malformedReq, respMalformed );
    verify( respMalformed ).setStatus( HttpServletResponse.SC_FORBIDDEN );

    // Same-origin HTTPS with implicit default port 443 -> 200 OK
    HttpServletRequest httpsReq = mockRequest( "Y", null, null );
    when( httpsReq.getHeader( "Origin" ) ).thenReturn( "https://carte.example.com" );
    when( httpsReq.getScheme() ).thenReturn( "https" );
    when( httpsReq.getServerName() ).thenReturn( "carte.example.com" );
    when( httpsReq.getServerPort() ).thenReturn( 443 );
    StringWriter outHttps = new StringWriter();
    HttpServletResponse respHttps = mock( HttpServletResponse.class );
    when( respHttps.getWriter() ).thenReturn( new PrintWriter( outHttps ) );
    servlet.doPost( httpsReq, respHttps );
    verify( respHttps ).setStatus( HttpServletResponse.SC_OK );

    // IOException from response.getWriter() is caught and logged cleanly without propagating
    HttpServletResponse ioErrResp = mock( HttpServletResponse.class );
    when( ioErrResp.getWriter() ).thenThrow( new java.io.IOException( "broken pipe" ) );
    servlet.doPost( mockRequest( "Y", null, null ), ioErrResp );
    verify( ioErrResp ).setStatus( HttpServletResponse.SC_OK );
  }

  @Test
  public void testNonJettyDispatcherRoutesPostThroughDoGetAndRejectsGet() throws Exception {
    PurgeLogStoreServlet nonJettyServlet = new PurgeLogStoreServlet();
    nonJettyServlet.setJettyMode( false );
    appendLine( "ch-dispatch", "dispatched line", System.currentTimeMillis() );

    // GET via CarteServlet dispatcher -> 405 Method Not Allowed
    HttpServletRequest getReq = mock( HttpServletRequest.class );
    when( getReq.getMethod() ).thenReturn( "GET" );
    when( getReq.getParameter( "xml" ) ).thenReturn( "Y" );
    StringWriter outGet = new StringWriter();
    HttpServletResponse respGet = mock( HttpServletResponse.class );
    when( respGet.getWriter() ).thenReturn( new PrintWriter( outGet ) );
    nonJettyServlet.doGet( getReq, respGet );
    verify( respGet ).setStatus( HttpServletResponse.SC_METHOD_NOT_ALLOWED );
    assertEquals( 1, KettleLogStore.getAppender().size() );

    // POST routed through CarteServlet to plugin.doGet() -> forwarded to doPost() -> 200 OK
    HttpServletRequest postReq = mock( HttpServletRequest.class );
    when( postReq.getMethod() ).thenReturn( "POST" );
    when( postReq.getParameter( "xml" ) ).thenReturn( "Y" );
    StringWriter outPost = new StringWriter();
    HttpServletResponse respPost = mock( HttpServletResponse.class );
    when( respPost.getWriter() ).thenReturn( new PrintWriter( outPost ) );
    nonJettyServlet.doGet( postReq, respPost );
    verify( respPost ).setStatus( HttpServletResponse.SC_OK );
    assertTrue( outPost.toString().contains( "<result>OK</result>" ) );
    assertTrue( KettleLogStore.getAppender().getBuffer( "ch-dispatch", false ).toString().isEmpty() );
  }

  @Test
  public void testDefaultRoleCheckRejectsNonAdminAndAllowsAdministrator() throws Exception {
    appendLine( "ch-auth", "protected line", System.currentTimeMillis() );

    HttpServletRequest nonAdminReq = mock( HttpServletRequest.class );
    when( nonAdminReq.getContextPath() ).thenReturn( PurgeLogStoreServlet.CONTEXT_PATH );
    when( nonAdminReq.getParameter( "xml" ) ).thenReturn( "Y" );

    StringWriter outDenied = new StringWriter();
    HttpServletResponse respDenied = mock( HttpServletResponse.class );
    when( respDenied.getWriter() ).thenReturn( new PrintWriter( outDenied ) );

    servlet.doPost( nonAdminReq, respDenied );

    verify( respDenied ).setStatus( HttpServletResponse.SC_FORBIDDEN );
    assertTrue( outDenied.toString().contains( "<result>ERROR</result>" ) );
    assertEquals( 1, KettleLogStore.getAppender().size() );

    HttpServletRequest adminReq = mock( HttpServletRequest.class );
    when( adminReq.getContextPath() ).thenReturn( PurgeLogStoreServlet.CONTEXT_PATH );
    when( adminReq.getParameter( "xml" ) ).thenReturn( "Y" );
    when( adminReq.isUserInRole( "Administrator" ) ).thenReturn( true );

    StringWriter outAllowed = new StringWriter();
    HttpServletResponse respAllowed = mock( HttpServletResponse.class );
    when( respAllowed.getWriter() ).thenReturn( new PrintWriter( outAllowed ) );

    servlet.doPost( adminReq, respAllowed );

    verify( respAllowed ).setStatus( HttpServletResponse.SC_OK );
    assertTrue( KettleLogStore.getAppender().getBuffer( "ch-auth", false ).toString().isEmpty() );
  }

  @Test
  public void testConfigurableRolesWildcardAndFailClosedEmpty() throws Exception {
    // Custom roles configured -> allows configured role, rejects default Admin
    System.setProperty( Const.KETTLE_CARTE_PURGE_LOG_STORE_ROLES, "Ops, LogCleaner" );
    appendLine( "ch-cfg", "line 1", System.currentTimeMillis() );

    StringWriter outAdminDenied = new StringWriter();
    HttpServletResponse respAdminDenied = mock( HttpServletResponse.class );
    when( respAdminDenied.getWriter() ).thenReturn( new PrintWriter( outAdminDenied ) );
    servlet.doPost( mockRequest( "Y", null, null ), respAdminDenied );
    verify( respAdminDenied ).setStatus( HttpServletResponse.SC_FORBIDDEN );
    assertEquals( 1, KettleLogStore.getAppender().size() );

    HttpServletRequest customRoleReq = mock( HttpServletRequest.class );
    when( customRoleReq.getContextPath() ).thenReturn( PurgeLogStoreServlet.CONTEXT_PATH );
    when( customRoleReq.getParameter( "xml" ) ).thenReturn( "Y" );
    when( customRoleReq.isUserInRole( "LogCleaner" ) ).thenReturn( true );
    StringWriter outCustomOk = new StringWriter();
    HttpServletResponse respCustomOk = mock( HttpServletResponse.class );
    when( respCustomOk.getWriter() ).thenReturn( new PrintWriter( outCustomOk ) );
    servlet.doPost( customRoleReq, respCustomOk );
    verify( respCustomOk ).setStatus( HttpServletResponse.SC_OK );

    // Wildcard "*" disables role check -> allows any authenticated user
    System.setProperty( Const.KETTLE_CARTE_PURGE_LOG_STORE_ROLES, "*" );
    appendLine( "ch-wild", "line 2", System.currentTimeMillis() );
    HttpServletRequest anyUserReq = mock( HttpServletRequest.class );
    when( anyUserReq.getContextPath() ).thenReturn( PurgeLogStoreServlet.CONTEXT_PATH );
    when( anyUserReq.getParameter( "xml" ) ).thenReturn( "Y" );
    StringWriter outWildOk = new StringWriter();
    HttpServletResponse respWildOk = mock( HttpServletResponse.class );
    when( respWildOk.getWriter() ).thenReturn( new PrintWriter( outWildOk ) );
    servlet.doPost( anyUserReq, respWildOk );
    verify( respWildOk ).setStatus( HttpServletResponse.SC_OK );

    // Empty property fails closed -> 403 Forbidden
    System.setProperty( Const.KETTLE_CARTE_PURGE_LOG_STORE_ROLES, "   " );
    StringWriter outEmptyDenied = new StringWriter();
    HttpServletResponse respEmptyDenied = mock( HttpServletResponse.class );
    when( respEmptyDenied.getWriter() ).thenReturn( new PrintWriter( outEmptyDenied ) );
    servlet.doPost( mockRequest( "Y", null, null ), respEmptyDenied );
    verify( respEmptyDenied ).setStatus( HttpServletResponse.SC_FORBIDDEN );
  }
}
