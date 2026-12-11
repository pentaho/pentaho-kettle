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
class GtIndex extends Index {

  static Index lessOrEqualCache( int column, ValueMetaInterface valueMeta, int rowsAmount ) {
    return new GtIndex( column, valueMeta, rowsAmount, true );
  }


  private final boolean isMatchingLessOrEqual;

  GtIndex( int column, ValueMetaInterface valueMeta, int rowsAmount ) {
    this( column, valueMeta, rowsAmount, false );
  }

  GtIndex( int column, ValueMetaInterface valueMeta, int rowsAmount, boolean isMatchingLessOrEqual ) {
    super( column, valueMeta, rowsAmount );
    this.isMatchingLessOrEqual = isMatchingLessOrEqual;
  }

  @Override
  void doApply( SearchingContext context, ValueMetaInterface lookupMeta, Object lookupValue ) throws KettleException {
    if ( context.hasSmallCandidates() && rows != null ) {
      filterSmallCandidates( context, lookupValue );
      return;
    }

    int firstValue = findInsertionPointOf( new IndexedValue( lookupValue, Integer.MAX_VALUE ) );
    final int length = values.length;
    if ( firstValue == length ) {
      // everything is less than lookupValue
      if ( isMatchingLessOrEqual ) {
        // then do nothing
        return;
      }
      context.setEmpty();
    } else {
      BitSet bitSet = context.getWorkingSet();

      int start;
      int end;
      if ( firstValue < length / 2 ) {
        start = 0;
        end = firstValue;
      } else {
        start = firstValue;
        end = length;
      }

      for ( int i = start; i < end; i++ ) {
        bitSet.set( values[ i ].row, true );
      }

      context.intersect( bitSet, ( start == 0 ) ^ isMatchingLessOrEqual );
    }
  }

  /**
   * Filters an existing small candidate set directly for {@code >} / {@code <=} without scanning the sorted index.
   *
   * @param context     search context in small-candidate mode
   * @param lookupValue lower/upper bound value
   * @throws KettleException if value comparison fails
   */
  private void filterSmallCandidates( SearchingContext context, Object lookupValue ) throws KettleException {
    int[] small = context.getSmallCandidates();
    int count = context.getSmallCount();
    int out = 0;
    for ( int i = 0; i < count; i++ ) {
      int row = small[ i ];
      int cmp = valueMeta.compare( rows[ row ][ column ], lookupValue );
      boolean matches = isMatchingLessOrEqual ? ( cmp <= 0 ) : ( cmp > 0 );
      if ( matches ) {
        small[ out++ ] = row;
      }
    }
    context.setSmallCount( out );
  }

  @Override
  int getRestrictionPower() {
    return -1000;
  }
}
