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

package org.pentaho.di.trans.steps.logtableinput;

import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Date;

import org.pentaho.di.core.database.Database;
import org.pentaho.di.core.database.DatabaseMeta;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.exception.KettleStepException;
import org.pentaho.di.core.row.RowDataUtil;
import org.pentaho.di.core.row.RowMeta;
import org.pentaho.di.core.row.RowMetaInterface;
import org.pentaho.di.core.row.ValueMetaInterface;
import org.pentaho.di.core.row.value.ValueMetaDate;
import org.pentaho.di.core.util.Utils;
import org.pentaho.di.i18n.BaseMessages;
import org.pentaho.di.trans.Trans;
import org.pentaho.di.trans.TransMeta;
import org.pentaho.di.trans.step.BaseStep;
import org.pentaho.di.trans.step.StepDataInterface;
import org.pentaho.di.trans.step.StepInterface;
import org.pentaho.di.trans.step.StepMeta;
import org.pentaho.di.trans.step.StepMetaInterface;

/**
 * For every input row, queries the described table and emits one row per table row whose filter column is newer
 * than the input row's last run date. Output rows are the input row plus the configured columns. A null last run
 * date reads the whole table. Rows whose object type differs from the primary one use the alternate columns.
 */
public class LogTableInput extends BaseStep implements StepInterface {
  private static Class<?> PKG = LogTableInputMeta.class; // for i18n purposes, needed by Translator2!!

  private static final String ERROR_CODE = "LTI001";
  private LogTableInputMeta meta;
  private LogTableInputData data;

  public LogTableInput( StepMeta stepMeta, StepDataInterface stepDataInterface, int copyNr, TransMeta transMeta,
    Trans trans ) {
    super( stepMeta, stepDataInterface, copyNr, transMeta, trans );
  }

  @Override
  public boolean processRow( StepMetaInterface smi, StepDataInterface sdi ) throws KettleException {
    meta = (LogTableInputMeta) smi;
    data = (LogTableInputData) sdi;

    Object[] r = getRow();
    if ( r == null ) {
      setOutputDone();
      return false;
    }

    if ( first ) {
      first = false;
      data.outputRowMeta = getInputRowMeta().clone();
      meta.getFields( getTransMeta().getBowl(), data.outputRowMeta, getStepname(), null, null, this, repository,
        metaStore );
      data.inputSize = getInputRowMeta().size();
      data.connectionIndex = indexOf( meta.getConnectionField(), true );
      data.tableIndex = indexOf( meta.getTableField(), true );
      data.objectTypeIndex = indexOf( meta.getObjectTypeField(), false );
      data.schemaIndex = indexOf( meta.getSchemaField(), false );
      data.lastRunDateIndex = indexOf( meta.getLastRunDateField(), false );
      data.activeColumns = new ArrayList<>();
      for ( int i = 0; i < meta.getFieldNames().length; i++ ) {
        if ( meta.isActive( i ) ) {
          data.activeColumns.add( i );
        }
      }
      if ( data.activeColumns.isEmpty() ) {
        throw new KettleStepException( BaseMessages.getString( PKG, "LogTableInput.Error.NoColumns" ) );
      }
    }

    String connectionName = null;
    String tableName = null;
    try {
      RowMetaInterface inRowMeta = getInputRowMeta();
      connectionName = environmentSubstitute( inRowMeta.getString( r, data.connectionIndex ) );
      tableName = environmentSubstitute( inRowMeta.getString( r, data.tableIndex ) );
      String schemaName = data.schemaIndex < 0 ? null : environmentSubstitute( inRowMeta.getString( r, data.schemaIndex ) );
      String objectType = inRowMeta.getString( r, data.objectTypeIndex );
      Date lastRunDate = data.lastRunDateIndex < 0 ? null : inRowMeta.getDate( r, data.lastRunDateIndex );

      if ( Utils.isEmpty( connectionName ) ) {
        throw new KettleStepException( BaseMessages.getString( PKG, "LogTableInput.Error.NoConnectionName" ) );
      }
      if ( Utils.isEmpty( tableName ) ) {
        throw new KettleStepException( BaseMessages.getString( PKG, "LogTableInput.Error.NoTableName" ) );
      }

      boolean useAlternate = data.objectTypeIndex >= 0 && !Utils.isEmpty( objectType )
        && !primaryObjectType().equalsIgnoreCase( objectType );
      readTable( r, getDatabase( connectionName ), schemaName, tableName, useAlternate, lastRunDate );
    } catch ( KettleException e ) {
      if ( getStepMeta().isDoingErrorHandling() ) {
        putError( getInputRowMeta(), r, 1, e.getMessage(), null, ERROR_CODE );
      } else if ( meta.isSkipRowsWithErrors() ) {
        logError( BaseMessages.getString( PKG, "LogTableInput.Error.ReadingLogTable", tableName, connectionName,
          e.getMessage() ) );
      } else {
        throw new KettleStepException( BaseMessages.getString( PKG, "LogTableInput.Error.ReadingLogTable",
          tableName, connectionName, e.getMessage() ), e );
      }
    }
    return true;
  }

  private String primaryObjectType() {
    return Utils.isEmpty( meta.getPrimaryObjectType() ) ? LogTableInputMeta.DEFAULT_PRIMARY_OBJECT_TYPE
      : meta.getPrimaryObjectType();
  }

  private int indexOf( String fieldName, boolean required ) throws KettleStepException {
    if ( Utils.isEmpty( fieldName ) ) {
      if ( required ) {
        throw new KettleStepException( BaseMessages.getString( PKG, "LogTableInput.Error.FieldNotFound", "" ) );
      }
      return -1;
    }
    int idx = getInputRowMeta().indexOfValue( fieldName );
    if ( idx < 0 ) {
      throw new KettleStepException( BaseMessages.getString( PKG, "LogTableInput.Error.FieldNotFound", fieldName ) );
    }
    return idx;
  }

  private Database getDatabase( String connectionName ) throws KettleException {
    String key = connectionName.toLowerCase();
    Database db = data.databases.get( key );
    if ( db == null ) {
      DatabaseMeta dbMeta = getTransMeta().findDatabase( connectionName );
      if ( dbMeta == null ) {
        throw new KettleStepException( BaseMessages.getString( PKG, "LogTableInput.Error.ConnectionNotFound",
          connectionName ) );
      }
      db = new Database( this, dbMeta );
      db.shareVariablesWith( this );
      if ( getTransMeta().isUsingUniqueConnections() ) {
        synchronized ( getTrans() ) {
          db.connect( getTrans().getTransactionId(), getPartitionID() );
        }
      } else {
        db.connect( getPartitionID() );
      }
      db.setAutoCommit();
      data.databases.put( key, db );
      if ( isDetailed() ) {
        logDetailed( BaseMessages.getString( PKG, "LogTableInput.Log.Connected", connectionName ) );
      }
    }
    return db;
  }

  private void readTable( Object[] inputRow, Database db, String schemaName, String tableName,
    boolean useAlternate, Date lastRunDate ) throws KettleException {
    boolean filter = lastRunDate != null && !Utils.isEmpty( meta.getFilterColumn() );
    String sql = buildSql( db.getDatabaseMeta(), schemaName, tableName, selectedColumns( useAlternate ),
      filter ? meta.getFilterColumn() : null );

    RowMetaInterface params = null;
    Object[] paramData = null;
    if ( filter ) {
      params = new RowMeta();
      params.addValueMeta( new ValueMetaDate( "last_run_date" ) );
      paramData = new Object[] { lastRunDate };
    }

    ResultSet rs = db.openQuery( sql, params, paramData, ResultSet.FETCH_FORWARD, false );
    try {
      Object[] dbRow;
      while ( ( dbRow = db.getRow( rs ) ) != null && !isStopped() ) {
        incrementLinesInput();
        Object[] out = RowDataUtil.createResizedCopy( inputRow, data.outputRowMeta.size() );
        RowMetaInterface dbRowMeta = db.getReturnRowMeta();
        for ( int i = 0; i < data.activeColumns.size(); i++ ) {
          ValueMetaInterface target = data.outputRowMeta.getValueMeta( data.inputSize + i );
          out[data.inputSize + i] = target.convertData( dbRowMeta.getValueMeta( i ), dbRow[i] );
        }
        putRow( data.outputRowMeta, out );
      }
    } finally {
      db.closeQuery( rs );
    }
  }

  private String[] selectedColumns( boolean useAlternate ) {
    String[] columns = new String[data.activeColumns.size()];
    for ( int i = 0; i < columns.length; i++ ) {
      int idx = data.activeColumns.get( i );
      String alternate = meta.getAlternateColumns()[idx];
      columns[i] = useAlternate && !Utils.isEmpty( alternate ) ? alternate : meta.getSourceColumns()[idx];
    }
    return columns;
  }

  /** Columns are selected in grid order so results are read by position. A null filter column means no WHERE. */
  static String buildSql( DatabaseMeta dbMeta, String schemaName, String tableName, String[] columns,
    String filterColumn ) {
    StringBuilder sql = new StringBuilder( "SELECT " );
    for ( int i = 0; i < columns.length; i++ ) {
      sql.append( i == 0 ? "" : ", " ).append( dbMeta.quoteField( columns[i] ) );
    }
    sql.append( " FROM " ).append( dbMeta.getQuotedSchemaTableCombination( schemaName, tableName ) );
    if ( filterColumn != null ) {
      sql.append( " WHERE " ).append( dbMeta.quoteField( filterColumn ) ).append( " > ?" );
    }
    return sql.toString();
  }

  @Override
  public void dispose( StepMetaInterface smi, StepDataInterface sdi ) {
    data = (LogTableInputData) sdi;
    for ( Database db : data.databases.values() ) {
      db.disconnect();
    }
    data.databases.clear();
    super.dispose( smi, sdi );
  }
}
