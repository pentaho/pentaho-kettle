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


package org.pentaho.di.trans.steps.xbaseinput;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.List;

import com.linuxense.javadbf.DBFDataType;
import com.linuxense.javadbf.DBFField;
import com.linuxense.javadbf.DBFWriter;
import org.apache.commons.vfs2.util.MonitorInputStream;
import org.junit.ClassRule;
import org.junit.Test;
import org.pentaho.di.core.CheckResultInterface;
import org.pentaho.di.core.bowl.DefaultBowl;
import org.pentaho.di.core.fileinput.FileInputList;
import org.pentaho.di.core.row.RowMetaInterface;
import org.pentaho.di.core.row.ValueMetaInterface;
import org.pentaho.di.core.vfs.KettleVFS;
import org.pentaho.di.junit.rules.RestorePDIEngineEnvironment;

public class XBaseInputContentParsingTest extends BaseXBaseParsingTest {
  @ClassRule public static RestorePDIEngineEnvironment env = new RestorePDIEngineEnvironment();

  @Test
  public void testDefaultOptions() throws Exception {
    init( "test.dbf" );

    process();

    check( new Object[][] { { "value11", "value12", 1.0 }, { "value21", "value22", 2.0 } } );
  }

  @Test
  public void testShortReadStream() throws Exception {
    var resource = getClass().getResourceAsStream( inPrefix + "test.dbf" );
    var shortReadingStream = new MonitorInputStream( new NetworkInputStream( resource, 3 ), 8 );

    var xbase = new XBase( log, shortReadingStream );
    List<Object[]> rows = new ArrayList<>();
    try {
      xbase.open();
      RowMetaInterface fields = xbase.getFields();
      assertEquals( ValueMetaInterface.TYPE_NUMBER, fields.getValueMeta( 2 ).getType() );
      Object[] row;
      while ( ( row = xbase.getRow( new Object[fields.size()] ) ) != null ) {
        rows.add( row );
      }
    } finally {
      xbase.close();
    }

    assertEquals( 2, rows.size() );
    assertArrayEquals( new Object[] { "value11", "value12", 1.0 }, rows.get( 0 ) );
    assertArrayEquals( new Object[] { "value21", "value22", 2.0 }, rows.get( 1 ) );
  }

  @Test
  public void testNumericAndFloatFields() throws Exception {
    var numField = new DBFField();
    numField.setName( "NUM" );
    numField.setType( DBFDataType.NUMERIC );
    numField.setLength( 10 );
    numField.setDecimalCount( 2 );

    var floatField = new DBFField();
    floatField.setName( "FLT" );
    floatField.setType( DBFDataType.FLOATING_POINT );
    floatField.setLength( 10 );
    floatField.setDecimalCount( 2 );

    var out = new ByteArrayOutputStream();
    var writer = new DBFWriter( out );
    writer.setFields( new DBFField[] { numField, floatField } );
    writer.addRecord( new Object[] { 12.34, 56.78 } );
    writer.addRecord( new Object[] { null, null } );
    writer.close();

    var xbase = new XBase( log, new ByteArrayInputStream( out.toByteArray() ) );
    try {
      xbase.open();
      RowMetaInterface fields = xbase.getFields();
      assertEquals( ValueMetaInterface.TYPE_NUMBER, fields.getValueMeta( 0 ).getType() );
      assertEquals( ValueMetaInterface.TYPE_NUMBER, fields.getValueMeta( 1 ).getType() );

      Object[] row = xbase.getRow( fields );
      assertTrue( "Numeric field should be Double, was " + row[0].getClass(), row[0] instanceof Double );
      assertTrue( "Float field should be Double, was " + row[1].getClass(), row[1] instanceof Double );
      assertEquals( 12.34, fields.getNumber( row, 0 ), 0.001 );
      assertEquals( 56.78, fields.getNumber( row, 1 ), 0.001 );

      Object[] nullRow = xbase.getRow( fields );
      assertNull( nullRow[0] );
      assertNull( nullRow[1] );
    } finally {
      xbase.close();
    }
  }

  @Test
  public void testCharsetOverrideNonAsciiColumnName() throws Exception {
    var field = new DBFField();
    field.setName( "CAFÉ" );
    field.setType( DBFDataType.CHARACTER );
    field.setLength( 10 );

    var fileObject = KettleVFS.getInstance( transMeta.getBowl() ).getFileObject( "ram://xbase-charset.dbf", transMeta );
    try {
      fileObject.createFile();
      try ( var out = fileObject.getContent().getOutputStream();
            var writer = new DBFWriter( out, StandardCharsets.UTF_8 ) ) {
        writer.setFields( new DBFField[] { field } );
        writer.addRecord( new Object[] { "OLÁ" } );
      }

      meta.setDbfFileName( fileObject.getName().getURI() );
      meta.setCharactersetName( StandardCharsets.UTF_8.name() );

      var files = new FileInputList();
      files.addFile( fileObject );
      RowMetaInterface outputMeta = meta.getOutputFields( files, "origin" );
      assertEquals( "CAFÉ", outputMeta.getValueMeta( 0 ).getName() );

      step = new XBaseInput( stepMeta, null, 1, transMeta, trans );
      step.copyVariablesFrom( transMeta );
      assertTrue( step.init( meta, data ) );
      step.addRowListener( rowListener );
      process();

      assertEquals( outputMeta.getValueMeta( 0 ).getName(), data.outputRowMeta.getValueMeta( 0 ).getName() );
      check( new Object[][] { { "OLÁ" } } );
    } finally {
      if ( step != null ) {
        step.dispose( meta, data );
      }
      fileObject.delete();
    }
  }

  @Test
  public void testLogicalAndDateFields() throws Exception {
    var logicalField = new DBFField();
    logicalField.setName( "FLAG" );
    logicalField.setType( DBFDataType.LOGICAL );

    var dateField = new DBFField();
    dateField.setName( "DT" );
    dateField.setType( DBFDataType.DATE );

    Date expectedDate = new GregorianCalendar( 2026, Calendar.APRIL, 15 ).getTime();

    var out = new ByteArrayOutputStream();
    try ( var writer = new DBFWriter( out ) ) {
      writer.setFields( new DBFField[] { logicalField, dateField } );
      writer.addRecord( new Object[] { Boolean.TRUE, expectedDate } );
      writer.addRecord( new Object[] { null, null } );
    }

    var xbase = new XBase( log, new ByteArrayInputStream( out.toByteArray() ) );
    try {
      xbase.open();
      RowMetaInterface fields = xbase.getFields();
      assertEquals( ValueMetaInterface.TYPE_BOOLEAN, fields.getValueMeta( 0 ).getType() );
      assertEquals( ValueMetaInterface.TYPE_DATE, fields.getValueMeta( 1 ).getType() );

      Object[] row = xbase.getRow( fields );
      assertEquals( Boolean.TRUE, fields.getBoolean( row, 0 ) );
      assertEquals( expectedDate, fields.getDate( row, 1 ) );

      Object[] nullRow = xbase.getRow( fields );
      assertNull( nullRow[0] );
      assertNull( nullRow[1] );
    } finally {
      xbase.close();
    }
  }

  @Test
  public void testDefaultIso88591CharsetRowNrAndCheck() throws Exception {
    var field = new DBFField();
    field.setName( "CAFÉ" );
    field.setType( DBFDataType.CHARACTER );
    field.setLength( 10 );

    Path tempFile = Files.createTempFile( "xbase-latin1-", ".dbf" );
    try {
      try ( var out = Files.newOutputStream( tempFile );
            var writer = new DBFWriter( out, StandardCharsets.ISO_8859_1 ) ) {
        writer.setFields( new DBFField[] { field } );
        writer.addRecord( new Object[] { "OLÁ" } );
      }

      String path = tempFile.toAbsolutePath().toString();
      meta.setDbfFileName( path );
      meta.setCharactersetName( null );
      meta.setRowNrAdded( true );
      meta.setRowNrField( "row_nr" );

      var files = new FileInputList();
      files.addFile( KettleVFS.getInstance( DefaultBowl.getInstance() ).getFileObject( path ) );
      RowMetaInterface outputMeta = meta.getOutputFields( files, "origin" );
      assertEquals( "CAFÉ", outputMeta.getValueMeta( 0 ).getName() );
      assertEquals( "row_nr", outputMeta.getValueMeta( 1 ).getName() );

      List<CheckResultInterface> remarks = new ArrayList<>();
      meta.check( remarks, transMeta, stepMeta, null, new String[0], new String[0], null, transMeta, null, null );
      assertTrue( remarks.stream().noneMatch( r -> r.getType() == CheckResultInterface.TYPE_RESULT_ERROR ) );
      assertTrue( remarks.stream().anyMatch( r -> r.getType() == CheckResultInterface.TYPE_RESULT_OK ) );

      step = new XBaseInput( stepMeta, null, 1, transMeta, trans );
      step.init( meta, data );
      step.addRowListener( rowListener );
      process();

      assertEquals( "CAFÉ", data.outputRowMeta.getValueMeta( 0 ).getName() );
      check( new Object[][] { { "OLÁ", 1L } } );
    } finally {
      if ( step != null ) {
        step.dispose( meta, data );
      }
      Files.deleteIfExists( tempFile );
    }
  }

  @Test
  public void testCheckReportsInvalidCharsetAsError() throws Exception {
    meta.setDbfFileName( getFile( "test.dbf" ).getName().getPath() );
    meta.setCharactersetName( "NOT_A_VALID_CHARSET" );

    List<CheckResultInterface> remarks = new ArrayList<>();
    meta.check( remarks, transMeta, stepMeta, null, new String[0], new String[0], null, transMeta, null, null );
    assertTrue( remarks.stream().anyMatch( r -> r.getType() == CheckResultInterface.TYPE_RESULT_ERROR ) );
  }

  @Test
  public void testLeadingAndMiddleIgnoredFieldsStayAligned() throws Exception {
    var leadingIgnored = new DBFField();
    leadingIgnored.setName( "IGN1" );
    leadingIgnored.setType( DBFDataType.CHARACTER );
    leadingIgnored.setLength( 10 );

    var firstKept = new DBFField();
    firstKept.setName( "NAME" );
    firstKept.setType( DBFDataType.CHARACTER );
    firstKept.setLength( 10 );

    var middleIgnored = new DBFField();
    middleIgnored.setName( "IGN2" );
    middleIgnored.setType( DBFDataType.CHARACTER );
    middleIgnored.setLength( 10 );

    var secondKept = new DBFField();
    secondKept.setName( "NUM" );
    secondKept.setType( DBFDataType.NUMERIC );
    secondKept.setLength( 10 );
    secondKept.setDecimalCount( 2 );

    var out = new ByteArrayOutputStream();
    try ( var writer = new DBFWriter( out ) ) {
      writer.setFields( new DBFField[] { leadingIgnored, firstKept, middleIgnored, secondKept } );
      writer.addRecord( new Object[] { "", "alpha", "", 12.5 } );
    }

    byte[] dbfBytes = out.toByteArray();
    // Flip field 0 and field 2 descriptors from 'C' to 'P' (PICTURE, ignored by XBase)
    dbfBytes[32 + 11] = 'P';
    dbfBytes[32 + 2 * 32 + 11] = 'P';

    var xbase = new XBase( log, new ByteArrayInputStream( dbfBytes ) );
    try {
      xbase.open();
      RowMetaInterface fields = xbase.getFields();
      assertEquals( 2, fields.size() );
      assertEquals( "NAME", fields.getValueMeta( 0 ).getName() );
      assertEquals( "NUM", fields.getValueMeta( 1 ).getName() );

      Object[] row = xbase.getRow( new Object[fields.size()] );
      assertArrayEquals( new Object[] { "alpha", 12.5 }, row );
      assertNull( xbase.getRow( new Object[fields.size()] ) );
    } finally {
      xbase.close();
    }
  }

  @Test
  public void testVfpTypesAndTrailingUnhandledField() throws Exception {
    var resource = getClass().getResourceAsStream( inPrefix + "vfp_types.dbf" );
    var xbase = new XBase( log, resource );
    try {
      xbase.open();
      RowMetaInterface fields = xbase.getFields();
      assertEquals( 3, fields.size() );
      assertEquals( ValueMetaInterface.TYPE_NUMBER, fields.getValueMeta( 0 ).getType() );
      assertEquals( ValueMetaInterface.TYPE_DATE, fields.getValueMeta( 1 ).getType() );
      assertEquals( ValueMetaInterface.TYPE_STRING, fields.getValueMeta( 2 ).getType() );

      // Exact-size array also verifies trailing unhandled fields (PICTURE) do not index past r.length
      Object[] row1 = xbase.getRow( new Object[fields.size()] );
      assertEquals( 42.0, fields.getNumber( row1, 0 ), 0.0 );
      assertEquals( new GregorianCalendar( 2026, Calendar.APRIL, 15, 10, 30, 0 ).getTime(),
        fields.getDate( row1, 1 ) );
      assertNull( row1[2] );

      Object[] row2 = xbase.getRow( new Object[fields.size()] );
      assertEquals( -7.0, fields.getNumber( row2, 0 ), 0.0 );
      assertEquals( new GregorianCalendar( 2025, Calendar.DECEMBER, 31, 23, 59, 59 ).getTime(),
        fields.getDate( row2, 1 ) );
      assertNull( row2[2] );

      assertNull( xbase.getRow( new Object[fields.size()] ) );
    } finally {
      xbase.close();
    }
  }

  private static final class NetworkInputStream extends FilterInputStream {
    private final int maxBytesPerRead;

    private NetworkInputStream( InputStream in, int maxBytesPerRead ) {
      super( in );
      this.maxBytesPerRead = maxBytesPerRead;
    }

    @Override
    public int read( byte[] b, int off, int len ) throws IOException {
      return super.read( b, off, Math.min( len, maxBytesPerRead ) );
    }

    @Override
    public int available() {
      return 0;
    }
  }
}
