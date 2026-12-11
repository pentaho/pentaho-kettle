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

import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.row.ValueMetaInterface;

import java.util.BitSet;

/**
 * @author Andrey Khayrutdinov
 */
class EqIndex extends Index {

  static Index nonEqualityIndex( int column, ValueMetaInterface valueMeta, int rowsAmount ) {
    return new EqIndex( column, valueMeta, rowsAmount, true );
  }


  private final boolean isMatchingNonEquality;

  EqIndex( int column, ValueMetaInterface valueMeta, int rowsAmount ) {
    this( column, valueMeta, rowsAmount, false );
  }

  private EqIndex( int column, ValueMetaInterface valueMeta, int rowsAmount, boolean isMatchingNonEquality ) {
    super( column, valueMeta, rowsAmount );
    this.isMatchingNonEquality = isMatchingNonEquality;
  }

  @Override
  void doApply( SearchingContext context,
                ValueMetaInterface lookupMeta, Object lookupValue ) throws KettleException {
    if ( context.hasSmallCandidates() && rows != null ) {
      filterSmallCandidates( context, lookupValue );
      return;
    }

    int firstValue = findInsertionPointOf( new IndexedValue( lookupValue, -1 ) );
    final int length = values.length;
    if ( firstValue == length || valueMeta.compare( values[ firstValue ].key, lookupValue ) != 0 ) {
      // nothing was found
      if ( isMatchingNonEquality ) {
        // everything is acceptable, just do nothing
        return;
      }
      context.setEmpty();
      return;
    }

    if ( !context.isInitialized() && !isMatchingNonEquality ) {
      applyFirstEquality( context, lookupValue, firstValue, length );
      return;
    }

    BitSet bitSet = context.getWorkingSet();
    bitSet.set( values[ firstValue ].row, true );
    int lastValue = firstValue + 1;
    while ( lastValue != length && valueMeta.compare( values[ lastValue ].key, lookupValue ) == 0 ) {
      bitSet.set( values[ lastValue ].row, true );
      lastValue++;
    }

    context.intersect( bitSet, isMatchingNonEquality );
  }

  /**
   * Filters an existing small candidate set directly against {@code rows[row][column]} without allocating a
   * {@link BitSet} or running binary search.
   *
   * @param context     search context in small-candidate mode
   * @param lookupValue value to compare against
   * @throws KettleException if value comparison fails
   */
  private void filterSmallCandidates( SearchingContext context, Object lookupValue ) throws KettleException {
    int[] small = context.getSmallCandidates();
    int count = context.getSmallCount();
    int out = 0;
    for ( int i = 0; i < count; i++ ) {
      int row = small[ i ];
      boolean eq = valueMeta.compare( rows[ row ][ column ], lookupValue ) == 0;
      if ( eq != isMatchingNonEquality ) {
        small[ out++ ] = row;
      }
    }
    context.setSmallCount( out );
  }

  /**
   * Populates {@code context} for the first equality restriction: uses {@link SearchingContext#getSmallCandidates()}
   * when at most {@link SearchingContext#SMALL_LIMIT} rows match, otherwise falls back to {@link BitSet}.
   *
   * @param context     uninitialized search context
   * @param lookupValue value to match
   * @param firstValue  index of the first matching entry in {@link #values}
   * @param length      total number of entries in {@link #values}
   * @throws KettleException if value comparison fails
   */
  private void applyFirstEquality( SearchingContext context, Object lookupValue, int firstValue, int length )
    throws KettleException {
    int lastValue = firstValue + 1;
    while ( lastValue != length && valueMeta.compare( values[ lastValue ].key, lookupValue ) == 0 ) {
      lastValue++;
    }
    int matchCount = lastValue - firstValue;
    if ( matchCount <= SearchingContext.SMALL_LIMIT ) {
      int[] small = context.getSmallCandidates();
      for ( int i = 0; i < matchCount; i++ ) {
        small[ i ] = values[ firstValue + i ].row;
      }
      context.setSmallCount( matchCount );
      return;
    }
    BitSet bitSet = context.getWorkingSet();
    for ( int i = firstValue; i < lastValue; i++ ) {
      bitSet.set( values[ i ].row, true );
    }
    context.intersect( bitSet, false );
  }

  @Override
  int getRestrictionPower() {
    // "==" is a good restriction, whereas "!=" is quite weak
    return isMatchingNonEquality ? Short.MAX_VALUE : Short.MIN_VALUE;
  }
}
