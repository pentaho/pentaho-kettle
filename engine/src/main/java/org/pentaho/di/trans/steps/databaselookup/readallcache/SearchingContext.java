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

import java.util.BitSet;

/**
 * @author Andrey Khayrutdinov
 */
class SearchingContext {
  /** Maximum candidate count kept in {@link #smallCandidates} before falling back to {@link BitSet} operations. */
  static final int SMALL_LIMIT = 64;

  private BitSet candidates;
  private boolean noResult;
  private boolean initialized;
  private int amount;

  private BitSet working;

  private final int[] smallCandidates = new int[ SMALL_LIMIT ];
  private int smallCount = -1;

  public SearchingContext() {
    candidates = null;
    noResult = false;
    initialized = false;
  }

  boolean isEmpty() {
    return noResult;
  }

  /**
   * @return {@code true} once at least one index restriction has narrowed this context
   */
  boolean isInitialized() {
    return initialized;
  }

  /**
   * @return {@code true} when this context holds a small sorted candidate list in {@link #smallCandidates}
   */
  boolean hasSmallCandidates() {
    return !noResult && smallCount >= 0;
  }

  /**
   * @return number of valid entries in {@link #smallCandidates}, or {@code -1} when not in small-candidate mode
   */
  int getSmallCount() {
    return smallCount;
  }

  /**
   * @return backing array for small-candidate mode (indices {@code 0 .. getSmallCount() - 1}, sorted ascending)
   */
  int[] getSmallCandidates() {
    return smallCandidates;
  }

  /**
   * Commits the active count of {@link #smallCandidates}, marking the context empty when {@code count <= 0}.
   *
   * @param count number of surviving candidate row indices
   */
  void setSmallCount( int count ) {
    if ( count <= 0 ) {
      setEmpty();
    } else {
      smallCount = count;
      initialized = true;
    }
  }

  void setEmpty() {
    noResult = true;
    initialized = true;
    smallCount = -1;
  }

  BitSet getCandidates() {
    if ( noResult ) {
      if ( candidates == null ) {
        candidates = new BitSet( 0 );
      } else {
        candidates.clear();
      }
      return candidates;
    }
    if ( candidates == null ) {
      candidates = new BitSet( amount );
    }
    if ( smallCount >= 0 ) {
      candidates.clear();
      for ( int i = 0; i < smallCount; i++ ) {
        candidates.set( smallCandidates[ i ] );
      }
      smallCount = -1;
    } else if ( !initialized ) {
      candidates.set( 0, amount, true );
      initialized = true;
    }
    return candidates;
  }

  void init( int amount ) {
    this.amount = amount;
    this.noResult = false;
    this.initialized = false;
    this.smallCount = -1;
    if ( candidates != null ) {
      candidates.clear();
    }
  }

  BitSet getWorkingSet() {
    if ( working == null ) {
      working = new BitSet( amount );
    } else {
      working.clear();
    }
    return working;
  }

  void intersect( BitSet set, boolean inverse ) {
    if ( noResult ) {
      return;
    }
    if ( smallCount >= 0 ) {
      intersectSmall( set, inverse );
      return;
    }
    if ( !initialized ) {
      intersectFirst( set, inverse );
      return;
    }
    if ( inverse ) {
      candidates.andNot( set );
    } else {
      candidates.and( set );
    }
    checkEmpty();
  }

  /**
   * Compacts {@link #smallCandidates} in place against {@code set}.
   *
   * @param set     bit set of rows matching (or excluded by) an index restriction
   * @param inverse {@code true} to exclude rows present in {@code set}, {@code false} to retain them
   */
  private void intersectSmall( BitSet set, boolean inverse ) {
    int out = 0;
    for ( int i = 0; i < smallCount; i++ ) {
      int row = smallCandidates[ i ];
      if ( set.get( row ) != inverse ) {
        smallCandidates[ out++ ] = row;
      }
    }
    setSmallCount( out );
  }

  /**
   * Applies the first {@link BitSet} restriction lazily without pre-filling all {@link #amount} bits when
   * {@code inverse} is {@code false}.
   *
   * @param set     bit set produced by the first index
   * @param inverse {@code true} to compute the complement against {@code [0, amount)}
   */
  private void intersectFirst( BitSet set, boolean inverse ) {
    if ( !inverse ) {
      if ( set == working ) {
        BitSet tmp = candidates;
        candidates = working;
        working = tmp;
      } else {
        ensureCandidates().clear();
        candidates.or( set );
      }
    } else {
      BitSet target = ensureCandidates();
      target.set( 0, amount, true );
      target.andNot( set );
    }
    initialized = true;
    checkEmpty();
  }

  /**
   * Lazily allocates {@link #candidates} sized to {@link #amount}.
   *
   * @return the non-null {@link #candidates} bit set
   */
  private BitSet ensureCandidates() {
    if ( candidates == null ) {
      candidates = new BitSet( amount );
    }
    return candidates;
  }

  private void checkEmpty() {
    if ( candidates.nextSetBit( 0 ) == -1 ) {
      setEmpty();
    }
  }
}
