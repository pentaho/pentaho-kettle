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

package org.pentaho.di.core.logging;

import org.junit.After;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class KettleLogStoreTest {

  @After
  public void tearDown() {
    if ( KettleLogStore.isInitialized() ) {
      KettleLogStore.getInstance().reset();
    }
  }

  @Test
  public void testLogCleanerSurvivesExceptionAndContinuesPurging() throws Exception {
    KettleLogStore.init( 100, 1 );
    KettleLogStore store = KettleLogStore.getInstance();

    AtomicInteger invocations = new AtomicInteger( 0 );
    CountDownLatch purgedLatch = new CountDownLatch( 1 );
    LoggingBuffer flakyBuffer = new LoggingBuffer( 100 ) {
      @Override
      public void removeBufferLinesBefore( long minTimeBoundary ) {
        if ( invocations.incrementAndGet() == 1 ) {
          throw new IllegalStateException( "Simulated cleaner failure" );
        }
        super.removeBufferLinesBefore( minTimeBoundary );
        purgedLatch.countDown();
      }
    };

    Field appenderField = KettleLogStore.class.getDeclaredField( "appender" );
    appenderField.setAccessible( true );
    appenderField.set( store, flakyBuffer );

    // Add an expired log event (5 minutes old)
    long fiveMinutesAgo = System.currentTimeMillis() - TimeUnit.MINUTES.toMillis( 5 );
    LogMessage msg = new LogMessage( "old log line", "ch-1", LogLevel.BASIC );
    flakyBuffer.addLogggingEvent( new KettleLoggingEvent( msg, fiveMinutesAgo, LogLevel.BASIC ) );
    assertEquals( 1, flakyBuffer.size() );

    ScheduledExecutorService executor = store.replaceLogCleaner( 1, 10L, 30L );
    assertNotNull( executor );

    assertTrue( "Cleaner should recover and run subsequent cycle within timeout",
      purgedLatch.await( 3, TimeUnit.SECONDS ) );
    assertTrue( "Cleaner should have run at least twice (recovering after first exception)",
      invocations.get() >= 2 );
    assertEquals( "Expired log line for ch-1 should be purged on subsequent cycle after failure",
      0, flakyBuffer.getBuffer( "ch-1", false ).length() );
    assertTrue( "Cleaner error should be logged via Kettle logging rather than printStackTrace",
      flakyBuffer.getBuffer().toString().contains( "Unexpected error during KettleLogStore cleanup cycle" ) );
  }
}
