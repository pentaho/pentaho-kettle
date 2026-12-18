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

package org.pentaho.di.trans.steps.autodoc;

import org.pentaho.di.core.logging.LogTableInterface;
import org.pentaho.di.core.util.Utils;
import org.pentaho.di.core.variables.VariableSpace;
import org.pentaho.di.job.JobMeta;
import org.pentaho.di.trans.TransMeta;

/**
 * Extracts connection/schema/table of each logging table, plus the object revision, from a loaded
 * {@link TransMeta} or {@link JobMeta}. Values are variable-substituted using the object's own variable space and are
 * null when not defined, so callers can apply their own fallbacks. Parameter defaults are activated first, as they are
 * when the object is run.
 */
public final class LoggingDetails {

  public static final String[] FIELD_NAMES = {
    "tableConnectionName", "tableName", "schemaName",
    "stepTableConnectionName", "stepTableName", "stepSchemaName",
    "perfTableConnectionName", "perfTableName", "perfSchemaName",
    "objectRevisionName" };

  private LoggingDetails() {}

  public static Object[] extract( Object meta ) {
    Object[] result = new Object[ FIELD_NAMES.length ];
    
    if ( meta instanceof TransMeta ) {
      TransMeta transMeta = (TransMeta) meta;
      transMeta.activateParameters();
      
      fill( result, 0, transMeta.getTransLogTable(), transMeta );
      fill( result, 3, transMeta.getStepLogTable(), transMeta );
      fill( result, 6, transMeta.getPerformanceLogTable(), transMeta );
      
      result[ 9 ] = transMeta.getObjectRevision() == null ? null : transMeta.getObjectRevision().getName();
    } else if ( meta instanceof JobMeta ) {
      JobMeta jobMeta = (JobMeta) meta;
      jobMeta.activateParameters();
      
      fill( result, 0, jobMeta.getJobLogTable(), jobMeta );
      fill( result, 3, jobMeta.getJobEntryLogTable(), jobMeta );
      
      result[ 9 ] = jobMeta.getObjectRevision() == null ? null : jobMeta.getObjectRevision().getName();
    }
    
    return result;
  }

  private static void fill( Object[] result, int offset, LogTableInterface table, VariableSpace space ) {
    if ( table == null ) {
      return;
    }
    
    result[ offset ] = substituted( table.getConnectionName(), space );
    result[ offset + 1 ] = substituted( table.getTableName(), space );
    result[ offset + 2 ] = substituted( table.getSchemaName(), space );
  }

  private static String substituted( String value, VariableSpace space ) {
    return Utils.isEmpty( value ) ? null : space.environmentSubstitute( value );
  }
}
