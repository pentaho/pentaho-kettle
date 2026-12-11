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

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Real-runtime integration test (no mocks) verifying that {@link LoggingRegistry} honors
 * {@code KETTLE_LOGGING_REGISTRY_PURGE_TIMEOUT} and {@code KETTLE_MAX_LOGGING_REGISTRY_SIZE}
 * across multiple scheduled purge cycles.
 */
public class LoggingRegistryPurgeIT {

  private static final long CI_WAIT_TIMEOUT_MS = 15_000L;
  private static final long POLL_INTERVAL_MS = 100L;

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
    awaitCondition( CI_WAIT_TIMEOUT_MS, () -> registry.getRegistryMapSize() <= 10 && registry.getPurgeTimerCount() >= 2 );
    assertTrue( "First purge cycle should trim registry size to maxSize (10)",
      registry.getRegistryMapSize() <= 10 );

    int countAfterFirstPurge = registry.getPurgeTimerCount();
    for ( int i = 0; i < 15; i++ ) {
      registry.registerLoggingSource( new SimpleLoggingObject( "it-reg-obj-batch2-" + i, LoggingObjectType.TRANS, null ) );
    }

    awaitCondition( CI_WAIT_TIMEOUT_MS,
      () -> registry.getPurgeTimerCount() > Math.max( 2, countAfterFirstPurge ) && registry.getRegistryMapSize() <= 10 );

    assertTrue( "Scheduled purge timer should complete a subsequent cycle (> 2) within 15s at 200ms timeout",
      registry.getPurgeTimerCount() > Math.max( 2, countAfterFirstPurge ) );
    assertTrue( "Registry size should be purged down to configured maxSize (10) on subsequent cycle",
      registry.getRegistryMapSize() <= 10 );
  }

  @Test
  public void testScheduledPurgeBoundsRegistryWithActiveFileWriterBuffers() throws Exception {
    System.setProperty( Const.KETTLE_LOGGING_REGISTRY_PURGE_TIMEOUT, "200" );
    System.setProperty( Const.KETTLE_MAX_LOGGING_REGISTRY_SIZE, "20" );

    LoggingRegistry registry = LoggingRegistry.getInstance();
    registry.updateFromProperties();
    registry.schedulePurgeTimer();
    registry.reset();

    // Register 8 active buffered channels that must stay protected during purging
    for ( int i = 0; i < 8; i++ ) {
      String id = registry.registerLoggingSource(
        new SimpleLoggingObject( "it-buffered-" + i, LoggingObjectType.JOB, null ), true );
      registry.registerLogChannelFileWriterBuffer( new LogChannelFileWriterBuffer( id ) );
    }
    for ( int i = 0; i < 30; i++ ) {
      registry.registerLoggingSource(
        new SimpleLoggingObject( "it-removable-b1-" + i, LoggingObjectType.TRANS, null ), true );
    }

    awaitCondition( CI_WAIT_TIMEOUT_MS, () -> registry.getPurgeTimerCount() >= 2 && registry.getRegistryMapSize() <= 18 );

    assertEquals( "Active buffered channels must remain protected",
      8, registry.getLogChannelFileWriterBufferIds().size() );
    assertTrue( "First scheduled purge should trim registry to <= 90% of maxSize (18), actual="
      + registry.getRegistryMapSize(), registry.getRegistryMapSize() <= 18 );

    // Second burst under sustained load while active buffers remain open
    int countAfterFirstBurst = registry.getPurgeTimerCount();
    for ( int i = 0; i < 20; i++ ) {
      registry.registerLoggingSource(
        new SimpleLoggingObject( "it-removable-b2-" + i, LoggingObjectType.TRANS, null ), true );
    }

    awaitCondition( CI_WAIT_TIMEOUT_MS,
      () -> registry.getPurgeTimerCount() > countAfterFirstBurst && registry.getRegistryMapSize() <= 18 );

    assertEquals( "Active buffered channels must still remain protected after second cycle",
      8, registry.getLogChannelFileWriterBufferIds().size() );
    assertTrue( "Second scheduled purge should keep registry <= 18, actual="
      + registry.getRegistryMapSize(), registry.getRegistryMapSize() <= 18 );
  }

  @Test
  public void testScheduledPurgePrunesDeadChildrenFromSurvivingParent() throws Exception {
    System.setProperty( Const.KETTLE_LOGGING_REGISTRY_PURGE_TIMEOUT, "200" );
    System.setProperty( Const.KETTLE_MAX_LOGGING_REGISTRY_SIZE, "10" );

    LoggingRegistry registry = LoggingRegistry.getInstance();
    registry.updateFromProperties();
    registry.schedulePurgeTimer();
    registry.reset();

    SimpleLoggingObject rootParent = new SimpleLoggingObject( "it-carte-root", LoggingObjectType.CARTE, null );
    String parentId = registry.registerLoggingSource( rootParent, false );
    LoggingObjectInterface registeredParent = registry.getLoggingObject( parentId );

    for ( int i = 0; i < 40; i++ ) {
      registry.registerLoggingSource(
        new SimpleLoggingObject( "it-child-job-" + i, LoggingObjectType.JOB, registeredParent ), true );
    }

    // Wait for a complete purge cycle (purgeTimerCount >= 2 guarantees removeOrphans() has finished)
    awaitCondition( CI_WAIT_TIMEOUT_MS,
      () -> registry.getPurgeTimerCount() >= 2 && registry.getRegistryMapSize() <= 10
        && allTrackedChildrenAreLive( registry, parentId ) );

    assertTrue( "Scheduled purge should trim registry to <= 10, actual=" + registry.getRegistryMapSize(),
      registry.getRegistryMapSize() <= 10 );

    List<String> trackedChildren = registry.dumpChildren().get( parentId );
    assertNotNull( "Surviving parent should retain live children list", trackedChildren );
    Map<String, LoggingObjectInterface> liveItems = registry.dumpItems();
    for ( String childId : trackedChildren ) {
      assertTrue( "childrenMap should not retain purged child ID " + childId,
        liveItems.containsKey( childId ) );
    }
  }

  private static boolean allTrackedChildrenAreLive( LoggingRegistry registry, String parentId ) {
    List<String> trackedChildren = registry.dumpChildren().get( parentId );
    if ( trackedChildren == null ) {
      return false;
    }
    Map<String, LoggingObjectInterface> liveItems = registry.dumpItems();
    for ( String childId : trackedChildren ) {
      if ( !liveItems.containsKey( childId ) ) {
        return false;
      }
    }
    return true;
  }

  private static void awaitCondition( long timeoutMs, BooleanSupplier condition ) throws InterruptedException {
    CountDownLatch waitLatch = new CountDownLatch( 1 );
    long deadline = System.currentTimeMillis() + timeoutMs;
    while ( System.currentTimeMillis() < deadline && !condition.getAsBoolean() ) {
      if ( waitLatch.await( POLL_INTERVAL_MS, TimeUnit.MILLISECONDS ) ) {
        break;
      }
    }
  }

  private static void restoreProperty( String key, String value ) {
    if ( value == null ) {
      System.clearProperty( key );
    } else {
      System.setProperty( key, value );
    }
  }
}
