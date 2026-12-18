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

import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.junit.MockitoJUnitRunner;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.hamcrest.Matchers.lessThan;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThat;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@RunWith( MockitoJUnitRunner.class )
public class LoggingRegistryTest {
  public static final String LOG_CHANEL_ID_PARENT = "parent-chanel-id";
  public static final String LOG_CHANEL_ID_CHILD = "child-chanel-id";
  public static final String STRING_DEFAULT = "<def>";
  public static final String ROOT_ID = UUID.randomUUID().toString();

  @Test
  public void correctLogIdReturned_WhenLogObjectRegisteredAlready() {
    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();

    LoggingObject parent = new LoggingObject( new SimpleLoggingObject( "parent", LoggingObjectType.TRANS, null ) );
    parent.setLogChannelId( LOG_CHANEL_ID_PARENT );

    LoggingObject child = new LoggingObject( new SimpleLoggingObject( "child", LoggingObjectType.STEP, parent ) );
    child.setLogChannelId( LOG_CHANEL_ID_CHILD );

    loggingRegistry.getMap().put( STRING_DEFAULT, child );

    String logChanelId = loggingRegistry.registerLoggingSource( child );

    assertEquals( LOG_CHANEL_ID_CHILD, logChanelId );
  }

  @Test
  public void testRegisterFileWriter() {
    String id = "1";

    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();
    LogChannelFileWriterBuffer buffer = new LogChannelFileWriterBuffer( id );
    loggingRegistry.registerLogChannelFileWriterBuffer( buffer );

    assertNotNull( loggingRegistry.getLogChannelFileWriterBuffer( id ) );
  }

  @Test
  public void testFileWritersIds() {
    String id = "1";

    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();
    LogChannelFileWriterBuffer buffer = new LogChannelFileWriterBuffer( id );
    loggingRegistry.registerLogChannelFileWriterBuffer( buffer );

    assertNotNull( loggingRegistry.getLogChannelFileWriterBufferIds() );
  }

  @Test
  public void testRemoveFileWriter() {
    String id = "1";

    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();
    LogChannelFileWriterBuffer buffer = new LogChannelFileWriterBuffer( id );
    loggingRegistry.registerLogChannelFileWriterBuffer( buffer );

    loggingRegistry.removeLogChannelFileWriterBuffer( id );

    assertNull( loggingRegistry.getLogChannelFileWriterBuffer( id ) );
  }

  @Test
  public void getLogChannelFileWriterBufferTest() {
    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();
    Map<String, LogChannelFileWriterBuffer> fileWriterBuffers = getDummyFileWriterBuffers();

    loggingRegistry.setFileWriterBuffers( fileWriterBuffers );
    loggingRegistry.setChildrenMap( getDummyChildrenMap() );

    assertEquals( "dc8c1482-30ab-4d0f-b9f6-e4c32a627bf0", loggingRegistry.getLogChannelFileWriterBuffer( "dcffc35f-c74f-4e37-b463-97313998ea20" ).getLogChannelId() );

    //Switch the order of the writers
    fileWriterBuffers.remove( "7c1526bc-789e-4f5a-8d68-1f9c39488ceb" );
    fileWriterBuffers.put( "7c1526bc-789e-4f5a-8d68-1f9c39488ceb", new LogChannelFileWriterBuffer( "7c1526bc-789e-4f5a-8d68-1f9c39488ceb" ) );
    loggingRegistry.setFileWriterBuffers( fileWriterBuffers );

    //regardless of the order of the writers the correct the same should be selected
    assertEquals( "dc8c1482-30ab-4d0f-b9f6-e4c32a627bf0", loggingRegistry.getLogChannelFileWriterBuffer( "dcffc35f-c74f-4e37-b463-97313998ea20" ).getLogChannelId() );
  }

  @Test
  public void getLogChannelFileWriterBufferOnlyOnePossibilityTest() {
    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();
    Map<String, LogChannelFileWriterBuffer> fileWriterBuffers = getDummyFileWriterBuffers();

    fileWriterBuffers.remove( "7c1526bc-789e-4f5a-8d68-1f9c39488ceb" );

    loggingRegistry.setFileWriterBuffers( fileWriterBuffers );
    loggingRegistry.setChildrenMap( getDummyChildrenMap() );

    assertEquals( "dc8c1482-30ab-4d0f-b9f6-e4c32a627bf0", loggingRegistry.getLogChannelFileWriterBuffer( "dcffc35f-c74f-4e37-b463-97313998ea20" ).getLogChannelId() );
  }

  @Test
  public void getLogChannelFileWriterBufferNoPossibilityTest() {
    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();

    Map<String, LogChannelFileWriterBuffer> fileWriterBuffers = getDummyFileWriterBuffers();

    fileWriterBuffers.clear();

    loggingRegistry.setFileWriterBuffers( fileWriterBuffers );
    loggingRegistry.setChildrenMap( getDummyChildrenMap() );

    assertNull( loggingRegistry.getLogChannelFileWriterBuffer( "dcffc35f-c74f-4e37-b463-97313998ea20" ) );
  }

  /**
   * Verify that the reset method resets the purgeTimer
   */
  @Test
  public void testPurgeTimerReset()  {

    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();
    loggingRegistry.schedulePurgeTimer();
    loggingRegistry.setMaxSize( 10 );

    int beforeReset = loggingRegistry.getTimerHashCode();

    loggingRegistry.reset();
    populateLoggingRegistry( 20, loggingRegistry, true, false );

    // Verify that the objects are changed after the reset... Java Timers do not give much for an API.
    // This will have to do.
    assertNotEquals( beforeReset, loggingRegistry.getTimerHashCode() );
  }

  /**
   * Tests Purge logic in the happy path, no fileWritersBuffer in play.
   */
  @Test
  public void testSimplePurge() {
    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();
    loggingRegistry.updateFromProperties();
    loggingRegistry.schedulePurgeTimer();
    loggingRegistry.setMaxSize( 10 );
    loggingRegistry.reset();

    // Test that registry is not purged when below the map.
    populateLoggingRegistry( 1, loggingRegistry, true, false );
    loggingRegistry.invokePurge();
    assertEquals( 0, loggingRegistry.getPurgedObjectCount() );

    loggingRegistry.reset();
    populateLoggingRegistry( 20, loggingRegistry, true, false );

    // Test that the registry purged the expected amount 11 objects with a max size of 20.
    loggingRegistry.invokePurge();
    assertThat( loggingRegistry.getRegistryMapSize(), lessThan( 10 ) );
    assertEquals( 11, loggingRegistry.getPurgedObjectCount() );

  }

  @Test
  public void testPurgeErrorCase() {
    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();
    loggingRegistry.updateFromProperties();
    loggingRegistry.schedulePurgeTimer();
    loggingRegistry.setMaxSize( 10 );
    loggingRegistry.reset();

    // Test case where LoggingObjects that have referenced buffers are more than what can be removed. This will cause
    // and error to occur and no objects purged.
    populateLoggingRegistry( 10, loggingRegistry, true, true );
    populateLoggingRegistry( 1, loggingRegistry, true, false );

    loggingRegistry.invokePurge();
    assertEquals( 0, loggingRegistry.getPurgedObjectCount() );

    loggingRegistry.reset();

    // Test case where purgeQueue contains a LogChannel with a buffer it will re-add to queue.
    LoggingObjectInterface obj = new SimpleLoggingObject( UUID.randomUUID().toString(),  LoggingObjectType.JOB, null );
    String id = loggingRegistry.registerLoggingSource( obj, true );
    LogChannelFileWriterBuffer fileWriterBuffer = new LogChannelFileWriterBuffer( id );
    loggingRegistry.registerLogChannelFileWriterBuffer( fileWriterBuffer );

    populateLoggingRegistry( 10, loggingRegistry, true, false );

    obj = loggingRegistry.getLoggingObject(  id  ); // This object should not be purged!

    loggingRegistry.invokePurge();
    assertTrue( loggingRegistry.purgeQueueContains( obj ) );

  }

  @Test
  public void testDump() {
    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();
    loggingRegistry.schedulePurgeTimer();
    loggingRegistry.updateFromProperties();
    loggingRegistry.reset();

    LoggingObjectInterface obj = new SimpleLoggingObject( UUID.randomUUID().toString(),  LoggingObjectType.JOB, null );
    String id = loggingRegistry.registerLoggingSource( obj );

    String output = loggingRegistry.dump( false );
    assertFalse( output.isEmpty() );
    assertTrue( output.contains( id ) );

  }

  @Test
  public void testModificationTime() {
    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();
    loggingRegistry.schedulePurgeTimer();
    loggingRegistry.updateFromProperties();
    loggingRegistry.reset();

    LoggingObjectInterface obj = new SimpleLoggingObject( UUID.randomUUID().toString(),  LoggingObjectType.JOB, null );
    String id = loggingRegistry.registerLoggingSource( obj );

    // Verify that lastModTime is the same as the last registered logchannel.
    assertEquals( loggingRegistry.getLastModificationTime(),
      loggingRegistry.getLoggingObject( id ).getRegistrationDate() );
  }

  // Test involving multiple levels of LoggingChannels i.e. CARTE -> JOB -> JOBENTRY -> TRANS -> STEP
  // This will be useful to optimize the findExistingLogging method.
  @Test
  public void testFindWithComplexRegistry() {

    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();
    loggingRegistry.updateFromProperties();
    loggingRegistry.schedulePurgeTimer();
    loggingRegistry.setPurgeTimeout( 60000 ); // ensure normal purge time out.
    loggingRegistry.reset();

    Map<LoggingObjectType, String> typeMap = populateComplexRegistry( loggingRegistry );

    String id = typeMap.getOrDefault( LoggingObjectType.STEP, "" );

    if ( !id.isEmpty() ) {
      LoggingObjectInterface obj = loggingRegistry.findExistingLoggingSource(
        loggingRegistry.getLoggingObject( id ) );
      assertNotNull( obj );
    }

    loggingRegistry.reset();

  }

  private void populateLoggingRegistry( int parentCount, LoggingRegistry registry, boolean isPurgeable, boolean addBuffer ) {

    for ( int i = 0; i < parentCount; i++ ) {
      LoggingObjectInterface obj = new SimpleLoggingObject( UUID.randomUUID().toString(),  LoggingObjectType.JOB, null );
      String id = registry.registerLoggingSource( obj, isPurgeable );

      if ( addBuffer ) {
        LogChannelFileWriterBuffer fileWriterBuffer = new LogChannelFileWriterBuffer( id );
        registry.registerLogChannelFileWriterBuffer( fileWriterBuffer );
      }

    }
  }

  private Map<LoggingObjectType, String> populateComplexRegistry( LoggingRegistry registry ) {
    // First create reference root Object
    SimpleLoggingObject rootObj = new SimpleLoggingObject( "/kettle/executeJob", LoggingObjectType.CARTE, null );
    rootObj.setContainerObjectId( ROOT_ID );
    rootObj.setLogLevel( LogLevel.BASIC );

    Map<LoggingObjectType, String> typeMap = new HashMap<>();

    Random random = new Random( 77 );

    // Use Random ensure there is at least one entry.
    for ( int i = 0; i <= random.nextInt( 10 ); i++ ) {
      SimpleLoggingObject jobObj = new SimpleLoggingObject( UUID.randomUUID().toString(), LoggingObjectType.JOB, rootObj);
      String id = registry.registerLoggingSource( jobObj );

      typeMap.putIfAbsent( LoggingObjectType.JOB, id );

      for ( int j = 0; j <= random.nextInt( 20 ); j++ ) {
        SimpleLoggingObject jobEntryObj = new SimpleLoggingObject( UUID.randomUUID().toString(), LoggingObjectType.JOBENTRY, jobObj );
        id = registry.registerLoggingSource( jobEntryObj );
        typeMap.putIfAbsent( LoggingObjectType.JOBENTRY, id );

        for ( int k = 0; k <= random.nextInt( 30 ); k++ ) {
          SimpleLoggingObject TransObj = new SimpleLoggingObject( UUID.randomUUID().toString(), LoggingObjectType.TRANS, jobEntryObj );
          id = registry.registerLoggingSource( TransObj );
          typeMap.putIfAbsent( LoggingObjectType.TRANS, id );

          for ( int l = 0; l <= random.nextInt( 50 ); l++ ) {
            SimpleLoggingObject StepObj = new SimpleLoggingObject( UUID.randomUUID().toString(), LoggingObjectType.STEP, TransObj );
            id = registry.registerLoggingSource( StepObj );
            typeMap.putIfAbsent( LoggingObjectType.STEP, id );
          }
        }
      }
    }
    return typeMap;
  }

  private Map<String, LogChannelFileWriterBuffer> getDummyFileWriterBuffers() {
    Map<String, LogChannelFileWriterBuffer> dummyFileWriterBuffers = new LinkedHashMap<>(  );

    dummyFileWriterBuffers.put( "7c1526bc-789e-4f5a-8d68-1f9c39488ceb", new LogChannelFileWriterBuffer( "7c1526bc-789e-4f5a-8d68-1f9c39488ceb" ) );
    dummyFileWriterBuffers.put( "dc8c1482-30ab-4d0f-b9f6-e4c32a627bf0", new LogChannelFileWriterBuffer( "dc8c1482-30ab-4d0f-b9f6-e4c32a627bf0" ) );

    return dummyFileWriterBuffers;
  }

  private Map<String, List<String>> getDummyChildrenMap() {
    Map<String, List<String>> childrenMap = new ConcurrentHashMap<>(  );

    childrenMap.put( "4d345a50-4dc7-4d90-97d2-4123aa43d28f", new ArrayList<>( Arrays.asList( "23c0f002-7071-4c08-9b4a-cc179d206540", "d4bb8bbf-c765-49b6-9b85-f03c8621ba32" ) ) );
    childrenMap.put( "bf3eb602-01c3-48d7-b357-7c28362fe4b9", new ArrayList<>( Arrays.asList( "2f1d7562-1aab-4a5d-aa90-ff1f410b9f52", "dc8c1482-30ab-4d0f-b9f6-e4c32a627bf0" ) ) );
    childrenMap.put( "267315ad-d616-4d1a-8116-747dcb381ed4", new ArrayList<>( Arrays.asList( "0ac4993d-ebae-453c-850b-7e733c35b28a", "486da3f1-38d5-4151-b9c4-fb5b4978afe9" ) ) );
    childrenMap.put( "1c33fa43-9a14-4191-8124-6f929421d744", new ArrayList<>( Arrays.asList( "7f1c7986-6373-4cd1-8638-cff7a6b1e7ec" ) ) );
    childrenMap.put( "92d7d8f7-0cb8-416c-b728-a1d7fb998b8f", new ArrayList<>( Arrays.asList( "6095cfa7-8086-4fd0-83bf-8b191d85e16f" ) ) );
    childrenMap.put( "9f1a8771-4934-4567-8d55-1deb7f0f3640", new ArrayList<>( Arrays.asList( "f4a87ce6-ce8f-4e96-87f5-9cbfef8a0676" ) ) );
    childrenMap.put( "d4bb8bbf-c765-49b6-9b85-f03c8621ba32", new ArrayList<>( Arrays.asList( "dc2cc8c4-bdd6-4ebe-ac9e-8794bea3f9ef" ) ) );
    childrenMap.put( "689cd0aa-96c7-4e79-9d04-e5f81f9d6aaf", new ArrayList<>( Arrays.asList( "267315ad-d616-4d1a-8116-747dcb381ed4" ) ) );
    childrenMap.put( "dc2cc8c4-bdd6-4ebe-ac9e-8794bea3f9ef", new ArrayList<>( Arrays.asList( "cbe78766-f334-46eb-8863-9be04f379b2e", "689cd0aa-96c7-4e79-9d04-e5f81f9d6aaf","5f8cade2-c847-4fb8-8994-f0d4410c5591" ) ) );
    childrenMap.put( "5f8cade2-c847-4fb8-8994-f0d4410c5591", new ArrayList<>( Arrays.asList( "8a7d5e5e-ef7b-4c5d-9e41-92f46aa84a79" ) ) );
    childrenMap.put( "f443db9e-e486-4a48-aa6f-073b53729ac3", new ArrayList<>( Arrays.asList( "305365f2-617c-4fc3-b01d-49472fd2a947", "61cfe589-7895-4030-8e15-bd1590f9888f" ) ) );
    childrenMap.put( "6276b8a5-6fcd-40ab-a112-f97fd2175150", new ArrayList<>( Arrays.asList( "f59c3faa-e953-4d8c-888d-f364588ac2a7", "7c1526bc-789e-4f5a-8d68-1f9c39488ceb" ) ) );
    childrenMap.put( "17bce546-76a3-42c1-a587-b49fc99dd585", new ArrayList<>( Arrays.asList( "76a0cf8e-1f16-4b70-8c26-e35fbe0e5480" ) ) );
    childrenMap.put( "7c1526bc-789e-4f5a-8d68-1f9c39488ceb", new ArrayList<>( Arrays.asList( "bf3eb602-01c3-48d7-b357-7c28362fe4b9" ) ) );
    childrenMap.put( "f4a87ce6-ce8f-4e96-87f5-9cbfef8a0676", new ArrayList<>( Arrays.asList( "a49e997f-c3f6-4b12-a781-570cce18ffaf", "72b88d04-9c02-41e7-8085-c81b033bcffd", "1c33fa43-9a14-4191-8124-6f929421d744" ) ) );
    childrenMap.put( "19e59a1f-62f9-454b-86ab-b422a44382b0", new ArrayList<>( Arrays.asList( "6d22adfd-0a33-43dc-9892-193e1cc9dc5e", "9f1a8771-4934-4567-8d55-1deb7f0f3640" ) ) );
    childrenMap.put( "72b88d04-9c02-41e7-8085-c81b033bcffd", new ArrayList<>( Arrays.asList( "f443db9e-e486-4a48-aa6f-073b53729ac3" ) ) );
    childrenMap.put( "dc8c1482-30ab-4d0f-b9f6-e4c32a627bf0", new ArrayList<>( Arrays.asList( "dcffc35f-c74f-4e37-b463-97313998ea20" ) ) );
    childrenMap.put( "7f1c7986-6373-4cd1-8638-cff7a6b1e7ec", new ArrayList<>( Arrays.asList( "3f1c7d85-c4f7-4c34-9e17-c97f4579361e", "17bce546-76a3-42c1-a587-b49fc99dd585" ) ) );
    childrenMap.put( "8a7d5e5e-ef7b-4c5d-9e41-92f46aa84a79", new ArrayList<>( Arrays.asList( "ee723784-6875-4055-8be9-504f0c4bfb9e", "92d7d8f7-0cb8-416c-b728-a1d7fb998b8f" ) ) );

    return childrenMap;
  }

  @Test
  public void testPurgeRegistryHandlesNullLogChannelIdSafely() {
    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();
    loggingRegistry.updateFromProperties();
    loggingRegistry.schedulePurgeTimer();
    loggingRegistry.setMaxSize( 10 );
    loggingRegistry.reset();

    LoggingObjectInterface nullIdObj = mock( LoggingObjectInterface.class );
    when( nullIdObj.getLogChannelId() ).thenReturn( null );
    loggingRegistry.enqueueForPurge( nullIdObj );

    populateLoggingRegistry( 15, loggingRegistry, true, false );

    // Should not throw NPE when purging with a null logChannelId entry in the queue
    loggingRegistry.invokePurge();
    assertThat( loggingRegistry.getRegistryMapSize(), lessThan( 10 ) );
    assertTrue( loggingRegistry.getPurgedObjectCount() > 0 );
  }

  @Test
  public void testPurgeTimerSurvivesUncaughtExceptionAndContinuesPurging() throws Exception {
    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();
    loggingRegistry.setMaxSize( 10 );
    loggingRegistry.setPurgeTimeout( 60000 );
    loggingRegistry.schedulePurgeTimer();
    loggingRegistry.reset();

    try {
      // Inject a hostile LoggingObjectInterface that throws on getLogChannelId() during the first purge cycle
      AtomicInteger countAtThrow = new AtomicInteger( -1 );
      CountDownLatch postRecoveryCycleCompleted = new CountDownLatch( 1 );

      LoggingObjectInterface throwingObj = mock( LoggingObjectInterface.class );
      when( throwingObj.getLogChannelId() ).thenAnswer( inv -> {
        if ( countAtThrow.compareAndSet( -1, loggingRegistry.getPurgeTimerCount() ) ) {
          throw new IllegalStateException( "Simulated registry purge failure" );
        }
        return null;
      } );
      loggingRegistry.enqueueForPurge( throwingObj );
      populateLoggingRegistry( 15, loggingRegistry, true, false );

      loggingRegistry.setPurgeCycleListener( count -> {
        int thrownCount = countAtThrow.get();
        if ( thrownCount >= 0 && count > thrownCount ) {
          postRecoveryCycleCompleted.countDown();
        }
      } );

      // Start the fast purge schedule only after setup and listener installation are complete
      loggingRegistry.setPurgeTimeout( 20 );
      loggingRegistry.installPurgeTimer();

      assertTrue( "Second purge cycle should complete after first cycle exception",
        postRecoveryCycleCompleted.await( 3, TimeUnit.SECONDS ) );

      assertThat( "ScheduledExecutorService should survive an exception and purge on subsequent cycle",
        loggingRegistry.getRegistryMapSize(), lessThan( 10 ) );
      assertTrue( "Purge timer should have completed subsequent cycle(s)",
        loggingRegistry.getPurgeTimerCount() >= 1 );
    } finally {
      loggingRegistry.setPurgeCycleListener( null );
      loggingRegistry.setPurgeTimeout( 60000 );
      loggingRegistry.reset();
    }
  }

  @Test
  public void testPurgeCycleCompletesAllUpdatesBeforeSignalingListener() throws Exception {
    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();
    loggingRegistry.setMaxSize( 10 );
    loggingRegistry.setPurgeTimeout( 60000 );
    loggingRegistry.schedulePurgeTimer();
    loggingRegistry.reset();

    try {
      CountDownLatch firstCycleDone = new CountDownLatch( 1 );
      AtomicInteger sizeAtFirstCallback = new AtomicInteger( -1 );
      AtomicInteger countAtFirstCallback = new AtomicInteger( -1 );

      populateLoggingRegistry( 15, loggingRegistry, true, false );

      // Unconditionally capture the very first callback so any premature notification fails the test
      loggingRegistry.setPurgeCycleListener( count -> {
        if ( sizeAtFirstCallback.compareAndSet( -1, loggingRegistry.getRegistryMapSize() ) ) {
          countAtFirstCallback.set( count );
          firstCycleDone.countDown();
        }
      } );

      // Start the fast purge schedule only after population and listener installation are complete
      loggingRegistry.setPurgeTimeout( 20 );
      loggingRegistry.installPurgeTimer();

      assertTrue( "First purge cycle should complete and notify listener",
        firstCycleDone.await( 3, TimeUnit.SECONDS ) );

      assertThat( "Map should already be purged when first callback fires",
        sizeAtFirstCallback.get(), lessThan( 10 ) );
      assertTrue( "purgeTimerCount should already be incremented when first callback fires",
        countAtFirstCallback.get() >= 2 );
      assertTrue( "purgeTimerCount must be visible to the test thread without invoking invokePurge()",
        loggingRegistry.getPurgeTimerCount() >= countAtFirstCallback.get() );
    } finally {
      loggingRegistry.setPurgeCycleListener( null );
      loggingRegistry.setPurgeTimeout( 60000 );
      loggingRegistry.reset();
    }
  }

  @Test
  public void testPurgeDoesNotDoubleSubtractActiveChannelsBelowMaxSize() {
    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();
    loggingRegistry.updateFromProperties();
    loggingRegistry.schedulePurgeTimer();
    loggingRegistry.setMaxSize( 100 );
    loggingRegistry.reset();

    // 20 active buffered channels + 85 removable channels = 105 (> maxSize 100).
    // Target is max(0.9 * 100, 1.1 * 20) = 90 -> should purge 15 removable entries.
    populateLoggingRegistry( 20, loggingRegistry, true, true );
    populateLoggingRegistry( 85, loggingRegistry, true, false );

    loggingRegistry.invokePurge();

    assertEquals( "Active buffered channels must remain protected",
      20, loggingRegistry.getLogChannelFileWriterBufferIds().size() );
    assertThat( "Registry map should drop to <= 90% of maxSize instead of stalling on double-subtracted cutCount",
      loggingRegistry.getRegistryMapSize(), lessThanOrEqualTo( 90 ) );
    assertTrue( "Expected at least 15 removable entries purged, got " + loggingRegistry.getPurgedObjectCount(),
      loggingRegistry.getPurgedObjectCount() >= 15 );
  }

  @Test
  public void testPurgeDoesNotDoubleSubtractActiveChannelsAboveMaxSize() {
    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();
    loggingRegistry.updateFromProperties();
    loggingRegistry.schedulePurgeTimer();
    loggingRegistry.setMaxSize( 100 );
    loggingRegistry.reset();

    // 100 active buffered channels + 100 removable channels = 200.
    // Target is max(0.9 * 100, 1.1 * 100) = 110 -> should purge 90 removable entries.
    populateLoggingRegistry( 100, loggingRegistry, true, true );
    populateLoggingRegistry( 100, loggingRegistry, true, false );

    loggingRegistry.invokePurge();

    assertEquals( "Active buffered channels must remain protected",
      100, loggingRegistry.getLogChannelFileWriterBufferIds().size() );
    assertThat( "Registry map should drop to <= 110% of active channels instead of stalling near 210%",
      loggingRegistry.getRegistryMapSize(), lessThanOrEqualTo( 110 ) );
    assertTrue( "Expected at least 90 removable entries purged, got " + loggingRegistry.getPurgedObjectCount(),
      loggingRegistry.getPurgedObjectCount() >= 90 );
  }

  @Test
  public void testPurgeSustainedChurnKeepsMapBoundedWithActiveBuffers() {
    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();
    loggingRegistry.updateFromProperties();
    loggingRegistry.schedulePurgeTimer();
    loggingRegistry.setMaxSize( 100 );
    loggingRegistry.reset();

    // 30 active buffered channels remain open while jobs/transformations run repeatedly.
    populateLoggingRegistry( 30, loggingRegistry, true, true );

    for ( int cycle = 0; cycle < 20; cycle++ ) {
      populateLoggingRegistry( 15, loggingRegistry, true, false );
      loggingRegistry.invokePurge();
    }

    assertThat( "Sustained churn with active buffers must stay bounded at <= 90% of maxSize",
      loggingRegistry.getRegistryMapSize(), lessThanOrEqualTo( 90 ) );
  }

  @Test
  public void testRemoveOrphansPrunesPurgedChildrenFromSurvivingParent() {
    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();
    loggingRegistry.updateFromProperties();
    loggingRegistry.schedulePurgeTimer();
    loggingRegistry.setMaxSize( 10 );
    loggingRegistry.reset();

    // Long-lived non-purgeable parent (e.g., Carte/Server root channel)
    SimpleLoggingObject parent = new SimpleLoggingObject( "carte-root", LoggingObjectType.CARTE, null );
    String parentId = loggingRegistry.registerLoggingSource( parent, false );
    LoggingObjectInterface registeredParent = loggingRegistry.getLoggingObject( parentId );

    for ( int i = 0; i < 50; i++ ) {
      SimpleLoggingObject child = new SimpleLoggingObject( "job-" + i, LoggingObjectType.JOB, registeredParent );
      loggingRegistry.registerLoggingSource( child, true );
    }

    loggingRegistry.invokePurge();

    assertThat( "Registry map should be trimmed below maxSize",
      loggingRegistry.getRegistryMapSize(), lessThanOrEqualTo( 10 ) );

    List<String> trackedChildren = loggingRegistry.dumpChildren().get( parentId );
    assertNotNull( "Surviving parent should still have children entry for remaining live children", trackedChildren );
    Map<String, LoggingObjectInterface> liveItems = loggingRegistry.dumpItems();
    for ( String childId : trackedChildren ) {
      assertTrue( "childrenMap retained purged child ID " + childId + " under surviving parent (size="
        + trackedChildren.size() + ", liveMapSize=" + liveItems.size() + ")",
        liveItems.containsKey( childId ) );
    }
  }

  @Test
  public void testRemoveOrphansPreservesAncestryForBufferedEventsUntilDiscarded() {
    KettleLogStore.init();
    LoggingBuffer appender = KettleLogStore.getAppender();
    appender.clear();

    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();
    loggingRegistry.updateFromProperties();
    loggingRegistry.schedulePurgeTimer();
    loggingRegistry.setMaxSize( 10 );
    loggingRegistry.reset();

    try {
      SimpleLoggingObject parent = new SimpleLoggingObject( "carte-parent", LoggingObjectType.CARTE, null );
      String parentId = loggingRegistry.registerLoggingSource( parent, false );
      LoggingObjectInterface registeredParent = loggingRegistry.getLoggingObject( parentId );

      SimpleLoggingObject child = new SimpleLoggingObject( "child-job", LoggingObjectType.JOB, registeredParent );
      String childId = loggingRegistry.registerLoggingSource( child, true );
      LoggingObjectInterface registeredChild = loggingRegistry.getLoggingObject( childId );

      SimpleLoggingObject grandChild =
        new SimpleLoggingObject( "grandchild-trans", LoggingObjectType.TRANS, registeredChild );
      String grandChildId = loggingRegistry.registerLoggingSource( grandChild, true );

      // Also create an unbuffered purged subtree to cover containsAny() returning false
      SimpleLoggingObject deadChild = new SimpleLoggingObject( "dead-child-job", LoggingObjectType.JOB, registeredParent );
      String deadChildId = loggingRegistry.registerLoggingSource( deadChild, true );
      LoggingObjectInterface registeredDeadChild = loggingRegistry.getLoggingObject( deadChildId );
      SimpleLoggingObject deadGrandChild =
        new SimpleLoggingObject( "dead-grandchild-trans", LoggingObjectType.TRANS, registeredDeadChild );
      loggingRegistry.registerLoggingSource( deadGrandChild, true );

      // Buffer an event only on grandchild (not on intermediate child) so ancestor propagation is exercised
      KettleLoggingEvent grandChildEvent = new KettleLoggingEvent();
      grandChildEvent.setMessage( new LogMessage( "grandchild-buffered-line", grandChildId, LogLevel.BASIC ) );
      appender.addLogggingEvent( grandChildEvent );

      // Register enough additional entries to trigger purge of child, grandchild, and dead subtree from map
      populateLoggingRegistry( 30, loggingRegistry, true, false );
      loggingRegistry.invokePurge();

      assertNull( "Child should have been purged from registry map", loggingRegistry.getLoggingObject( childId ) );
      assertNull( "Grandchild should have been purged from registry map",
        loggingRegistry.getLoggingObject( grandChildId ) );
      assertFalse( "Unbuffered purged subtree should be pruned from childrenMap",
        loggingRegistry.dumpChildren().containsKey( deadChildId ) );

      // Parent-channel retrieval must still reach buffered events from purged grandchild via propagated child ancestry
      String parentLog = appender.getBuffer( parentId, false ).toString();
      assertTrue( "Parent log retrieval must still include buffered grandchild event",
        parentLog.contains( "grandchild-buffered-line" ) );

      // Discarding lines via parent must remove buffered events and allow orphan pruning
      KettleLogStore.discardLines( parentId, false );

      String afterDiscard = appender.getBuffer( parentId, false ).toString();
      assertFalse( "Grandchild buffered event should be discarded via parent",
        afterDiscard.contains( "grandchild-buffered-line" ) );
      assertFalse( "Child should no longer be retained in childrenMap after discard",
        loggingRegistry.dumpChildren().containsKey( childId ) );
      assertNull( "Parent should have no orphaned children left in childrenMap after discard",
        loggingRegistry.dumpChildren().get( parentId ) );
    } finally {
      appender.clear();
      loggingRegistry.reset();
    }
  }

  @Test
  public void testLogChannelFirstEventAfterPurgeRemainsReachableFromParentAndDiscardable() {
    KettleLogStore.init();
    LoggingBuffer appender = KettleLogStore.getAppender();
    appender.clear();

    LoggingRegistry loggingRegistry = LoggingRegistry.getInstance();
    loggingRegistry.updateFromProperties();
    loggingRegistry.schedulePurgeTimer();
    loggingRegistry.setMaxSize( 10 );
    loggingRegistry.reset();

    try {
      SimpleLoggingObject parent = new SimpleLoggingObject( "carte-parent-live", LoggingObjectType.CARTE, null );
      String parentId = loggingRegistry.registerLoggingSource( parent, false );
      LoggingObjectInterface registeredParent = loggingRegistry.getLoggingObject( parentId );

      SimpleLoggingObject child = new SimpleLoggingObject( "quiet-child-job", LoggingObjectType.JOB, registeredParent );
      LogChannel childLogChannel = new LogChannel( child, registeredParent );
      LoggingObjectInterface registeredChild = loggingRegistry.getLoggingObject( childLogChannel.getLogChannelId() );

      SimpleLoggingObject grandChild =
        new SimpleLoggingObject( "quiet-grandchild-trans", LoggingObjectType.TRANS, registeredChild );
      LogChannel grandChildLogChannel = new LogChannel( grandChild, registeredChild );
      String childId = childLogChannel.getLogChannelId();
      String grandChildId = grandChildLogChannel.getLogChannelId();

      // Purge child and grandchild BEFORE either emits any log event
      populateLoggingRegistry( 30, loggingRegistry, true, false );
      loggingRegistry.invokePurge();

      assertNull( "Child should have been purged from registry map", loggingRegistry.getLoggingObject( childId ) );
      assertNull( "Grandchild should have been purged from registry map",
        loggingRegistry.getLoggingObject( grandChildId ) );

      // Now the still-running grandchild emits its very first log event using its cached LogChannel
      grandChildLogChannel.logBasic( "late-grandchild-event-after-purge" );
      // A second late event must not duplicate parent-child links
      grandChildLogChannel.logBasic( "second-late-grandchild-event" );

      // Parent-channel log retrieval must include the late events
      String parentLog = appender.getBuffer( parentId, false ).toString();
      assertTrue( "Parent log retrieval must include late event emitted after registry purge",
        parentLog.contains( "late-grandchild-event-after-purge" ) );
      assertTrue( "Parent log retrieval must include second late event",
        parentLog.contains( "second-late-grandchild-event" ) );

      // Another purge cycle must keep the restored ancestry while the buffered event exists
      populateLoggingRegistry( 15, loggingRegistry, true, false );
      loggingRegistry.invokePurge();
      assertTrue( "Restored ancestry must survive subsequent purge while buffered event exists",
        appender.getBuffer( parentId, false ).toString().contains( "late-grandchild-event-after-purge" ) );

      // Discarding via parent must remove the late buffered event and prune the restored ancestry
      KettleLogStore.discardLines( parentId, false );
      assertFalse( "Late buffered event must be discarded via parent",
        appender.getBuffer( parentId, false ).toString().contains( "late-grandchild-event-after-purge" ) );
      assertFalse( "Child ancestry should be pruned after discard",
        loggingRegistry.dumpChildren().containsKey( childId ) );
      assertNull( "Parent should have no orphaned children left after discard",
        loggingRegistry.dumpChildren().get( parentId ) );

      // Emitting after the root parent itself has been discarded must not resurrect dead ancestry
      grandChildLogChannel.logBasic( "event-after-parent-discarded" );
      assertFalse( "Dead root ancestry must not be resurrected after parent removal",
        loggingRegistry.dumpChildren().containsKey( parentId ) );
    } finally {
      appender.clear();
      loggingRegistry.reset();
    }
  }
}
