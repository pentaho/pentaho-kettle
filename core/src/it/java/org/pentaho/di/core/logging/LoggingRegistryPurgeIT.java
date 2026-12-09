/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.di.core.logging;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.di.core.Const;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertTrue;

/**
 * Real-runtime integration test (no mocks) verifying that {@link LoggingRegistry} honors
 * {@code KETTLE_LOGGING_REGISTRY_PURGE_TIMEOUT} and {@code KETTLE_MAX_LOGGING_REGISTRY_SIZE}
 * across multiple scheduled purge cycles.
 */
public class LoggingRegistryPurgeIT {

  private String previousTimeout;
  private String previousMaxSize;

  @Before
  public void setUp() {
    previousTimeout = System.getProperty( Const.KETTLE_LOGGING_REGISTRY_PURGE_TIMEOUT );
    previousMaxSize = System.getProperty( Const.KETTLE_MAX_LOGGING_REGISTRY_SIZE );
  }

  @After
  public void tearDown() {
    restoreProperty( Const.KETTLE_LOGGING_REGISTRY_PURGE_TIMEOUT, previousTimeout );
    restoreProperty( Const.KETTLE_MAX_LOGGING_REGISTRY_SIZE, previousMaxSize );
    LoggingRegistry registry = LoggingRegistry.getInstance();
    registry.updateFromProperties();
    registry.reset();
  }

  @Test
  public void testLoggingRegistryPurgeRespectsConfiguredTimeoutAcrossCycles() throws Exception {
    System.setProperty( Const.KETTLE_LOGGING_REGISTRY_PURGE_TIMEOUT, "200" );
    System.setProperty( Const.KETTLE_MAX_LOGGING_REGISTRY_SIZE, "10" );

    LoggingRegistry registry = LoggingRegistry.getInstance();
    registry.updateFromProperties();
    registry.schedulePurgeTimer();
    registry.reset();

    for ( int i = 0; i < 25; i++ ) {
      registry.registerLoggingSource( new SimpleLoggingObject( "it-reg-obj-" + i, LoggingObjectType.TRANS, null ) );
    }
    assertTrue( "Registry should exceed maxSize before scheduled purge", registry.getRegistryMapSize() > 10 );

    // Note: purgeRegistry() increments purgeTimerCount on purge and runPurgeCycle() increments it again,
    // so a single first cycle reaches 2. Wait for > 2 (at least 2 scheduled cycles) and verify a second
    // batch registered after the first purge is also purged.
    CountDownLatch waitLatch = new CountDownLatch( 1 );
    long deadline = System.currentTimeMillis() + 5_000L;
    while ( System.currentTimeMillis() < deadline && registry.getRegistryMapSize() > 10 ) {
      if ( waitLatch.await( 100L, TimeUnit.MILLISECONDS ) ) {
        break;
      }
    }
    assertTrue( "First purge cycle should trim registry size to maxSize (10)",
      registry.getRegistryMapSize() <= 10 );

    int countAfterFirstPurge = registry.getPurgeTimerCount();
    for ( int i = 0; i < 15; i++ ) {
      registry.registerLoggingSource( new SimpleLoggingObject( "it-reg-obj-batch2-" + i, LoggingObjectType.TRANS, null ) );
    }
    assertTrue( "Second batch should exceed maxSize before next scheduled purge",
      registry.getRegistryMapSize() > 10 );

    long secondDeadline = System.currentTimeMillis() + 5_000L;
    while ( System.currentTimeMillis() < secondDeadline
      && ( registry.getPurgeTimerCount() <= Math.max( 2, countAfterFirstPurge )
        || registry.getRegistryMapSize() > 10 ) ) {
      if ( waitLatch.await( 100L, TimeUnit.MILLISECONDS ) ) {
        break;
      }
    }

    assertTrue( "Scheduled purge timer should complete a subsequent cycle (> 2) within 5s at 200ms timeout",
      registry.getPurgeTimerCount() > Math.max( 2, countAfterFirstPurge ) );
    assertTrue( "Registry size should be purged down to configured maxSize (10) on subsequent cycle",
      registry.getRegistryMapSize() <= 10 );
  }

  private static void restoreProperty( String key, String value ) {
    if ( value == null ) {
      System.clearProperty( key );
    } else {
      System.setProperty( key, value );
    }
  }
}
