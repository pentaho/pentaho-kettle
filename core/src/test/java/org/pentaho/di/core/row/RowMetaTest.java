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



package org.pentaho.di.core.row;

import org.apache.commons.io.IOUtils;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Test;
import org.pentaho.di.core.Const;
import org.pentaho.di.core.KettleClientEnvironment;
import org.pentaho.di.core.exception.KettlePluginException;
import org.pentaho.di.core.exception.KettleValueException;
import org.pentaho.di.core.row.value.ValueMetaBase;
import org.pentaho.di.core.row.value.ValueMetaDate;
import org.pentaho.di.core.row.value.ValueMetaFactory;
import org.pentaho.di.core.row.value.ValueMetaInteger;
import org.pentaho.di.core.row.value.ValueMetaString;
import org.pentaho.di.core.row.value.ValueMetaTimestamp;
import org.pentaho.di.core.xml.XMLHandler;
import org.pentaho.di.junit.rules.RestorePDIEnvironment;
import org.w3c.dom.Document;

import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.RandomAccess;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

public class RowMetaTest {
  @ClassRule public static RestorePDIEnvironment env = new RestorePDIEnvironment();

  RowMetaInterface rowMeta = new RowMeta();
  ValueMetaInterface string;
  ValueMetaInterface integer;
  ValueMetaInterface date;

  ValueMetaInterface charly;
  ValueMetaInterface dup;
  ValueMetaInterface bin;

  @BeforeClass
  public static void setUpBeforeClass() throws Exception {
    KettleClientEnvironment.init();
  }

  @Before
  public void setUp() throws Exception {
    string = ValueMetaFactory.createValueMeta( "string", ValueMetaInterface.TYPE_STRING );
    rowMeta.addValueMeta( string );
    integer = ValueMetaFactory.createValueMeta( "integer", ValueMetaInterface.TYPE_INTEGER );
    rowMeta.addValueMeta( integer );
    date = ValueMetaFactory.createValueMeta( "date", ValueMetaInterface.TYPE_DATE );
    rowMeta.addValueMeta( date );

    charly = ValueMetaFactory.createValueMeta( "charly", ValueMetaInterface.TYPE_SERIALIZABLE );

    dup = ValueMetaFactory.createValueMeta( "dup", ValueMetaInterface.TYPE_SERIALIZABLE );
    bin = ValueMetaFactory.createValueMeta( "bin", ValueMetaInterface.TYPE_BINARY );
  }

  private List<ValueMetaInterface> generateVList( String[] names, int[] types ) throws KettlePluginException {
    List<ValueMetaInterface> list = new ArrayList<>();
    for ( int i = 0; i < names.length; i++ ) {
      ValueMetaInterface vm = ValueMetaFactory.createValueMeta( names[ i ], types[ i ] );
      vm.setOrigin( "originStep" );
      list.add( vm );
    }
    return list;
  }

  @Test
  public void testRowMetaInitializingFromXmlNode() throws Exception {
    String testXmlNode;
    try ( InputStream in = RowMetaTest.class.getResourceAsStream( "rowMetaNode.xml" ) ) {
      testXmlNode = IOUtils.toString( in );
    }
    Document xmlDoc = XMLHandler.loadXMLString( testXmlNode );
    System.setProperty( Const.KETTLE_XML_EMPTY_TAG_YIELDS_EMPTY_VALUE, "N" );
    RowMeta rowMeta = spy( new RowMeta( xmlDoc.getFirstChild() ) );
    assertEquals( 2, rowMeta.getValueMetaList().size() );
    ValueMetaInterface valueMeta = rowMeta.getValueMeta( 0 );
    assertTrue( valueMeta instanceof ValueMetaDate );
    assertEquals( "testDate", valueMeta.getName() );
    assertNull( valueMeta.getConversionMask() );
    valueMeta = rowMeta.getValueMeta( 1 );
    assertTrue( valueMeta instanceof ValueMetaTimestamp );
    assertEquals( "testTimestamp", valueMeta.getName() );
    assertEquals( "yyyy/MM/dd HH:mm:ss.000000000", valueMeta.getConversionMask() );
  }

  @Test
  public void testGetValueMetaList() {
    List<ValueMetaInterface> list = rowMeta.getValueMetaList();
    assertTrue( list.contains( string ) );
    assertTrue( list.contains( integer ) );
    assertTrue( list.contains( date ) );
  }

  @Test
  public void testSetValueMetaList() throws KettlePluginException {
    List<ValueMetaInterface> setList = this.generateVList( new String[] { "alpha", "bravo" }, new int[] { 2, 2 } );
    rowMeta.setValueMetaList( setList );
    assertTrue( setList.contains( rowMeta.searchValueMeta( "alpha" ) ) );
    assertTrue( setList.contains( rowMeta.searchValueMeta( "bravo" ) ) );

    // check that it is avalable by index:
    assertEquals( 0, rowMeta.indexOfValue( "alpha" ) );
    assertEquals( 1, rowMeta.indexOfValue( "bravo" ) );
  }

  @Test
  public void testSetValueMetaListNullName() throws KettlePluginException {
    List<ValueMetaInterface> setList = this.generateVList( new String[] { "alpha", null }, new int[] { 2, 2 } );
    rowMeta.setValueMetaList( setList );
    assertTrue( setList.contains( rowMeta.searchValueMeta( "alpha" ) ) );
    assertFalse( setList.contains( rowMeta.searchValueMeta( null ) ) );

    // check that it is avalable by index:
    assertEquals( 0, rowMeta.indexOfValue( "alpha" ) );
    assertEquals( -1, rowMeta.indexOfValue( null ) );
  }

  @Test( expected = UnsupportedOperationException.class )
  public void testDeSynchronizationModifyingOriginalList() {
    // remember 0-based arrays
    int size = rowMeta.size();
    // should be added at the end
    rowMeta.getValueMetaList().add( charly );
    assertEquals( size, rowMeta.indexOfValue( "charly" ) );
  }

  @Test
  public void testExists() {
    assertTrue( rowMeta.exists( string ) );
    assertTrue( rowMeta.exists( date ) );
    assertTrue( rowMeta.exists( integer ) );
  }

  @Test
  public void testAddValueMetaValueMetaInterface() {
    rowMeta.addValueMeta( charly );
    assertTrue( rowMeta.getValueMetaList().contains( charly ) );
  }

  @Test
  public void testAddValueMetaNullName() {
    ValueMetaInterface vmi = new ValueMetaBase();
    rowMeta.addValueMeta( vmi );
    assertTrue( rowMeta.getValueMetaList().contains( vmi ) );
  }

  @Test
  public void testAddValueMetaIntValueMetaInterface() {
    rowMeta.addValueMeta( 1, charly );
    assertEquals( 1, rowMeta.getValueMetaList().indexOf( charly ) );
  }

  @Test
  public void testGetValueMeta() {
    // see before method insertion order.
    assertEquals( rowMeta.getValueMeta( 1 ), integer );
  }

  @Test
  public void testSetValueMeta() {
    rowMeta.setValueMeta( 1, charly );
    assertEquals( 1, rowMeta.getValueMetaList().indexOf( charly ) );
    assertEquals( "There is still 3 elements:", 3, rowMeta.size() );
    assertEquals( -1, rowMeta.indexOfValue( "integer" ) );
  }

  @Test
  public void testSetValueMetaDup() {
    rowMeta.setValueMeta( 1, dup );
    assertEquals( "There is still 3 elements:", 3, rowMeta.size() );
    assertEquals( -1, rowMeta.indexOfValue( "integer" ) );

    rowMeta.setValueMeta( 1, dup );
    assertEquals( "There is still 3 elements:", 3, rowMeta.size() );
    assertEquals( -1, rowMeta.indexOfValue( "integer" ) );

    rowMeta.setValueMeta( 2, dup );
    assertEquals( "There is still 3 elements:", 3, rowMeta.size() );
    assertEquals( "Original is still the same (object)", 1, rowMeta.getValueMetaList().indexOf( dup ) );
    assertEquals( "Original is still the same (name)", 1, rowMeta.indexOfValue( "dup" ) );
    assertEquals( "Renaming happened", 2, rowMeta.indexOfValue( "dup_1" ) );
  }

  @Test
  public void testInsertValueMetaDup() {
    rowMeta.addValueMeta( 1, new ValueMetaInteger( integer.getName() ) );
    assertEquals( "inserted", 4, rowMeta.size() );
    assertEquals( "rename new", "integer_1", rowMeta.getValueMeta( 1 ).getName() );
    rowMeta.addValueMeta( new ValueMetaInteger( integer.getName() ) );
    assertEquals( "rename after", "integer_2", rowMeta.getValueMeta( 4 ).getName() );
  }

  @Test
  public void testRemoveValueMetaDup() throws Exception {
    rowMeta.removeValueMeta( date.getName() );
    assertEquals( "removed", 2, rowMeta.size() );
    rowMeta.addValueMeta( new ValueMetaInteger( integer.getName() ) );
    assertEquals( "rename after", "integer_1", rowMeta.getValueMeta( 2 ).getName() );
  }

  @Test
  public void testSetValueMetaNullName() {
    ValueMetaInterface vmi = new ValueMetaBase();
    rowMeta.setValueMeta( 1, vmi );
    assertEquals( 1, rowMeta.getValueMetaList().indexOf( vmi ) );
    assertEquals( "There is still 3 elements:", 3, rowMeta.size() );
  }

  @Test
  public void testIndexOfValue() {
    List<ValueMetaInterface> list = rowMeta.getValueMetaList();
    assertEquals( 0, list.indexOf( string ) );
    assertEquals( 1, list.indexOf( integer ) );
    assertEquals( 2, list.indexOf( date ) );
  }

  @Test
  public void testIndexOfNullValue() {
    assertEquals( -1, rowMeta.indexOfValue( null ) );
  }

  @Test
  public void testSearchValueMeta() {
    ValueMetaInterface vmi = rowMeta.searchValueMeta( "integer" );
    assertEquals( integer, vmi );
    vmi = rowMeta.searchValueMeta( "string" );
    assertEquals( string, vmi );
    vmi = rowMeta.searchValueMeta( "date" );
    assertEquals( date, vmi );
  }

  @Test
  public void testAddRowMeta() throws KettlePluginException {
    List<ValueMetaInterface> list =
      this.generateVList( new String[] { "alfa", "bravo", "charly", "delta" }, new int[] { 2, 2, 3, 4 } );
    RowMeta added = new RowMeta();
    added.setValueMetaList( list );
    rowMeta.addRowMeta( added );

    assertEquals( 7, rowMeta.getValueMetaList().size() );
    assertEquals( 5, rowMeta.indexOfValue( "charly" ) );
  }

  @Test
  public void testMergeRowMeta() throws KettlePluginException {
    List<ValueMetaInterface> list =
      this.generateVList( new String[] { "phobos", "demos", "mars" }, new int[] { 6, 6, 6 } );
    list.add( 1, integer );
    RowMeta toMerge = new RowMeta();
    toMerge.setValueMetaList( list );

    rowMeta.mergeRowMeta( toMerge );
    assertEquals( 7, rowMeta.size() );

    list = rowMeta.getValueMetaList();
    assertTrue( list.contains( integer ) );
    ValueMetaInterface found = null;
    for ( ValueMetaInterface vm : list ) {
      if ( vm.getName().equals( "integer_1" ) ) {
        found = vm;
        break;
      }
    }
    assertNotNull( found );
  }

  @Test
  public void testRemoveValueMetaString() throws KettleValueException {
    rowMeta.removeValueMeta( "string" );
    assertEquals( 2, rowMeta.size() );
    assertNotNull( rowMeta.searchValueMeta( "integer" ) );
    assertEquals( "integer", rowMeta.searchValueMeta( "integer" ).getName() );
    assertNull( rowMeta.searchValueMeta( "string" ) );
  }

  @Test
  public void testRemoveValueMetaInt() {
    rowMeta.removeValueMeta( 1 );
    assertEquals( 2, rowMeta.size() );
    assertNotNull( rowMeta.searchValueMeta( "date" ) );
    assertNotNull( rowMeta.searchValueMeta( "string" ) );
    assertNull( rowMeta.searchValueMeta( "notExists" ) );
    assertEquals( "date", rowMeta.searchValueMeta( "date" ).getName() );
    assertNull( rowMeta.searchValueMeta( "integer" ) );
  }

  @Test
  public void testLowerCaseNamesSearch() {
    assertNotNull( rowMeta.searchValueMeta( "Integer" ) );
    assertNotNull( rowMeta.searchValueMeta( "string".toUpperCase() ) );
  }

  @Test
  public void testMultipleSameNameInserts() {
    for ( int i = 0; i < 13; i++ ) {
      rowMeta.addValueMeta( integer );
    }
    String resultName = "integer_13";
    assertEquals( rowMeta.searchValueMeta( resultName ).getName(), resultName );
  }

  @Test
  public void testExternalValueMetaModification() {
    ValueMetaInterface vmi = rowMeta.searchValueMeta( "string" );
    vmi.setName( "string2" );
    assertNotNull( rowMeta.searchValueMeta( vmi.getName() ) );
  }

  @Test
  public void testSwapNames() throws KettlePluginException {
    ValueMetaInterface string2 = ValueMetaFactory.createValueMeta( "string2", ValueMetaInterface.TYPE_STRING );
    rowMeta.addValueMeta( string2 );
    assertSame( string, rowMeta.searchValueMeta( "string" ) );
    assertSame( string2, rowMeta.searchValueMeta( "string2" ) );
    string.setName( "string2" );
    string2.setName( "string" );
    assertSame( string2, rowMeta.searchValueMeta( "string" ) );
    assertSame( string, rowMeta.searchValueMeta( "string2" ) );
  }

  @Test
  public void testCopyRowMetaCacheConstructor() {
    Map<String, Integer> mapping = new HashMap<>();
    mapping.put( "a", 1 );
    RowMeta.RowMetaCache rowMetaCache = new RowMeta.RowMetaCache( mapping );
    RowMeta.RowMetaCache rowMetaCache2 = new RowMeta.RowMetaCache( rowMetaCache );
    assertEquals( rowMetaCache.mapping, rowMetaCache2.mapping );
    rowMetaCache = new RowMeta.RowMetaCache( mapping );
    rowMetaCache2 = new RowMeta.RowMetaCache( rowMetaCache );
    assertEquals( rowMetaCache.mapping, rowMetaCache2.mapping );
  }

  @Test
  public void testNeedRealClone() {
    RowMeta newRowMeta = new RowMeta();
    newRowMeta.addValueMeta( string );
    newRowMeta.addValueMeta( integer );
    newRowMeta.addValueMeta( date );
    newRowMeta.addValueMeta( charly );
    newRowMeta.addValueMeta( dup );
    newRowMeta.addValueMeta( bin );
    List<Integer> list = newRowMeta.getOrCreateValuesThatNeedRealClone();
    assertEquals( 3, list.size() ); // Should be charly, dup and bin
    assertTrue( list.contains( 3 ) ); // charly
    assertTrue( list.contains( 4 ) ); // dup
    assertTrue( list.contains( 5 ) ); // bin
    newRowMeta.addValueMeta( charly ); // should have nulled the newRowMeta.needRealClone
    assertNull( newRowMeta.needRealClone ); // null because of the new add
    list = newRowMeta.getOrCreateValuesThatNeedRealClone();
    assertNotNull( newRowMeta.needRealClone );
    assertEquals( 4, list.size() ); // Should still be charly, dup, bin, charly_1
    newRowMeta.addValueMeta( bin ); // add new binary, should null out needRealClone again
    assertNull( newRowMeta.needRealClone ); // null because of the new add
    list = newRowMeta.getOrCreateValuesThatNeedRealClone();
    assertNotNull( newRowMeta.needRealClone );
    assertEquals( 5, list.size() ); // Should be charly, dup and bin, charly_1, bin_1

    newRowMeta.addValueMeta( string ); // add new string, should null out needRealClone again
    assertNull( newRowMeta.needRealClone ); // null because of the new add
    list = newRowMeta.getOrCreateValuesThatNeedRealClone();
    assertNotNull( newRowMeta.needRealClone );
    assertEquals( 5, list
      .size() ); // Should still only be charly, dup and bin, charly_1, bin_1 - adding a string doesn't change of result
  }

  @Test
  public void testMergeRowMetaWithOriginStep() throws Exception {

    List<ValueMetaInterface> list =
      this.generateVList( new String[] { "phobos", "demos", "mars" }, new int[] { 6, 6, 6 } );
    list.add( 1, integer );
    RowMeta toMerge = new RowMeta();
    toMerge.setValueMetaList( list );

    rowMeta.mergeRowMeta( toMerge, "newOriginStep" );
    assertEquals( 7, rowMeta.size() );

    list = rowMeta.getValueMetaList();
    assertTrue( list.contains( integer ) );
    ValueMetaInterface found = null;
    ValueMetaInterface other = null;
    for ( ValueMetaInterface vm : list ) {
      if ( vm.getName().equals( "integer_1" ) ) {
        found = vm;
        break;
      } else {
        other = vm;
      }
    }
    assertNotNull( found );
    assertEquals( "newOriginStep", found.getOrigin() );
    assertNotNull( other );
    assertEquals( "originStep", other.getOrigin() );

  }

  @Test
  public void testGetFieldNames() {
    rowMeta.clear();
    fillRowMeta();
    String[] names = rowMeta.getFieldNames();
    assertEquals( 10, names.length );
    assertEquals( "sample", names[ 0 ] );
    for ( int i = 1; i < names.length; i++ ) {
      assertEquals( "", names[ i ] );
    }
  }

  @Test
  public void testHashCode() throws Exception {
    rowMeta.clear();
    Object[] objArray1 = new Object[] { new byte[] { 49, 50, 51 } };
    Object[] objArray2 = new Object[] { new byte[] { 49, 50, 51 } };
    Object[] different = new Object[] { new byte[] { 49, 50, 52 } };
    assertEquals( rowMeta.hashCode( objArray1 ), rowMeta.hashCode( objArray2 ) );
    org.junit.Assert.assertNotEquals( rowMeta.hashCode( objArray1 ), rowMeta.hashCode( different ) );
  }

  @Test
  public void testLockFreeCompareAndEqualsOverloads() throws Exception {
    RowMeta rm = new RowMeta();
    assertTrue( rm.isEmpty() );
    assertNull( rm.getValueMeta( -1 ) );
    assertNull( rm.getValueMeta( 0 ) );

    rm.addValueMeta( new ValueMetaString( "s" ) );
    rm.addValueMeta( new ValueMetaInteger( "n" ) );
    assertFalse( rm.isEmpty() );
    RowMeta cloned = rm.clone();

    Object[] r1 = new Object[] { "a", 1L };
    Object[] r2 = new Object[] { "a", 2L };
    Object[] r1Copy = new Object[] { "a", 1L };

    assertTrue( rm.equals( r1, r1Copy, new int[] { 0, 1 } ) );
    assertFalse( rm.equals( r1, r2, new int[] { 0, 1 } ) );
    assertEquals( 0, rm.compare( r1, r1Copy, new int[] { 0, 1 }, new int[] { 0, 1 } ) );
    assertTrue( rm.compare( r1, r2, new int[] { 0, 1 }, new int[] { 0, 1 } ) < 0 );
    assertEquals( 0, rm.compare( r1, cloned, r1Copy, new int[] { 0, 1 }, new int[] { 0, 1 } ) );
    assertTrue( rm.compare( r1, cloned, r2, new int[] { 0, 1 }, new int[] { 0, 1 } ) < 0 );
  }

  @Test
  public void testCompareAndEqualsUseSingleSnapshotAcrossConcurrentClear() throws Exception {
    RowMeta rm = new RowMeta();
    ValueMetaString clearOnCompare = new ValueMetaString( "s" ) {
      @Override
      public int compare( Object data1, Object data2 ) throws KettleValueException {
        rm.clear();
        return super.compare( data1, data2 );
      }

      @Override
      public int compare( Object data1, ValueMetaInterface meta2, Object data2 ) throws KettleValueException {
        rm.clear();
        return super.compare( data1, meta2, data2 );
      }
    };
    int[] fields = new int[] { 0, 1 };
    Object[] r1 = new Object[] { "a", 1L };
    Object[] r2 = new Object[] { "a", 1L };

    rm.addValueMeta( clearOnCompare );
    rm.addValueMeta( new ValueMetaInteger( "n" ) );
    assertTrue( rm.equals( r1, r2, fields ) );

    rm.addValueMeta( clearOnCompare );
    rm.addValueMeta( new ValueMetaInteger( "n" ) );
    assertEquals( 0, rm.compare( r1, r2, fields, fields ) );

    rm.addValueMeta( clearOnCompare );
    rm.addValueMeta( new ValueMetaInteger( "n" ) );
    assertEquals( 0, rm.compare( r1, rm, r2, fields, fields ) );
  }

  @Test
  public void testSetValueMetaListDefensivelyCopiesInputList() {
    RowMeta rm = new RowMeta();
    List<ValueMetaInterface> input = new ArrayList<>();
    input.add( new ValueMetaString( "s" ) );
    input.add( new ValueMetaInteger( "n" ) );
    rm.setValueMetaList( input );

    input.clear();

    assertEquals( 2, rm.size() );
    assertEquals( 2, rm.getValueMetaList().size() );
    assertEquals( "s", rm.getValueMeta( 0 ).getName() );
  }

  @Test
  public void testSetValueMetaListWithNullElementKeepsViewsConsistent() {
    RowMeta rm = new RowMeta();
    rm.addValueMeta( new ValueMetaString( "a" ) );
    ValueMetaInterface x = new ValueMetaString( "x" );
    ValueMetaInterface y = new ValueMetaString( "y" );

    try {
      rm.setValueMetaList( Arrays.asList( x, null, y ) );
      fail( "Expected NullPointerException for null element" );
    } catch ( NullPointerException expected ) {
      // expected
    }

    assertEquals( 3, rm.size() );
    assertEquals( Arrays.asList( x, null, y ), rm.getValueMetaList() );
    assertSame( x, rm.getValueMeta( 0 ) );
    assertNull( rm.getValueMeta( 1 ) );
    assertSame( y, rm.getValueMeta( 2 ) );
    assertEquals( 0, rm.indexOfValue( "x" ) );
  }

  @Test
  public void testAddValueMetaCacheFailureKeepsViewsConsistent() {
    RowMeta rm = new RowMeta();
    rm.addValueMeta( new ValueMetaString( "a" ) );
    ValueMetaInterface bad = mock( ValueMetaInterface.class );
    when( bad.getName() ).thenReturn( "b" ).thenThrow( new IllegalStateException( "boom" ) );

    try {
      rm.addValueMeta( bad );
      fail( "Expected IllegalStateException" );
    } catch ( IllegalStateException expected ) {
      // expected
    }

    assertEquals( 2, rm.size() );
    assertEquals( 2, rm.getValueMetaList().size() );
    assertSame( bad, rm.getValueMeta( 1 ) );
    assertEquals( 0, rm.indexOfValue( "a" ) );
  }

  @Test
  public void testAddValueMetaAtIndexCacheFailureKeepsViewsConsistent() {
    RowMeta rm = new RowMeta();
    ValueMetaInterface a = new ValueMetaString( "a" );
    ValueMetaInterface bad = mock( ValueMetaInterface.class );
    // 1st call: findAndCompare on initial add; 2nd call: storeMapping on initial add;
    // 3rd call: updateFrom after insert at index 0 -> throws
    when( bad.getName() ).thenReturn( "b" ).thenReturn( "b" ).thenThrow( new IllegalStateException( "boom" ) );
    rm.addValueMeta( a );
    rm.addValueMeta( bad );

    ValueMetaInterface c = new ValueMetaString( "c" );
    try {
      rm.addValueMeta( 0, c );
      fail( "Expected IllegalStateException" );
    } catch ( IllegalStateException expected ) {
      // expected
    }

    assertEquals( 3, rm.size() );
    List<ValueMetaInterface> list = rm.getValueMetaList();
    assertEquals( Arrays.asList( c, a, bad ), list );
    for ( int i = 0; i < list.size(); i++ ) {
      assertSame( list.get( i ), rm.getValueMeta( i ) );
    }
    assertEquals( 0, rm.indexOfValue( "c" ) );
    assertEquals( 1, rm.indexOfValue( "a" ) );
  }

  @Test
  public void testRemoveValueMetaCacheFailureKeepsViewsConsistent() {
    RowMeta rm = new RowMeta();
    ValueMetaInterface a = new ValueMetaString( "a" );
    ValueMetaInterface bad = mock( ValueMetaInterface.class );
    ValueMetaInterface d = new ValueMetaString( "d" );
    when( bad.getName() ).thenReturn( "b" ).thenReturn( "b" ).thenThrow( new IllegalStateException( "boom" ) );
    rm.addValueMeta( a );
    rm.addValueMeta( bad );
    rm.addValueMeta( d );

    try {
      rm.removeValueMeta( 0 );
      fail( "Expected IllegalStateException" );
    } catch ( IllegalStateException expected ) {
      // expected
    }

    assertEquals( 2, rm.size() );
    assertEquals( Arrays.asList( bad, d ), rm.getValueMetaList() );
    assertSame( bad, rm.getValueMeta( 0 ) );
    assertSame( d, rm.getValueMeta( 1 ) );
  }

  @Test
  public void testSetValueMetaCacheFailureKeepsViewsConsistent() {
    RowMeta rm = new RowMeta();
    rm.addValueMeta( new ValueMetaString( "a" ) );
    ValueMetaInterface bad = mock( ValueMetaInterface.class );
    // 1st call: indexOfValue duplicate check; 2nd call: replaceMapping -> throws
    when( bad.getName() ).thenReturn( "b" ).thenThrow( new IllegalStateException( "boom" ) );

    try {
      rm.setValueMeta( 0, bad );
      fail( "Expected IllegalStateException" );
    } catch ( IllegalStateException expected ) {
      // expected
    }

    assertEquals( 1, rm.size() );
    assertEquals( 1, rm.getValueMetaList().size() );
    assertSame( bad, rm.getValueMeta( 0 ) );
    assertSame( bad, rm.getValueMetaList().get( 0 ) );
  }

  @Test
  public void testOutOfRangeMutatorsThrowAndLeaveStateUnchanged() {
    RowMeta rm = new RowMeta();
    ValueMetaInterface a = new ValueMetaString( "a" );
    ValueMetaInterface b = new ValueMetaString( "b" );
    ValueMetaInterface extra = new ValueMetaString( "extra" );
    rm.addValueMeta( a );
    rm.addValueMeta( b );

    try {
      rm.addValueMeta( 3, extra );
      fail( "Expected IndexOutOfBoundsException" );
    } catch ( IndexOutOfBoundsException expected ) {
      // expected
    }
    try {
      rm.addValueMeta( -1, extra );
      fail( "Expected IndexOutOfBoundsException" );
    } catch ( IndexOutOfBoundsException expected ) {
      // expected
    }
    try {
      rm.setValueMeta( 2, extra );
      fail( "Expected IndexOutOfBoundsException" );
    } catch ( IndexOutOfBoundsException expected ) {
      // expected
    }
    try {
      rm.removeValueMeta( 2 );
      fail( "Expected IndexOutOfBoundsException" );
    } catch ( IndexOutOfBoundsException expected ) {
      // expected
    }

    assertAllViewsAgree( rm );
    assertEquals( 2, rm.size() );
    assertEquals( 0, rm.indexOfValue( "a" ) );
    assertEquals( 1, rm.indexOfValue( "b" ) );

    // Appending at index == size() is valid
    rm.addValueMeta( 2, extra );
    assertAllViewsAgree( rm );
    assertEquals( 3, rm.size() );
    assertSame( extra, rm.getValueMeta( 2 ) );
  }

  @Test
  public void testGetValueMetaListIsUnmodifiableSnapshot() {
    RowMeta rm = new RowMeta();
    rm.addValueMeta( new ValueMetaString( "a" ) );
    List<ValueMetaInterface> snapshot = rm.getValueMetaList();
    assertTrue( snapshot instanceof RandomAccess );

    try {
      snapshot.add( new ValueMetaString( "x" ) );
      fail( "Expected UnsupportedOperationException" );
    } catch ( UnsupportedOperationException expected ) {
      // expected
    }
    try {
      snapshot.set( 0, new ValueMetaString( "x" ) );
      fail( "Expected UnsupportedOperationException" );
    } catch ( UnsupportedOperationException expected ) {
      // expected
    }
    try {
      snapshot.remove( 0 );
      fail( "Expected UnsupportedOperationException" );
    } catch ( UnsupportedOperationException expected ) {
      // expected
    }

    rm.addValueMeta( new ValueMetaString( "z" ) );
    assertEquals( 1, snapshot.size() );
    assertEquals( 2, rm.size() );
  }

  @Test
  public void testAllViewsAgreeAfterEveryMutator() throws Exception {
    RowMeta rm = new RowMeta();
    assertAllViewsAgree( rm );

    rm.addValueMeta( new ValueMetaString( "a" ) );
    assertAllViewsAgree( rm );

    rm.addValueMeta( 0, new ValueMetaString( "b" ) );
    assertAllViewsAgree( rm );

    // Duplicate name triggers rename
    rm.addValueMeta( 1, new ValueMetaString( "a" ) );
    assertAllViewsAgree( rm );
    assertEquals( "a_1", rm.getValueMeta( 1 ).getName() );

    // Replace with duplicate name triggers rename
    rm.setValueMeta( 0, new ValueMetaString( "a" ) );
    assertAllViewsAgree( rm );
    assertEquals( "a_2", rm.getValueMeta( 0 ).getName() );

    rm.removeValueMeta( 1 );
    assertAllViewsAgree( rm );

    rm.removeValueMeta( "a_2" );
    assertAllViewsAgree( rm );

    RowMeta other = new RowMeta();
    other.addValueMeta( new ValueMetaString( "a" ) );
    other.addValueMeta( new ValueMetaInteger( "n" ) );
    rm.mergeRowMeta( other );
    assertAllViewsAgree( rm );

    rm.setValueMetaList( Arrays.asList( new ValueMetaString( "p" ), new ValueMetaInteger( "q" ) ) );
    assertAllViewsAgree( rm );

    rm.clear();
    assertAllViewsAgree( rm );
    assertTrue( rm.isEmpty() );
  }

  @Test
  public void testRowMetaCacheFindAndCompareTreatsOutOfRangeIndexAsMiss() {
    RowMeta.RowMetaCache cache = new RowMeta.RowMetaCache();
    cache.storeMapping( "a", 5 );
    cache.storeMapping( "neg", -1 );
    ValueMetaInterface[] metas = new ValueMetaInterface[] { new ValueMetaString( "a" ), new ValueMetaString( "b" ) };

    assertNull( cache.findAndCompare( "a", metas ) );
    assertFalse( cache.mapping.containsKey( "a" ) );
    assertNull( cache.findAndCompare( "neg", metas ) );
    assertFalse( cache.mapping.containsKey( "neg" ) );
  }

  @Test
  public void testPublishRequiresWriteLock() throws Exception {
    RowMeta rm = new RowMeta();
    rm.addValueMeta( new ValueMetaString( "a" ) );
    Method publish = RowMeta.class.getDeclaredMethod( "publish", ValueMetaInterface[].class, Consumer.class );
    publish.setAccessible( true );
    Consumer<ValueMetaInterface[]> noop = metas -> { };

    try {
      publish.invoke( rm, new ValueMetaInterface[ 0 ], noop );
      fail( "Expected IllegalMonitorStateException" );
    } catch ( InvocationTargetException e ) {
      assertTrue( e.getCause() instanceof IllegalMonitorStateException );
    }

    assertEquals( 1, rm.size() );
    assertEquals( "a", rm.getValueMeta( 0 ).getName() );
  }

  @Test
  public void testCloneRowReleasesWriteLockWhenRealCloneScanFails() throws Exception {
    RowMeta rm = new RowMeta();
    ValueMetaInterface bad = mock( ValueMetaInterface.class );
    when( bad.getName() ).thenReturn( "bad" );
    when( bad.requiresRealClone() ).thenThrow( new IllegalStateException( "boom" ) );
    rm.addValueMeta( bad );

    try {
      rm.cloneRow( new Object[] { "v" } );
      fail( "Expected IllegalStateException" );
    } catch ( IllegalStateException expected ) {
      // expected
    }

    ExecutorService exec = Executors.newSingleThreadExecutor();
    try {
      Future<?> future = exec.submit( () -> rm.addValueMeta( new ValueMetaString( "ok" ) ) );
      future.get( 2, TimeUnit.SECONDS );
    } finally {
      exec.shutdownNow();
    }
    assertEquals( 2, rm.size() );
  }

  @Test
  public void testSnapshotFormattingEmptyCloneAndCloneRow() throws Exception {
    RowMeta empty = new RowMeta();
    assertTrue( empty.clone().isEmpty() );
    assertEquals( "", empty.toString() );
    assertEquals( "", empty.toStringMeta() );

    RowMeta rm = new RowMeta();
    rm.addValueMeta( new ValueMetaString( "a" ) );
    rm.addValueMeta( new ValueMetaInteger( "b" ) );
    rm.addValueMeta( bin );
    assertTrue( rm.toString().contains( "a" ) && rm.toString().contains( ", " ) );
    assertTrue( rm.toStringMeta().contains( "String" ) && rm.toStringMeta().contains( ", " ) );

    byte[] bytes = new byte[] { 1, 2 };
    Object[] row = new Object[] { "v", 42L, bytes };
    Object[] cloned = rm.cloneRow( row );
    assertEquals( "v", cloned[ 0 ] );
    assertEquals( 42L, cloned[ 1 ] );
    assertEquals( 2, ( (byte[]) cloned[ 2 ] ).length );

    rm.setValueMetaList( Collections.emptyList() );
    assertTrue( rm.isEmpty() );
  }

  @Test
  public void testMergeRowMetaPublishesAtomically() {
    RowMeta target = new RowMeta();
    target.addValueMeta( new ValueMetaString( "a" ) );

    int[] observed = new int[] { -1, -1 };
    ValueMetaString colliding = new ValueMetaString( "a" ) {
      @Override
      public ValueMetaString clone() {
        observed[ 0 ] = target.size();
        observed[ 1 ] = target.getValueMetaList().size();
        return (ValueMetaString) super.clone();
      }
    };

    RowMeta incoming = new RowMeta();
    incoming.addValueMeta( new ValueMetaString( "b" ) );
    incoming.addValueMeta( colliding );
    incoming.addValueMeta( new ValueMetaString( "c" ) );

    target.mergeRowMeta( incoming, "originStep" );

    assertEquals( 1, observed[ 0 ] );
    assertEquals( 1, observed[ 1 ] );
    assertEquals( 4, target.size() );
    assertEquals( "a", target.getValueMeta( 0 ).getName() );
    assertEquals( "b", target.getValueMeta( 1 ).getName() );
    assertEquals( "a_1", target.getValueMeta( 2 ).getName() );
    assertEquals( "originStep", target.getValueMeta( 2 ).getOrigin() );
    assertEquals( "c", target.getValueMeta( 3 ).getName() );
    assertAllViewsAgree( target );
  }

  @Test
  public void testMergeRowMetaEdgeCasesAndExceptionAtomicity() {
    RowMeta target = new RowMeta();
    target.addValueMeta( new ValueMetaString( "a" ) );

    // Empty merge is a no-op
    target.mergeRowMeta( new RowMeta(), "emptyOrigin" );
    assertEquals( 1, target.size() );

    // Case-insensitive duplicates within incoming, originStepName, and null-named field
    RowMeta incoming = new RowMeta();
    incoming.addValueMeta( new ValueMetaString( "A" ) );
    incoming.addValueMeta( new ValueMetaString( "a" ) );
    incoming.addValueMeta( new ValueMetaString( null ) );
    incoming.addValueMeta( new ValueMetaString( "x" ) );

    target.mergeRowMeta( incoming, "step1" );
    assertEquals( 5, target.size() );
    assertEquals( "a", target.getValueMeta( 0 ).getName() );
    assertEquals( "A_1", target.getValueMeta( 1 ).getName() );
    assertEquals( "step1", target.getValueMeta( 1 ).getOrigin() );
    assertEquals( "a_1_1", target.getValueMeta( 2 ).getName() );
    assertEquals( "step1", target.getValueMeta( 2 ).getOrigin() );
    assertNull( target.getValueMeta( 3 ).getName() );
    assertEquals( "x", target.getValueMeta( 4 ).getName() );
    assertEquals( 1, target.indexOfValue( "A_1" ) );
    assertEquals( 2, target.indexOfValue( "a_1_1" ) );
    assertEquals( 4, target.indexOfValue( "x" ) );

    // Exception mid-merge leaves target untouched
    RowMeta failing = new RowMeta();
    failing.addValueMeta( new ValueMetaString( "newField" ) );
    failing.addValueMeta( new ValueMetaString( "a" ) {
      @Override
      public ValueMetaString clone() {
        throw new IllegalStateException( "clone failed" );
      }
    } );
    try {
      target.mergeRowMeta( failing, "step2" );
      fail( "Expected IllegalStateException" );
    } catch ( IllegalStateException expected ) {
      // expected
    }
    assertEquals( 5, target.size() );
    assertEquals( -1, target.indexOfValue( "newField" ) );
  }

  @Test
  public void testMergeRowMetaRenamesUnicodeCaseInsensitiveDuplicates() {
    RowMeta target = new RowMeta();
    target.addValueMeta( new ValueMetaString( "\u03c3" ) ); // Greek small sigma

    RowMeta incoming = new RowMeta();
    incoming.addValueMeta( new ValueMetaString( "\u03c2" ) ); // Greek final sigma; equalsIgnoreCase("\u03c3") is true

    target.mergeRowMeta( incoming, "unicodeStep" );

    assertEquals( 2, target.size() );
    assertEquals( "\u03c3", target.getValueMeta( 0 ).getName() );
    assertEquals( "\u03c2_1", target.getValueMeta( 1 ).getName() );
    assertEquals( "unicodeStep", target.getValueMeta( 1 ).getOrigin() );
  }

  private static void assertAllViewsAgree( RowMeta rm ) {
    List<ValueMetaInterface> list = rm.getValueMetaList();
    assertEquals( list.size(), rm.size() );
    assertEquals( list.isEmpty(), rm.isEmpty() );
    for ( int i = 0; i < list.size(); i++ ) {
      ValueMetaInterface expected = list.get( i );
      assertSame( expected, rm.getValueMeta( i ) );
      assertEquals( i, rm.indexOfValue( expected.getName() ) );
      assertSame( expected, rm.searchValueMeta( expected.getName() ) );
    }
  }

  private void fillRowMeta() {
    rowMeta.addValueMeta( 0, new ValueMetaString( "sample" ) );
    for ( int i = 1; i < 10; i++ ) {
      rowMeta.addValueMeta( i, new ValueMetaInteger( null ) );
    }
  }
}
