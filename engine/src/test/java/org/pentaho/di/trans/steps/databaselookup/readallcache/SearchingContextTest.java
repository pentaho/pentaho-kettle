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

import org.junit.Test;

import java.util.BitSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * @author Andrey Khayrutdinov
 */
public class SearchingContextTest {

  @Test
  public void returnsClearWorkingSet() {
    SearchingContext ctx = new SearchingContext();
    ctx.init( 4 );
    ctx.getWorkingSet().set( 1 );
    assertEquals( "Should return cleared object", -1, ctx.getWorkingSet().nextSetBit( 0 ) );
  }

  @Test
  public void intersectionDetectsBecomingEmpty() {

    SearchingContext ctx = new SearchingContext();
    ctx.init( 4 );

    BitSet set = ctx.getWorkingSet();
    set.set( 1 );
    set.set( 2 );
    ctx.intersect( set, false );
    assertFalse( ctx.isEmpty() );

    set = ctx.getWorkingSet();
    ctx.intersect( set, false );
    assertTrue( ctx.isEmpty() );
    // Intersecting an already-empty context is a no-op
    ctx.intersect( set, true );
    assertTrue( ctx.isEmpty() );
    assertEquals( -1, ctx.getCandidates().nextSetBit( 0 ) );
  }

  @Test
  public void smallCandidatesAndExternalBitSetIntersection() {
    SearchingContext ctx = new SearchingContext();
    ctx.init( 5 );
    // Uninitialized getCandidates returns all bits set
    assertEquals( 5, ctx.getCandidates().cardinality() );

    ctx.init( 5 );
    int[] small = ctx.getSmallCandidates();
    small[ 0 ] = 1;
    small[ 1 ] = 3;
    ctx.setSmallCount( 2 );
    assertTrue( ctx.hasSmallCandidates() );

    BitSet filter = new BitSet( 5 );
    filter.set( 1 );
    ctx.intersect( filter, true ); // inverse: excludes 1, leaves 3
    assertFalse( ctx.isEmpty() );
    assertEquals( 1, ctx.getSmallCount() );
    assertEquals( 3, ctx.getCandidates().nextSetBit( 0 ) );

    // External (non-working) BitSet as first intersection
    ctx.init( 4 );
    BitSet external = new BitSet( 4 );
    external.set( 2 );
    ctx.intersect( external, false );
    assertEquals( 2, ctx.getCandidates().nextSetBit( 0 ) );
  }
}
