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

import java.io.IOException;
import java.io.PrintWriter;
import java.net.URI;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.owasp.encoder.Encode;
import org.pentaho.di.core.Const;
import org.pentaho.di.core.annotations.CarteServlet;
import org.pentaho.di.core.logging.KettleLogStore;
import org.pentaho.di.core.logging.LoggingBuffer;
import org.pentaho.di.core.logging.LoggingRegistry;
import org.pentaho.di.core.util.EnvUtil;
import org.pentaho.di.core.util.Utils;
import org.pentaho.di.core.xml.XMLHandler;
import org.pentaho.di.i18n.BaseMessages;

@CarteServlet( id = "PurgeLogStoreServlet", name = "PurgeLogStoreServlet" )
public class PurgeLogStoreServlet extends BaseHttpServlet implements CartePluginInterface {
  private static final Class<?> PKG = PurgeLogStoreServlet.class; // i18n

  private static final long serialVersionUID = 7824619234871623481L;

  public static final String CONTEXT_PATH = "/kettle/purgeLogStore";
  public static final String DEFAULT_ALLOWED_ROLES = "Administrator,Admin";
  public static final String ALLOW_ANY_AUTHENTICATED_ROLE = "*";
  private static final String ERROR_UNEXPECTED = "PurgeLogStoreServlet.Error.Unexpected";

  public PurgeLogStoreServlet() {
  }

  public PurgeLogStoreServlet( TransformationMap transformationMap, JobMap jobMap ) {
    super( transformationMap, jobMap );
  }

  @Override
  public void doGet( HttpServletRequest request, HttpServletResponse response ) {
    // Non-Jetty dispatchers (e.g. CarteServlet) route POST requests to plugin.doGet()
    if ( "POST".equalsIgnoreCase( request.getMethod() ) ) {
      doPost( request, response );
      return;
    }
    rejectMethodNotAllowed( request, response );
  }

  @Override
  protected void doHead( HttpServletRequest request, HttpServletResponse response ) {
    rejectMethodNotAllowed( request, response );
  }

  @Override
  protected void doPut( HttpServletRequest request, HttpServletResponse response ) {
    rejectMethodNotAllowed( request, response );
  }

  @Override
  protected void doDelete( HttpServletRequest request, HttpServletResponse response ) {
    rejectMethodNotAllowed( request, response );
  }

  private void rejectMethodNotAllowed( HttpServletRequest request, HttpServletResponse response ) {
    if ( isJettyMode() && !request.getContextPath().startsWith( CONTEXT_PATH ) ) {
      return;
    }
    response.setHeader( "Allow", "POST" );
    boolean useXML = "Y".equalsIgnoreCase( request.getParameter( "xml" ) );
    writeResponse( response, HttpServletResponse.SC_METHOD_NOT_ALLOWED, WebResult.STRING_ERROR, useXML,
      BaseMessages.getString( PKG, "PurgeLogStoreServlet.Error.MethodNotAllowed" ) );
  }

  @Override
  protected void doPost( HttpServletRequest request, HttpServletResponse response ) {
    if ( isJettyMode() && !request.getContextPath().startsWith( CONTEXT_PATH ) ) {
      return;
    }

    if ( log.isDebug() ) {
      logDebug( BaseMessages.getString( PKG, "PurgeLogStoreServlet.Log.PurgeRequested" ) );
    }

    boolean useXML = "Y".equalsIgnoreCase( request.getParameter( "xml" ) );
    if ( !isSameOriginIfPresent( request ) ) {
      writeResponse( response, HttpServletResponse.SC_FORBIDDEN, WebResult.STRING_ERROR, useXML,
        BaseMessages.getString( PKG, "PurgeLogStoreServlet.Error.CrossOriginForbidden" ) );
      return;
    }

    if ( !isAuthorized( request ) ) {
      writeResponse( response, HttpServletResponse.SC_FORBIDDEN, WebResult.STRING_ERROR, useXML,
        BaseMessages.getString( PKG, "PurgeLogStoreServlet.Error.Forbidden" ) );
      return;
    }

    String id = request.getParameter( "id" );
    String olderThanParam = request.getParameter( "olderThanMinutes" );

    if ( !KettleLogStore.isInitialized() ) {
      writeResponse( response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, WebResult.STRING_ERROR, useXML,
        BaseMessages.getString( PKG, "PurgeLogStoreServlet.Error.NotInitialized" ) );
      return;
    }

    Integer olderThanMinutes = parseOlderThanMinutes( olderThanParam );
    if ( !Utils.isEmpty( olderThanParam ) && olderThanMinutes == null ) {
      writeResponse( response, HttpServletResponse.SC_BAD_REQUEST, WebResult.STRING_ERROR, useXML,
        BaseMessages.getString( PKG, "PurgeLogStoreServlet.Error.InvalidOlderThanMinutes" ) );
      return;
    }

    try {
      String message = executePurge( id, olderThanMinutes );
      logBasic( message );
      writeResponse( response, HttpServletResponse.SC_OK, WebResult.STRING_OK, useXML, message );
    } catch ( Exception e ) {
      logError( BaseMessages.getString( PKG, ERROR_UNEXPECTED ), e );
      writeResponse( response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, WebResult.STRING_ERROR, useXML,
        BaseMessages.getString( PKG, ERROR_UNEXPECTED ) );
    }
  }

  private boolean isAuthorized( HttpServletRequest request ) {
    String configuredRoles = EnvUtil.getSystemProperty( Const.KETTLE_CARTE_PURGE_LOG_STORE_ROLES );
    if ( configuredRoles == null ) {
      if ( !isJettyMode() ) {
        // Host servlet container (e.g. Pentaho Server Spring Security) enforces role authorization.
        return true;
      }
      configuredRoles = DEFAULT_ALLOWED_ROLES;
    }
    String trimmed = configuredRoles.trim();
    if ( ALLOW_ANY_AUTHENTICATED_ROLE.equals( trimmed ) ) {
      return true;
    }
    if ( trimmed.isEmpty() ) {
      return false;
    }
    for ( String role : trimmed.split( "," ) ) {
      String candidate = role.trim();
      if ( !candidate.isEmpty() && request.isUserInRole( candidate ) ) {
        return true;
      }
    }
    return false;
  }

  private static boolean isSameOriginIfPresent( HttpServletRequest request ) {
    String origin = request.getHeader( "Origin" );
    if ( Utils.isEmpty( origin ) ) {
      return true;
    }
    try {
      URI originUri = URI.create( origin );
      String originScheme = originUri.getScheme();
      String originHost = originUri.getHost();
      if ( originScheme == null || originHost == null ) {
        return false;
      }
      int originPort = effectivePort( originScheme, originUri.getPort() );
      int requestPort = effectivePort( request.getScheme(), request.getServerPort() );
      return originScheme.equalsIgnoreCase( request.getScheme() )
        && originHost.equalsIgnoreCase( request.getServerName() )
        && originPort == requestPort;
    } catch ( IllegalArgumentException e ) {
      return false;
    }
  }

  private static int effectivePort( String scheme, int port ) {
    if ( port > 0 ) {
      return port;
    }
    return "https".equalsIgnoreCase( scheme ) ? 443 : 80;
  }

  private Integer parseOlderThanMinutes( String olderThanParam ) {
    if ( Utils.isEmpty( olderThanParam ) ) {
      return null;
    }
    try {
      int parsed = Integer.parseInt( olderThanParam.trim() );
      return parsed >= 0 ? parsed : null;
    } catch ( NumberFormatException e ) {
      return null;
    }
  }

  private String executePurge( String id, Integer olderThanMinutes ) {
    LoggingBuffer appender = KettleLogStore.getAppender();
    int beforeSize = appender.size();

    if ( !Utils.isEmpty( id ) ) {
      // Single-pass bulk purge of buffered lines for the channel and its descendants without
      // unregistering them from LoggingRegistry so active executions can still log and be queried.
      List<String> channelIds = LoggingRegistry.getInstance().getLogChannelChildren( id );
      appender.removeChannelsFromBuffer( channelIds );
      int removed = Math.max( 0, beforeSize - appender.size() );
      return BaseMessages.getString( PKG, "PurgeLogStoreServlet.Success.ChannelPurged", removed );
    }

    if ( olderThanMinutes != null ) {
      long minTimeBoundary = System.currentTimeMillis() - olderThanMinutes * 60_000L;
      appender.removeBufferLinesBefore( minTimeBoundary );
      int removed = Math.max( 0, beforeSize - appender.size() );
      return BaseMessages.getString( PKG, "PurgeLogStoreServlet.Success.OlderThanPurged",
        removed, olderThanMinutes );
    }

    appender.clear();
    return BaseMessages.getString( PKG, "PurgeLogStoreServlet.Success.AllPurged", beforeSize );
  }

  private void writeResponse( HttpServletResponse response, int statusCode, String resultCode,
                              boolean useXML, String message ) {
    try {
      response.setStatus( statusCode );
      if ( useXML ) {
        response.setContentType( "text/xml" );
        response.setCharacterEncoding( Const.XML_ENCODING );
        PrintWriter out = response.getWriter();
        out.print( XMLHandler.getXMLHeader( Const.XML_ENCODING ) );
        out.print( new WebResult( resultCode, message ).getXML() );
      } else {
        response.setContentType( "text/html" );
        response.setCharacterEncoding( Const.XML_ENCODING );
        PrintWriter out = response.getWriter();
        out.println( "<HTML>" );
        out.println( "<HEAD>" );
        out.println( "<TITLE>" + BaseMessages.getString( PKG, "PurgeLogStoreServlet.Title" ) + "</TITLE>" );
        out.println( "<META http-equiv=\"Content-Type\" content=\"text/html; charset=UTF-8\">" );
        out.println( "</HEAD>" );
        out.println( "<BODY>" );
        out.println( "<H3>" + Encode.forHtml( message ) + "</H3>" );
        out.print( "<a href=\"" + convertContextPath( GetStatusServlet.CONTEXT_PATH ) + "\">"
          + BaseMessages.getString( PKG, "TransStatusServlet.BackToStatusPage" ) + "</a><br>" );
        out.println( "</BODY>" );
        out.println( "</HTML>" );
      }
    } catch ( IOException e ) {
      logError( BaseMessages.getString( PKG, ERROR_UNEXPECTED ), e );
    }
  }

  @Override
  public String toString() {
    return BaseMessages.getString( PKG, "PurgeLogStoreServlet.Description" );
  }

  @Override
  public String getService() {
    return CONTEXT_PATH + " (" + toString() + ")";
  }

  @Override
  public String getContextPath() {
    return CONTEXT_PATH;
  }
}
