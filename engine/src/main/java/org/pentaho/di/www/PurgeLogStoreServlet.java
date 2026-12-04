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

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.owasp.encoder.Encode;
import org.pentaho.di.core.Const;
import org.pentaho.di.core.annotations.CarteServlet;
import org.pentaho.di.core.logging.KettleLogStore;
import org.pentaho.di.core.logging.LoggingBuffer;
import org.pentaho.di.core.util.Utils;
import org.pentaho.di.core.xml.XMLHandler;
import org.pentaho.di.i18n.BaseMessages;

@CarteServlet( id = "PurgeLogStoreServlet", name = "PurgeLogStoreServlet" )
public class PurgeLogStoreServlet extends BaseHttpServlet implements CartePluginInterface {
  private static final Class<?> PKG = PurgeLogStoreServlet.class; // i18n

  private static final long serialVersionUID = 7824619234871623481L;

  public static final String CONTEXT_PATH = "/kettle/purgeLogStore";

  public PurgeLogStoreServlet() {
  }

  public PurgeLogStoreServlet( TransformationMap transformationMap, JobMap jobMap ) {
    super( transformationMap, jobMap );
  }

  @Override
  public void doGet( HttpServletRequest request, HttpServletResponse response ) throws ServletException, IOException {
    if ( isJettyMode() && !request.getContextPath().startsWith( CONTEXT_PATH ) ) {
      return;
    }

    if ( log.isDebug() ) {
      logDebug( BaseMessages.getString( PKG, "PurgeLogStoreServlet.Log.PurgeRequested" ) );
    }

    boolean useXML = "Y".equalsIgnoreCase( request.getParameter( "xml" ) );
    String id = request.getParameter( "id" );
    String olderThanParam = request.getParameter( "olderThanMinutes" );

    if ( !KettleLogStore.isInitialized() ) {
      writeError( response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, useXML,
        BaseMessages.getString( PKG, "PurgeLogStoreServlet.Error.NotInitialized" ) );
      return;
    }

    Integer olderThanMinutes = null;
    if ( !Utils.isEmpty( olderThanParam ) ) {
      try {
        int parsed = Integer.parseInt( olderThanParam.trim() );
        if ( parsed < 0 ) {
          writeError( response, HttpServletResponse.SC_BAD_REQUEST, useXML,
            BaseMessages.getString( PKG, "PurgeLogStoreServlet.Error.InvalidOlderThanMinutes", olderThanParam ) );
          return;
        }
        olderThanMinutes = parsed;
      } catch ( NumberFormatException e ) {
        writeError( response, HttpServletResponse.SC_BAD_REQUEST, useXML,
          BaseMessages.getString( PKG, "PurgeLogStoreServlet.Error.InvalidOlderThanMinutes", olderThanParam ) );
        return;
      }
    }

    try {
      LoggingBuffer appender = KettleLogStore.getAppender();
      int beforeSize = appender.size();
      String message;

      if ( !Utils.isEmpty( id ) ) {
        KettleLogStore.discardLines( id, false );
        int removed = Math.max( 0, beforeSize - appender.size() );
        message = BaseMessages.getString( PKG, "PurgeLogStoreServlet.Success.ChannelPurged", id, removed );
      } else if ( olderThanMinutes != null ) {
        long minTimeBoundary = System.currentTimeMillis() - olderThanMinutes * 60_000L;
        appender.removeBufferLinesBefore( minTimeBoundary );
        int removed = Math.max( 0, beforeSize - appender.size() );
        message = BaseMessages.getString( PKG, "PurgeLogStoreServlet.Success.OlderThanPurged",
          removed, olderThanMinutes );
      } else {
        appender.clear();
        message = BaseMessages.getString( PKG, "PurgeLogStoreServlet.Success.AllPurged", beforeSize );
      }

      logBasic( message );
      writeSuccess( response, useXML, message );
    } catch ( Exception e ) {
      logError( BaseMessages.getString( PKG, "PurgeLogStoreServlet.Error.Unexpected" ), e );
      writeError( response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, useXML,
        BaseMessages.getString( PKG, "PurgeLogStoreServlet.Error.Unexpected" ) + ": " + e.getMessage() );
    }
  }

  private void writeSuccess( HttpServletResponse response, boolean useXML, String message ) throws IOException {
    response.setStatus( HttpServletResponse.SC_OK );
    PrintWriter out = response.getWriter();
    if ( useXML ) {
      response.setContentType( "text/xml" );
      response.setCharacterEncoding( Const.XML_ENCODING );
      out.print( XMLHandler.getXMLHeader( Const.XML_ENCODING ) );
      out.print( new WebResult( WebResult.STRING_OK, message ).getXML() );
    } else {
      response.setContentType( "text/html;charset=UTF-8" );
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
  }

  private void writeError( HttpServletResponse response, int statusCode, boolean useXML, String message )
    throws IOException {
    response.setStatus( statusCode );
    PrintWriter out = response.getWriter();
    if ( useXML ) {
      response.setContentType( "text/xml" );
      response.setCharacterEncoding( Const.XML_ENCODING );
      out.print( XMLHandler.getXMLHeader( Const.XML_ENCODING ) );
      out.print( new WebResult( WebResult.STRING_ERROR, message ).getXML() );
    } else {
      response.setContentType( "text/html;charset=UTF-8" );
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
