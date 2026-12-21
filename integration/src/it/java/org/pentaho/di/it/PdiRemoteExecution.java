package org.pentaho.di.it;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** Executes uniquely named transformations using the Carte or Pentaho Server Kettle API. */
public final class PdiRemoteExecution {
  private final HttpClient client = HttpClient.newHttpClient();
  private final URI endpoint;
  private final String authorization;
  private final Duration timeout;

  /**
   * Configures a remote Kettle API and its test-only credentials.
   *
   * @param endpoint base Kettle URL, ending in /kettle/
   * @param username HTTP authentication user
   * @param password HTTP authentication password
   * @param timeout maximum transformation execution time
   */
  public PdiRemoteExecution( URI endpoint, String username, String password, Duration timeout ) {
    if ( !endpoint.toString().endsWith( "/" ) || username.isEmpty() || password.isEmpty()
      || timeout.isNegative() || timeout.isZero() ) {
      throw new IllegalArgumentException( "A Kettle endpoint ending in /, credentials and positive timeout are required" );
    }
    this.endpoint = endpoint;
    this.authorization = "Basic " + Base64.getEncoder().encodeToString(
      ( username + ":" + password ).getBytes( StandardCharsets.UTF_8 ) );
    this.timeout = timeout;
  }

  /**
   * Reserves a uniquely named repository file for upload and cleanup.
   *
   * @param name unique transformation name
   * @return repository file handle
   */
  public RepositoryFile repositoryFile( String name ) {
    return repositoryFile( name, "ktr" );
  }

  /**
   * Reserves a uniquely named KTR or KJB repository file.
   *
   * @param name unique test name
   * @param extension file extension, either ktr or kjb
   * @return repository file handle
   */
  public RepositoryFile repositoryFile( String name, String extension ) {
    if ( !name.matches( "[A-Za-z][A-Za-z0-9_]*_[a-f0-9]{32}" ) ) {
      throw new IllegalArgumentException( "Invalid test repository file name" );
    }
    if ( !"ktr".equals( extension ) && !"kjb".equals( extension ) ) {
      throw new IllegalArgumentException( "Repository file must be a KTR or KJB" );
    }
    return new RepositoryFile( name, extension );
  }

  /** A test-owned repository transformation, removed when the handle is closed. */
  public final class RepositoryFile implements AutoCloseable {
    private final String path;
    private final URI fileEndpoint;
    private boolean uploadAttempted;

    /**
     * Creates a handle for a test-owned path.
     *
    * @param name unique test name
    * @param extension file extension
     */
    private RepositoryFile( String name, String extension ) {
      path = "/public/" + name + "." + extension;
      fileEndpoint = endpoint.resolve( "../api/repo/files/" + URLEncoder.encode(
        ":public:" + name + "." + extension, StandardCharsets.UTF_8 ) );
    }

    /**
     * Uploads the transformation to the Pentaho repository.
     *
     * @param file local KTR file
     * @throws Exception if the upload fails
     */
    public void upload( Path file ) throws Exception {
      if ( lookupId() != null ) {
        throw new IllegalStateException( "Test repository path already exists: " + path );
      }
      HttpRequest request = HttpRequest.newBuilder( fileEndpoint ).header( "Authorization", authorization )
        .header( "Content-Type", "text/plain" ).timeout( timeout )
        .PUT( HttpRequest.BodyPublishers.ofFile( file ) ).build();
      uploadAttempted = true;
      requireSuccess( client.send( request, HttpResponse.BodyHandlers.ofString() ), "Repository upload" );
    }

    /**
     * Deletes only the exact file owned by this test, if it exists.
     *
     * @throws Exception if metadata validation or deletion fails
     */
    @Override
    public void close() throws Exception {
      if ( !uploadAttempted ) {
        return;
      }
      String id = lookupId();
      if ( id == null ) {
        return;
      }
      HttpRequest deletion = HttpRequest.newBuilder( endpoint.resolve( "../api/repo/files/delete" ) )
        .header( "Authorization", authorization ).header( "Content-Type", "text/plain" ).timeout( timeout )
        .PUT( HttpRequest.BodyPublishers.ofString( id ) ).build();
      requireSuccess( client.send( deletion, HttpResponse.BodyHandlers.ofString() ), "Repository deletion" );
    }

    /**
     * Finds and validates the exact repository path before using its server-assigned identifier.
     *
     * @return repository ID, or null if the file is absent
     * @throws Exception if the lookup fails or returns unexpected metadata
     */
    private String lookupId() throws Exception {
      HttpRequest lookup = HttpRequest.newBuilder( URI.create( fileEndpoint + "/tree?depth=0&showHidden=true" ) )
        .header( "Authorization", authorization ).header( "Accept", "application/xml" ).timeout( timeout ).GET().build();
      HttpResponse<String> response = client.send( lookup, HttpResponse.BodyHandlers.ofString() );
      if ( response.statusCode() == 404 || response.statusCode() == 204 ) {
        return null;
      }
      requireSuccess( response, "Repository lookup" );
      Element root = parseXml( response.body() ).getDocumentElement();
      if ( !path.equals( text( root, "path" ) ) || text( root, "id" ).isEmpty() ) {
        throw new IllegalStateException( "Repository lookup returned unexpected metadata for " + path );
      }
      return text( root, "id" );
    }
  }

  /**
   * Rejects a non-successful HTTP response.
   *
   * @param response remote response
   * @param operation operation being performed
   */
  private static void requireSuccess( HttpResponse<String> response, String operation ) {
    if ( response.statusCode() < 200 || response.statusCode() >= 300 ) {
      throw new IllegalStateException( operation + " returned HTTP " + response.statusCode() + ":\n" + response.body() );
    }
  }

  /**
   * Executes a transformation and requires its final status and step results to indicate success.
   *
   * @param source server-visible file URI or repository transformation path
   * @param name unique name inside the transformation metadata
   * @param repository repository identifier, or null for a file URI
   * @throws Exception if submission, execution, or status verification fails
   */
  public void executeTransformation( String source, String name, String repository ) throws Exception {
    execute( source, name, repository, false );
  }

  /**
   * Executes a job and requires its final status and result to indicate success.
   *
   * @param source server-visible file URI or repository job path
   * @param name unique name inside the job metadata
   * @param repository repository identifier, or null for a file URI
   * @throws Exception if submission, execution, or status verification fails
   */
  public void executeJob( String source, String name, String repository ) throws Exception {
    execute( source, name, repository, true );
  }

  /**
   * Executes a unique remote test and cleans up its finished registration.
   *
   * @param source runtime-visible path
   * @param name unique test name
   * @param repository repository identifier, or null for a file URI
   * @param job whether the source is a job
   * @throws Exception if execution or cleanup fails
   */
  private void execute( String source, String name, String repository, boolean job ) throws Exception {
    if ( !name.matches( "[A-Za-z][A-Za-z0-9_]*_[a-f0-9]{32}" ) ) {
      throw new IllegalArgumentException( "A uniquely named test transformation is required" );
    }
    try ( RemoteTransformation registration = new RemoteTransformation( name, job ) ) {
      try {
        executeRegisteredTransformation( source, name, repository, job );
      } catch ( Exception failure ) {
        PdiEvidence.write( name + ( repository == null ? "-carte-failure.txt" : "-server-failure.txt" ),
          failure.toString() );
        throw failure;
      }
    }
  }

  /**
   * Executes a uniquely named transformation and validates its final result.
   *
   * @param source server-visible file URI or repository transformation path
   * @param name unique name inside the transformation metadata
   * @param repository repository identifier, or null for a file URI
  * @param job whether the source is a job
   * @throws Exception if submission, execution, or status verification fails
   */
  private void executeRegisteredTransformation( String source, String name, String repository, boolean job ) throws Exception {
    Map<String, String> parameters = new LinkedHashMap<>();
    parameters.put( job ? "job" : "trans", source );
    parameters.put( "level", "Basic" );
    if ( repository != null ) {
      parameters.put( "rep", repository );
    }
    String response = get( job ? "executeJob/" : "executeTrans/", parameters );
    if ( !response.isBlank() ) {
      Document submission = parseXml( response );
      if ( "webresult".equals( submission.getDocumentElement().getTagName() )
        && !"OK".equalsIgnoreCase( text( submission.getDocumentElement(), "result" ) ) ) {
        throw new IllegalStateException( "Remote submission failed: " + response );
      }
    }
    Instant deadline = Instant.now().plus( timeout );
    while ( Instant.now().isBefore( deadline ) ) {
      String xml = get( job ? "jobStatus/" : "transStatus/", Map.of( "name", name, "xml", "Y", "sendResult", "Y" ) );
      Element status = parseXml( xml ).getDocumentElement();
      if ( !( job ? "jobstatus" : "transstatus" ).equals( status.getTagName() ) ) {
        throw new IllegalStateException( "Remote transformation status unavailable: " + xml );
      }
      String state = text( status, "status_desc" );
      if ( state.equalsIgnoreCase( "Finished" ) || state.toLowerCase().contains( "error" )
        || state.toLowerCase().contains( "stopped" ) ) {
        PdiEvidence.write( name + ( repository == null ? "-carte.log" : "-server.log" ), log( status ) );
      }
      if ( state.equalsIgnoreCase( "Finished" ) ) {
        NodeList resultNodes = status.getElementsByTagName( "result" );
        if ( resultNodes.getLength() == 0 || !( resultNodes.item( 0 ) instanceof Element ) ) {
          throw new IllegalStateException( "Remote transformation has no result: " + xml );
        }
        Element result = (Element) resultNodes.item( 0 );
        if ( !"Y".equalsIgnoreCase( text( result, "result" ) )
          || !"0".equals( text( result, "nr_errors" ) ) ) {
          throw new IllegalStateException( "Remote transformation failed: " + xml + "\n" + log( status ) );
        }
        NodeList errors = status.getElementsByTagName( "errors" );
        for ( int index = 0; index < errors.getLength(); index++ ) {
          if ( !"0".equals( errors.item( index ).getTextContent() ) ) {
            throw new IllegalStateException( "Remote step failed: " + xml + "\n" + log( status ) );
          }
        }
        return;
      }
      if ( state.toLowerCase().contains( "error" ) || state.toLowerCase().contains( "stopped" ) ) {
        throw new IllegalStateException( "Remote transformation ended in " + state + ":\n" + log( status ) );
      }
      Thread.sleep( 500 );
    }
    throw new IllegalStateException( "Remote transformation timed out: " + name );
  }

  /** Removes a completed test-owned remote registration when its ID can be verified. */
  private final class RemoteTransformation implements AutoCloseable {
    private final String name;
    private final boolean job;

    /**
     * Tracks a transformation whose unique name belongs to this test.
     *
     * @param name unique transformation name
    * @param job whether the registration is a job
     */
    private RemoteTransformation( String name, boolean job ) {
      this.name = name;
      this.job = job;
    }

    /**
     * Removes only the matching finished registration, leaving running executions untouched.
     *
     * @throws Exception if a matching completed registration cannot be removed
     */
    @Override
    public void close() throws Exception {
      String xml = get( job ? "jobStatus/" : "transStatus/", Map.of( "name", name, "xml", "Y" ) );
      Element status = parseXml( xml ).getDocumentElement();
      if ( !( job ? "jobstatus" : "transstatus" ).equals( status.getTagName() ) ) {
        return;
      }
      String state = text( status, "status_desc" );
      String id = text( status, "id" );
      if ( !name.equals( text( status, job ? "jobname" : "transname" ) ) || id.isEmpty() ) {
        throw new IllegalStateException( "Cannot verify remote test registration: " + name );
      }
      if ( !state.startsWith( "Finished" ) && !state.startsWith( "Stopped" ) ) {
        throw new IllegalStateException( "Remote test remains active and was not removed: " + name + " (" + state + ")" );
      }
      String response = get( job ? "removeJob/" : "removeTrans/", Map.of( "name", name, "id", id, "xml", "Y" ) );
      Element result = parseXml( response ).getDocumentElement();
      if ( !"webresult".equals( result.getTagName() ) || !"OK".equalsIgnoreCase( text( result, "result" ) ) ) {
        throw new IllegalStateException( "Could not remove remote test registration: " + response );
      }
    }
  }

  /**
   * Sends an authenticated GET request and rejects HTTP failures.
   *
   * @param operation Kettle API operation
   * @param parameters query parameters
   * @return response body
   * @throws Exception if the request fails
   */
  private String get( String operation, Map<String, String> parameters ) throws Exception {
    StringBuilder query = new StringBuilder();
    for ( Map.Entry<String, String> entry : parameters.entrySet() ) {
      if ( query.length() > 0 ) {
        query.append( '&' );
      }
      query.append( URLEncoder.encode( entry.getKey(), StandardCharsets.UTF_8 ) ).append( '=' )
        .append( URLEncoder.encode( entry.getValue(), StandardCharsets.UTF_8 ) );
    }
    URI uri = URI.create( endpoint.resolve( operation ) + "?" + query );
    HttpRequest request = HttpRequest.newBuilder( uri ).header( "Authorization", authorization )
      .timeout( timeout ).GET().build();
    HttpResponse<String> response = client.send( request, HttpResponse.BodyHandlers.ofString() );
    if ( response.statusCode() < 200 || response.statusCode() >= 300 ) {
      throw new IllegalStateException( "Remote " + operation + " returned HTTP " + response.statusCode()
        + ":\n" + response.body() );
    }
    return response.body();
  }

  /**
   * Parses a remote XML response without allowing external entities.
   *
   * @param xml response body
   * @return parsed XML document
   * @throws Exception if the response is invalid
   */
  private static Document parseXml( String xml ) throws Exception {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
    factory.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
    factory.setAttribute( XMLConstants.ACCESS_EXTERNAL_SCHEMA, "" );
    return factory.newDocumentBuilder().parse( new ByteArrayInputStream( xml.getBytes( StandardCharsets.UTF_8 ) ) );
  }

  /**
   * Returns the first named descendant's text, or an empty string when absent.
   *
   * @param element parent element
   * @param tag descendant name
   * @return element text
   */
  private static String text( Element element, String tag ) {
    NodeList nodes = element.getElementsByTagName( tag );
    return nodes.getLength() == 0 ? "" : nodes.item( 0 ).getTextContent().trim();
  }

  /**
   * Decodes the compressed transformation log returned by the Kettle API.
   *
   * @param status transformation status XML
   * @return decoded log, or the original value if decoding fails
   */
  private static String log( Element status ) {
    String encoded = text( status, "logging_string" ).replace( "<![CDATA[", "" ).replace( "]]>", "" );
    try ( GZIPInputStream stream = new GZIPInputStream( new ByteArrayInputStream( Base64.getDecoder().decode( encoded ) ) ) ) {
      return new String( stream.readAllBytes(), StandardCharsets.UTF_8 );
    } catch ( IOException | IllegalArgumentException error ) {
      return encoded;
    }
  }
}