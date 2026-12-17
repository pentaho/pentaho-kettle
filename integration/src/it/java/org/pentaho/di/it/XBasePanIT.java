package org.pentaho.di.it;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.net.URI;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** Runs the checked-in XBase regression against a supplied Pan, Carte or Pentaho Server runtime. */
public final class XBasePanIT {
  /** Prevents construction of this executable test. */
  private XBasePanIT() {
  }

  /**
  * Runs a local DBF through Pan, Carte or Pentaho Server and verifies every line against the baseline.
   *
  * @param arguments Pan executable and resources, or CARTE endpoint, resources and shared directory paths
   * @throws Exception if execution or verification fails
   */
  public static void main( String[] arguments ) throws Exception {
    run( arguments, false );
  }

  /**
   * Runs the XBase fixture, optionally withholding the DBF to exercise failure propagation.
   *
   * @param arguments runtime configuration
   * @param missingInput whether the input file should be absent
   * @throws Exception if execution or verification fails
   */
  public static void run( String[] arguments, boolean missingInput ) throws Exception {
    run( arguments, missingInput, null, null );
  }

  /**
   * Executes the XBase fixture with optional remote input or output paths.
   *
   * @param arguments runtime configuration
   * @param missingInput whether the local input should be absent
   * @param input optional input URI, or null for the shared local fixture
   * @param output optional output URI without its extension, or null for local verification
   * @throws Exception if execution or local output verification fails
   */
  public static void run( String[] arguments, boolean missingInput, String input, String output ) throws Exception {
    run( arguments, missingInput, input, output, false );
  }

  /**
   * Executes the XBase fixture with a choice of generic or dedicated S3 file output.
   *
   * @param arguments runtime configuration
   * @param missingInput whether the local input should be absent
   * @param input optional input URI
   * @param output optional output URI without its extension
   * @param dedicatedS3Output whether to use the S3 File Output plugin
   * @throws Exception if execution or local output verification fails
   */
  public static void run( String[] arguments, boolean missingInput, String input, String output,
                          boolean dedicatedS3Output ) throws Exception {
    boolean carte = arguments.length > 0 && "CARTE".equalsIgnoreCase( arguments[0] );
    boolean server = arguments.length > 0 && "SERVER".equalsIgnoreCase( arguments[0] );
    boolean remote = carte || server;
    if ( ( remote && arguments.length != 5 ) || ( !remote && arguments.length != 2 ) ) {
      throw new IllegalArgumentException( "Usage: XBasePanIT <pan.sh> <resources> or "
        + "XBasePanIT CARTE|SERVER <kettle-url> <resources> <host-shared-dir> <runtime-shared-dir>" );
    }
    Path resources = Path.of( arguments[remote ? 2 : 1] ).toAbsolutePath();
    Path directory = remote ? Files.createTempDirectory( Path.of( arguments[3] ), "pdi-xbase-" )
      : Files.createTempDirectory( "pdi-xbase-pan-" );
    try {
      Path runtimeDirectory = remote ? Path.of( arguments[4] ).resolve( directory.getFileName().toString() ) : directory;
      if ( !missingInput ) {
        Files.copy( resources.resolve( "sample_data.dbf" ), directory.resolve( "sample_data.dbf" ),
          StandardCopyOption.REPLACE_EXISTING );
      }
      String name = "XBaseIT_" + UUID.randomUUID().toString().replace( "-", "" );
      Path transformation = createTransformation( resources, directory, runtimeDirectory, name, input, output,
        dedicatedS3Output );
      PdiEvidence.copy( transformation, name + ".ktr" );
      if ( remote ) {
        String prefix = server ? "PDI_IT_SERVER_" : "PDI_IT_CARTE_";
        String username = System.getenv().getOrDefault( prefix + "USER", System.getenv( "PDI_IT_USER" ) );
        String password = System.getenv().getOrDefault( prefix + "PASSWORD", System.getenv( "PDI_IT_PASSWORD" ) );
        if ( username == null || password == null ) {
          throw new IllegalArgumentException( "Set PDI_IT_USER and PDI_IT_PASSWORD for remote execution" );
        }
        PdiRemoteExecution executor = new PdiRemoteExecution( URI.create( arguments[1] ), username, password,
          Duration.ofMinutes( 3 ) );
        if ( server ) {
          try ( PdiRemoteExecution.RepositoryFile repositoryFile = executor.repositoryFile( name ) ) {
            repositoryFile.upload( transformation );
            executor.executeTransformation( "/public/" + name + ".ktr", name, "Pentaho" );
          }
        } else {
          executor.executeTransformation( runtimeDirectory.resolve( transformation.getFileName().toString() )
            .toUri().toString(), name, null );
        }
      } else {
        runPan( Path.of( arguments[0] ).toAbsolutePath(), transformation, directory );
      }
      if ( output != null ) {
        return;
      }
      List<String> expected = Files.readAllLines( resources.resolve(
        "blackbox/tests/trans/steps/xbaseinput/XBaseInput.expected.txt" ), StandardCharsets.UTF_8 );
      List<String> actual = Files.readAllLines( directory.resolve( "output.txt" ), StandardCharsets.UTF_8 );
      if ( expected.size() < 3 || !expected.equals( actual ) ) {
        throw new AssertionError( "XBase output differs from expected: expected " + expected.size()
          + " lines, got " + actual.size() );
      }
      System.out.println( "PASS: " + ( server ? "Pentaho Server" : carte ? "Carte" : "Pan" )
        + " XBase input " + ( input == null ? "local" : input ) + " matched " + ( actual.size() - 1 ) + " records" );
    } finally {
      try ( var paths = Files.walk( directory ) ) {
        for ( Path path : paths.sorted( Comparator.reverseOrder() ).toList() ) {
          Files.deleteIfExists( path );
        }
      }
    }
  }

  /**
   * Runs a prepared transformation in a real Pan process and propagates errors or timeout.
   *
   * @param pan Pan executable
   * @param transformation prepared KTR file
   * @param directory isolated output directory
   * @throws Exception if Pan fails or times out
   */
  private static void runPan( Path pan, Path transformation, Path directory ) throws Exception {
    Path log = directory.resolve( "pan.log" );
    Process process = new ProcessBuilder( pan.toString(), "-file=" + transformation, "-level=" + PdiEvidence.level() )
      .redirectErrorStream( true ).redirectOutput( log.toFile() ).start();
    try {
      if ( !process.waitFor( 3, TimeUnit.MINUTES ) ) {
        process.destroyForcibly();
        process.waitFor();
        throw new IllegalStateException( "Pan timed out: " + Files.readString( log ) );
      }
      if ( process.exitValue() != 0 ) {
        throw new IllegalStateException( "Pan failed with exit code " + process.exitValue() + ":\n"
          + Files.readString( log ) );
      }
    } finally {
      PdiEvidence.copy( log, transformation.getFileName().toString().replace( ".ktr", "-pan.log" ) );
    }
  }

  /**
   * Creates a temporary transformation using the checked-in DBF and an isolated output file.
   *
   * @param resources integration test resources
  * @param directory isolated host working directory
  * @param runtimeDirectory matching path visible to the target runtime
  * @param name unique transformation name
  * @param input optional input URI
  * @param output optional output URI
  * @param dedicatedS3Output whether to use the S3 File Output plugin
   * @return the generated transformation path
   * @throws Exception if the fixture cannot be prepared
   */
  private static Path createTransformation( Path resources, Path directory, Path runtimeDirectory, String name,
                                             String input, String output, boolean dedicatedS3Output )
    throws Exception {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
    factory.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
    factory.setAttribute( XMLConstants.ACCESS_EXTERNAL_SCHEMA, "" );
    Document document = factory.newDocumentBuilder().parse( resources.resolve(
      "blackbox/tests/trans/steps/xbaseinput/XBaseInput.ktr" ).toFile() );
    Element info = (Element) document.getElementsByTagName( "info" ).item( 0 );
    info.getElementsByTagName( "name" ).item( 0 ).setTextContent( name );
    NodeList steps = document.getDocumentElement().getElementsByTagName( "step" );
    for ( int index = 0; index < steps.getLength(); index++ ) {
      Element step = (Element) steps.item( index );
      String stepName = step.getElementsByTagName( "name" ).item( 0 ).getTextContent();
      if ( "XBase input".equals( stepName ) ) {
        step.getElementsByTagName( "file_dbf" ).item( 0 ).setTextContent(
          input == null ? runtimeDirectory.resolve( "sample_data.dbf" ).toString() : input );
      } else if ( "Text file output".equals( stepName ) ) {
        if ( dedicatedS3Output ) {
          step.getElementsByTagName( "type" ).item( 0 ).setTextContent( "S3FileOutputPlugin" );
          step.appendChild( document.createElement( "access_key" ) );
          step.appendChild( document.createElement( "secret_key" ) );
        }
        Element file = (Element) step.getElementsByTagName( "file" ).item( 0 );
        file.getElementsByTagName( "name" ).item( 0 ).setTextContent(
          output == null ? runtimeDirectory.resolve( "output" ).toString() : output );
      }
    }
    NodeList servers = document.getElementsByTagName( "slaveservers" );
    while ( servers.item( 0 ).hasChildNodes() ) {
      servers.item( 0 ).removeChild( servers.item( 0 ).getFirstChild() );
    }
    Path target = directory.resolve( name + ".ktr" );
    TransformerFactory transformer = TransformerFactory.newInstance();
    transformer.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
    transformer.setAttribute( XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "" );
    transformer.newTransformer().transform( new DOMSource( document ), new StreamResult( target.toFile() ) );
    return target;
  }
}