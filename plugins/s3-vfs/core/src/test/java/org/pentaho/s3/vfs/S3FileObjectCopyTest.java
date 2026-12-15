/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.s3.vfs;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import java.util.List;
import java.util.concurrent.CancellationException;

import org.apache.commons.vfs2.FileObject;
import org.apache.commons.vfs2.FileSelector;
import org.apache.commons.vfs2.FileSystemException;
import org.apache.commons.vfs2.FileSystemOptions;
import org.apache.commons.vfs2.FileType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.di.connections.vfs.provider.ConnectionFileObject;
import org.pentaho.di.core.vfs.CancelMonitor;
import org.pentaho.di.core.vfs.CancellableFileCopy;
import org.pentaho.s3.vfs.S3FileSystem.S3Transfer;

class S3FileObjectCopyTest {
  private S3FileSystem fileSystem;
  private S3FileObject source;
  private S3FileObject destination;
  private FileSelector selector;

  @BeforeEach
  void setUp() throws Exception {
    S3FileName name = new S3FileName( "s3", "bucket", "/bucket/key", FileType.FILE );
    fileSystem = spy( new S3FileSystem( name, new FileSystemOptions() ) );
    doNothing().when( fileSystem ).copy( any(), any(), any() );
    doNothing().when( fileSystem ).upload( any(), any() );
    source = mock( S3FileObject.class );
    selector = mock( FileSelector.class );
    destination = spy( new S3FileObject( name, fileSystem ) );
    doReturn( FileType.FILE ).when( destination ).getType();
    selectSource( source );
  }

  @Test
  void explicitCancellationReachesServerSideCopy() throws Exception {
    CancelMonitor cancellation = () -> false;

    CancellableFileCopy.copyFrom( destination, source, selector, cancellation );

    verify( fileSystem ).copy( source, destination, cancellation );
    verify( fileSystem, never() ).upload( any(), any() );
  }

  @Test
  void ordinaryCopyDoesNotReadCancellationFromSelector() throws Exception {
    FileSelector selectionOnly = mock( FileSelector.class, withSettings().extraInterfaces( CancelMonitor.class ) );
    when( ( (CancelMonitor) selectionOnly ).isCanceled() ).thenReturn( true );

    destination.copyFrom( source, selectionOnly );

    verify( fileSystem ).copy( source, destination, null );
    verify( (CancelMonitor) selectionOnly, never() ).isCanceled();
  }

  @Test
  void stoppedCopyDoesNotStartSelectionCopyOrUpload() throws Exception {
    CancelMonitor cancellation = () -> true;

    assertThrows( S3Transfer.CancelledException.class,
      () -> CancellableFileCopy.copyFrom( destination, source, selector, cancellation ) );

    verify( source, never() ).findFiles( any(), anyBoolean(), anyList() );
    verify( fileSystem, never() ).copy( any(), any(), any() );
    verify( fileSystem, never() ).upload( any(), any() );
  }

  @Test
  void wrappedS3SourceStillUsesServerSideCopy() throws Exception {
    ConnectionFileObject wrappedSource = mock( ConnectionFileObject.class );
    when( wrappedSource.getResolvedFileObject() ).thenReturn( source );
    selectSource( wrappedSource );
    CancelMonitor cancellation = () -> false;

    CancellableFileCopy.copyFrom( destination, wrappedSource, selector, cancellation );

    verify( fileSystem ).copy( source, destination, cancellation );
    verify( fileSystem, never() ).upload( any(), any() );
  }

  @Test
  void nonS3SourceKeepsUploadBehavior() throws Exception {
    FileObject localSource = mock( FileObject.class );
    selectSource( localSource );

    CancellableFileCopy.copyFrom( destination, localSource, selector, () -> false );

    verify( fileSystem ).upload( localSource, destination );
    verify( fileSystem, never() ).copy( any(), any(), any() );
  }

  @Test
  void cancellationDoesNotFallBackToUpload() throws Exception {
    CancelMonitor cancellation = () -> false;
    S3Transfer.CancelledException failure = new S3Transfer.CancelledException( new CancellationException() );
    doThrow( failure ).when( fileSystem ).copy( source, destination, cancellation );

    assertThrows( S3Transfer.CancelledException.class,
      () -> CancellableFileCopy.copyFrom( destination, source, selector, cancellation ) );

    verify( fileSystem, never() ).upload( any(), any() );
  }

  @Test
  void genuineCopyFailureKeepsUploadFallback() throws Exception {
    CancelMonitor cancellation = () -> false;
    doThrow( new FileSystemException( "Copy failed" ) ).when( fileSystem ).copy( source, destination, cancellation );

    CancellableFileCopy.copyFrom( destination, source, selector, cancellation );

    verify( fileSystem ).upload( source, destination );
  }

  private void selectSource( FileObject file ) throws Exception {
    when( file.exists() ).thenReturn( true );
    when( file.getType() ).thenReturn( FileType.FILE );
    doAnswer( invocation -> {
      List<FileObject> files = invocation.getArgument( 2 );
      files.add( file );
      return null;
    } ).when( file ).findFiles( any( FileSelector.class ), anyBoolean(), anyList() );
  }
}