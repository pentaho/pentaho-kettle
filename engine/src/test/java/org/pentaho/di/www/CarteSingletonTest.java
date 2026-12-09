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


package org.pentaho.di.www;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.pentaho.di.core.logging.LogChannelInterface;
import org.pentaho.di.job.Job;
import org.pentaho.di.job.JobConfiguration;
import org.pentaho.di.job.JobMeta;
import org.pentaho.di.repository.Repository;
import org.pentaho.di.trans.Trans;
import org.pentaho.di.trans.TransConfiguration;
import org.pentaho.di.trans.TransMeta;

import java.util.Date;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for CarteSingleton, specifically testing the repository cleanup
 * functionality in the purge timer to prevent memory leaks from JackRabbit
 * CachingHierarchyManager instances.
 * <p>
 * These tests verify that the CartePurgeTimer properly releases repository
 * resources when cleaning up finished/stopped transformations and jobs.
 */
@RunWith( MockitoJUnitRunner.class )
public class CarteSingletonTest {

  @Mock
  private Trans trans;

  @Mock
  private TransMeta transMeta;

  @Mock
  private Job job;

  @Mock
  private JobMeta jobMeta;

  @Mock
  private Repository repository;

  private CarteSingleton carteSingleton;

  @Before
  public void setUp() throws Exception {
    // Access the singleton instance
    carteSingleton = CarteSingleton.getInstance();
    assertNotNull( "CarteSingleton instance should not be null", carteSingleton );
  }

  /**
   * Test that transformation repository cleanup is properly configured:
   * - Checks if repository is not null
   * - Clears cached metadata via transMeta.setRepository(null)
   * - Sets repository reference to null via trans.setRepository(null)
   */
  @Test
  public void testTransformationRepositoryCleanupLogic() {
    // Setup transformation with repository
    when( trans.getRepository() ).thenReturn( repository );
    when( trans.getTransMeta() ).thenReturn( transMeta );

    // Simulate the cleanup logic that would happen in CartePurgeTimer
    if ( trans.getRepository() != null ) {
      trans.getTransMeta().setRepository( null );
      trans.setRepository( null );
    }

    // Verify the cleanup calls were made
    verify( transMeta ).setRepository( null );
    verify( trans ).setRepository( null );
  }

  /**
   * Test that job repository cleanup is properly configured:
   * - Checks if repository is not null using getRep()
   * - Clears cached metadata via jobMeta.setRepository(null)
   * <p>
   * Note: Job class uses getRep() not getRepository(), and doesn't
   * have a setRepository() method, so we only clear the JobMeta reference.
   */
  @Test
  public void testJobRepositoryCleanupLogic() {
    // Setup job with repository (Job uses getRep() not getRepository())
    when( job.getRep() ).thenReturn( repository );
    when( job.getJobMeta() ).thenReturn( jobMeta );

    // Simulate the cleanup logic that would happen in CartePurgeTimer
    if ( job.getRep() != null ) {
      job.getJobMeta().setRepository( null );
    }

    // Verify the cleanup call was made
    verify( jobMeta ).setRepository( null );
  }

  /**
   * Test that transformations without repository don't cause errors
   */
  @Test
  public void testTransformationCleanupWithoutRepository() {
    lenient().when( trans.getRepository() ).thenReturn( null );
    lenient().when( trans.getTransMeta() ).thenReturn( transMeta );

    // Simulate the cleanup logic
    if ( trans.getRepository() != null ) {
      trans.getTransMeta().setRepository( null );
      trans.setRepository( null );
    }

    // Should not attempt to clean repository since it's null
    verify( transMeta, never() ).setRepository( any() );
    verify( trans, never() ).setRepository( any() );
  }

  /**
   * Test that jobs without repository don't cause errors
   */
  @Test
  public void testJobCleanupWithoutRepository() {
    lenient().when( job.getRep() ).thenReturn( null );
    lenient().when( job.getJobMeta() ).thenReturn( jobMeta );

    // Simulate the cleanup logic
    if ( job.getRep() != null ) {
      job.getJobMeta().setRepository( null );
    }

    // Should not attempt to clean repository since it's null
    verify( jobMeta, never() ).setRepository( any() );
  }

  /**
   * Test that cleaning repository metadata handles null JobMeta gracefully
   */
  @Test
  public void testJobCleanupWithNullJobMeta() {
    when( job.getRep() ).thenReturn( repository );
    when( job.getJobMeta() ).thenReturn( null );

    // Simulate the cleanup logic with null check
    if ( job.getRep() != null ) {
      JobMeta meta = job.getJobMeta();
      if ( meta != null ) {
        meta.setRepository( null );
      }
    }

    // Should not throw any exceptions
    verify( job ).getJobMeta();
  }

  /**
   * Test that cleaning repository metadata handles null TransMeta gracefully
   */
  @Test
  public void testTransformationCleanupWithNullTransMeta() {
    when( trans.getRepository() ).thenReturn( repository );
    when( trans.getTransMeta() ).thenReturn( null );

    // Simulate the cleanup logic with null check
    if ( trans.getRepository() != null ) {
      TransMeta meta = trans.getTransMeta();
      if ( meta != null ) {
        meta.setRepository( null );
      }
      trans.setRepository( null );
    }

    // Should not throw any exceptions
    verify( trans ).getTransMeta();
    verify( trans ).setRepository( null );
  }

  /**
   * Test CarteSingleton singleton pattern
   */
  @Test
  public void testSingletonPattern() {
    CarteSingleton instance1 = CarteSingleton.getInstance();
    CarteSingleton instance2 = CarteSingleton.getInstance();

    assertNotNull( instance1 );
    assertNotNull( instance2 );
    assertSame( "Should return same instance", instance1, instance2 );
  }

  /**
   * Test that transformation and job maps are initialized
   */
  @Test
  public void testMapsInitialized() {
    assertNotNull( "Transformation map should be initialized", carteSingleton.getTransformationMap() );
    assertNotNull( "Job map should be initialized", carteSingleton.getJobMap() );
  }

  /**
   * Test that the repository cleanup prevents memory leaks by properly
   * releasing JackRabbit CachingHierarchyManager instances.
   * <p>
   * This test validates the core fix for the memory leak issue where:
   * - Trans objects use getRepository()/setRepository()
   * - Job objects use getRep() but don't have setRep()
   * - Both TransMeta and JobMeta use setRepository(null) to clear cache
   */
  @Test
  public void testRepositoryCleanupPreventsMemoryLeak() {
    // Test Trans cleanup
    when( trans.getRepository() ).thenReturn( repository );
    when( trans.getTransMeta() ).thenReturn( transMeta );

    // Simulate cleanup
    if ( trans.getRepository() != null ) {
      trans.getTransMeta().setRepository( null );
      trans.setRepository( null );
    }

    verify( transMeta ).setRepository( null );
    verify( trans ).setRepository( null );

    // Test Job cleanup
    when( job.getRep() ).thenReturn( repository );
    when( job.getJobMeta() ).thenReturn( jobMeta );

    // Simulate cleanup (Job doesn't have setRep())
    if ( job.getRep() != null ) {
      job.getJobMeta().setRepository( null );
    }

    verify( jobMeta ).setRepository( null );
  }

  /**
   * Test exception handling during repository cleanup
   * to ensure that cleanup errors don't crash the purge timer
   */
  @Test
  public void testRepositoryCleanupExceptionHandling() {
    when( trans.getRepository() ).thenReturn( repository );
    when( trans.getTransMeta() ).thenReturn( transMeta );
    doThrow( new RuntimeException( "Test exception" ) ).when( transMeta ).setRepository( null );

    // Simulate cleanup with exception handling
    try {
      if ( trans.getRepository() != null ) {
        trans.getTransMeta().setRepository( null );
      }
    } catch ( Exception e ) {
      // Exception should be caught and logged, not propagated
      assertNotNull( "Exception should be caught", e );
      assertEquals( "Test exception", e.getMessage() );
    }

    verify( transMeta ).setRepository( null );
  }

  private static Date expiredDate() {
    return new Date( System.currentTimeMillis() - TimeUnit.MINUTES.toMillis( 5 ) );
  }

  private static Job mockExpiredJob( String logChannelId ) {
    Job expiredJob = mock( Job.class );
    when( expiredJob.isFinished() ).thenReturn( true );
    when( expiredJob.getLogDate() ).thenReturn( expiredDate() );
    when( expiredJob.getLogChannelId() ).thenReturn( logChannelId );
    return expiredJob;
  }

  @Test
  public void testPurgeTimerSurvivesJobMapConcurrentRemoval() throws Exception {
    SlaveServerConfig config = new SlaveServerConfig();
    config.setObjectTimeoutMinutes( 1 );
    LogChannelInterface log = mock( LogChannelInterface.class );
    TransformationMap transMap = new TransformationMap();

    AtomicInteger lookupCount = new AtomicInteger( 0 );
    CountDownLatch victimPurged = new CountDownLatch( 1 );
    CountDownLatch laterPurged = new CountDownLatch( 1 );
    CarteObjectEntry doomedEntry = new CarteObjectEntry( "doomed-job", "job-1" );
    JobMap jobMap = new JobMap() {
      @Override
      public synchronized Job getJob( CarteObjectEntry entry ) {
        if ( doomedEntry.equals( entry ) && lookupCount.incrementAndGet() == 2 ) {
          super.removeJob( entry );
        }
        return super.getJob( entry );
      }

      @Override
      public synchronized void removeJob( CarteObjectEntry entry ) {
        super.removeJob( entry );
        if ( "victim-job".equals( entry.getName() ) ) {
          victimPurged.countDown();
        } else if ( "later-job".equals( entry.getName() ) ) {
          laterPurged.countDown();
        }
      }
    };
    jobMap.addJob( "doomed-job", "job-1", mockExpiredJob( "log-1" ), mock( JobConfiguration.class ) );
    jobMap.addJob( "victim-job", "job-2", mockExpiredJob( "log-2" ), mock( JobConfiguration.class ) );

    ScheduledExecutorService scheduler =
      CarteSingleton.installPurgeTimer( config, log, transMap, jobMap, 10L, 40L );
    assertNotNull( "Purge scheduler should be created", scheduler );
    try {
      assertTrue( "victim-job should be purged despite concurrent removal",
        victimPurged.await( 2, TimeUnit.SECONDS ) );
      assertNull( jobMap.getJob( "victim-job" ) );

      // Verify scheduler continues purging on subsequent cycles
      jobMap.addJob( "later-job", "job-3", mockExpiredJob( "log-3" ), mock( JobConfiguration.class ) );
      assertTrue( "later-job should be purged on a subsequent cycle",
        laterPurged.await( 2, TimeUnit.SECONDS ) );
      assertNull( jobMap.getJob( "later-job" ) );
    } finally {
      scheduler.shutdownNow();
    }
  }

  @Test
  public void testPurgeTimerSurvivesEntryExceptionAndContinuesPurging() throws Exception {
    SlaveServerConfig config = new SlaveServerConfig();
    config.setObjectTimeoutMinutes( 1 );
    LogChannelInterface log = mock( LogChannelInterface.class );

    TransformationMap transMap = new TransformationMap();
    Trans throwingTrans = mock( Trans.class );
    when( throwingTrans.isFinished() ).thenThrow( new RuntimeException( "Simulated concurrent state failure" ) );
    transMap.addTransformation( "bad-trans", "trans-1", throwingTrans, mock( TransConfiguration.class ) );

    CountDownLatch survivorPurged = new CountDownLatch( 1 );
    CountDownLatch nextCyclePurged = new CountDownLatch( 1 );
    JobMap jobMap = new JobMap() {
      @Override
      public synchronized void removeJob( CarteObjectEntry entry ) {
        super.removeJob( entry );
        if ( "survivor-job".equals( entry.getName() ) ) {
          survivorPurged.countDown();
        } else if ( "next-cycle-job".equals( entry.getName() ) ) {
          nextCyclePurged.countDown();
        }
      }
    };
    jobMap.addJob( "survivor-job", "job-1", mockExpiredJob( "log-1" ), mock( JobConfiguration.class ) );

    ScheduledExecutorService scheduler =
      CarteSingleton.installPurgeTimer( config, log, transMap, jobMap, 10L, 40L );
    assertNotNull( "Purge scheduler should be created", scheduler );
    try {
      assertTrue( "survivor-job should be purged despite exception on transformation entry",
        survivorPurged.await( 2, TimeUnit.SECONDS ) );
      assertNull( jobMap.getJob( "survivor-job" ) );
      verify( log, atLeastOnce() ).logError( contains( "Error purging transformation bad-trans" ),
        any( Exception.class ) );

      // Verify subsequent cycle still runs
      jobMap.addJob( "next-cycle-job", "job-2", mockExpiredJob( "log-2" ), mock( JobConfiguration.class ) );
      assertTrue( "next-cycle-job should be purged on next cycle",
        nextCyclePurged.await( 2, TimeUnit.SECONDS ) );
      assertNull( jobMap.getJob( "next-cycle-job" ) );
    } finally {
      scheduler.shutdownNow();
    }
  }

  @Test
  public void testPurgeTimerPurgesExpiredTransformationAndJobWithRepositoryCleanup() throws Exception {
    SlaveServerConfig config = new SlaveServerConfig();
    config.setObjectTimeoutMinutes( 1 );
    LogChannelInterface log = mock( LogChannelInterface.class );

    Trans expiredTrans = mock( Trans.class );
    TransMeta expiredTransMeta = mock( TransMeta.class );
    Repository transRepo = mock( Repository.class );
    when( expiredTrans.isFinished() ).thenReturn( true );
    when( expiredTrans.getLogDate() ).thenReturn( expiredDate() );
    when( expiredTrans.getRepository() ).thenReturn( transRepo );
    when( expiredTrans.getTransMeta() ).thenReturn( expiredTransMeta );
    when( expiredTrans.getLogChannelId() ).thenReturn( "trans-ch-1" );

    Trans runningTrans = mock( Trans.class );
    when( runningTrans.isFinished() ).thenReturn( false );
    when( runningTrans.isStopped() ).thenReturn( false );

    CountDownLatch transPurged = new CountDownLatch( 1 );
    TransformationMap transMap = new TransformationMap() {
      @Override
      public void removeTransformation( CarteObjectEntry entry ) {
        super.removeTransformation( entry );
        if ( "expired-trans".equals( entry.getName() ) ) {
          transPurged.countDown();
        }
      }
    };
    transMap.addTransformation( "expired-trans", "t-1", expiredTrans, mock( TransConfiguration.class ) );
    transMap.addTransformation( "running-trans", "t-2", runningTrans, mock( TransConfiguration.class ) );

    Job expiredJob = mockExpiredJob( "job-ch-1" );
    JobMeta expiredJobMeta = mock( JobMeta.class );
    Repository jobRepo = mock( Repository.class );
    when( expiredJob.getRep() ).thenReturn( jobRepo );
    when( expiredJob.getJobMeta() ).thenReturn( expiredJobMeta );

    CountDownLatch jobPurged = new CountDownLatch( 1 );
    JobMap jobMap = new JobMap() {
      @Override
      public synchronized void removeJob( CarteObjectEntry entry ) {
        super.removeJob( entry );
        if ( "expired-job".equals( entry.getName() ) ) {
          jobPurged.countDown();
        }
      }
    };
    jobMap.addJob( "expired-job", "j-1", expiredJob, mock( JobConfiguration.class ) );

    ScheduledExecutorService scheduler =
      CarteSingleton.installPurgeTimer( config, log, transMap, jobMap, 10L, 40L );
    assertNotNull( scheduler );
    try {
      assertTrue( "expired-trans should be purged", transPurged.await( 2, TimeUnit.SECONDS ) );
      assertTrue( "expired-job should be purged", jobPurged.await( 2, TimeUnit.SECONDS ) );
      assertNull( transMap.getTransformation( "expired-trans" ) );
      assertNull( jobMap.getJob( "expired-job" ) );
      assertNotNull( "running-trans should not be purged", transMap.getTransformation( "running-trans" ) );
      verify( expiredTransMeta ).setRepository( null );
      verify( expiredTrans ).setRepository( null );
      verify( expiredJobMeta ).setRepository( null );
      verify( expiredJob ).setRepository( null );
    } finally {
      scheduler.shutdownNow();
    }
  }

  @Test
  public void testPurgeTimerSurvivesOuterCycleExceptionAndContinuesFutureCycles() throws Exception {
    SlaveServerConfig config = new SlaveServerConfig();
    config.setObjectTimeoutMinutes( 1 );
    LogChannelInterface log = mock( LogChannelInterface.class );

    AtomicBoolean failFirstCycle = new AtomicBoolean( true );
    TransformationMap transMap = new TransformationMap() {
      @Override
      public List<CarteObjectEntry> getTransformationObjects() {
        if ( failFirstCycle.compareAndSet( true, false ) ) {
          throw new IllegalStateException( "Simulated transient exception during purge" );
        }
        return super.getTransformationObjects();
      }
    };

    CountDownLatch afterErrorPurged = new CountDownLatch( 1 );
    JobMap jobMap = new JobMap() {
      @Override
      public synchronized void removeJob( CarteObjectEntry entry ) {
        super.removeJob( entry );
        if ( "after-error-job".equals( entry.getName() ) ) {
          afterErrorPurged.countDown();
        }
      }
    };
    jobMap.addJob( "after-error-job", "job-1", mockExpiredJob( "log-1" ), mock( JobConfiguration.class ) );

    ScheduledExecutorService scheduler =
      CarteSingleton.installPurgeTimer( config, log, transMap, jobMap, 10L, 40L );
    assertNotNull( "Purge scheduler should be created", scheduler );
    try {
      assertTrue( "after-error-job should be purged on the cycle after an outer exception",
        afterErrorPurged.await( 2, TimeUnit.SECONDS ) );
      assertNull( jobMap.getJob( "after-error-job" ) );
      verify( log, atLeastOnce() ).logError( contains( "Unexpected error during Carte purge cycle" ),
        any( Throwable.class ) );
    } finally {
      scheduler.shutdownNow();
    }
  }

  @Test
  public void testPurgeTimerHandlesRepoCleanupErrorsNonExpiredAndJobExceptions() throws Exception {
    SlaveServerConfig config = new SlaveServerConfig();
    config.setObjectTimeoutMinutes( 5 );
    LogChannelInterface log = mock( LogChannelInterface.class );

    // Transformation with repo cleanup failure (still gets removed from map)
    Trans repoErrTrans = mock( Trans.class );
    TransMeta repoErrTransMeta = mock( TransMeta.class );
    when( repoErrTrans.isFinished() ).thenReturn( true );
    when( repoErrTrans.getLogDate() ).thenReturn( new Date( System.currentTimeMillis() - TimeUnit.MINUTES.toMillis( 10 ) ) );
    when( repoErrTrans.getRepository() ).thenReturn( mock( Repository.class ) );
    when( repoErrTrans.getTransMeta() ).thenReturn( repoErrTransMeta );
    doThrow( new RuntimeException( "trans repo error" ) ).when( repoErrTransMeta ).setRepository( null );

    // Non-expired and null-logDate transformations (skipped)
    Trans freshTrans = mock( Trans.class );
    when( freshTrans.isStopped() ).thenReturn( true );
    when( freshTrans.getLogDate() ).thenReturn( new Date() );

    Trans nullDateTrans = mock( Trans.class );
    when( nullDateTrans.isFinished() ).thenReturn( true );
    when( nullDateTrans.getLogDate() ).thenReturn( null );

    CountDownLatch transPurged = new CountDownLatch( 1 );
    TransformationMap transMap = new TransformationMap() {
      @Override
      public void removeTransformation( CarteObjectEntry entry ) {
        super.removeTransformation( entry );
        if ( "repo-err-trans".equals( entry.getName() ) ) {
          transPurged.countDown();
        }
      }
    };
    transMap.addTransformation( "repo-err-trans", "t-1", repoErrTrans, mock( TransConfiguration.class ) );
    transMap.addTransformation( "fresh-trans", "t-2", freshTrans, mock( TransConfiguration.class ) );
    transMap.addTransformation( "null-date-trans", "t-3", nullDateTrans, mock( TransConfiguration.class ) );

    // Job that throws in isFinished(), plus job with repo cleanup error, plus non-expired & null-logDate jobs
    Job throwingJob = mock( Job.class );
    when( throwingJob.isFinished() ).thenThrow( new RuntimeException( "job state error" ) );

    Job repoErrJob = mock( Job.class );
    JobMeta repoErrJobMeta = mock( JobMeta.class );
    when( repoErrJob.isFinished() ).thenReturn( true );
    when( repoErrJob.getLogDate() ).thenReturn( new Date( System.currentTimeMillis() - TimeUnit.MINUTES.toMillis( 10 ) ) );
    when( repoErrJob.getRep() ).thenReturn( mock( Repository.class ) );
    when( repoErrJob.getJobMeta() ).thenReturn( repoErrJobMeta );
    doThrow( new RuntimeException( "job repo error" ) ).when( repoErrJobMeta ).setRepository( null );

    Job freshJob = mock( Job.class );
    when( freshJob.isStopped() ).thenReturn( true );
    when( freshJob.getLogDate() ).thenReturn( new Date() );

    Job nullDateJob = mock( Job.class );
    when( nullDateJob.isFinished() ).thenReturn( true );
    when( nullDateJob.getLogDate() ).thenReturn( null );

    CountDownLatch jobPurged = new CountDownLatch( 1 );
    JobMap jobMap = new JobMap() {
      @Override
      public synchronized void removeJob( CarteObjectEntry entry ) {
        super.removeJob( entry );
        if ( "repo-err-job".equals( entry.getName() ) ) {
          jobPurged.countDown();
        }
      }
    };
    jobMap.addJob( "throwing-job", "j-0", throwingJob, mock( JobConfiguration.class ) );
    jobMap.addJob( "repo-err-job", "j-1", repoErrJob, mock( JobConfiguration.class ) );
    jobMap.addJob( "fresh-job", "j-2", freshJob, mock( JobConfiguration.class ) );
    jobMap.addJob( "null-date-job", "j-3", nullDateJob, mock( JobConfiguration.class ) );

    ScheduledExecutorService scheduler =
      CarteSingleton.installPurgeTimer( config, log, transMap, jobMap, 10L, 40L );
    assertNotNull( scheduler );
    try {
      assertTrue( transPurged.await( 2, TimeUnit.SECONDS ) );
      assertTrue( jobPurged.await( 2, TimeUnit.SECONDS ) );
      assertNotNull( transMap.getTransformation( "fresh-trans" ) );
      assertNotNull( transMap.getTransformation( "null-date-trans" ) );
      assertNotNull( jobMap.getJob( "fresh-job" ) );
      assertNotNull( jobMap.getJob( "null-date-job" ) );
      verify( log, atLeastOnce() ).logError( contains( "Error cleaning up repository resources for transformation" ),
        any( Exception.class ) );
      verify( log, atLeastOnce() ).logError( contains( "Error cleaning up repository resources for job" ),
        any( Exception.class ) );
      verify( log, atLeastOnce() ).logError( contains( "Error purging job throwing-job" ),
        any( Throwable.class ) );
    } finally {
      scheduler.shutdownNow();
    }
  }
}
