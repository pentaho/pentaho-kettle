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



package org.pentaho.di.trans.steps.databaselookup.readallcache;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.di.core.row.RowMeta;
import org.pentaho.di.core.row.value.ValueMetaDate;
import org.pentaho.di.core.row.value.ValueMetaInteger;
import org.pentaho.di.core.row.value.ValueMetaString;
import org.pentaho.di.trans.steps.databaselookup.DatabaseLookupData;
import org.pentaho.di.trans.steps.databaselookup.DatabaseLookupMeta;

import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.StringTokenizer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNull;

/**
 * @author Andrey Khayrutdinov
 */
public class ReadAllCacheTest {

  private DatabaseLookupData stepData;
  private RowMeta keysMeta;
  private Object[][] keys;
  private Object[][] data;

  @Before
  public void setUp() {
    stepData = new DatabaseLookupData();
    stepData.conditions = new int[ 4 ];

    keysMeta = new RowMeta();
    keysMeta.addValueMeta( new ValueMetaInteger() );
    keysMeta.addValueMeta( new ValueMetaString() );
    keysMeta.addValueMeta( new ValueMetaDate() );
    keysMeta.addValueMeta( new ValueMetaInteger() );

    keys = new Object[][] {
      new Object[] { 0L, "0", new Date( 0 ), null },
      new Object[] { 0L, "0", new Date( 50 ), null },
      new Object[] { 2L, "2", new Date( 200 ), null },
      new Object[] { 1L, "1", new Date( 100 ), null },
      new Object[] { 1L, "1", new Date( 150 ), null }
    };

    data = new Object[][] {
      new Object[] { 0 },
      new Object[] { 1 },
      new Object[] { 2 },
      new Object[] { 3 },
      new Object[] { 4 }
    };
  }

  @After
  public void tearDown() {
    stepData = null;
    keysMeta = null;
    keys = null;
    data = null;
  }

  @Test( expected = UnsupportedOperationException.class )
  public void storeRowInCache_ThrowsException() throws Exception {
    buildCache( "" ).storeRowInCache( new DatabaseLookupMeta(), keysMeta.clone(), keys[ 0 ], data[ 0 ] );
  }

  @Test
  public void hasDbConditionStopsSearching() throws Exception {
    stepData.hasDBCondition = true;
    assertNull( buildCache( "" ).getRowFromCache( keysMeta.clone(), keys[ 0 ] ) );
  }

  @Test
  public void lookup_Finds_Only() throws Exception {
    ReadAllCache cache = buildCache( "=,<,=,IS NULL" );
    Object[] found = cache.getRowFromCache( keysMeta.clone(), new Object[] { 1L, "2", new Date( 100 ), null } );
    assertArrayEquals( "(keys[0] == 1) && (keys[1] < '2') && (keys[2] == 100) --> row 3", data[ 3 ], found );
  }

  @Test
  public void lookup_Finds_FirstMatching() throws Exception {
    ReadAllCache cache = buildCache( "=,IS NOT NULL,<=,IS NULL" );
    Object[] found = cache.getRowFromCache( keysMeta.clone(), new Object[] { 1L, null, new Date( 1000000 ), null } );
    assertArrayEquals( "(keys[0] == 1) && (keys[2] < 1000000) --> row 3", data[ 3 ], found );
  }

  @Test
  public void lookup_Finds_WithBetweenOperator() throws Exception {
    RowMeta meta = keysMeta.clone();
    meta.setValueMeta( 3, new ValueMetaDate() );
    meta.addValueMeta( new ValueMetaInteger() );

    ReadAllCache cache = buildCache( "<>,IS NOT NULL,BETWEEN,IS NULL" );
    Object[] found = cache.getRowFromCache(
      meta, new Object[] { -1L, null, new Date( 140 ), new Date( 160 ), null } );
    assertArrayEquals( "(140 <= keys[2] <= 160) --> row 4", data[ 4 ], found );
  }

  @Test
  public void lookup_Finds_WithTwoBetweenOperators() throws Exception {
    RowMeta meta = new RowMeta();
    meta.addValueMeta( new ValueMetaInteger() );
    meta.addValueMeta( new ValueMetaString() );
    meta.addValueMeta( new ValueMetaString() );
    meta.addValueMeta( new ValueMetaDate() );
    meta.addValueMeta( new ValueMetaDate() );
    meta.addValueMeta( new ValueMetaInteger() );

    ReadAllCache cache = buildCache( ">,BETWEEN,BETWEEN,IS NULL" );
    Object[] found = cache.getRowFromCache(
      meta, new Object[] { -1L, "1", "3", new Date( 0 ), new Date( 1000 ), null } );
    assertArrayEquals( "('1' <= keys[1] <= '3') && (0 <= keys[2] <= 1000) --> row 2", data[ 2 ], found );
  }

  @Test
  public void lookup_DoesNotFind_FilteredByIndex() throws Exception {
    ReadAllCache cache = buildCache( "=,IS NOT NULL,>=,IS NOT NULL" );
    Object[] found = cache.getRowFromCache( keysMeta.clone(), new Object[] { 1L, null, new Date( 0 ), null } );
    assertNull( "(keys[3] != NULL) --> none", found );
  }

  @Test
  public void lookup_DoesNotFind_WithBetweenOperator() throws Exception {
    RowMeta meta = keysMeta.clone();
    meta.setValueMeta( 3, new ValueMetaDate() );
    meta.addValueMeta( new ValueMetaInteger() );

    ReadAllCache cache = buildCache( "<>,IS NOT NULL,BETWEEN,IS NULL" );
    Object[] found = cache.getRowFromCache(
      meta, new Object[] { -1L, null, new Date( 1000 ), new Date( 2000 ), null } );
    assertNull( "(1000 <= keys[2] <= 2000) --> none", found );
  }

  private ReadAllCache buildCache( String conditions ) throws Exception {
    StringTokenizer tokenizer = new StringTokenizer( conditions, "," );
    List<String> operators = Arrays.asList( DatabaseLookupMeta.conditionStrings );
    int conditionIndex = 0;
    while ( tokenizer.hasMoreElements() ) {
      String operator = tokenizer.nextToken();
      int index = operators.indexOf( operator );
      if ( index == -1 ) {
        throw new RuntimeException( conditions + " -- " + operator );
      }
      stepData.conditions[ conditionIndex ] = index;
      conditionIndex++;
    }

    ReadAllCache.Builder builder = new ReadAllCache.Builder( stepData, keys.length );
    builder.setKeysMeta( keysMeta );
    for ( int i = 0; i < keys.length; i++ ) {
      Object[] keyTuple = keys[ i ];
      Object[] dataTuple = data[ i ];
      builder.add( keyTuple, dataTuple );
    }
    return builder.build();
  }


  @Test
  public void lookup_HandlesAbsenceOfLookupValue() throws Exception {
    stepData = new DatabaseLookupData();
    stepData.conditions = new int[] { DatabaseLookupMeta.CONDITION_IS_NOT_NULL };

    ReadAllCache.Builder builder = new ReadAllCache.Builder( stepData, 2 );
    RowMeta keysMeta = new RowMeta();
    keysMeta.addValueMeta( new ValueMetaInteger() );
    builder.setKeysMeta( keysMeta );
    builder.add( new Object[] { null }, new Object[] { "null" } );
    builder.add( new Object[] { 1L }, new Object[] { "one" } );
    ReadAllCache cache = builder.build();

    Object[] found = cache.getRowFromCache( new RowMeta(), new Object[ 0 ] );
    assertArrayEquals( "(keys[1] == 1L) --> row 2", new Object[] { "one" }, found );
  }

  @Test
  public void repeatedMultiIndexLookupsWithSmallAndLargeCandidateSets() throws Exception {
    stepData = new DatabaseLookupData();
    stepData.conditions = new int[] { DatabaseLookupMeta.CONDITION_EQ, DatabaseLookupMeta.CONDITION_LE };

    // Group 1 has 4 rows (small-candidate fast path); Group 2 has 80 rows (BitSet fallback > SMALL_LIMIT).
    int total = 84;
    ReadAllCache.Builder builder = new ReadAllCache.Builder( stepData, total );
    RowMeta testKeysMeta = new RowMeta();
    testKeysMeta.addValueMeta( new ValueMetaInteger( "grp" ) );
    testKeysMeta.addValueMeta( new ValueMetaInteger( "seq" ) );
    builder.setKeysMeta( testKeysMeta );

    for ( long i = 0; i < 4; i++ ) {
      builder.add( new Object[] { 1L, i * 10 }, new Object[] { "small-" + i } );
    }
    for ( long i = 0; i < 80; i++ ) {
      builder.add( new Object[] { 2L, i * 10 }, new Object[] { "large-" + i } );
    }
    ReadAllCache cache = builder.build();

    assertArrayEquals( new Object[] { "small-0" }, cache.getRowFromCache( testKeysMeta, new Object[] { 1L, 25L } ) );
    assertNull( cache.getRowFromCache( testKeysMeta, new Object[] { 1L, -1L } ) );
    assertArrayEquals( new Object[] { "large-0" }, cache.getRowFromCache( testKeysMeta, new Object[] { 2L, 500L } ) );
    assertNull( cache.getRowFromCache( testKeysMeta, new Object[] { 2L, -5L } ) );
    assertArrayEquals( new Object[] { "small-0" }, cache.getRowFromCache( testKeysMeta, new Object[] { 1L, 0L } ) );
  }

  @Test
  public void smallCandidateFastPathAcrossAllIndexTypesAndBetween() throws Exception {
    stepData = new DatabaseLookupData();
    stepData.conditions = new int[] {
      DatabaseLookupMeta.CONDITION_EQ,
      DatabaseLookupMeta.CONDITION_NE,
      DatabaseLookupMeta.CONDITION_LT,
      DatabaseLookupMeta.CONDITION_GE,
      DatabaseLookupMeta.CONDITION_GT,
      DatabaseLookupMeta.CONDITION_IS_NULL,
      DatabaseLookupMeta.CONDITION_BETWEEN
    };

    RowMeta testKeysMeta = new RowMeta();
    for ( int i = 0; i < 7; i++ ) {
      testKeysMeta.addValueMeta( new ValueMetaInteger( "k" + i ) );
    }
    ReadAllCache.Builder builder = new ReadAllCache.Builder( stepData, 3 );
    builder.setKeysMeta( testKeysMeta );
    builder.add( new Object[] { 1L, 99L, 5L, 10L, 20L, null, 50L }, new Object[] { "row0" } );
    builder.add( new Object[] { 1L, 10L, 5L, 10L, 20L, null, 50L }, new Object[] { "row1" } );
    builder.add( new Object[] { 1L, 10L, 5L, 10L, 20L, 1L, 50L }, new Object[] { "row2" } );
    ReadAllCache cache = builder.build();

    RowMeta lookupMeta = new RowMeta();
    for ( int i = 0; i < 8; i++ ) {
      lookupMeta.addValueMeta( new ValueMetaInteger( "l" + i ) );
    }
    // Matches row1 (k0=1, k1!=99, k2<10, k3>=10, k4>15, k5 IS NULL, k6 BETWEEN 40 AND 60)
    assertArrayEquals( new Object[] { "row1" },
      cache.getRowFromCache( lookupMeta, new Object[] { 1L, 99L, 10L, 10L, 15L, null, 40L, 60L } ) );
    // Misses BETWEEN on small candidates
    assertNull(
      cache.getRowFromCache( lookupMeta, new Object[] { 1L, 99L, 10L, 10L, 15L, null, 60L, 70L } ) );
  }

  @Test
  public void overlappingLookupsAndExceptionRecoveryReuseContext() throws Exception {
    stepData = new DatabaseLookupData();
    stepData.conditions = new int[] { DatabaseLookupMeta.CONDITION_EQ, DatabaseLookupMeta.CONDITION_LE };

    java.util.concurrent.atomic.AtomicReference<ReadAllCache> cacheRef = new java.util.concurrent.atomic.AtomicReference<>();
    java.util.concurrent.atomic.AtomicBoolean triggerNested = new java.util.concurrent.atomic.AtomicBoolean( false );
    java.util.concurrent.atomic.AtomicBoolean triggerFailure = new java.util.concurrent.atomic.AtomicBoolean( false );
    java.util.concurrent.atomic.AtomicReference<Object[]> nestedHit = new java.util.concurrent.atomic.AtomicReference<>();
    java.util.concurrent.atomic.AtomicReference<Object[]> nestedMiss = new java.util.concurrent.atomic.AtomicReference<>();

    RowMeta testKeysMeta = new RowMeta();
    ValueMetaInteger hookMeta = new ValueMetaInteger( "grp" ) {
      @Override
      public int compare( Object data1, Object data2 ) throws org.pentaho.di.core.exception.KettleValueException {
        if ( triggerFailure.compareAndSet( true, false ) ) {
          throw new IllegalStateException( "simulated lookup failure" );
        }
        if ( triggerNested.compareAndSet( true, false ) ) {
          try {
            nestedHit.set( cacheRef.get().getRowFromCache( testKeysMeta, new Object[] { 2L, 20L } ) );
            nestedMiss.set( cacheRef.get().getRowFromCache( testKeysMeta, new Object[] { 99L, 20L } ) );
          } catch ( org.pentaho.di.core.exception.KettleException e ) {
            throw new IllegalStateException( e );
          }
        }
        return super.compare( data1, data2 );
      }
    };
    testKeysMeta.addValueMeta( hookMeta );
    testKeysMeta.addValueMeta( new ValueMetaInteger( "seq" ) );

    ReadAllCache.Builder builder = new ReadAllCache.Builder( stepData, 2 );
    builder.setKeysMeta( testKeysMeta );
    builder.add( new Object[] { 1L, 10L }, new Object[] { "one" } );
    builder.add( new Object[] { 2L, 20L }, new Object[] { "two" } );
    ReadAllCache cache = builder.build();
    cacheRef.set( cache );

    // Overlapping lookup while outer lookup holds reusableContext (exercises contention fallback).
    triggerNested.set( true );
    Object[] outerResult = cache.getRowFromCache( testKeysMeta, new Object[] { 1L, 10L } );
    assertArrayEquals( new Object[] { "one" }, outerResult );
    assertArrayEquals( new Object[] { "two" }, nestedHit.get() );
    assertNull( nestedMiss.get() );

    // Exception during lookup must release reusableContext so subsequent lookups succeed.
    triggerFailure.set( true );
    try {
      cache.getRowFromCache( testKeysMeta, new Object[] { 1L, 10L } );
      org.junit.Assert.fail( "Expected simulated lookup failure" );
    } catch ( IllegalStateException expected ) {
      org.junit.Assert.assertEquals( "simulated lookup failure", expected.getMessage() );
    }
    assertArrayEquals( new Object[] { "two" }, cache.getRowFromCache( testKeysMeta, new Object[] { 2L, 20L } ) );
  }
}
