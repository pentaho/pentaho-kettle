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

/**
 * Reports cancellation requested by the caller of a VFS copy operation.
 * Providers may consult this monitor while a copy is in progress.
 */
@FunctionalInterface
public interface CancelMonitor {
  /**
   * @return {@code true} when cancellation of the copy has been requested
   */
  boolean isCanceled();
}