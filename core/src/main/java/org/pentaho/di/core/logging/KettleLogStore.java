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

import java.io.PrintStream;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.pentaho.di.core.Const;
import org.pentaho.di.core.util.EnvUtil;

public class KettleLogStore {

  public static PrintStream OriginalSystemOut = System.out;
  public static PrintStream OriginalSystemErr = System.err;

  private static KettleLogStore store;

  private static final long DEFAULT_CLEANER_INTERVAL_MS = 10000L;

  private LoggingBuffer appender;

  private ScheduledExecutorService logCleanerExecutor;

  private static AtomicBoolean initialized = new AtomicBoolean( false );

  private static LogChannelInterfaceFactory logChannelInterfaceFactory = new LogChannelFactory();

  public static LogChannelInterfaceFactory getLogChannelInterfaceFactory() {
    return logChannelInterfaceFactory;
  }

  public static void setLogChannelInterfaceFactory( LogChannelInterfaceFactory logChannelInterfaceFactory ) {
    KettleLogStore.logChannelInterfaceFactory = logChannelInterfaceFactory;
  }

  /**
   * Create the central log store with optional limitation to the size
   *
   * @param maxSize
   *          the maximum size
   * @param maxLogTimeoutMinutes
   *          The maximum time that a log line times out in Minutes.
   */
  private KettleLogStore( int maxSize, int maxLogTimeoutMinutes, boolean redirectStdOut, boolean redirectStdErr ) {
    this.appender = new LoggingBuffer( maxSize );
    replaceLogCleaner( maxLogTimeoutMinutes );

    if ( redirectStdOut ) {
      System.setOut( new LoggingPrintStream( OriginalSystemOut ) );
    }

    if ( redirectStdErr ) {
      System.setErr( new LoggingPrintStream( OriginalSystemErr ) );
    }
  }

  public void replaceLogCleaner( final int maxLogTimeoutMinutes ) {
    replaceLogCleaner( maxLogTimeoutMinutes, DEFAULT_CLEANER_INTERVAL_MS, DEFAULT_CLEANER_INTERVAL_MS );
  }

  synchronized ScheduledExecutorService replaceLogCleaner( final int maxLogTimeoutMinutes,
                                                           final long initialDelayMs, final long periodMs ) {
    if ( logCleanerExecutor != null ) {
      logCleanerExecutor.shutdownNow();
    }

    logCleanerExecutor = Executors.newSingleThreadScheduledExecutor( r -> {
      Thread thread = new Thread( r, "KettleLogStoreCleaner" );
      thread.setDaemon( true );
      thread.setUncaughtExceptionHandler( ( t, e ) -> logCleanerError( "Uncaught error in " + t.getName() + " thread", e ) );
      return thread;
    } );

    Runnable cleanerTask = () -> runCleanerCycle( maxLogTimeoutMinutes );

    // Clean out the rows periodically to get a nice steady purge operation...
    //
    logCleanerExecutor.scheduleWithFixedDelay( cleanerTask, initialDelayMs, periodMs, TimeUnit.MILLISECONDS );
    return logCleanerExecutor;
  }

  @SuppressWarnings( "java:S1181" ) // ScheduledExecutorService suppresses future runs if any Throwable escapes
  private void runCleanerCycle( final int maxLogTimeoutMinutes ) {
    try {
      LoggingBuffer currentAppender = appender;
      if ( maxLogTimeoutMinutes > 0 && currentAppender != null ) {
        long minTimeBoundary = System.currentTimeMillis() - maxLogTimeoutMinutes * 60_000L;

        // Remove all the old lines.
        currentAppender.removeBufferLinesBefore( minTimeBoundary );
      }
    } catch ( Throwable t ) {
      logCleanerError( "Unexpected error during KettleLogStore cleanup cycle", t );
    }
  }

  @SuppressWarnings( "java:S1181" ) // Logging listener failures must not terminate the scheduled cleaner task
  private static void logCleanerError( String message, Throwable t ) {
    try {
      if ( isInitialized() ) {
        LogChannel.GENERAL.logError( message, t );
      }
    } catch ( Throwable ignored ) {
      // Avoid recursive logging failures terminating the cleaner task
    }
  }

  /**
   * Initialize the central log store with optional limitation to the size and redirect of stdout and stderr
   *
   * @param maxSize
   *          the maximum size
   * @param maxLogTimeoutMinutes
   *          the maximum time that a log line times out in hours
   * @param redirectStdOut
   *          a boolean indicating whether to redirect stdout to the logging framework
   * @param redirectStdErr
   *          a boolean indicating whether to redirect stderr to the logging framework
   */
  public static void init( int maxSize, int maxLogTimeoutMinutes, boolean redirectStdOut, boolean redirectStdErr ) {
    if ( maxSize > 0 || maxLogTimeoutMinutes > 0 ) {
      init0( maxSize, maxLogTimeoutMinutes, redirectStdOut, redirectStdErr );
    } else {
      init( redirectStdOut, redirectStdErr );
    }
  }

  /**
   * Initialize the central log store with optional limitation to the size
   *
   * @param maxSize
   *          the maximum size
   * @param maxLogTimeoutMinutes
   *          The maximum time that a log line times out in hours.
   */
  public static void init( int maxSize, int maxLogTimeoutMinutes ) {
    init( maxSize, maxLogTimeoutMinutes, EnvUtil
      .getSystemProperty( Const.KETTLE_REDIRECT_STDOUT, "N" ).equalsIgnoreCase( "Y" ), EnvUtil
      .getSystemProperty( Const.KETTLE_REDIRECT_STDERR, "N" ).equalsIgnoreCase( "Y" ) );
  }

  public static void init() {
    init( EnvUtil.getSystemProperty( Const.KETTLE_REDIRECT_STDOUT, "N" ).equalsIgnoreCase( "Y" ), EnvUtil
      .getSystemProperty( Const.KETTLE_REDIRECT_STDERR, "N" ).equalsIgnoreCase( "Y" ) );
  }

  /**
   * Initialize the central log store with arguments specifying whether to redirect of stdout and stderr
   *
   * @param redirectStdOut
   *          a boolean indicating whether to redirect stdout to the logging framework
   * @param redirectStdErr
   *          a boolean indicating whether to redirect stderr to the logging framework
   */
  public static void init( boolean redirectStdOut, boolean redirectStdErr ) {
    int maxSize = Const.toInt( EnvUtil.getSystemProperty( Const.KETTLE_MAX_LOG_SIZE_IN_LINES ), 5000 );
    int maxLogTimeoutMinutes =
      Const.toInt( EnvUtil.getSystemProperty( Const.KETTLE_MAX_LOG_TIMEOUT_IN_MINUTES ), 1440 );
    init0( maxSize, maxLogTimeoutMinutes, redirectStdOut, redirectStdErr );
  }

  /**
   * Initialize the central log store. If it has already been initialized the configuration will be updated.
   *
   * @param maxSize
   *          the maximum size of the log buffer
   * @param maxLogTimeoutMinutes
   *          The maximum time that a log line times out in minutes
   */
  private static synchronized void init0( int maxSize, int maxLogTimeoutMinutes, boolean redirectStdOut,
    boolean redirectStdErr ) {
    if ( store != null ) {
      // CentralLogStore already initialized. Just update the values.
      store.appender.setMaxNrLines( maxSize );
      store.replaceLogCleaner( maxLogTimeoutMinutes );
    } else {
      store = new KettleLogStore( maxSize, maxLogTimeoutMinutes, redirectStdOut, redirectStdErr );
    }
    initialized.set( true );
  }

  public static KettleLogStore getInstance() {
    if ( store == null ) {
      throw new RuntimeException( "Central Log Store is not initialized!!!" );
    }
    return store;
  }

  /**
   * @return the number (sequence, 1..N) of the last log line. If no records are present in the buffer, 0 is returned.
   */
  public static int getLastBufferLineNr() {
    return getInstance().appender.getLastBufferLineNr();
  }

  /**
   *
   * Get all the log lines pertaining to the specified parent log channel id (including all children)
   *
   * @param parentLogChannelId
   *          the parent log channel ID to grab
   * @param includeGeneral
   *          include general log lines
   * @param from
   * @param to
   * @return the log lines found
   */
  public static List<KettleLoggingEvent> getLogBufferFromTo( String parentLogChannelId, boolean includeGeneral,
    int from, int to ) {
    return getInstance().appender.getLogBufferFromTo( parentLogChannelId, includeGeneral, from, to );
  }

  /**
   * Get all the log lines for the specified parent log channel id (including all children)
   *
   * @param channelId
   *          channel IDs to grab
   * @param includeGeneral
   *          include general log lines
   * @param from
   * @param to
   * @return
   */
  public static List<KettleLoggingEvent> getLogBufferFromTo( List<String> channelId, boolean includeGeneral,
    int from, int to ) {
    return getInstance().appender.getLogBufferFromTo( channelId, includeGeneral, from, to );
  }

  /**
   * @return The appender that represents the central logging store. It is capable of giving back log rows in an
   *         incremental fashion, etc.
   */
  public static LoggingBuffer getAppender() {
    return getInstance().appender;
  }

  /**
   * Discard all the lines for the specified log channel id AND all the children.
   *
   * @param parentLogChannelId
   *          the parent log channel id to be removed along with all its children.
   */
  public static void discardLines( String parentLogChannelId, boolean includeGeneralMessages ) {
    LoggingRegistry registry = LoggingRegistry.getInstance();
    MetricsRegistry metricsRegistry = MetricsRegistry.getInstance();
    List<String> ids = registry.getLogChannelChildren( parentLogChannelId );

    // Remove all the rows for these ids
    LoggingBuffer bufferAppender = getInstance().appender;

    for ( String id : ids ) {
      // Remove it from the central log buffer
      bufferAppender.removeChannelFromBuffer( id );

      // Also remove the item from the registry.
      metricsRegistry.getSnapshotLists().remove( id );
      metricsRegistry.getSnapshotMaps().remove( id );
    }

    registry.removeIncludingChildren( parentLogChannelId );

    // Now discard the general lines if this is required
    if ( includeGeneralMessages ) {
      bufferAppender.removeGeneralMessages();
    }
  }

  public static boolean isInitialized() {
    return initialized.get();
  }

  public void reset() {
    if ( initialized.compareAndSet( true, false ) ) {
      appender = null;
      if ( logCleanerExecutor != null ) {
        logCleanerExecutor.shutdownNow();
        logCleanerExecutor = null;
      }
      store = null;
    }
  }
}
