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


package org.pentaho.di.job.entries.copyfiles;

import org.apache.commons.vfs2.FileName;
import org.apache.commons.vfs2.FileObject;
import org.apache.commons.vfs2.FileSelector;
import org.apache.commons.vfs2.FileSystemException;
import org.apache.commons.vfs2.FileType;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.mockito.MockedStatic;
import org.mockito.stubbing.Answer;
import org.pentaho.di.core.bowl.DefaultBowl;
import org.pentaho.di.core.Result;
import org.pentaho.di.core.RowMetaAndData;
import org.pentaho.di.core.database.DatabaseMeta;
import org.pentaho.di.core.logging.KettleLogStore;
import org.pentaho.di.core.logging.LogLevel;
import org.pentaho.di.core.row.value.ValueMetaString;
import org.pentaho.di.core.vfs.CancelMonitor;
import org.pentaho.di.core.vfs.CancellableFileCopy;
import org.pentaho.di.core.vfs.IKettleVFS;
import org.pentaho.di.core.vfs.KettleVFS;
import org.pentaho.di.core.xml.XMLHandler;
import org.pentaho.di.job.Job;
import org.pentaho.di.job.JobMeta;
import org.pentaho.di.trans.steps.named.cluster.NamedClusterEmbedManager;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.contains;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

public class JobEntryCopyFilesTest {
  private JobEntryCopyFiles entry;
  private NamedClusterEmbedManager mockNamedClusterEmbedManager;

  private final String EMPTY = "";

  private final String REGEX_URL_PASSWORD = ":[^:@/]+@";

  @BeforeClass
  public static void setUpBeforeClass() throws Exception {
    KettleLogStore.init();
  }

  @Before
  public void setUp() {
    entry = new JobEntryCopyFiles();
    Job parentJob = new Job();
    entry.setParentJob( parentJob );
    JobMeta mockJobMeta = mock( JobMeta.class );
    when( mockJobMeta.getBowl() ).thenReturn( DefaultBowl.getInstance() );
    mockNamedClusterEmbedManager = mock( NamedClusterEmbedManager.class );
    when( mockJobMeta.getNamedClusterEmbedManager() ).thenReturn( mockNamedClusterEmbedManager );
    entry.setParentJobMeta( mockJobMeta );
    entry = spy( entry );
  }

  @Test
  public void fileNotCopied() throws Exception {
    entry.source_filefolder = new String[] { EMPTY };
    entry.destination_filefolder = new String[] { EMPTY };
    entry.wildcard = new String[] { EMPTY };

    entry.execute( new Result(), 0 );

    verify( entry, never() ).processFileFolder( anyString(), anyString(),
        anyString(), any( Job.class ), any( Result.class ) );
  }

  @Test
  public void fileCopied() throws Exception {
    String srcPath = "path/to/file";
    String destPath = "path/to/dir";

    entry.source_filefolder = new String[] { srcPath };
    entry.destination_filefolder = new String[] { destPath };
    entry.wildcard = new String[] { EMPTY };

    Result result = entry.execute( new Result(), 0 );

    verify( entry ).processFileFolder( anyString(), anyString(),
        anyString(), any( Job.class ), any( Result.class ) );
    verify( entry, atLeast( 1 ) ).preprocessfilefilder( any( String[].class ) );
    assertFalse( result.getResult() );
    assertEquals( 1, result.getNrErrors() );
  }

  @Test
  public void filesCopied() throws Exception {
    String[] srcPath = new String[] { "path1", "path2", "path3" };
    String[] destPath = new String[] { "dest1", "dest2", "dest3" };

    entry.source_filefolder = srcPath;
    entry.destination_filefolder = destPath;
    entry.wildcard = new String[] { EMPTY, EMPTY, EMPTY };

    Result result = entry.execute( new Result(), 0 );

    verify( entry, times( srcPath.length ) ).processFileFolder( anyString(), anyString(),
        anyString(), any( Job.class ), any( Result.class ) );
    assertFalse( result.getResult() );
    assertEquals( 3, result.getNrErrors() );
  }

  @Test
  public void stoppedBeforeExecution() throws Exception {
    Job parentJob = configureCopyRows();
    when( parentJob.isStopped() ).thenReturn( true );
    Result previousResult = new Result();
    previousResult.setResult( true );
    previousResult.setNrErrors( 7 );

    Result result = entry.execute( previousResult, 0 );

    assertStopped( result, 0 );
    verify( entry, never() ).processFileFolder( anyString(), anyString(), anyString(), any( Job.class ),
      any( Result.class ) );
    verify( mockNamedClusterEmbedManager, never() ).passEmbeddedMetastoreKey( any(), any() );
  }

  @Test
  public void stoppedDuringSuccessfulCopy() throws Exception {
    assertStoppedDuringCopy( true, false );
  }

  @Test
  public void stoppedDuringFailedCopy() throws Exception {
    assertStoppedDuringCopy( false, false );
  }

  @Test
  public void stoppedDuringPreviousResultCopy() throws Exception {
    assertStoppedDuringCopy( true, true );
  }

  @Test
  public void stoppedDuringFailedPreviousResultCopy() throws Exception {
    assertStoppedDuringCopy( false, true );
  }

  @Test
  public void stoppedCopyPreservesEarlierErrors() throws Exception {
    Job parentJob = configureCopyRows();
    doReturn( false ).when( entry ).processFileFolder( eq( "source1" ), anyString(), anyString(), eq( parentJob ),
      any( Result.class ) );
    doAnswer( invocation -> {
      when( parentJob.isStopped() ).thenReturn( true );
      return false;
    } ).when( entry ).processFileFolder( eq( "source2" ), anyString(), anyString(), eq( parentJob ),
      any( Result.class ) );

    Result result = entry.execute( new Result(), 0 );

    assertStopped( result, 1 );
    verify( entry, times( 2 ) ).processFileFolder( anyString(), anyString(), anyString(), eq( parentJob ),
      any( Result.class ) );
    verify( entry, never() ).processFileFolder( eq( "source3" ), anyString(), anyString(), eq( parentJob ),
      any( Result.class ) );
  }

  @Test
  public void folderCopyCancellationSkipsPostCopyActions() throws Exception {
    assertCopyCancellation( FileType.FOLDER, false, null );
  }

  @Test
  public void oneFileCopyCancellationSkipsPostCopyActions() throws Exception {
    assertCopyCancellation( FileType.FILE, false, null );
  }

  @Test
  public void oneToOneCopyCancellationSkipsPostCopyActions() throws Exception {
    assertCopyCancellation( FileType.FILE, true, null );
  }

  @Test
  public void cancelledCopyExceptionIsNotReportedAsFailure() throws Exception {
    assertCopyCancellation( FileType.FOLDER, false, new FileSystemException( "Copy cancelled" ) );
  }

  @Test
  public void concurrentCopyFailureIsLoggedAtDebugAfterStop() throws Exception {
    assertCopyCancellation( FileType.FOLDER, false, new IllegalStateException( "Copy failed during Stop" ) );
  }

  @Test
  public void ordinaryVfsCopyKeepsTwoArgumentCall() throws Exception {
    assertCopyCancellation( FileType.FOLDER, false, null, false );
  }

  private Job configureCopyRows() {
    Job parentJob = mock( Job.class );
    when( parentJob.getLogLevel() ).thenReturn( LogLevel.BASIC );
    entry.setParentJob( parentJob );
    entry.source_filefolder = new String[] { "source1", "source2", "source3" };
    entry.destination_filefolder = new String[] { "destination1", "destination2", "destination3" };
    entry.wildcard = new String[] { EMPTY, EMPTY, EMPTY };
    return parentJob;
  }

  private void assertStoppedDuringCopy( boolean copyResult, boolean fromPrevious ) throws Exception {
    Job parentJob = configureCopyRows();
    Result previousResult = new Result();
    if ( fromPrevious ) {
      entry.setArgFromPrevious( true );
      ArrayList<RowMetaAndData> rows = new ArrayList<>();
      for ( int i = 0; i < entry.source_filefolder.length; i++ ) {
        RowMetaAndData row = new RowMetaAndData();
        row.addValue( new ValueMetaString( "source" ), entry.source_filefolder[i] );
        row.addValue( new ValueMetaString( "destination" ), entry.destination_filefolder[i] );
        row.addValue( new ValueMetaString( "wildcard" ), EMPTY );
        rows.add( row );
      }
      previousResult.setRows( rows );
    }
    doAnswer( invocation -> {
      when( parentJob.isStopped() ).thenReturn( true );
      return copyResult;
    } ).when( entry ).processFileFolder( anyString(), anyString(), anyString(), eq( parentJob ),
      any( Result.class ) );

    Result result = entry.execute( previousResult, 0 );

    assertStopped( result, 0 );
    verify( entry ).processFileFolder( "source1", "destination1", EMPTY, parentJob, result );
    verify( entry, times( 1 ) ).processFileFolder( anyString(), anyString(), anyString(), eq( parentJob ),
      any( Result.class ) );
  }

  private void assertCopyCancellation( FileType sourceType, boolean destinationIsFile, Exception failure )
    throws Exception {
    assertCopyCancellation( sourceType, destinationIsFile, failure, true );
  }

  private void assertCopyCancellation( FileType sourceType, boolean destinationIsFile, Exception failure,
                                       boolean cancellable )
    throws Exception {
    Job parentJob = configureCopyRows();
    doReturn( true ).when( entry ).isDebug();
    entry.setDestinationIsAFile( destinationIsFile );
    entry.setRemoveSourceFiles( true );
    entry.setAddresultfilesname( true );
    entry.setIncludeSubfolders( true );
    FileObject source = mock( FileObject.class );
    FileObject destination = cancellable
      ? mock( FileObject.class, withSettings().extraInterfaces( CancellableFileCopy.class ) )
      : mock( FileObject.class );
    FileObject folder = mock( FileObject.class );
    FileName sourceName = mock( FileName.class );
    when( source.exists() ).thenReturn( true );
    when( source.getType() ).thenReturn( sourceType );
    when( source.getParent() ).thenReturn( folder );
    when( source.getName() ).thenReturn( sourceName );
    when( sourceName.getBaseName() ).thenReturn( "source1" );
    when( destination.exists() ).thenReturn( true );
    when( destination.getType() ).thenReturn( destinationIsFile ? FileType.FILE : FileType.FOLDER );
    when( destination.getParent() ).thenReturn( folder );
    when( folder.exists() ).thenReturn( true );
    IKettleVFS vfs = mock( IKettleVFS.class );
    when( vfs.getFileObject( "source1", entry ) ).thenReturn( source );
    when( vfs.getFileObject( "destination1", entry ) ).thenReturn( destination );
    Answer<Void> copy = invocation -> {
      FileSelector selector = invocation.getArgument( 1 );
      assertFalse( selector instanceof CancelMonitor );
      CancelMonitor cancellation = cancellable ? invocation.getArgument( 2 ) : parentJob::isStopped;
      assertFalse( cancellation.isCanceled() );
      entry.list_files_remove.add( "source1" );
      entry.list_add_result.add( "destination1" );
      when( parentJob.isStopped() ).thenReturn( true );
      assertTrue( cancellation.isCanceled() );
      if ( failure != null ) {
        throw failure;
      }
      return null;
    };
    if ( cancellable ) {
      doAnswer( copy ).when( (CancellableFileCopy) destination )
        .copyFrom( any( FileObject.class ), any( FileSelector.class ), any( CancelMonitor.class ) );
    } else {
      doAnswer( copy ).when( destination ).copyFrom( any( FileObject.class ), any( FileSelector.class ) );
    }

    try ( MockedStatic<KettleVFS> kettleVFS = mockStatic( KettleVFS.class ) ) {
      kettleVFS.when( () -> KettleVFS.getInstance( DefaultBowl.getInstance() ) ).thenReturn( vfs );

      Result result = entry.execute( new Result(), 0 );

      assertStopped( result, 0 );
      assertTrue( result.getResultFiles().isEmpty() );
      if ( cancellable ) {
        verify( (CancellableFileCopy) destination )
          .copyFrom( any( FileObject.class ), any( FileSelector.class ), any( CancelMonitor.class ) );
        verify( destination, never() ).copyFrom( any( FileObject.class ), any( FileSelector.class ) );
      } else {
        verify( destination ).copyFrom( any( FileObject.class ), any( FileSelector.class ) );
      }
      verify( source, never() ).delete();
      verify( destination, never() ).delete();
      verify( vfs, never() ).getFileObject( "source2", entry );
      verify( source ).close();
      verify( destination, atLeast( 1 ) ).close();
      verify( entry, never() ).logError( anyString() );
      verify( entry, never() ).logError( anyString(), any( Throwable.class ) );
      if ( failure != null ) {
        verify( entry ).logDebug( contains( failure.getMessage() ) );
      }
    }
  }

  private void assertStopped( Result result, long errors ) {
    assertTrue( result.isStopped() );
    assertFalse( result.getResult() );
    assertEquals( errors, result.getNrErrors() );
  }

  @Test
  public void saveLoad() throws Exception {
    String[] srcPath = new String[] { "EMPTY_SOURCE_URL-0-" };
    String[] destPath = new String[] { "EMPTY_DEST_URL-0-" };

    entry.source_filefolder = srcPath;
    entry.destination_filefolder = destPath;
    entry.wildcard = new String[] { EMPTY };

    String xml = "<entry>" + entry.getXML() + "</entry>";
    assertTrue( xml.contains( srcPath[0] ) );
    assertTrue( xml.contains( destPath[0] ) );
    JobEntryCopyFiles loadedentry = new JobEntryCopyFiles();
    InputStream is = new ByteArrayInputStream( xml.getBytes() );
    loadedentry.loadXML( XMLHandler.getSubNode(
      XMLHandler.loadXMLFile( is,
        null,
        false,
        false ),
      "entry" ),
      new ArrayList<DatabaseMeta>(),
      null,
      null,
      null );
    assertTrue( loadedentry.destination_filefolder[0].equals( destPath[0] ) );
    assertTrue( loadedentry.source_filefolder[0].equals( srcPath[0] ) );
    verify( mockNamedClusterEmbedManager, times( 2 ) ).registerUrl( anyString() );
  }

  @Test
  public void saveLoadWithPassword() throws Exception {
    String srcPath = "EMPTY_SOURCE_URL-0-hdfs://user321:321fake@foo.bar.com:8020/user/user321";
    String destPath = "EMPTY_DEST_URL-0-hdfs://user123:fake123@foo.bar.com:8020/user/user123";

    // sanity check for password field in URL
    assertTrue( containsPassword( srcPath ) );
    assertTrue( containsPassword( destPath ) );

    entry.source_filefolder = new String[] { srcPath };
    entry.destination_filefolder = new String[] { destPath };
    entry.wildcard = new String[] { EMPTY };

    String xml = "<entry>" + entry.getXML() + "</entry>"; // runs through all the loadURL and saveURL logic
    assertTrue( xml.contains( srcPath ) );
    assertTrue( xml.contains( destPath ) );
    JobEntryCopyFiles loadedentry = new JobEntryCopyFiles();
    InputStream is = new ByteArrayInputStream( xml.getBytes() );
    loadedentry.loadXML( XMLHandler.getSubNode(
        XMLHandler.loadXMLFile( is,
          null,
          false,
          false ),
        "entry" ),
      new ArrayList<DatabaseMeta>(),
      null,
      null,
      null );
    // NOTE: passwords should not be "scrubbed"
    assertEquals( srcPath, loadedentry.source_filefolder[0] );
    assertEquals( destPath, loadedentry.destination_filefolder[0] );
    verify( mockNamedClusterEmbedManager, times( 2 ) ).registerUrl( anyString() );
  }

  /**
   * determiens in a well-defined URL contains a password field delimited by the terminators:
   * <code>:</code> and <code>@</code>.
   * @param url
   * @return true if password present, false otherwise
   */
  protected boolean containsPassword( String url ) {
    return Pattern.compile( REGEX_URL_PASSWORD ).matcher( url ).find();
  }

}
