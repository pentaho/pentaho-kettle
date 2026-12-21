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

package org.pentaho.di.core.vfs;

import org.apache.commons.vfs2.FileObject;
import org.apache.commons.vfs2.FileSelector;
import org.apache.commons.vfs2.FileSystemException;

/**
 * Optional capability for destination file objects supporting copy cancellation.
 * Selection and cancellation are independent: the selector only determines which files to copy.
 */
public interface CancellableFileCopy {
  /**
   * Copies selected files, observing cancellation where supported by the provider.
   *
   * @param source the source file or folder
   * @param selector determines which files to copy
   * @param cancellation the caller's cancellation monitor, or {@code null} for ordinary copying
   * @throws FileSystemException if copying fails or is cancelled
   */
  void copyFrom( FileObject source, FileSelector selector, CancelMonitor cancellation ) throws FileSystemException;

  /**
   * Uses cancellable copying when available, otherwise preserves the destination's ordinary VFS copy behavior.
   * Providers without this capability do not observe the cancellation monitor.
   *
   * @param destination the destination file or folder
   * @param source the source file or folder
   * @param selector determines which files to copy
   * @param cancellation the caller's cancellation monitor, or {@code null} for ordinary copying
   * @throws FileSystemException if copying fails or is cancelled
   */
  static void copyFrom( FileObject destination, FileObject source, FileSelector selector, CancelMonitor cancellation )
    throws FileSystemException {
    if ( destination instanceof CancellableFileCopy ) {
      ( (CancellableFileCopy) destination ).copyFrom( source, selector, cancellation );
    } else {
      destination.copyFrom( source, selector );
    }
  }
}