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
import org.pentaho.di.core.logging.KettleLogStore;
import org.pentaho.di.core.logging.KettleLoggingEvent;
import org.pentaho.di.core.logging.LogLevel;
import org.pentaho.di.core.logging.LogMessage;
import org.pentaho.di.core.logging.LoggingBuffer;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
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

    servlet.doGet( mockRequest( "Y", null, null ), resp );

    verify( resp ).setStatus( HttpServletResponse.SC_OK );
    assertTrue( out.toString().contains( "<result>OK</result>" ) );
    assertTrue( out.toString().contains( "2" ) );
    assertTrue( KettleLogStore.getAppender().getBuffer( "ch-1", false ).toString().isEmpty() );
    assertTrue( KettleLogStore.getAppender().getBuffer( "ch-2", false ).toString().isEmpty() );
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

    servlet.doGet( mockRequest( "Y", null, "5" ), resp );

    verify( resp ).setStatus( HttpServletResponse.SC_OK );
    assertTrue( out.toString().contains( "<result>OK</result>" ) );
    LoggingBuffer appender = KettleLogStore.getAppender();
    assertTrue( appender.getBuffer( "ch-old", false ).toString().isEmpty() );
    assertTrue( appender.getBuffer( "ch-new", false ).toString().contains( "new line" ) );
  }

  @Test
  public void testPurgeByChannelId() throws Exception {
    long now = System.currentTimeMillis();
    appendLine( "ch-target", "target line", now );
    appendLine( "ch-keep", "keep line", now );

    StringWriter out = new StringWriter();
    HttpServletResponse resp = mock( HttpServletResponse.class );
    when( resp.getWriter() ).thenReturn( new PrintWriter( out ) );

    servlet.doGet( mockRequest( "Y", "ch-target", null ), resp );

    verify( resp ).setStatus( HttpServletResponse.SC_OK );
    assertTrue( out.toString().contains( "<result>OK</result>" ) );
    assertTrue( KettleLogStore.getAppender().getBuffer( "ch-target", false ).toString().isEmpty() );
    assertTrue( KettleLogStore.getAppender().getBuffer( "ch-keep", false ).toString().contains( "keep line" ) );
  }

  @Test
  public void testInvalidOlderThanMinutesReturnsBadRequest() throws Exception {
    StringWriter out = new StringWriter();
    HttpServletResponse resp = mock( HttpServletResponse.class );
    when( resp.getWriter() ).thenReturn( new PrintWriter( out ) );

    servlet.doGet( mockRequest( "Y", null, "-5" ), resp );

    verify( resp ).setStatus( HttpServletResponse.SC_BAD_REQUEST );
    assertTrue( out.toString().contains( "<result>ERROR</result>" ) );
  }

  @Test
  public void testHtmlOutputEscapesInvalidParameter() throws Exception {
    StringWriter out = new StringWriter();
    HttpServletResponse resp = mock( HttpServletResponse.class );
    when( resp.getWriter() ).thenReturn( new PrintWriter( out ) );

    servlet.doGet( mockRequest( null, null, "<script>alert(1)</script>" ), resp );

    verify( resp ).setStatus( HttpServletResponse.SC_BAD_REQUEST );
    assertTrue( out.toString().contains( "&lt;script&gt;" ) );
  }
}
