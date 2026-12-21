package org.pentaho.di.it;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.Reader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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

/** Real paginated Get File Names checks against each selected PDI runtime. */
@ExtendWith( PdiEvidence.class )
class ListingExecutionIT {
  /**
   * Both URI forms must return every unique name across pages and respect masks and directory boundaries.
   *
   * @param mode selected execution type
   * @throws Exception if setup, listing, verification or cleanup fails
   */
  @ParameterizedTest(name = "{0}: paginated listings through both URI forms")
  @MethodSource("org.pentaho.di.it.XBaseExecutionIT#executionTypes")
  void listsAllFiles( String mode ) throws Exception {
    String bucket = XBaseExecutionIT.required( "PDI_IT_S3_BUCKET" );
    List<String> configuredRoots = Arrays.stream( XBaseExecutionIT.required( "PDI_IT_S3_ROOTS" ).split( ",", -1 ) )
      .map( String::trim ).map( uri -> S3XBaseExecutionIT.validateRoot( uri, bucket ) ).toList();
    String direct = configuredRoots.stream().filter( root -> "s3".equals( URI.create( root ).getScheme() ) ).findFirst()
      .orElseThrow( () -> new IllegalArgumentException( "A direct S3 root is required" ) );
    String named = configuredRoots.stream().filter( root -> "pvfs".equals( URI.create( root ).getScheme() ) ).findFirst()
      .orElseThrow( () -> new IllegalArgumentException( "A named PVFS root is required" ) );
    String runPrefix = S3XBaseExecutionIT.prefix() + "/" + UUID.randomUUID().toString().replace( "-", "" ) + "/";
    Path directory = Files.createTempDirectory( Path.of( XBaseExecutionIT.required( "PDI_IT_SHARED_DIR" ) ),
      "pdi-list-" );
    Path runtimeDirectory = "PAN".equals( mode ) ? directory
      : Path.of( XBaseExecutionIT.required( "PDI_IT_" + mode + "_SHARED_DIR" ) ).resolve( directory.getFileName() );
    try ( PrefixObjects objects = new PrefixObjects( bucket, runPrefix, directory ) ) {
      Path seed = Files.createDirectory( directory.resolve( "seed" ) );
      Set<String> names = new HashSet<>();
      for ( int index = 0; index < 1005; index++ ) {
        names.add( String.format( Locale.ROOT, "item-%04d.txt", index ) );
      }
      names.addAll( List.of( "space name.txt", "caf\u00e9.txt", "plus+sign.txt", "other.csv" ) );
      for ( String name : names ) {
        objects.keys.add( runPrefix + "files/" + name );
        Files.writeString( seed.resolve( name ), "listing fixture\n", StandardCharsets.UTF_8 );
      }
      objects.keys.addAll( List.of( runPrefix + "files/nested/child.txt", runPrefix + "files/nested/sub/inside.txt",
        runPrefix + "empty/" ) );
      Path nested = Files.createDirectories( seed.resolve( "nested/sub" ) );
      Files.writeString( nested.getParent().resolve( "child.txt" ), "nested fixture\n", StandardCharsets.UTF_8 );
      Files.writeString( nested.resolve( "inside.txt" ), "deeper fixture\n", StandardCharsets.UTF_8 );
      objects.aws( "s3", "sync", seed.toString(), "s3://" + bucket + "/" + runPrefix + "files/" );
      objects.aws( "s3api", "put-object", "--bucket", bucket, "--key", runPrefix + "empty/" );
      Set<String> filtered = new HashSet<>();
      names.stream().filter( name -> name.startsWith( "item-00" ) ).forEach( filtered::add );
      for ( String root : List.of( direct, named ) ) {
        String source = root + "/" + runPrefix + "files/";
        assertListing( runListing( mode, directory, runtimeDirectory, source, ".*" ), names );
        assertListing( runListing( mode, directory, runtimeDirectory, source, "item-00.*\\.txt" ), filtered );
        assertListing( runListing( mode, directory, runtimeDirectory, source + "nested/", ".*" ), Set.of( "child.txt" ) );
        assertListing( runListing( mode, directory, runtimeDirectory, root + "/" + runPrefix + "empty/", ".*" ),
          Set.of() );
      }
    }
  }

  /**
   * Requires the complete set of listed filenames with no duplicates.
   *
   * @param actual listed filenames
   * @param expected expected filenames
   */
  private static void assertListing( List<String> actual, Set<String> expected ) {
    Set<String> unique = new HashSet<>( actual );
    assertEquals( actual.size(), unique.size(), "Listing contains duplicate filenames" );
    assertEquals( expected, unique );
  }

  /**
   * Runs the real Get File Names fixture and parses its single-column output.
   *
   * @param mode selected execution type
   * @param directory host working directory
   * @param runtimeDirectory matching runtime working directory
   * @param source directory URI to list
   * @param mask filename regular expression
   * @return all listed filenames including any duplicates
   * @throws Exception if preparation, execution or parsing fails
   */
  private static List<String> runListing( String mode, Path directory, Path runtimeDirectory, String source,
                                          String mask ) throws Exception {
    Path resources = Path.of( XBaseExecutionIT.required( "PDI_IT_RESOURCES" ) ).toAbsolutePath();
    Path repository = resources.getParent().getParent().getParent().getParent();
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
    factory.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
    factory.setAttribute( XMLConstants.ACCESS_EXTERNAL_SCHEMA, "" );
    Document document = factory.newDocumentBuilder().parse( resources.resolve(
      "blackbox/tests/trans/steps/xbaseinput/XBaseInput.ktr" ).toFile() );
    Document sample = factory.newDocumentBuilder().parse( repository.resolve(
      "assemblies/samples/src/main/resources/transformations/VFS Configuration Sample.ktr" ).toFile() );
    String name = "ListingIT_" + UUID.randomUUID().toString().replace( "-", "" );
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
    Element listing = null;
    NodeList sampleSteps = sample.getDocumentElement().getElementsByTagName( "step" );
    for ( int index = 0; index < sampleSteps.getLength(); index++ ) {
      Element step = (Element) sampleSteps.item( index );
      if ( "GetFileNames".equals( step.getElementsByTagName( "type" ).item( 0 ).getTextContent() ) ) {
        listing = (Element) document.importNode( step, true );
        break;
      }
    }
    if ( listing == null ) {
      throw new IllegalStateException( "Missing Get File Names fixture" );
    }
    listing.getElementsByTagName( "name" ).item( 0 ).setTextContent( "List files" );
    ( (Element) listing.getElementsByTagName( "filter" ).item( 0 ) ).getElementsByTagName( "filterfiletype" ).item( 0 )
      .setTextContent( "only_files" );
    listing.getElementsByTagName( "doNotFailIfNoFile" ).item( 0 ).setTextContent( "Y" );
    Element listingFile = (Element) listing.getElementsByTagName( "file" ).item( 0 );
    listingFile.getElementsByTagName( "name" ).item( 0 ).setTextContent( source );
    listingFile.getElementsByTagName( "filemask" ).item( 0 ).setTextContent( mask );
    listingFile.getElementsByTagName( "include_subfolders" ).item( 0 ).setTextContent( "N" );
    document.getDocumentElement().appendChild( listing );
    ( (Element) document.getElementsByTagName( "hop" ).item( 0 ) ).getElementsByTagName( "from" ).item( 0 )
      .setTextContent( "List files" );
    Element outputFile = (Element) output.getElementsByTagName( "file" ).item( 0 );
    outputFile.getElementsByTagName( "name" ).item( 0 ).setTextContent( runtimeDirectory.resolve( name ).toString() );
    Element fields = (Element) output.getElementsByTagName( "fields" ).item( 0 );
    while ( fields.hasChildNodes() ) {
      fields.removeChild( fields.getFirstChild() );
    }
    Element field = document.createElement( "field" );
    Element fieldName = document.createElement( "name" );
    fieldName.setTextContent( "short_filename" );
    field.appendChild( fieldName );
    Element fieldType = document.createElement( "type" );
    fieldType.setTextContent( "String" );
    field.appendChild( fieldType );
    fields.appendChild( field );
    Path transformation = directory.resolve( name + ".ktr" );
    TransformerFactory transformer = TransformerFactory.newInstance();
    transformer.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
    transformer.setAttribute( XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "" );
    transformer.newTransformer().transform( new DOMSource( document ), new StreamResult( transformation.toFile() ) );
    TextInputExecutionIT.execute( mode, runtimeDirectory, transformation, name, directory,
      java.time.Duration.ofMinutes( 15 ) );
    List<String> result = new ArrayList<>();
    try ( Reader reader = Files.newBufferedReader( directory.resolve( name + ".txt" ), StandardCharsets.UTF_8 ) ) {
      boolean header = true;
      for ( CSVRecord record : CSVFormat.DEFAULT.builder().setDelimiter( ';' ).build().parse( reader ) ) {
        assertEquals( 1, record.size() );
        if ( header ) {
          assertEquals( "short_filename", record.get( 0 ) );
          header = false;
        } else {
          result.add( record.get( 0 ) );
        }
      }
    }
    return result;
  }

  /** Owns the single unique prefix used by one listing case and its local working directory. */
  private static final class PrefixObjects implements AutoCloseable {
    private final String bucket;
    private final String prefix;
    private final Path directory;
    private final List<String> keys = new ArrayList<>();

    /**
     * Records the bucket, unique prefix, and local working directory for cleanup.
     *
     * @param bucket test bucket
     * @param prefix unique test-owned prefix including its trailing slash
     * @param directory local working directory
     */
    private PrefixObjects( String bucket, String prefix, Path directory ) {
      this.bucket = bucket;
      this.prefix = prefix;
      this.directory = directory;
    }

    /**
    * Runs the AWS CLI and reports any failure or timeout.
     *
     * @param arguments CLI arguments
    * @return command output
     * @throws Exception if the command fails or times out
     */
      private String aws( String... arguments ) throws Exception {
      List<String> command = new ArrayList<>( List.of( "aws" ) );
      command.addAll( Arrays.asList( arguments ) );
      Path log = directory.resolve( "aws.log" );
      ProcessBuilder builder = new ProcessBuilder( command ).redirectErrorStream( true ).redirectOutput( log.toFile() );
      builder.environment().put( "AWS_PAGER", "" );
      Process process = builder.start();
      if ( !process.waitFor( 5, TimeUnit.MINUTES ) ) {
        process.destroyForcibly();
        process.waitFor();
        throw new IllegalStateException( "AWS CLI timed out: " + Files.readString( log ) );
      }
      if ( process.exitValue() != 0 ) {
        throw new IllegalStateException( "AWS CLI failed: " + Files.readString( log ) );
      }
      return Files.readString( log );
    }

    /**
    * Deletes the recorded objects in batches and removes the local working directory.
     *
     * @throws Exception if storage or local cleanup fails
     */
    @Override
    public void close() throws Exception {
      try {
        ObjectMapper mapper = new ObjectMapper();
        for ( int offset = 0; offset < keys.size(); offset += 1000 ) {
          List<Map<String, String>> batch = keys.subList( offset, Math.min( offset + 1000, keys.size() ) ).stream()
            .map( key -> Map.of( "Key", key ) ).toList();
          String payload = mapper.writeValueAsString( Map.of( "Objects", batch, "Quiet", true ) );
          String output = aws( "s3api", "delete-objects", "--bucket", bucket, "--delete", payload );
          if ( !output.isBlank() && mapper.readTree( output ).hasNonNull( "Errors" ) ) {
            throw new IllegalStateException( "S3 cleanup failed under " + prefix + ": " + output );
          }
        }
      } finally {
        try ( var paths = Files.walk( directory ) ) {
          for ( Path file : paths.sorted( Comparator.reverseOrder() ).toList() ) {
            Files.deleteIfExists( file );
          }
        }
      }
    }
  }
}