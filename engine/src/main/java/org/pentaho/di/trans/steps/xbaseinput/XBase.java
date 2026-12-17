/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 by Hitachi Vantara, LLC : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2028-08-13
 ******************************************************************************/


package org.pentaho.di.trans.steps.xbaseinput;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import org.pentaho.di.core.Const;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.logging.LogChannelInterface;
import org.pentaho.di.core.row.RowDataUtil;
import org.pentaho.di.core.row.RowMeta;
import org.pentaho.di.core.row.RowMetaInterface;
import org.pentaho.di.core.row.ValueMetaInterface;
import org.pentaho.di.core.row.value.ValueMetaBoolean;
import org.pentaho.di.core.row.value.ValueMetaDate;
import org.pentaho.di.core.row.value.ValueMetaNumber;
import org.pentaho.di.core.row.value.ValueMetaString;

import com.linuxense.javadbf.DBFDataType;
import com.linuxense.javadbf.DBFException;
import com.linuxense.javadbf.DBFField;
import com.linuxense.javadbf.DBFReader;

/**
 * Handles file reading from XBase (DBF) type of files.
 *
 * @author Matt
 * @since 12-08-2004
 *
 */

public class XBase {
  private LogChannelInterface log;

  private String dbfFile;
  private DBFReader reader;
  private InputStream inputstream;
  private boolean error;
  private DBFDataType[] datatype;

  public XBase( LogChannelInterface log, String file_dbf ) {
    this.log = log;
    this.dbfFile = file_dbf;
    error = false;
    reader = null;
    inputstream = null;
  }

  public XBase( LogChannelInterface log, InputStream inputStream ) {
    this.log = log;
    this.dbfFile = null;
    this.error = false;
    this.reader = null;
    this.inputstream = inputStream;
  }

  public void open() throws KettleException {
    // keeping old default from previous version
    open( StandardCharsets.ISO_8859_1 );
  }

  public void open( Charset charset ) throws KettleException {
    try {
      if ( inputstream == null ) {
        inputstream = new FileInputStream( dbfFile );
      }
      reader = new DBFReader( inputstream, charset );
    } catch ( DBFException e ) {
      throw new KettleException( "Error opening DBF metadata", e );
    } catch ( IOException e ) {
      throw new KettleException( "Error reading DBF file", e );
    }
  }

  public RowMetaInterface getFields() throws KettleException {
    String debug = "get fields from XBase file";
    RowMetaInterface row = new RowMeta();

    try {
      debug = "allocate data types";
      datatype = new DBFDataType[reader.getFieldCount()];

      for ( int i = 0; i < reader.getFieldCount(); i++ ) {
        if ( log.isDebug() ) {
          debug = "get field #" + i;
        }

        DBFField field = reader.getField( i );
        ValueMetaInterface value = null;

        datatype[i] = field.getType();
        switch ( datatype[i] ) {
          case MEMO:
          case CHARACTER:
            if ( datatype[i] == DBFDataType.MEMO && log != null && log.isDebug() ) {
              log.logDebug( "Field #" + i + " is a memo-field! (" + field.getName() + ")" );
            }
            debug = "character field";
            value = new ValueMetaString( field.getName() );
            value.setLength( field.getLength() );
            break;
          case LONG:
          case NUMERIC:
          case FLOATING_POINT:
          case DOUBLE:
            debug = "Number field";
            value = new ValueMetaNumber( field.getName() );
            value.setLength( field.getLength(), field.getDecimalCount() );
            break;
          case LOGICAL:
            debug = "Logical field";
            value = new ValueMetaBoolean( field.getName() );
            value.setLength( -1, -1 );
            break;
          case DATE:
          case TIMESTAMP:
          case TIMESTAMP_DBASE7:
            debug = "Date field";
            value = new ValueMetaDate( field.getName() );
            value.setLength( -1, -1 );
            break;
          default:
            if ( log != null && log.isDebug() ) {
              log.logDebug( "Unknown Datatype" + datatype[i] );
            }
            break;
        }

        if ( value != null ) {
          row.addValueMeta( value );
        }
      }
    } catch ( Exception e ) {
      throw new KettleException( "Error reading DBF metadata (in part " + debug + ")", e );
    }

    return row;
  }

  public Object[] getRow( RowMetaInterface fields ) throws KettleException {
    return getRow( RowDataUtil.allocateRowData( fields.size() ) );
  }

  public Object[] getRow( Object[] r ) throws KettleException {
    try {
      Object[] rowobj = reader.nextRecord();
      if ( rowobj == null ) {
        return null;
      }

      int outIdx = 0;
      for ( int i = 0; i < reader.getFieldCount(); i++ ) {
        switch ( datatype[i] ) {
          case CHARACTER:
            r[outIdx++] = Const.rtrim( (String) rowobj[i] );
            break;
          case LONG:
          case NUMERIC:
          case FLOATING_POINT:
          case DOUBLE:
            // javadbf returns BigDecimal for these; we keep converting to Double (ValueMetaNumber)
            // rather than switching to ValueMetaBigNumber for backward compatibility.
            r[outIdx++] = rowobj[i] != null ? ( (Number) rowobj[i] ).doubleValue() : null;
            break;
          case MEMO:
          case LOGICAL:
          case DATE:
          case TIMESTAMP:
          case TIMESTAMP_DBASE7:
            r[outIdx++] = rowobj[i];
            break;
          default:
            break;
        }
      }
    } catch ( DBFException e ) {
      log.logError( "Unable to read row : " + e.toString() );
      error = true;
      throw new KettleException( "Unable to read row from XBase file", e );
    } catch ( Exception e ) {
      log.logError( "Unexpected error while reading row: " + e.toString() );
      error = true;
      throw new KettleException( "Unable to read row from XBase file", e );
    }

    return r;
  }

  public boolean close() {
    boolean retval = false;
    try {
      if ( inputstream != null ) {
        inputstream.close();
      }

      retval = true;
    } catch ( IOException e ) {
      log.logError( "Couldn't close file [" + dbfFile + "] : " + e.toString() );
      error = true;
    }

    return retval;
  }

  public boolean hasError() {
    return error;
  }

  @Override
  public String toString() {
    if ( dbfFile != null ) {
      return dbfFile;
    } else {
      return getClass().getName();
    }
  }

  /**
   * @return the dbfFile
   */
  public String getDbfFile() {
    return dbfFile;
  }

  /**
   * @param dbfFile
   *          the dbfFile to set
   */
  public void setDbfFile( String dbfFile ) {
    this.dbfFile = dbfFile;
  }

  /**
   * @return the reader
   */
  public DBFReader getReader() {
    return reader;
  }
}
