/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 by Hitachi Vantara, LLC : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2029-07-20
 ******************************************************************************/


package org.pentaho.di.core.vfs;


import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertFalse;
import static org.junit.Assume.assumeTrue;


import org.apache.commons.vfs2.FileSystemOptions;
import org.junit.Test;
import org.pentaho.di.core.bowl.Bowl;
import org.pentaho.di.core.bowl.DefaultBowl;
import org.pentaho.di.core.variables.Variables;
import org.pentaho.di.core.vfs.configuration.KettleGenericFileSystemConfigBuilder;
import org.apache.commons.vfs2.FileObject;
import org.apache.commons.vfs2.FileSystemOptions;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;


public class KettleVFSTest {

  /**
   * Test to validate that startsWitScheme() returns true if the fileName starts with
   * known protocol like zip: jar: then it returns true else returns false
   * @param fileName
   */
  private static final String PROVIDER_PATTERN_SCHEME = "^[\\w\\d]+://(.*)";

  @Test
  public void testGetSchemeAndStartsWithScheme() {
    assertEquals( "zip", KettleVFS.getScheme( "zip:file:///SavedLinkedres.zip!Calculate median and percentiles using the group by steps.ktr" ) );
    assertEquals( "file", KettleVFS.getScheme( "file:/tmp/test.ktr" ) );
    assertEquals( "file", KettleVFS.getScheme( "file:relative/path/test.ktr" ) );
    assertEquals( "file", KettleVFS.getScheme( "file://tmp/test.ktr" ) );
    assertEquals( "zip", KettleVFS.getScheme( "zip:file:///SavedLinkedres.zip!Calculate median and percentiles using the group by steps.ktr" ) );
    assertEquals( "pvfs", KettleVFS.getScheme( "pvfs://repo/dir/test.ktr" ) );
    assertNull( KettleVFS.getScheme( "C:/tmp/test.ktr" ) );
    assertNull( KettleVFS.getScheme( "relative/path/test.ktr" ) );
    assertNull( KettleVFS.getScheme( "" ) );
    assertNull( KettleVFS.getScheme( null ) );
    assertNull( KettleVFS.getScheme( "notaschema://one/two/three.ktr" ) );

    assertTrue( KettleVFS.startsWithScheme( "zip:file:///SavedLinkedres.zip!Calculate median and percentiles using the group by steps.ktr" ) );
    assertTrue( KettleVFS.startsWithScheme( "file:/tmp/test.ktr" ) );
    assertFalse( KettleVFS.startsWithScheme( "SavedLinkedres.zip!Calculate median and percentiles using the group by steps.ktr" ) );
    assertFalse( KettleVFS.startsWithScheme( "C:/tmp/test.ktr" ) );
    assertFalse( KettleVFS.startsWithScheme( "notaschema://one/two/three.ktr" ) );
  }

  @Test
  public void testCheckForSchemeSuccess() {
    String[] schemes = {"hdfs"};
    String vfsFilename = "hdfs://hsbcmaster:8020/tmp/acltest/";

    assertNotNull( KettleVFS.getScheme( schemes, vfsFilename ) );
  }

  @Test
  public void testCheckForSchemeFail() {
    String[] schemes = {"file"};
    String vfsFilename = "hdfs://hsbcmaster:8020/tmp/acltest/";

    assertNull( KettleVFS.getScheme( schemes, vfsFilename ) );
  }

  @Test
  public void testCheckForSchemeIfRelativePath() {
    String[] schemes = {"file"};
    String vfsFilename = "\"/tmp/acltest/\"";

    assertNull( KettleVFS.getScheme( schemes, vfsFilename ) );
  }

  @Test
  public void testCheckForSchemeIfBlank() {
    String[] schemes = {"file"};
    String vfsFilename = " ";

    assertNull( KettleVFS.getScheme( schemes, vfsFilename ) );
  }

  @Test
  public void testNormalizePathWithFile() {
    String vfsFilename = "\\\\tmp/acltest.txt";

    String testNormalizePath = KettleVFS.normalizePath( vfsFilename, "someScheme" );
    assertTrue( testNormalizePath.startsWith( "file:/" )  );
  }

  @Test
  public void testNormalizePath() {
    String vfsFilename = "tmp/acltest";

    String testNormalizePath = KettleVFS.normalizePath( vfsFilename, null );
    assertEquals( new File( vfsFilename ).getAbsolutePath(), testNormalizePath );
  }

  @Test
  public void testNormalizePathPreservesLocalFilenameCharacters() {
    File file = new File( "report directory/input #+%20% \u00e9.ktr" ).getAbsoluteFile();
    String normalized = KettleVFS.normalizePath( file.getPath(), null );
    assertEquals( file.getAbsolutePath(), normalized );
    assertEquals( "file:/tmp/input%20name.ktr",
      KettleVFS.normalizePath( "file:/tmp/input%20name.ktr", "file" ) );
    assertEquals( "hdfs://host/input%20name.ktr",
      KettleVFS.normalizePath( "hdfs://host/input%20name.ktr", "hdfs" ) );
  }

  @Test
  public void testGetFileObjectLoadsSpecialCharacterFilename() throws Exception {
    Path directory = Files.createTempDirectory( "report directory #+% \u00e9 " );
    Path path = directory.resolve( "input #+%20% \u00e9.ktr" );
    try {
      Files.write( path, new byte[] { 42 } );
      IKettleVFS vfs = KettleVFS.getInstance( DefaultBowl.getInstance() );
      for ( String filename : new String[] { path.toString(), path.toFile().toURI().toString() } ) {
        for ( FileSystemOptions options : new FileSystemOptions[] { null, new FileSystemOptions() } ) {
          try ( FileObject file = vfs.getFileObject( filename, new Variables(), options );
                InputStream input = file.getContent().getInputStream() ) {
            assertEquals( 42, input.read() );
          }
        }
      }
    } finally {
      Files.deleteIfExists( path );
      Files.deleteIfExists( directory );
    }
  }

  @Test
  public void testGetFileObjectLoadsRelativeFilenameContainingColon() throws Exception {
    assumeTrue( File.separatorChar == '/' );
    Path directory = Files.createTempDirectory( "kettle-vfs-relative-" );
    Path path = directory.resolve( "input:2026%20.ktr" );
    Path decodedPath = directory.resolve( "input:2026 .ktr" );
    try {
      Files.write( path, new byte[] { 42 } );
      Files.write( decodedPath, new byte[] { 13 } );
      String filename = Path.of( "" ).toAbsolutePath().relativize( path.toAbsolutePath() ).toString();
      IKettleVFS vfs = KettleVFS.getInstance( DefaultBowl.getInstance() );
      for ( FileSystemOptions options : new FileSystemOptions[] { null, new FileSystemOptions() } ) {
        try ( FileObject file = vfs.getFileObject( filename, new Variables(), options );
              InputStream input = file.getContent().getInputStream() ) {
          assertEquals( 42, input.read() );
        }
      }
    } finally {
      Files.deleteIfExists( path );
      Files.deleteIfExists( decodedPath );
      Files.deleteIfExists( directory );
    }
  }

  @Test
  public void testGetFileObjectPreservesUnrecognizedSchemeResolution() throws Exception {
    IKettleVFS vfs = KettleVFS.getInstance( DefaultBowl.getInstance() );
    for ( String filename : new String[] {
      "unregistered+provider.1-test:input%20name.ktr",
      "unregistered+provider.1-test://host/input%20name.ktr"
    } ) {
      for ( FileSystemOptions options : new FileSystemOptions[] { null, new FileSystemOptions() } ) {
        try ( FileObject expected = KettleVFS.getInstance().getFileSystemManager()
                .resolveFile( KettleVFS.normalizePath( filename, null ), options );
              FileObject actual = vfs.getFileObject( filename, new Variables(), options ) ) {
          assertEquals( expected.getName(), actual.getName() );
        }
      }
    }
  }

  @Test
  public void testHasScheme() {
    String vfsFilename = "hdfs://hsbcmaster:8020/tmp/acltest/";

    boolean testVfsFilename = KettleVFS.hasSchemePattern( vfsFilename, PROVIDER_PATTERN_SCHEME );
    assertTrue( testVfsFilename );

  }

  @Test
  public void testHasSchemeWithSpaces() {
    String vfsFilename = "/tmp/This is a text file4551613284841905296.txt";
    String vfsFilenameWithScheme = "hdfs://tmp/This is a text file4551613284841905296.txt";

    boolean testVfsFilename = KettleVFS.hasSchemePattern( vfsFilename, PROVIDER_PATTERN_SCHEME );
    assertFalse( testVfsFilename );

    boolean testVfsFilenameWithScheme = KettleVFS.hasSchemePattern( vfsFilenameWithScheme, PROVIDER_PATTERN_SCHEME );
    assertTrue( testVfsFilenameWithScheme );

  }

  @Test
  public void testHasSchemeWithVariables() {
    String vfsFilename = "${input_file}";
    String vfsFilenameWithScheme = "hdfs://${input_file}";

    boolean testVfsFilename = KettleVFS.hasSchemePattern( vfsFilename, PROVIDER_PATTERN_SCHEME );
    assertFalse( testVfsFilename );

    boolean testVfsFilenameWithScheme = KettleVFS.hasSchemePattern( vfsFilenameWithScheme, PROVIDER_PATTERN_SCHEME );
    assertTrue( testVfsFilenameWithScheme );

  }

  @Test
  public void testHasSchemeWithJSON() {
    String vfsFilename = "{\"textMessage\":{\"textMessage\":\" textMessage"
      + "textMessage \",\"textMessage\":{textMessage}}}";
    String vfsFilenameWithScheme = "hdfs://" + vfsFilename;

    boolean testVfsFilename = KettleVFS.hasSchemePattern( vfsFilename, PROVIDER_PATTERN_SCHEME );
    assertFalse( testVfsFilename );

    boolean testVfsFilenameWithScheme = KettleVFS.hasSchemePattern( vfsFilenameWithScheme, PROVIDER_PATTERN_SCHEME );
    assertTrue( testVfsFilenameWithScheme );

  }

  @Test
  public void testNormalizeFilePath_NullOrEmpty() {
    assertNull( KettleVFS.normalizeFilePath( null ) );
    assertEquals( "", KettleVFS.normalizeFilePath( "" ) );
    assertEquals( "   ", KettleVFS.normalizeFilePath( "   " ) );
  }

  @Test
  public void testNormalizeFilePath_WithScheme() {
    // Paths with schemes should be returned as-is
    String hdfsPath = "hdfs://namenode:8020/user/data/file.txt";
    assertEquals( hdfsPath, KettleVFS.normalizeFilePath( hdfsPath ) );

    String s3Path = "s3://bucket/folder/file.txt";
    assertEquals( s3Path, KettleVFS.normalizeFilePath( s3Path ) );

    // file:// paths should be preserved
    String filePath = "file:///tmp/test.ktr";
    assertEquals( filePath, KettleVFS.normalizeFilePath( filePath ) );

    // file:// paths with URL-encoded characters should be preserved
    String encodedFilePath = "file:///tmp/my%20folder/test.ktr";
    assertEquals( encodedFilePath, KettleVFS.normalizeFilePath( encodedFilePath ) );
  }

  @Test
  public void testNormalizeFilePath_WithVariables() {
    // Paths with unresolved variables should be returned as-is
    String pathWithVar = "${Internal.Entry.Current.Directory}/Output.ktr";
    assertEquals( pathWithVar, KettleVFS.normalizeFilePath( pathWithVar ) );
  }

  @Test
  public void testNormalizeFilePath_LocalPathGetsFileScheme() {
    // Test that local paths get file:// prefix
    String localPath = "/tmp/test/file.ktr";
    String result = KettleVFS.normalizeFilePath( localPath );
    assertTrue( result.startsWith( "file://" ) );
    assertTrue( result.endsWith( "file.ktr" ) );
  }

  @Test
  public void testNormalizeFilePath_WindowsAndRelativeLocalPaths() {
    String windowsPath = "C:\\tmp\\test\\file.ktr";
    String windowsResult = KettleVFS.normalizeFilePath( windowsPath );
    assertTrue( windowsResult.startsWith( "file://" ) );
    assertTrue( windowsResult.endsWith( "file.ktr" ) );

    String relativePath = "relative/path/file.ktr";
    String relativeResult = KettleVFS.normalizeFilePath( relativePath );
    assertTrue( relativeResult.startsWith( "file://" ) );
    assertTrue( relativeResult.endsWith( "file.ktr" ) );
  }

  /**
   * SFTP options must store the Bowl under the generic FileSystem key (matching VFSHelper), not SftpFileSystem.
   */
  @Test
  public void sftpOptionsUseGenericBowlKey() throws Exception {
    Bowl bowl = DefaultBowl.getInstance();
    IKettleVFS vfs = KettleVFS.getInstance( bowl );

    FileSystemOptions opts =
      vfs.getFileSystemOptions( "sftp", "sftp://example.com/path", new Variables(), new FileSystemOptions() );

    assertSame( bowl, KettleGenericFileSystemConfigBuilder.getInstance().getBowl( opts ) );
  }

}
