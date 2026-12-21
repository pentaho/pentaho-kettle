package org.pentaho.di.it;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Real S3-compatible XBase input and text output checks for selected PDI runtimes. */
@ExtendWith( PdiEvidence.class )
class S3XBaseExecutionIT {
  /**
   * Builds the selected runtime and explicitly configured bucket URI combinations.
   *
   * @return runtime and bucket URI pairs
   */
  static Stream<Arguments> cases() {
    String bucket = XBaseExecutionIT.required( "PDI_IT_S3_BUCKET" );
    String[] roots = XBaseExecutionIT.required( "PDI_IT_S3_ROOTS" ).split( ",", -1 );
    return XBaseExecutionIT.executionTypes().flatMap( mode -> Arrays.stream( roots ).map( String::trim )
      .map( root -> Arguments.of( mode, validateRoot( root, bucket ) ) ) );
  }

  /**
   * Accepts only direct or named-connection URIs for the configured bucket.
   *
   * @param root configured PDI URI
   * @param bucket AWS CLI bucket
   * @return normalized bucket URI
   */
  static String validateRoot( String root, String bucket ) {
    URI uri = URI.create( root );
    boolean direct = "s3".equals( uri.getScheme() ) && bucket.equals( uri.getHost() )
      && ( uri.getPath().isEmpty() || "/".equals( uri.getPath() ) );
    boolean named = "pvfs".equals( uri.getScheme() ) && uri.getHost() != null
      && ( ( "/" + bucket ).equals( uri.getPath() ) || ( "/" + bucket + "/" ).equals( uri.getPath() ) );
    if ( !( direct || named ) || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null ) {
      throw new IllegalArgumentException( "S3 root must identify the configured bucket: " + root );
    }
    return root.endsWith( "/" ) ? root.substring( 0, root.length() - 1 ) : root;
  }

  /**
   * Requires a nonempty prefix with conservative path segments for test-owned objects.
   *
   * @return configured object prefix
   */
  static String prefix() {
    String prefix = XBaseExecutionIT.required( "PDI_IT_S3_PREFIX" );
    for ( String segment : prefix.split( "/", -1 ) ) {
      if ( !segment.matches( "[A-Za-z0-9_-]+" ) ) {
        throw new IllegalArgumentException( "PDI_IT_S3_PREFIX must contain only safe nonempty path segments" );
      }
    }
    return prefix;
  }

  /**
   * A real object store must return the original DBF bytes, and both XBase input and text output
   * must match all expected rows through the selected runtime and URI form.
   *
   * @param mode selected execution type
   * @param root selected S3 or PVFS bucket URI
   * @throws Exception if storage, execution, comparison or cleanup fails
   */
  @ParameterizedTest(name = "{0}: XBase input and text output through {1}")
  @MethodSource("cases")
  void readsAndWritesObjects( String mode, String root ) throws Exception {
    Path resources = Path.of( XBaseExecutionIT.required( "PDI_IT_RESOURCES" ) );
    Path fixture = resources.resolve( "sample_data.dbf" );
    String bucket = XBaseExecutionIT.required( "PDI_IT_S3_BUCKET" );
    String prefix = prefix();
    String runPrefix = prefix + "/" + UUID.randomUUID().toString().replace( "-", "" );
    String inputKey = runPrefix + "/input.dbf";
    String outputKey = runPrefix + "/output.txt";
    try ( Objects objects = new Objects( bucket, inputKey, outputKey ) ) {
      objects.aws( "put-object", "--bucket", bucket, "--key", inputKey, "--body", fixture.toString() );
      objects.aws( "get-object", "--bucket", bucket, "--key", inputKey, objects.download.toString() );
      assertArrayEquals( Files.readAllBytes( fixture ), Files.readAllBytes( objects.download ) );
      XBasePanIT.run( XBaseExecutionIT.arguments( mode ), false, root + "/" + inputKey, null );
      XBasePanIT.run( XBaseExecutionIT.arguments( mode ), false, null, root + "/" + runPrefix + "/output" );
      objects.aws( "get-object", "--bucket", bucket, "--key", outputKey, objects.download.toString() );
      assertEquals( Files.readAllLines( resources.resolve(
        "blackbox/tests/trans/steps/xbaseinput/XBaseInput.expected.txt" ), StandardCharsets.UTF_8 ),
        Files.readAllLines( objects.download, StandardCharsets.UTF_8 ) );
    }
  }

  /**
   * Dedicated S3 File Output must overwrite an existing object with every expected XBase row.
   *
   * @param mode selected execution type
   * @param root selected S3 or PVFS bucket URI
   * @throws Exception if storage, execution, comparison or cleanup fails
   */
  @ParameterizedTest(name = "{0}: dedicated S3 output through {1}")
  @MethodSource("cases")
  void overwritesWithDedicatedS3Output( String mode, String root ) throws Exception {
    Path resources = Path.of( XBaseExecutionIT.required( "PDI_IT_RESOURCES" ) );
    String bucket = XBaseExecutionIT.required( "PDI_IT_S3_BUCKET" );
    String runPrefix = prefix() + "/" + UUID.randomUUID().toString().replace( "-", "" );
    String key = runPrefix + "/dedicated.txt";
    try ( Objects objects = new Objects( bucket, key ) ) {
      Files.writeString( objects.download, "old content\n", StandardCharsets.UTF_8 );
      objects.aws( "put-object", "--bucket", bucket, "--key", key, "--body", objects.download.toString() );
      XBasePanIT.run( XBaseExecutionIT.arguments( mode ), false, null, root + "/" + runPrefix + "/dedicated", true );
      objects.aws( "get-object", "--bucket", bucket, "--key", key, objects.download.toString() );
      assertEquals( Files.readAllLines( resources.resolve(
        "blackbox/tests/trans/steps/xbaseinput/XBaseInput.expected.txt" ), StandardCharsets.UTF_8 ),
        Files.readAllLines( objects.download, StandardCharsets.UTF_8 ) );
    }
  }

  /** Tracks only the unique objects created by this case and removes them on close. */
  static final class Objects implements AutoCloseable {
    private final String bucket;
    private final List<String> keys;
    private final Path directory;
    final Path download;

    /**
     * Creates an isolated local download directory and records test-owned keys.
     *
     * @param bucket object store bucket
     * @param keys unique object keys
     * @throws Exception if the working directory cannot be created
     */
    Objects( String bucket, String... keys ) throws Exception {
      this.bucket = bucket;
      this.keys = List.of( keys );
      directory = Files.createTempDirectory( "pdi-s3-xbase-" );
      download = directory.resolve( "download" );
    }

    /**
     * Runs the real AWS CLI using its normal environment and configuration.
     *
     * @param arguments S3 API arguments
    * @return command output
     * @throws Exception if the command fails or times out
     */
      String aws( String... arguments ) throws Exception {
      List<String> command = new ArrayList<>( List.of( "aws", "s3api" ) );
      command.addAll( Arrays.asList( arguments ) );
      Path log = directory.resolve( "aws.log" );
      ProcessBuilder builder = new ProcessBuilder( command ).redirectErrorStream( true ).redirectOutput( log.toFile() );
      builder.environment().put( "AWS_PAGER", "" );
      Process process = builder.start();
      if ( !process.waitFor( 2, TimeUnit.MINUTES ) ) {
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
     * Deletes only the recorded objects and local files, reporting all cleanup failures.
     *
     * @throws Exception if any cleanup operation fails
     */
    @Override
    public void close() throws Exception {
      Exception failure = null;
      for ( String key : keys ) {
        try {
          aws( "delete-object", "--bucket", bucket, "--key", key );
        } catch ( Exception error ) {
          if ( failure == null ) {
            failure = error;
          } else {
            failure.addSuppressed( error );
          }
        }
      }
      try {
        Files.deleteIfExists( download );
        Files.deleteIfExists( directory.resolve( "aws.log" ) );
        Files.delete( directory );
      } catch ( Exception error ) {
        if ( failure == null ) {
          failure = error;
        } else {
          failure.addSuppressed( error );
        }
      }
      if ( failure != null ) {
        throw failure;
      }
    }
  }
}