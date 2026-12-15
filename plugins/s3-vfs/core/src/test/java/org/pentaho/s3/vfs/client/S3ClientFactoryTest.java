package org.pentaho.s3.vfs.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.util.Optional;

import org.apache.commons.vfs2.FileSystemOptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.di.core.KettleClientEnvironment;
import org.pentaho.di.core.bowl.DefaultBowl;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.s3.vfs.S3FileSystemConfigBuilder;

class S3ClientFactoryTest {

  @BeforeAll
  static void initKettle() throws KettleException {
    KettleClientEnvironment.init();
  }

  @Test
  void prependsHttpsToSchemeLessEndpointsIncludingHostWithPort() {
    assertEquals( URI.create( "https://localhost:9000" ), S3ClientFactory.toEndpointUri( "localhost:9000" ) );
    assertEquals( URI.create( "https://minio.example:9000" ), S3ClientFactory.toEndpointUri( "minio.example:9000" ) );
    assertEquals( URI.create( "https://minio.example" ), S3ClientFactory.toEndpointUri( "minio.example" ) );
    assertEquals( URI.create( "https://[::1]:9000" ), S3ClientFactory.toEndpointUri( "[::1]:9000" ) );
  }

  @Test
  void preservesExplicitEndpointScheme() {
    assertEquals( URI.create( "http://localhost:9000" ), S3ClientFactory.toEndpointUri( "http://localhost:9000" ) );
    assertEquals( URI.create( "https://minio.example:9000/s3" ),
      S3ClientFactory.toEndpointUri( "https://minio.example:9000/s3" ) );
  }

  @Test
  void buildsClientsForSchemeLessEndpointWithPort() {
    S3FileSystemConfigBuilder config = new S3FileSystemConfigBuilder( new FileSystemOptions() );
    config.setEndpoint( "localhost:9000" );
    S3Options options = S3Options.from( config );
    S3ClientFactory factory = new S3ClientFactory( new Behavior(), DefaultBowl.getInstance(),
      () -> Optional.of( 10L * 1024 * 1024 ) );

    try ( var sync = factory.create( options );
          var async = factory.createAsync( options ) ) {
      assertEquals( Optional.of( URI.create( "https://localhost:9000" ) ),
        sync.serviceClientConfiguration().endpointOverride() );
      assertEquals( Optional.of( URI.create( "https://localhost:9000" ) ),
        async.serviceClientConfiguration().endpointOverride() );
    }
  }
}
