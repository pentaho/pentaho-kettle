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

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;
import org.pentaho.di.core.KettleEnvironment;
import org.pentaho.di.core.database.DatabaseMeta;
import org.pentaho.di.core.row.RowMeta;
import org.pentaho.di.core.row.RowMetaInterface;
import org.pentaho.di.core.row.ValueMetaInterface;
import org.pentaho.di.core.row.value.ValueMetaFactory;
import org.pentaho.di.core.row.value.ValueMetaString;
import org.pentaho.di.core.xml.XMLHandler;

public class LogTableInputTest {

  @BeforeClass
  public static void init() throws Exception {
    KettleEnvironment.init();
  }

  private static DatabaseMeta mysql() {
    DatabaseMeta meta = new DatabaseMeta();
    meta.setDatabaseType( "MYSQL" );
    return meta;
  }

  @Test
  public void xmlRoundTrip() throws Exception {
    LogTableInputMeta meta = new LogTableInputMeta();
    meta.setConnectionField( "c" );
    meta.setSchemaField( "s" );
    meta.setTableField( "t" );
    meta.setObjectTypeField( "o" );
    meta.setLastRunDateField( "d" );
    meta.setSkipRowsWithErrors( true );
    LogTableDefaults.TRANSFORMATION_AND_JOB.applyTo( meta );

    LogTableInputMeta copy = new LogTableInputMeta();
    copy.loadXML( XMLHandler.getSubNode( XMLHandler.loadXMLString( "<step>" + meta.getXML() + "</step>" ), "step" ),
      null, (org.pentaho.metastore.api.IMetaStore) null );
    assertEquals( "c", copy.getConnectionField() );
    assertEquals( "s", copy.getSchemaField() );
    assertEquals( "t", copy.getTableField() );
    assertEquals( "o", copy.getObjectTypeField() );
    assertEquals( "d", copy.getLastRunDateField() );
    assertEquals( "REPLAYDATE", copy.getFilterColumn() );
    assertTrue( copy.isSkipRowsWithErrors() );
    assertFalse( new LogTableInputMeta().isSkipRowsWithErrors() );
    assertArrayEquals( meta.getSourceColumns(), copy.getSourceColumns() );
    assertArrayEquals( meta.getAlternateColumns(), copy.getAlternateColumns() );
    assertArrayEquals( meta.getFieldNames(), copy.getFieldNames() );
    assertArrayEquals( meta.getFieldTypes(), copy.getFieldTypes() );
  }

  @Test
  public void getFieldsAppendsConfiguredColumnsAndSkipsIncompleteRows() throws Exception {
    LogTableInputMeta meta = new LogTableInputMeta();
    LogTableDefaults.TRANSFORMATION_AND_JOB.applyTo( meta );
    int configured = meta.getFieldNames().length;
    meta.getFieldNames()[0] = "";

    RowMetaInterface row = new RowMeta();
    row.addValueMeta( new ValueMetaString( "in" ) );
    meta.getFields( null, row, "step", null, null, null, null, null );

    assertEquals( configured, row.size() );
    assertEquals( "CHANNEL_ID", row.getValueMeta( 1 ).getName() );
    assertEquals( ValueMetaInterface.TYPE_DATE, row.getValueMeta( row.indexOfValue( "REPLAYDATE" ) ).getType() );
    assertEquals( "CLIENT", row.getValueMeta( row.size() - 1 ).getName() );
  }

  @Test
  public void everyDefaultHasSourceNameAndType() {
    for ( LogTableDefaults d : LogTableDefaults.values() ) {
      assertFalse( d.name(), d.getFilterColumn().isEmpty() );
      for ( String[] c : d.getColumns() ) {
        assertEquals( d.name(), 4, c.length );
        assertFalse( d.name(), c[0].isEmpty() || c[2].isEmpty() );
        assertTrue( d.name() + " " + c[3], ValueMetaFactory.getIdForValueMeta( c[3] ) != ValueMetaInterface.TYPE_NONE );
      }
    }
  }

  @Test
  public void sqlWithFilter() {
    String sql = LogTableInput.buildSql( mysql(), "schema1", "trans_log", new String[] { "ID_BATCH", "TRANSNAME" },
      "REPLAYDATE" );
    assertEquals( "SELECT ID_BATCH, TRANSNAME FROM schema1.trans_log WHERE REPLAYDATE > ?", sql );
  }

  @Test
  public void sqlWithoutFilter() {
    String sql = LogTableInput.buildSql( mysql(), null, "job_log", new String[] { "ID_JOB", "JOBNAME" }, null );
    assertEquals( "SELECT ID_JOB, JOBNAME FROM job_log", sql );
  }
}
