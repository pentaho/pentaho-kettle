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



package org.pentaho.di.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;
import org.pentaho.di.core.injection.DefaultInjectionTypeConverter;
import org.pentaho.di.core.row.RowMeta;
import org.pentaho.di.core.row.ValueMetaInterface;
import org.pentaho.di.core.row.value.ValueMetaBigNumber;
import org.pentaho.di.core.row.value.ValueMetaBinary;
import org.pentaho.di.core.row.value.ValueMetaBoolean;
import org.pentaho.di.core.row.value.ValueMetaDate;
import org.pentaho.di.core.row.value.ValueMetaInteger;
import org.pentaho.di.core.row.value.ValueMetaInternetAddress;
import org.pentaho.di.core.row.value.ValueMetaNumber;
import org.pentaho.di.core.row.value.ValueMetaString;
import org.pentaho.di.core.row.value.ValueMetaTimestamp;

public class RowMetaAndDataTest {
  RowMeta rowsMeta;
  RowMetaAndData row;

  DefaultInjectionTypeConverter converter = new DefaultInjectionTypeConverter();

  enum TestEnum {
    ONE, Two, three
  }

  @Before
  public void prepare() throws Exception {
    rowsMeta = new RowMeta();

    ValueMetaInterface valueMetaString = new ValueMetaString( "str" );
    rowsMeta.addValueMeta( valueMetaString );

    ValueMetaInterface valueMetaBoolean = new ValueMetaBoolean( "bool" );
    rowsMeta.addValueMeta( valueMetaBoolean );

    ValueMetaInterface valueMetaInteger = new ValueMetaInteger( "int" );
    rowsMeta.addValueMeta( valueMetaInteger );
  }

  @Test
  public void testMergeRowAndMetaData() {
    row = new RowMetaAndData( rowsMeta, "text", true, 1 );
    RowMeta addRowMeta = new RowMeta();
    ValueMetaInterface valueMetaString = new ValueMetaString( "str" );
    addRowMeta.addValueMeta( valueMetaString );

    RowMetaAndData addRow = new RowMetaAndData( addRowMeta, "text1" );
    row.mergeRowMetaAndData( addRow, "originName" );

    assertEquals( 4, row.size() );
    assertEquals( "text", row.getData()[0] );
    assertEquals( "text1", row.getData()[3] );
    assertEquals( "originName", row.getValueMeta( 3 ).getOrigin() );
  }

  @Test
  public void testStringConversion() throws Exception {

    row = new RowMetaAndData( rowsMeta, "text", null, null );
    assertEquals( "text", row.getAsJavaType( "str", String.class, converter ) );

    row = new RowMetaAndData( rowsMeta, "7", null, null );
    assertEquals( 7, row.getAsJavaType( "str", int.class, converter ) );
    assertEquals( 7, row.getAsJavaType( "str", Integer.class, converter ) );

    assertEquals( 7L, row.getAsJavaType( "str", long.class, converter ) );
    assertEquals( 7L, row.getAsJavaType( "str", Long.class, converter ) );

    row = new RowMetaAndData( rowsMeta, "y", null, null );
    assertEquals( true, row.getAsJavaType( "str", boolean.class, converter ) );
    assertEquals( true, row.getAsJavaType( "str", Boolean.class, converter ) );

    row = new RowMetaAndData( rowsMeta, "yes", null, null );
    assertEquals( true, row.getAsJavaType( "str", boolean.class, converter ) );
    assertEquals( true, row.getAsJavaType( "str", Boolean.class, converter ) );

    row = new RowMetaAndData( rowsMeta, "true", null, null );
    assertEquals( true, row.getAsJavaType( "str", boolean.class, converter ) );
    assertEquals( true, row.getAsJavaType( "str", Boolean.class, converter ) );

    row = new RowMetaAndData( rowsMeta, "no", null, null );
    assertEquals( false, row.getAsJavaType( "str", boolean.class, converter ) );
    assertEquals( false, row.getAsJavaType( "str", Boolean.class, converter ) );

    row = new RowMetaAndData( rowsMeta, "n", null, null );
    assertEquals( false, row.getAsJavaType( "str", boolean.class, converter ) );
    assertEquals( false, row.getAsJavaType( "str", Boolean.class, converter ) );

    row = new RowMetaAndData( rowsMeta, "false", null, null );
    assertEquals( false, row.getAsJavaType( "str", boolean.class, converter ) );
    assertEquals( false, row.getAsJavaType( "str", Boolean.class, converter ) );

    row = new RowMetaAndData( rowsMeta, "f", null, null );
    assertEquals( false, row.getAsJavaType( "str", boolean.class, converter ) );
    assertEquals( false, row.getAsJavaType( "str", Boolean.class, converter ) );

    row = new RowMetaAndData( rowsMeta, "other", null, null );
    assertEquals( false, row.getAsJavaType( "str", boolean.class, converter ) );
    assertEquals( false, row.getAsJavaType( "str", Boolean.class, converter ) );

    row = new RowMetaAndData( rowsMeta, TestEnum.ONE.name(), null, null );
    assertEquals( TestEnum.ONE, row.getAsJavaType( "str", TestEnum.class, converter ) );
    row = new RowMetaAndData( rowsMeta, TestEnum.Two.name(), null, null );
    assertEquals( TestEnum.Two, row.getAsJavaType( "str", TestEnum.class, converter ) );
    row = new RowMetaAndData( rowsMeta, TestEnum.three.name(), null, null );
    assertEquals( TestEnum.three, row.getAsJavaType( "str", TestEnum.class, converter ) );

    row = new RowMetaAndData( rowsMeta, null, null, null );
    assertEquals( null, row.getAsJavaType( "str", String.class, converter ) );
    assertEquals( null, row.getAsJavaType( "str", Integer.class, converter ) );
    assertEquals( null, row.getAsJavaType( "str", Long.class, converter ) );
    assertEquals( null, row.getAsJavaType( "str", Boolean.class, converter ) );
  }

  @Test
  public void testBooleanConversion() throws Exception {

    row = new RowMetaAndData( rowsMeta, null, true, null );
    assertEquals( true, row.getAsJavaType( "bool", boolean.class, converter ) );
    assertEquals( true, row.getAsJavaType( "bool", Boolean.class, converter ) );
    assertEquals( 1, row.getAsJavaType( "bool", int.class, converter ) );
    assertEquals( 1, row.getAsJavaType( "bool", Integer.class, converter ) );
    assertEquals( 1L, row.getAsJavaType( "bool", long.class, converter ) );
    assertEquals( 1L, row.getAsJavaType( "bool", Long.class, converter ) );
    assertEquals( "Y", row.getAsJavaType( "bool", String.class, converter ) );

    row = new RowMetaAndData( rowsMeta, null, false, null );
    assertEquals( false, row.getAsJavaType( "bool", boolean.class, converter ) );
    assertEquals( false, row.getAsJavaType( "bool", Boolean.class, converter ) );
    assertEquals( 0, row.getAsJavaType( "bool", int.class, converter ) );
    assertEquals( 0, row.getAsJavaType( "bool", Integer.class, converter ) );
    assertEquals( 0L, row.getAsJavaType( "bool", long.class, converter ) );
    assertEquals( 0L, row.getAsJavaType( "bool", Long.class, converter ) );
    assertEquals( "N", row.getAsJavaType( "bool", String.class, converter ) );

    row = new RowMetaAndData( rowsMeta, null, null, null );
    assertEquals( null, row.getAsJavaType( "bool", String.class, converter ) );
    assertEquals( null, row.getAsJavaType( "bool", Integer.class, converter ) );
    assertEquals( null, row.getAsJavaType( "bool", Long.class, converter ) );
    assertEquals( null, row.getAsJavaType( "bool", Boolean.class, converter ) );
  }

  @Test
  public void testIntegerConversion() throws Exception {

    row = new RowMetaAndData( rowsMeta, null, null, 7L );
    assertEquals( true, row.getAsJavaType( "int", boolean.class, converter ) );
    assertEquals( true, row.getAsJavaType( "int", Boolean.class, converter ) );
    assertEquals( 7, row.getAsJavaType( "int", int.class, converter ) );
    assertEquals( 7, row.getAsJavaType( "int", Integer.class, converter ) );
    assertEquals( 7L, row.getAsJavaType( "int", long.class, converter ) );
    assertEquals( 7L, row.getAsJavaType( "int", Long.class, converter ) );
    assertEquals( "7", row.getAsJavaType( "int", String.class, converter ) );

    row = new RowMetaAndData( rowsMeta, null, null, 0L );
    assertEquals( false, row.getAsJavaType( "int", boolean.class, converter ) );
    assertEquals( false, row.getAsJavaType( "int", Boolean.class, converter ) );

    row = new RowMetaAndData( rowsMeta, null, null, null );
    assertEquals( null, row.getAsJavaType( "int", String.class, converter ) );
    assertEquals( null, row.getAsJavaType( "int", Integer.class, converter ) );
    assertEquals( null, row.getAsJavaType( "int", Long.class, converter ) );
    assertEquals( null, row.getAsJavaType( "int", Boolean.class, converter ) );
  }

  @Test
  public void testEmptyValues() throws Exception {
    RowMeta rowsMetaEmpty = new RowMeta();

    rowsMetaEmpty.addValueMeta( new ValueMetaString( "str" ) );
    rowsMetaEmpty.addValueMeta( new ValueMetaBoolean( "bool" ) );
    rowsMetaEmpty.addValueMeta( new ValueMetaInteger( "int" ) );
    rowsMetaEmpty.addValueMeta( new ValueMetaNumber( "num" ) );
    rowsMetaEmpty.addValueMeta( new ValueMetaBigNumber( "bignum" ) );
    rowsMetaEmpty.addValueMeta( new ValueMetaBinary( "bin" ) );
    rowsMetaEmpty.addValueMeta( new ValueMetaDate( "date" ) );
    rowsMetaEmpty.addValueMeta( new ValueMetaTimestamp( "timestamp" ) );
    rowsMetaEmpty.addValueMeta( new ValueMetaInternetAddress( "inet" ) );
    row = new RowMetaAndData( rowsMetaEmpty, null, null, null, null, null, null, null, null, null );
    assertTrue( row.isEmptyValue( "str" ) );
    assertTrue( row.isEmptyValue( "bool" ) );
    assertTrue( row.isEmptyValue( "int" ) );
    assertTrue( row.isEmptyValue( "num" ) );
    assertTrue( row.isEmptyValue( "bignum" ) );
    assertTrue( row.isEmptyValue( "bin" ) );
    assertTrue( row.isEmptyValue( "date" ) );
    assertTrue( row.isEmptyValue( "timestamp" ) );
    assertTrue( row.isEmptyValue( "inet" ) );
  }

  @Test
  public void testCompareToAndMixedHashDistribution() throws Exception {
    RowMeta keyMeta = new RowMeta();
    keyMeta.addValueMeta( new ValueMetaInteger( "k1" ) );
    keyMeta.addValueMeta( new ValueMetaInteger( "k2" ) );

    RowMetaAndData a = new RowMetaAndData( keyMeta, 1L, 3100L );
    RowMetaAndData b = new RowMetaAndData( keyMeta, 2L, 3069L );
    RowMetaAndData aCopy = new RowMetaAndData( keyMeta, 1L, 3100L );

    assertTrue( a.compareTo( b ) < 0 );
    assertTrue( b.compareTo( a ) > 0 );
    assertEquals( 0, a.compareTo( aCopy ) );
    assertEquals( a, aCopy );
    assertEquals( a.hashCode(), aCopy.hashCode() );

    // Pairs (i, 31*(N-i)) all collide under Arrays.deepHashCode, but must spread under mixedDeepHashCode.
    java.util.Set<Integer> hashes = new java.util.HashSet<>();
    int count = 200;
    for ( int i = 0; i < count; i++ ) {
      hashes.add( new RowMetaAndData( keyMeta, (long) i, 31L * ( count - i ) ).hashCode() );
    }
    assertTrue( "Expected high hash diversity for composite keys, got " + hashes.size(), hashes.size() > 190 );

    // Binary field equality/hash consistency (PDI-16562) and array/null branches
    RowMeta binMeta = new RowMeta();
    binMeta.addValueMeta( new ValueMetaBinary( "bin" ) );
    RowMetaAndData bin1 = new RowMetaAndData( binMeta, new Object[] { new byte[] { 1, 2, 3 } } );
    RowMetaAndData bin2 = new RowMetaAndData( binMeta, new Object[] { new byte[] { 1, 2, 3 } } );
    assertEquals( bin1.hashCode(), bin2.hashCode() );
    assertEquals( 0, bin1.compareTo( bin2 ) );
    assertEquals( bin1, bin2 );
    org.junit.Assert.assertNotEquals( null, bin1 );

    RowMetaAndData nullData = new RowMetaAndData( keyMeta, (Object[]) null );
    assertEquals( 0, nullData.hashCode() );
    RowMetaAndData withArrays = new RowMetaAndData( keyMeta, null, new Object[] { "x" }, new int[] { 1, 2 } );
    RowMetaAndData withArraysCopy = new RowMetaAndData( keyMeta, null, new Object[] { "x" }, new int[] { 1, 2 } );
    assertEquals( withArrays.hashCode(), withArraysCopy.hashCode() );

    // Non-RowMeta RowMetaInterface delegates to rowMeta.hashCode(data) and compareAscendingFallback
    org.pentaho.di.core.row.RowMetaInterface customMeta = org.mockito.Mockito.mock( org.pentaho.di.core.row.RowMetaInterface.class );
    Object[] customData = new Object[] { "custom" };
    org.mockito.Mockito.when( customMeta.hashCode( customData ) ).thenReturn( 4242 );
    assertEquals( 4242, new RowMetaAndData( customMeta, customData ).hashCode() );

    ValueMetaString descVm = new ValueMetaString( "k1" );
    descVm.setSortedDescending( true );
    org.mockito.Mockito.when( customMeta.size() ).thenReturn( 1 );
    org.mockito.Mockito.when( customMeta.getValueMeta( 0 ) ).thenReturn( descVm );
    assertTrue( new RowMetaAndData( customMeta, "a" ).compareTo( new RowMetaAndData( customMeta, "b" ) ) < 0 );
    assertTrue( new RowMetaAndData( customMeta, "b" ).compareTo( new RowMetaAndData( customMeta, "a" ) ) > 0 );
    assertEquals( 0, new RowMetaAndData( customMeta, "a" ).compareTo( new RowMetaAndData( customMeta, "a" ) ) );

    // RowMeta subclass inheriting hashCode(Object[]) must stay hash-compatible with RowMeta
    RowMeta subMeta = new RowMeta() { };
    subMeta.addValueMeta( new ValueMetaInteger( "k1" ) );
    subMeta.addValueMeta( new ValueMetaInteger( "k2" ) );
    RowMetaAndData baseKey = new RowMetaAndData( keyMeta, 1L, 3100L );
    RowMetaAndData subKey = new RowMetaAndData( subMeta, 1L, 3100L );
    assertEquals( baseKey, subKey );
    assertEquals( baseKey.hashCode(), subKey.hashCode() );
    java.util.Map<RowMetaAndData, String> map = new java.util.HashMap<>();
    map.put( baseKey, "found" );
    assertEquals( "found", map.get( subKey ) );
  }
}
