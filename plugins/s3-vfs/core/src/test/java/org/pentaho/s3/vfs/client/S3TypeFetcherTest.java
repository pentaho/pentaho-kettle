package org.pentaho.s3.vfs.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.apache.commons.vfs2.FileType;
import org.junit.jupiter.api.Test;
import org.pentaho.s3.vfs.S3FileName;

class S3TypeFetcherTest {

  @Test
  void treatsSchemeRootAsFolderWithoutContactingS3() throws Exception {
    S3FileName root = new S3FileName( "s3", "", "/", FileType.FOLDER );
    S3TypeFetcher fetcher = new S3TypeFetcher( () -> {
      throw new AssertionError( "Should not contact S3 for scheme root" );
    }, root );

    S3TypeFetcher.Result result = fetcher.fetchType( "", "" );

    assertEquals( FileType.FOLDER, result.type() );
    assertTrue( result.metadata().isEmpty() );
  }
}
