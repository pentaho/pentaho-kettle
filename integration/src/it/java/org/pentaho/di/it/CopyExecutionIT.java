package org.pentaho.di.it;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Real Copy Files job checks across the selected PDI runtimes and S3 URI forms. */
@ExtendWith( PdiEvidence.class )
class CopyExecutionIT {
  /**
   * Creating and appending a ZIP archive must preserve both entry contents and valid CRCs.
   *
   * @param mode selected execution type
   * @param root selected S3 or PVFS bucket URI
   * @throws Exception if setup, execution, archive verification or cleanup fails
   */
  @ParameterizedTest(name = "{0}: ZIP create and append through {1}")
  @MethodSource("org.pentaho.di.it.S3XBaseExecutionIT#cases")
  void createsAndAppendsZip( String mode, String root ) throws Exception {
    String bucket = XBaseExecutionIT.required( "PDI_IT_S3_BUCKET" );
    String runPrefix = S3XBaseExecutionIT.prefix() + "/" + UUID.randomUUID().toString().replace( "-", "" ) + "/";
    String key = runPrefix + "archive.zip";
    Path directory = Files.createTempDirectory( Path.of( XBaseExecutionIT.required( "PDI_IT_SHARED_DIR" ) ),
      "pdi-zip-" );
    Path runtimeDirectory = "PAN".equals( mode ) ? directory
      : Path.of( XBaseExecutionIT.required( "PDI_IT_" + mode + "_SHARED_DIR" ) ).resolve( directory.getFileName() );
    try ( S3XBaseExecutionIT.Objects objects = new S3XBaseExecutionIT.Objects( bucket, key, runPrefix ) ) {
      objects.aws( "put-object", "--bucket", bucket, "--key", runPrefix );
      Path first = Files.createDirectory( directory.resolve( "first" ) );
      Path second = Files.createDirectory( directory.resolve( "second" ) );
      byte[] firstBytes = "first archive entry\n".getBytes( StandardCharsets.UTF_8 );
      byte[] secondBytes = new byte[256];
      for ( int index = 0; index < secondBytes.length; index++ ) {
        secondBytes[index] = (byte) index;
      }
      Files.write( first.resolve( "first.txt" ), firstBytes );
      Files.write( second.resolve( "second.bin" ), secondBytes );
      String destination = root + "/" + key;
      for ( int index = 0; index < 2; index++ ) {
        String name = "ZipIT_" + UUID.randomUUID().toString().replace( "-", "" );
        Path source = runtimeDirectory.resolve( index == 0 ? "first" : "second" );
        Path job = prepareZipJob( directory, name, source, destination, index != 0 );
        executeJob( mode, directory, runtimeDirectory, name, job );
      }
      objects.aws( "get-object", "--bucket", bucket, "--key", key, objects.download.toString() );
      Map<String, byte[]> entries = new HashMap<>();
      try ( ZipInputStream archive = new ZipInputStream( Files.newInputStream( objects.download ) ) ) {
        ZipEntry entry;
        while ( ( entry = archive.getNextEntry() ) != null ) {
          assertTrue( !entries.containsKey( entry.getName() ), "Duplicate ZIP entry " + entry.getName() );
          entries.put( entry.getName(), archive.readAllBytes() );
          archive.closeEntry();
        }
      }
      assertEquals( 2, entries.size() );
      assertArrayEquals( firstBytes, entries.get( "first.txt" ) );
      assertArrayEquals( secondBytes, entries.get( "second.bin" ) );
    } finally {
      try ( var paths = Files.walk( directory ) ) {
        for ( Path file : paths.sorted( Comparator.reverseOrder() ).toList() ) {
          Files.deleteIfExists( file );
        }
      }
    }
  }

  /**
   * Converts the checked-in copy job into a ZIP create or append job.
   *
   * @param directory host working directory
   * @param name unique job name
   * @param source runtime-visible source directory
   * @param destination destination archive URI
   * @param append whether to append to the existing archive
   * @return prepared job path
   * @throws Exception if the checked-in fixture cannot be prepared
   */
  private static Path prepareZipJob( Path directory, String name, Path source, String destination, boolean append )
    throws Exception {
    Path job = prepareJob( directory, name, "", "" );
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
    factory.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
    factory.setAttribute( XMLConstants.ACCESS_EXTERNAL_SCHEMA, "" );
    Document document = factory.newDocumentBuilder().parse( job.toFile() );
    Element entries = (Element) document.getElementsByTagName( "entries" ).item( 0 );
    Element entry = (Element) entries.getElementsByTagName( "entry" ).item( 1 );
    List<String> retained = List.of( "name", "description", "type", "parallel", "draw", "nr", "xloc", "yloc" );
    NodeList children = entry.getChildNodes();
    for ( int index = children.getLength() - 1; index >= 0; index-- ) {
      if ( children.item( index ) instanceof Element && !retained.contains( children.item( index ).getNodeName() ) ) {
        entry.removeChild( children.item( index ) );
      }
    }
    entry.getElementsByTagName( "type" ).item( 0 ).setTextContent( "ZIP_FILE" );
    String[][] settings = {
      { "zipfilename", destination }, { "compressionrate", "1" }, { "ifzipfileexists", append ? "1" : "2" },
      { "wildcard", "" }, { "wildcardexclude", "" }, { "sourcedirectory", source.toString() },
      { "movetodirectory", "" }, { "afterzip", "0" }, { "addfiletoresult", "N" }, { "isfromprevious", "N" },
      { "createparentfolder", "N" }, { "adddate", "N" }, { "addtime", "N" }, { "SpecifyFormat", "N" },
      { "date_time_format", "" }, { "createMoveToDirectory", "N" }, { "include_subfolders", "Y" },
      { "stored_source_path_depth", "1" }
    };
    for ( String[] setting : settings ) {
      Element element = document.createElement( setting[0] );
      element.setTextContent( setting[1] );
      entry.appendChild( element );
    }
    TransformerFactory transformer = TransformerFactory.newInstance();
    transformer.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
    transformer.setAttribute( XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "" );
    transformer.newTransformer().transform( new DOMSource( document ), new StreamResult( job.toFile() ) );
    return job;
  }

  /**
   * Concurrent uploads through both URI forms must retain the size and SHA-256 of distinct large files.
   *
   * @param mode selected execution type
   * @throws Exception if setup, concurrent execution, verification or cleanup fails
   */
  @ParameterizedTest(name = "{0}: concurrent large copies through both URI forms")
  @MethodSource("org.pentaho.di.it.XBaseExecutionIT#executionTypes")
  void preservesConcurrentLargeCopies( String mode ) throws Exception {
    String bucket = XBaseExecutionIT.required( "PDI_IT_S3_BUCKET" );
    List<String> roots = Arrays.stream( XBaseExecutionIT.required( "PDI_IT_S3_ROOTS" ).split( ",", -1 ) )
      .map( String::trim ).map( uri -> S3XBaseExecutionIT.validateRoot( uri, bucket ) ).toList();
    String direct = roots.stream().filter( root -> "s3".equals( URI.create( root ).getScheme() ) ).findFirst()
      .orElseThrow( () -> new IllegalArgumentException( "A direct S3 root is required" ) );
    String named = roots.stream().filter( root -> "pvfs".equals( URI.create( root ).getScheme() ) ).findFirst()
      .orElseThrow( () -> new IllegalArgumentException( "A named PVFS root is required" ) );
    String runPrefix = S3XBaseExecutionIT.prefix() + "/" + UUID.randomUUID().toString().replace( "-", "" ) + "/";
    List<String> keys = List.of( runPrefix + "s3.bin", runPrefix + "pvfs.bin" );
    Path directory = Files.createTempDirectory( Path.of( XBaseExecutionIT.required( "PDI_IT_SHARED_DIR" ) ),
      "pdi-stream-" );
    Path runtimeDirectory = "PAN".equals( mode ) ? directory
      : Path.of( XBaseExecutionIT.required( "PDI_IT_" + mode + "_SHARED_DIR" ) ).resolve( directory.getFileName() );
    try ( S3XBaseExecutionIT.Objects objects = new S3XBaseExecutionIT.Objects( bucket, keys.get( 0 ), keys.get( 1 ),
      runPrefix ) ) {
      objects.aws( "put-object", "--bucket", bucket, "--key", runPrefix );
      byte[] payload = new byte[8 * 1024 * 1024 + 1];
      for ( int index = 0; index < payload.length - 1; index++ ) {
        payload[index] = (byte) index;
      }
      List<String> rootList = List.of( direct, named );
      try ( var executor = Executors.newFixedThreadPool( 2 ) ) {
        var jobs = new java.util.ArrayList<java.util.concurrent.Future<?>>();
        for ( int index = 0; index < keys.size(); index++ ) {
          payload[payload.length - 1] = (byte) index;
          Path source = directory.resolve( "source-" + index + ".bin" );
          Files.write( source, payload );
          String runtimeSource = runtimeDirectory.resolve( source.getFileName() ).toString();
          String destination = rootList.get( index ) + "/" + keys.get( index );
          jobs.add( executor.submit( () -> {
            runJob( mode, directory, runtimeDirectory, runtimeSource, destination );
            return null;
          } ) );
        }
        for ( var job : jobs ) {
          job.get();
        }
      }
      for ( int index = 0; index < keys.size(); index++ ) {
        Path source = directory.resolve( "source-" + index + ".bin" );
        objects.aws( "get-object", "--bucket", bucket, "--key", keys.get( index ), objects.download.toString() );
        assertEquals( Files.size( source ), Files.size( objects.download ) );
        assertArrayEquals( MessageDigest.getInstance( "SHA-256" ).digest( Files.readAllBytes( source ) ),
          MessageDigest.getInstance( "SHA-256" ).digest( Files.readAllBytes( objects.download ) ) );
      }
    } finally {
      try ( var paths = Files.walk( directory ) ) {
        for ( Path file : paths.sorted( Comparator.reverseOrder() ).toList() ) {
          Files.deleteIfExists( file );
        }
      }
    }
  }

  /**
  * Binary uploads, downloads and cross-URI copies must preserve bytes; overwrite must replace the
  * object and a missing source must fail without modifying the existing destination.
   *
   * @param mode selected execution type
   * @param root selected S3 or PVFS bucket URI
   * @throws Exception if a copy, independent comparison, or cleanup fails
   */
  @ParameterizedTest(name = "{0}: Copy Files through {1}")
  @MethodSource("org.pentaho.di.it.S3XBaseExecutionIT#cases")
  void copiesAndPreservesObjects( String mode, String root ) throws Exception {
    String bucket = XBaseExecutionIT.required( "PDI_IT_S3_BUCKET" );
    String prefix = S3XBaseExecutionIT.prefix();
    String runPrefix = prefix + "/" + UUID.randomUUID().toString().replace( "-", "" ) + "/";
    String key = runPrefix + "copy.bin";
    String crossKey = runPrefix + "cross.bin";
    String otherRoot = Arrays.stream( XBaseExecutionIT.required( "PDI_IT_S3_ROOTS" ).split( ",", -1 ) )
      .map( String::trim ).map( uri -> S3XBaseExecutionIT.validateRoot( uri, bucket ) )
      .filter( uri -> !uri.equals( root ) ).findFirst().orElse( null );
    Path shared = Path.of( XBaseExecutionIT.required( "PDI_IT_SHARED_DIR" ) );
    Path directory = Files.createTempDirectory( shared, "pdi-copy-" );
    Path runtimeDirectory = "PAN".equals( mode ) ? directory
      : Path.of( XBaseExecutionIT.required( "PDI_IT_" + mode + "_SHARED_DIR" ) ).resolve( directory.getFileName() );
    try ( S3XBaseExecutionIT.Objects objects = new S3XBaseExecutionIT.Objects( bucket, key, crossKey, runPrefix ) ) {
      objects.aws( "put-object", "--bucket", bucket, "--key", runPrefix );
      byte[] payload = new byte[4096];
      for ( int index = 0; index < payload.length; index++ ) {
        payload[index] = (byte) index;
      }
      Path source = directory.resolve( "source.bin" );
      Files.write( source, payload );
      String remote = root + "/" + key;
      runJob( mode, directory, runtimeDirectory, runtimeDirectory.resolve( "source.bin" ).toString(), remote );
      objects.aws( "get-object", "--bucket", bucket, "--key", key, objects.download.toString() );
      assertArrayEquals( payload, Files.readAllBytes( objects.download ) );
      runJob( mode, directory, runtimeDirectory, remote, runtimeDirectory.resolve( "roundtrip.bin" ).toString() );
      assertArrayEquals( payload, Files.readAllBytes( directory.resolve( "roundtrip.bin" ) ) );
      if ( otherRoot != null ) {
        runJob( mode, directory, runtimeDirectory, remote, otherRoot + "/" + crossKey );
        objects.aws( "get-object", "--bucket", bucket, "--key", crossKey, objects.download.toString() );
        assertArrayEquals( payload, Files.readAllBytes( objects.download ) );
      }
      payload[0] = 42;
      Files.write( source, payload );
      runJob( mode, directory, runtimeDirectory, runtimeDirectory.resolve( "source.bin" ).toString(), remote );
      objects.aws( "get-object", "--bucket", bucket, "--key", key, objects.download.toString() );
      assertArrayEquals( payload, Files.readAllBytes( objects.download ) );
      Exception error = assertThrows( Exception.class,
        () -> runJob( mode, directory, runtimeDirectory, remote + ".missing", remote ) );
      assertTrue( error.toString().contains( "Copy file" ), error.toString() );
      assertEquals( 0, error.getSuppressed().length, "Cleanup failed after the expected execution error" );
      objects.aws( "get-object", "--bucket", bucket, "--key", key, objects.download.toString() );
      assertArrayEquals( payload, Files.readAllBytes( objects.download ) );
      if ( otherRoot != null ) {
        Exception crossError = assertThrows( Exception.class,
          () -> runJob( mode, directory, runtimeDirectory, otherRoot + "/" + key + ".missing", remote ) );
        assertTrue( crossError.toString().contains( "Copy file" ), crossError.toString() );
        assertEquals( 0, crossError.getSuppressed().length, "Cleanup failed after the expected execution error" );
        objects.aws( "get-object", "--bucket", bucket, "--key", key, objects.download.toString() );
        assertArrayEquals( payload, Files.readAllBytes( objects.download ) );
      }
    } finally {
      try ( var paths = Files.walk( directory ) ) {
        for ( Path file : paths.sorted( Comparator.reverseOrder() ).toList() ) {
          Files.deleteIfExists( file );
        }
      }
    }
  }

  /**
   * Copying to an absent bucket must fail without creating the bucket in any runtime.
   *
   * @param mode selected execution type
   * @param root selected S3 or PVFS bucket URI
   * @throws Exception if setup, independent verification or cleanup fails
   */
  @ParameterizedTest(name = "{0}: missing bucket through {1}")
  @MethodSource("org.pentaho.di.it.S3XBaseExecutionIT#cases")
  void rejectsMissingBucket( String mode, String root ) throws Exception {
    String bucket = "pdi21075-missing-" + UUID.randomUUID().toString().replace( "-", "" );
    URI uri = URI.create( root );
    String missingRoot = "s3".equals( uri.getScheme() ) ? "s3://" + bucket
      : "pvfs://" + uri.getAuthority() + "/" + bucket;
    Path directory = Files.createTempDirectory( Path.of( XBaseExecutionIT.required( "PDI_IT_SHARED_DIR" ) ),
      "pdi-missing-bucket-" );
    Path runtimeDirectory = "PAN".equals( mode ) ? directory
      : Path.of( XBaseExecutionIT.required( "PDI_IT_" + mode + "_SHARED_DIR" ) ).resolve( directory.getFileName() );
    try ( S3XBaseExecutionIT.Objects objects = new S3XBaseExecutionIT.Objects( bucket ) ) {
      String query = "Buckets[?Name=='" + bucket + "'].Name";
      assertTrue( objects.aws( "list-buckets", "--query", query, "--output", "text" ).isBlank() );
      Files.writeString( directory.resolve( "source.bin" ), "missing bucket test", StandardCharsets.UTF_8 );
      Exception error = assertThrows( Exception.class, () -> runJob( mode, directory, runtimeDirectory,
        runtimeDirectory.resolve( "source.bin" ).toString(), missingRoot + "/missing.bin" ) );
      assertTrue( error.toString().contains( "Copy file" ), error.toString() );
      assertEquals( 0, error.getSuppressed().length, "Cleanup failed after the expected execution error" );
      assertTrue( objects.aws( "list-buckets", "--query", query, "--output", "text" ).isBlank(),
        "PDI unexpectedly created " + bucket );
    } finally {
      try ( var paths = Files.walk( directory ) ) {
        for ( Path file : paths.sorted( Comparator.reverseOrder() ).toList() ) {
          Files.deleteIfExists( file );
        }
      }
    }
  }

  /**
   * Alternating direct S3 and PVFS paths in either order in one job must preserve uploaded and downloaded bytes.
   *
   * @param mode selected execution type
   * @param root first S3 or PVFS bucket URI
   * @throws Exception if setup, execution, verification or cleanup fails
   */
  @ParameterizedTest(name = "{0}: alternating URI order starting with {1}")
  @MethodSource("org.pentaho.di.it.S3XBaseExecutionIT#cases")
  void preservesBytesWhenAlternatingUriOrder( String mode, String root ) throws Exception {
    String bucket = XBaseExecutionIT.required( "PDI_IT_S3_BUCKET" );
    String otherRoot = Arrays.stream( XBaseExecutionIT.required( "PDI_IT_S3_ROOTS" ).split( ",", -1 ) )
      .map( String::trim ).map( uri -> S3XBaseExecutionIT.validateRoot( uri, bucket ) )
      .filter( uri -> !URI.create( uri ).getScheme().equals( URI.create( root ).getScheme() ) )
      .findFirst().orElseThrow( () -> new IllegalArgumentException( "Both S3 and PVFS roots are required" ) );
    String runPrefix = S3XBaseExecutionIT.prefix() + "/" + UUID.randomUUID().toString().replace( "-", "" ) + "/";
    String firstKey = runPrefix + "first.bin";
    String secondKey = runPrefix + "second.bin";
    Path directory = Files.createTempDirectory( Path.of( XBaseExecutionIT.required( "PDI_IT_SHARED_DIR" ) ),
      "pdi-order-" );
    Path runtimeDirectory = "PAN".equals( mode ) ? directory
      : Path.of( XBaseExecutionIT.required( "PDI_IT_" + mode + "_SHARED_DIR" ) ).resolve( directory.getFileName() );
    try ( S3XBaseExecutionIT.Objects objects = new S3XBaseExecutionIT.Objects( bucket, firstKey, secondKey, runPrefix ) ) {
      objects.aws( "put-object", "--bucket", bucket, "--key", runPrefix );
      byte[] payload = new byte[4096];
      for ( int index = 0; index < payload.length; index++ ) {
        payload[index] = (byte) index;
      }
      Files.write( directory.resolve( "source.bin" ), payload );
      String name = "OrderIT_" + UUID.randomUUID().toString().replace( "-", "" );
      String[][] operations = {
        { runtimeDirectory.resolve( "source.bin" ).toString(), root + "/" + firstKey },
        { otherRoot + "/" + firstKey, runtimeDirectory.resolve( "first.bin" ).toString() },
        { runtimeDirectory.resolve( "source.bin" ).toString(), otherRoot + "/" + secondKey },
        { root + "/" + secondKey, runtimeDirectory.resolve( "second.bin" ).toString() }
      };
      Path job = prepareOrderJob( directory, name, operations );
      executeJob( mode, directory, runtimeDirectory, name, job );
      for ( String key : new String[] { firstKey, secondKey } ) {
        objects.aws( "get-object", "--bucket", bucket, "--key", key, objects.download.toString() );
        assertArrayEquals( payload, Files.readAllBytes( objects.download ) );
      }
      assertArrayEquals( payload, Files.readAllBytes( directory.resolve( "first.bin" ) ) );
      assertArrayEquals( payload, Files.readAllBytes( directory.resolve( "second.bin" ) ) );
    } finally {
      try ( var paths = Files.walk( directory ) ) {
        for ( Path file : paths.sorted( Comparator.reverseOrder() ).toList() ) {
          Files.deleteIfExists( file );
        }
      }
    }
  }

  /**
   * Moving between direct S3 and PVFS must preserve the destination bytes and remove the source object.
   *
   * @param mode selected execution type
   * @param root source S3 or PVFS bucket URI
   * @throws Exception if setup, execution, verification or cleanup fails
   */
  @ParameterizedTest(name = "{0}: move from {1} to the other URI form")
  @MethodSource("org.pentaho.di.it.S3XBaseExecutionIT#cases")
  void preservesBytesWhenMovingBetweenUriForms( String mode, String root ) throws Exception {
    String bucket = XBaseExecutionIT.required( "PDI_IT_S3_BUCKET" );
    String otherRoot = Arrays.stream( XBaseExecutionIT.required( "PDI_IT_S3_ROOTS" ).split( ",", -1 ) )
      .map( String::trim ).map( uri -> S3XBaseExecutionIT.validateRoot( uri, bucket ) )
      .filter( uri -> !URI.create( uri ).getScheme().equals( URI.create( root ).getScheme() ) )
      .findFirst().orElseThrow( () -> new IllegalArgumentException( "Both S3 and PVFS roots are required" ) );
    String runPrefix = S3XBaseExecutionIT.prefix() + "/" + UUID.randomUUID().toString().replace( "-", "" ) + "/";
    String sourceKey = runPrefix + "source.bin";
    String destinationKey = runPrefix + "destination.bin";
    Path directory = Files.createTempDirectory( Path.of( XBaseExecutionIT.required( "PDI_IT_SHARED_DIR" ) ),
      "pdi-move-" );
    Path runtimeDirectory = "PAN".equals( mode ) ? directory
      : Path.of( XBaseExecutionIT.required( "PDI_IT_" + mode + "_SHARED_DIR" ) ).resolve( directory.getFileName() );
    try ( S3XBaseExecutionIT.Objects objects = new S3XBaseExecutionIT.Objects( bucket, sourceKey, destinationKey,
      runPrefix ) ) {
      objects.aws( "put-object", "--bucket", bucket, "--key", runPrefix );
      byte[] payload = new byte[4096];
      for ( int index = 0; index < payload.length; index++ ) {
        payload[index] = (byte) index;
      }
      Path source = directory.resolve( "source.bin" );
      Files.write( source, payload );
      objects.aws( "put-object", "--bucket", bucket, "--key", sourceKey, "--body", source.toString() );
      String name = "MoveIT_" + UUID.randomUUID().toString().replace( "-", "" );
      Path job = prepareMoveJob( directory, name, root + "/" + sourceKey, otherRoot + "/" + destinationKey );
      executeJob( mode, directory, runtimeDirectory, name, job );
      objects.aws( "get-object", "--bucket", bucket, "--key", destinationKey, objects.download.toString() );
      assertArrayEquals( payload, Files.readAllBytes( objects.download ) );
      assertEquals( "0", objects.aws( "list-objects-v2", "--bucket", bucket, "--prefix", sourceKey,
        "--query", "length(Contents || `[]`)", "--output", "text" ).trim(), "Move left the source object behind" );
    } finally {
      try ( var paths = Files.walk( directory ) ) {
        for ( Path file : paths.sorted( Comparator.reverseOrder() ).toList() ) {
          Files.deleteIfExists( file );
        }
      }
    }
  }

  /**
   * Converts the copy fixture into the same Move Files job used by the existing scenario.
   *
   * @param directory host working directory
   * @param name unique job name
   * @param source source URI
   * @param destination destination URI
   * @return generated KJB path
   * @throws Exception if the checked-in fixture cannot be prepared
   */
  private static Path prepareMoveJob( Path directory, String name, String source, String destination ) throws Exception {
    Path job = prepareJob( directory, name, source, destination );
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
    factory.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
    factory.setAttribute( XMLConstants.ACCESS_EXTERNAL_SCHEMA, "" );
    Document document = factory.newDocumentBuilder().parse( job.toFile() );
    Element entries = (Element) document.getElementsByTagName( "entries" ).item( 0 );
    Element entry = (Element) entries.getElementsByTagName( "entry" ).item( 1 );
    entry.getElementsByTagName( "type" ).item( 0 ).setTextContent( "MOVE_FILES" );
    String[][] settings = {
      { "move_empty_folders", "N" }, { "add_date", "N" }, { "add_time", "N" }, { "SpecifyFormat", "N" },
      { "date_time_format", "" }, { "nr_errors_less_than", "10" },
      { "success_condition", "success_if_no_errors" }, { "AddDateBeforeExtension", "N" },
      { "DoNotKeepFolderStructure", "N" }, { "iffileexists", "do_nothing" }, { "destinationFolder", "" },
      { "ifmovedfileexists", "do_nothing" }, { "moved_date_time_format", "" },
      { "create_move_to_folder", "N" }, { "add_moved_date", "N" }, { "add_moved_time", "N" },
      { "SpecifyMoveFormat", "N" }, { "AddMovedDateBeforeExtension", "N" }, { "simulate", "N" }
    };
    for ( String[] setting : settings ) {
      Element element = document.createElement( setting[0] );
      element.setTextContent( setting[1] );
      entry.appendChild( element );
    }
    TransformerFactory transformer = TransformerFactory.newInstance();
    transformer.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
    transformer.setAttribute( XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "" );
    transformer.newTransformer().transform( new DOMSource( document ), new StreamResult( job.toFile() ) );
    return job;
  }

  /**
   * Builds a sequential job from the copy fixture, with one entry per requested operation.
   *
   * @param directory host working directory
   * @param name unique job name
   * @param operations ordered source and destination pairs
   * @return generated KJB path
   * @throws Exception if the checked-in fixture cannot be prepared
   */
  private static Path prepareOrderJob( Path directory, String name, String[][] operations ) throws Exception {
    Path job = prepareJob( directory, name, "", "" );
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
    factory.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
    factory.setAttribute( XMLConstants.ACCESS_EXTERNAL_SCHEMA, "" );
    Document document = factory.newDocumentBuilder().parse( job.toFile() );
    Element entries = (Element) document.getElementsByTagName( "entries" ).item( 0 );
    Element template = (Element) entries.getElementsByTagName( "entry" ).item( 1 );
    entries.removeChild( template );
    Element hops = (Element) document.getElementsByTagName( "hops" ).item( 0 );
    Element hopTemplate = (Element) hops.getElementsByTagName( "hop" ).item( 0 );
    hops.removeChild( hopTemplate );
    String previous = "Start";
    for ( int index = 0; index < operations.length; index++ ) {
      String entryName = "Copy " + ( index + 1 );
      Element entry = (Element) template.cloneNode( true );
      entry.getElementsByTagName( "name" ).item( 0 ).setTextContent( entryName );
      entry.getElementsByTagName( "source_filefolder" ).item( 0 ).setTextContent( operations[index][0] );
      entry.getElementsByTagName( "destination_filefolder" ).item( 0 ).setTextContent( operations[index][1] );
      entries.appendChild( entry );
      Element hop = (Element) hopTemplate.cloneNode( true );
      hop.getElementsByTagName( "from" ).item( 0 ).setTextContent( previous );
      hop.getElementsByTagName( "to" ).item( 0 ).setTextContent( entryName );
      hops.appendChild( hop );
      previous = entryName;
    }
    TransformerFactory transformer = TransformerFactory.newInstance();
    transformer.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
    transformer.setAttribute( XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "" );
    transformer.newTransformer().transform( new DOMSource( document ), new StreamResult( job.toFile() ) );
    return job;
  }

  /**
   * Creates and runs one uniquely named copy job in the selected runtime.
   *
   * @param mode selected execution type
   * @param directory host working directory
   * @param runtimeDirectory matching runtime working directory
   * @param source source path or URI
   * @param destination destination path or URI
   * @throws Exception if preparation or execution fails
   */
  private static void runJob( String mode, Path directory, Path runtimeDirectory, String source, String destination )
    throws Exception {
    String name = "CopyIT_" + UUID.randomUUID().toString().replace( "-", "" );
    Path job = prepareJob( directory, name, source, destination );
    executeJob( mode, directory, runtimeDirectory, name, job );
  }

  /**
   * Executes a prepared job in the selected local or remote runtime.
   *
   * @param mode selected execution type
   * @param directory host working directory
   * @param runtimeDirectory matching runtime working directory
   * @param name unique job name
   * @param job prepared host job path
   * @throws Exception if execution or cleanup fails
   */
  static void executeJob( String mode, Path directory, Path runtimeDirectory, String name, Path job )
    throws Exception {
    PdiEvidence.copy( job, name + ".kjb" );
    if ( "PAN".equals( mode ) ) {
      Path log = directory.resolve( name + ".log" );
      Process process = new ProcessBuilder( XBaseExecutionIT.required( "PDI_IT_KITCHEN" ), "-file=" + job,
        "-level=" + PdiEvidence.level() ).redirectErrorStream( true ).redirectOutput( log.toFile() ).start();
      try {
        if ( !process.waitFor( 3, TimeUnit.MINUTES ) ) {
          process.destroyForcibly();
          process.waitFor();
          throw new IllegalStateException( "Kitchen timed out: " + Files.readString( log ) );
        }
        if ( process.exitValue() != 0 ) {
          throw new IllegalStateException( "Kitchen failed: " + Files.readString( log ) );
        }
      } finally {
        PdiEvidence.copy( log, name + "-kitchen.log" );
      }
      return;
    }
    String username = XBaseExecutionIT.required( "PDI_IT_" + mode + "_USER" );
    String password = XBaseExecutionIT.required( "PDI_IT_" + mode + "_PASSWORD" );
    PdiRemoteExecution executor = new PdiRemoteExecution( URI.create( XBaseExecutionIT.required(
      "PDI_IT_" + mode + "_URL" ) ), username, password, Duration.ofMinutes( 3 ) );
    if ( "SERVER".equals( mode ) ) {
      try ( PdiRemoteExecution.RepositoryFile repositoryFile = executor.repositoryFile( name, "kjb" ) ) {
        repositoryFile.upload( job );
        executor.executeJob( "/public/" + name + ".kjb", name, "Pentaho" );
      }
    } else {
      executor.executeJob( runtimeDirectory.resolve( job.getFileName() ).toUri().toString(), name, null );
    }
  }

  /**
   * Produces a job with unique metadata and concrete source and destination parameters.
   *
   * @param directory host working directory
   * @param name unique job name
   * @param source source path or URI
   * @param destination destination path or URI
   * @return generated KJB path
   * @throws Exception if the checked-in fixture cannot be prepared
   */
  static Path prepareJob( Path directory, String name, String source, String destination ) throws Exception {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
    factory.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
    factory.setAttribute( XMLConstants.ACCESS_EXTERNAL_SCHEMA, "" );
    Document document = factory.newDocumentBuilder().parse( Path.of( XBaseExecutionIT.required( "PDI_IT_RESOURCES" ),
      "s3-vfs/S3CopyFile.kjb" ).toFile() );
    document.getDocumentElement().getElementsByTagName( "name" ).item( 0 ).setTextContent( name );
    NodeList parameters = document.getElementsByTagName( "parameter" );
    for ( int index = 0; index < parameters.getLength(); index++ ) {
      Element parameter = (Element) parameters.item( index );
      String parameterName = parameter.getElementsByTagName( "name" ).item( 0 ).getTextContent();
      if ( "S3_TEST_SOURCE".equals( parameterName ) ) {
        parameter.getElementsByTagName( "default_value" ).item( 0 ).setTextContent( source );
      } else if ( "S3_TEST_DESTINATION".equals( parameterName ) ) {
        parameter.getElementsByTagName( "default_value" ).item( 0 ).setTextContent( destination );
      }
    }
    Path target = directory.resolve( name + ".kjb" );
    TransformerFactory transformer = TransformerFactory.newInstance();
    transformer.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
    transformer.setAttribute( XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "" );
    transformer.newTransformer().transform( new DOMSource( document ), new StreamResult( target.toFile() ) );
    return target;
  }
}