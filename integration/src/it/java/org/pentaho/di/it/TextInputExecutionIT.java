package org.pentaho.di.it;

import java.io.Reader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Real Text File Input checks across selected PDI runtimes and S3 URI forms. */
@ExtendWith( PdiEvidence.class )
class TextInputExecutionIT {
  /**
   * Input must preserve quoted delimiters and UTF-8, accept a header-only file, and reject a missing file.
   *
   * @param mode selected execution type
   * @param root selected S3 or PVFS bucket URI
   * @throws Exception if setup, execution, verification or cleanup fails
   */
  @ParameterizedTest(name = "{0}: text input through {1}")
  @MethodSource("org.pentaho.di.it.S3XBaseExecutionIT#cases")
  void readsTextFiles( String mode, String root ) throws Exception {
    String bucket = XBaseExecutionIT.required( "PDI_IT_S3_BUCKET" );
    String runPrefix = S3XBaseExecutionIT.prefix() + "/" + UUID.randomUUID().toString().replace( "-", "" );
    String rowsKey = runPrefix + "/rows.csv";
    String emptyKey = runPrefix + "/empty.csv";
    Path directory = Files.createTempDirectory( Path.of( XBaseExecutionIT.required( "PDI_IT_SHARED_DIR" ) ),
      "pdi-text-input-" );
    Path runtimeDirectory = "PAN".equals( mode ) ? directory
      : Path.of( XBaseExecutionIT.required( "PDI_IT_" + mode + "_SHARED_DIR" ) ).resolve( directory.getFileName() );
    try ( S3XBaseExecutionIT.Objects objects = new S3XBaseExecutionIT.Objects( bucket, rowsKey, emptyKey ) ) {
      Path rows = directory.resolve( "rows.csv" );
      Path empty = directory.resolve( "empty.csv" );
      Files.writeString( rows, "id;value\n1;plain\n2;\"contains;delimiter\"\n3;caf\u00e9\n", StandardCharsets.UTF_8 );
      Files.writeString( empty, "id;value\n", StandardCharsets.UTF_8 );
      objects.aws( "put-object", "--bucket", bucket, "--key", rowsKey, "--body", rows.toString() );
      objects.aws( "put-object", "--bucket", bucket, "--key", emptyKey, "--body", empty.toString() );
      assertEquals( List.of( List.of( "1", "plain" ), List.of( "2", "contains;delimiter" ),
        List.of( "3", "caf\u00e9" ) ), runInput( mode, directory, runtimeDirectory, root + "/" + rowsKey ) );
      assertEquals( List.of(), runInput( mode, directory, runtimeDirectory, root + "/" + emptyKey ) );
      Exception error = assertThrows( Exception.class,
        () -> runInput( mode, directory, runtimeDirectory, root + "/" + runPrefix + "/missing.csv" ) );
      assertEquals( 0, error.getSuppressed().length, "Cleanup failed after the expected execution error" );
    } finally {
      try ( var paths = Files.walk( directory ) ) {
        for ( Path file : paths.sorted( Comparator.reverseOrder() ).toList() ) {
          Files.deleteIfExists( file );
        }
      }
    }
  }

  /**
   * Prepares and runs the Text File Input fixture, then parses its output as semicolon-delimited CSV.
   *
   * @param mode selected execution type
   * @param directory host working directory
   * @param runtimeDirectory matching runtime working directory
   * @param source input object URI
   * @return data rows without the header
   * @throws Exception if preparation, execution or parsing fails
   */
  private static List<List<String>> runInput( String mode, Path directory, Path runtimeDirectory, String source )
    throws Exception {
    Path resources = Path.of( XBaseExecutionIT.required( "PDI_IT_RESOURCES" ) );
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
    factory.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
    factory.setAttribute( XMLConstants.ACCESS_EXTERNAL_SCHEMA, "" );
    Document document = factory.newDocumentBuilder().parse( resources.resolve(
      "blackbox/tests/trans/steps/xbaseinput/XBaseInput.ktr" ).toFile() );
    Document sourceDocument = factory.newDocumentBuilder().parse( resources.resolve(
      "org/pentaho/di/trans/steps/mapping/filereader/filereader.ktr" ).toFile() );
    String name = "TextInputIT_" + UUID.randomUUID().toString().replace( "-", "" );
    Element info = (Element) document.getElementsByTagName( "info" ).item( 0 );
    info.getElementsByTagName( "name" ).item( 0 ).setTextContent( name );
    Element servers = (Element) info.getElementsByTagName( "slaveservers" ).item( 0 );
    while ( servers.hasChildNodes() ) {
      servers.removeChild( servers.getFirstChild() );
    }
    Element output = null;
    NodeList steps = document.getDocumentElement().getElementsByTagName( "step" );
    for ( int index = steps.getLength() - 1; index >= 0; index-- ) {
      Element step = (Element) steps.item( index );
      String stepName = step.getElementsByTagName( "name" ).item( 0 ).getTextContent();
      if ( "XBase input".equals( stepName ) ) {
        document.getDocumentElement().removeChild( step );
      } else if ( "Text file output".equals( stepName ) ) {
        output = step;
      }
    }
    if ( output == null ) {
      throw new IllegalStateException( "Missing Text file output fixture" );
    }
    Element input = null;
    NodeList sourceSteps = sourceDocument.getDocumentElement().getElementsByTagName( "step" );
    for ( int index = 0; index < sourceSteps.getLength(); index++ ) {
      Element step = (Element) sourceSteps.item( index );
      if ( "TextFileInput".equals( step.getElementsByTagName( "type" ).item( 0 ).getTextContent() ) ) {
        input = (Element) document.importNode( step, true );
        break;
      }
    }
    if ( input == null ) {
      throw new IllegalStateException( "Missing Text File Input fixture" );
    }
    Element inputFile = (Element) input.getElementsByTagName( "file" ).item( 0 );
    inputFile.getElementsByTagName( "name" ).item( 0 ).setTextContent( source );
    inputFile.getElementsByTagName( "file_required" ).item( 0 ).setTextContent( "Y" );
    input.getElementsByTagName( "encoding" ).item( 0 ).setTextContent( "UTF-8" );
    setFields( document, input, true );
    document.getDocumentElement().appendChild( input );
    ( (Element) document.getElementsByTagName( "hop" ).item( 0 ) ).getElementsByTagName( "from" ).item( 0 )
      .setTextContent( "Text file input" );
    Element outputFile = (Element) output.getElementsByTagName( "file" ).item( 0 );
    outputFile.getElementsByTagName( "name" ).item( 0 ).setTextContent( runtimeDirectory.resolve( name ).toString() );
    output.getElementsByTagName( "enclosure_fix_disabled" ).item( 0 ).setTextContent( "N" );
    setFields( document, output, false );
    Path transformation = directory.resolve( name + ".ktr" );
    TransformerFactory transformer = TransformerFactory.newInstance();
    transformer.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
    transformer.setAttribute( XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "" );
    transformer.newTransformer().transform( new DOMSource( document ), new StreamResult( transformation.toFile() ) );
    execute( mode, runtimeDirectory, transformation, name, directory );
    Path outputPath = directory.resolve( name + ".txt" );
    List<List<String>> rows = new ArrayList<>();
    try ( Reader reader = Files.newBufferedReader( outputPath, StandardCharsets.UTF_8 ) ) {
      for ( CSVRecord record : CSVFormat.DEFAULT.builder().setDelimiter( ';' ).build().parse( reader ) ) {
        rows.add( record.toList() );
      }
    }
    if ( !rows.isEmpty() ) {
      assertEquals( List.of( "id", "value" ), rows.remove( 0 ) );
    }
    return rows;
  }

  /**
   * Replaces the fixture's fields with the two expected string columns.
   *
   * @param document owning transformation document
   * @param step input or output step
   * @param input whether to include input trimming configuration
   */
  private static void setFields( Document document, Element step, boolean input ) {
    Element fields = (Element) step.getElementsByTagName( "fields" ).item( 0 );
    while ( fields.hasChildNodes() ) {
      fields.removeChild( fields.getFirstChild() );
    }
    for ( String fieldName : List.of( "id", "value" ) ) {
      Element field = document.createElement( "field" );
      Element name = document.createElement( "name" );
      name.setTextContent( fieldName );
      field.appendChild( name );
      Element type = document.createElement( "type" );
      type.setTextContent( "String" );
      field.appendChild( type );
      if ( input ) {
        Element trim = document.createElement( "trim_type" );
        trim.setTextContent( "none" );
        field.appendChild( trim );
      }
      fields.appendChild( field );
    }
  }

  /**
   * Executes a prepared transformation on the selected real runtime.
   *
   * @param mode selected execution type
   * @param runtimeDirectory runtime-visible working directory
   * @param transformation host transformation file
   * @param name unique transformation name
   * @param directory host working directory for the process log
   * @throws Exception if execution or cleanup fails
   */
  static void execute( String mode, Path runtimeDirectory, Path transformation, String name, Path directory )
    throws Exception {
    execute( mode, runtimeDirectory, transformation, name, directory, Duration.ofMinutes( 3 ) );
  }

  /**
   * Executes a prepared transformation with a workload-specific time limit.
   *
   * @param mode selected execution type
   * @param runtimeDirectory runtime-visible working directory
   * @param transformation host transformation file
   * @param name unique transformation name
   * @param directory host working directory for the process log
   * @param timeout maximum execution time
   * @throws Exception if execution or cleanup fails
   */
  static void execute( String mode, Path runtimeDirectory, Path transformation, String name, Path directory,
                       Duration timeout ) throws Exception {
    PdiEvidence.copy( transformation, name + ".ktr" );
    if ( "PAN".equals( mode ) ) {
      Path log = directory.resolve( name + ".log" );
      Process process = new ProcessBuilder( XBaseExecutionIT.required( "PDI_IT_PAN" ), "-file=" + transformation,
        "-level=" + PdiEvidence.level() ).redirectErrorStream( true ).redirectOutput( log.toFile() ).start();
      try {
        if ( !process.waitFor( timeout.toMillis(), TimeUnit.MILLISECONDS ) ) {
          process.destroyForcibly();
          process.waitFor();
          throw new IllegalStateException( "Pan timed out: " + Files.readString( log ) );
        }
        if ( process.exitValue() != 0 ) {
          throw new IllegalStateException( "Pan failed: " + Files.readString( log ) );
        }
      } finally {
        PdiEvidence.copy( log, name + "-pan.log" );
      }
      return;
    }
    PdiRemoteExecution executor = new PdiRemoteExecution( URI.create( XBaseExecutionIT.required(
      "PDI_IT_" + mode + "_URL" ) ), XBaseExecutionIT.required( "PDI_IT_" + mode + "_USER" ),
      XBaseExecutionIT.required( "PDI_IT_" + mode + "_PASSWORD" ), timeout );
    if ( "SERVER".equals( mode ) ) {
      try ( PdiRemoteExecution.RepositoryFile repositoryFile = executor.repositoryFile( name ) ) {
        repositoryFile.upload( transformation );
        executor.executeTransformation( "/public/" + name + ".ktr", name, "Pentaho" );
      }
    } else {
      executor.executeTransformation( runtimeDirectory.resolve( transformation.getFileName() ).toUri().toString(),
        name, null );
    }
  }
}