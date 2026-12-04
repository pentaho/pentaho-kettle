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

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.pentaho.di.cluster.SlaveServer;
import org.pentaho.di.core.Const;
import org.pentaho.di.core.util.Utils;
import org.pentaho.di.core.KettleEnvironment;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.logging.KettleLogStore;
import org.pentaho.di.core.logging.LogChannel;
import org.pentaho.di.core.logging.LogChannelInterface;
import org.pentaho.di.core.logging.LogLevel;
import org.pentaho.di.core.logging.LoggingObjectType;
import org.pentaho.di.core.logging.LoggingRegistry;
import org.pentaho.di.core.logging.SimpleLoggingObject;
import org.pentaho.di.core.util.EnvUtil;
import org.pentaho.di.i18n.BaseMessages;
import org.pentaho.di.job.Job;
import org.pentaho.di.trans.Trans;

public class CarteSingleton {

  private static Class<?> PKG = Carte.class; // for i18n purposes, needed by Translator2!!

  private static SlaveServerConfig slaveServerConfig;
  private static CarteSingleton carteSingleton;
  private static Carte carte;

  private LogChannelInterface log;

  private TransformationMap transformationMap;
  private JobMap jobMap;
  private List<SlaveServerDetection> detections;
  private SocketRepository socketRepository;

  private CarteSingleton( SlaveServerConfig config ) throws KettleException {
    KettleEnvironment.init();
    KettleLogStore.init( config.getMaxLogLines(), config.getMaxLogTimeoutMinutes() );

    this.log = new LogChannel( "Carte" );
    transformationMap = new TransformationMap();
    transformationMap.setSlaveServerConfig( config );
    jobMap = new JobMap();
    jobMap.setSlaveServerConfig( config );
    detections = new ArrayList<SlaveServerDetection>();
    socketRepository = new SocketRepository( log );

    installPurgeTimer( config, log, transformationMap, jobMap );

    SlaveServer slaveServer = config.getSlaveServer();
    if ( slaveServer != null ) {
      int port = WebServer.PORT;
      if ( !Utils.isEmpty( slaveServer.getPort() ) ) {
        try {
          port = Integer.parseInt( slaveServer.getPort() );
        } catch ( Exception e ) {
          log.logError( BaseMessages.getString( PKG, "Carte.Error.CanNotPartPort", slaveServer.getHostname(), ""
            + port ), e );
        }
      }

      // TODO: see if we need to keep doing this on a periodic basis.
      // The master might be dead or not alive yet at the time we send this
      // message.
      // Repeating the registration over and over every few minutes might
      // harden this sort of problems.
      //
      if ( config.isReportingToMasters() ) {
        String hostname = slaveServer.getHostname();
        final SlaveServer client
          = new SlaveServer( "Dynamic slave [" + hostname + ":" + port + "]", hostname, "" + port, slaveServer
          .getUsername(), slaveServer.getPassword() );
        for ( final SlaveServer master : config.getMasters() ) {
          // Here we use the username/password specified in the slave
          // server section of the configuration.
          // This doesn't have to be the same pair as the one used on the
          // master!
          //
          try {
            SlaveServerDetection slaveServerDetection = new SlaveServerDetection( client );
            master.sendXML( slaveServerDetection.getXML(), RegisterSlaveServlet.CONTEXT_PATH + "/" );
            log.logBasic( "Registered this slave server to master slave server ["
              + master.toString() + "] on address [" + master.getServerAndPort() + "]" );
          } catch ( Exception e ) {
            log.logError( "Unable to register to master slave server ["
              + master.toString() + "] on address [" + master.getServerAndPort() + "]" );
          }
        }
      }
    }
  }

  private static final long DEFAULT_PURGE_INTERVAL_MS = 20000L;
  private static final String LOG_WITH_ID = " with id ";

  public static void installPurgeTimer( final SlaveServerConfig config, final LogChannelInterface log,
                                        final TransformationMap transformationMap, final JobMap jobMap ) {
    installPurgeTimer( config, log, transformationMap, jobMap, DEFAULT_PURGE_INTERVAL_MS, DEFAULT_PURGE_INTERVAL_MS );
  }

  static ScheduledExecutorService installPurgeTimer( final SlaveServerConfig config, final LogChannelInterface log,
                                                     final TransformationMap transformationMap, final JobMap jobMap,
                                                     final long initialDelayMs, final long periodMs ) {

    final int objectTimeout;
    String systemTimeout = EnvUtil.getSystemProperty( Const.KETTLE_CARTE_OBJECT_TIMEOUT_MINUTES, null );

    // The value specified in XML takes precedence over the environment variable!
    //
    if ( config.getObjectTimeoutMinutes() > 0 ) {
      objectTimeout = config.getObjectTimeoutMinutes();
    } else if ( !Utils.isEmpty( systemTimeout ) ) {
      objectTimeout = Const.toInt( systemTimeout, 1440 );
    } else {
      objectTimeout = 24 * 60; // 1440 : default is a one day time-out
    }

    // If we need to time out finished or idle objects, we should create a scheduled executor
    // in the background to clean stale entries.
    //
    if ( objectTimeout > 0 ) {

      log.logBasic( "Installing timer to purge stale objects after " + objectTimeout + " minutes." );

      ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor( r -> {
        Thread thread = new Thread( r, "CartePurgeTimer" );
        thread.setDaemon( true );
        thread.setUncaughtExceptionHandler( ( t, e ) ->
          log.logError( "Uncaught error in " + t.getName() + " thread", e ) );
        return thread;
      } );

      Runnable purgeTask = () -> runPurgeCycle( objectTimeout, log, transformationMap, jobMap );

      // Search for stale objects periodically (fixed delay guarantees no overlapping runs):
      //
      scheduler.scheduleWithFixedDelay( purgeTask, initialDelayMs, periodMs, TimeUnit.MILLISECONDS );
      return scheduler;
    }
    return null;
  }

  @SuppressWarnings( "java:S1181" ) // ScheduledExecutorService suppresses future runs if any Throwable escapes
  private static void runPurgeCycle( int objectTimeout, LogChannelInterface log,
                                     TransformationMap transformationMap, JobMap jobMap ) {
    try {
      purgeStaleObjects( objectTimeout, log, transformationMap, jobMap );
    } catch ( Throwable t ) {
      logPurgeError( log, "Unexpected error during Carte purge cycle", t );
    }
  }

  @SuppressWarnings( "java:S1181" ) // Logging listener failures must not terminate the scheduled purge task
  private static void logPurgeError( LogChannelInterface log, String message, Throwable t ) {
    try {
      log.logError( message, t );
    } catch ( Throwable ignored ) {
      // Avoid letting logging errors terminate the scheduled task
    }
  }

  private static void purgeStaleObjects( final int objectTimeout, final LogChannelInterface log,
                                         final TransformationMap transformationMap, final JobMap jobMap ) {
    for ( CarteObjectEntry entry : transformationMap.getTransformationObjects() ) {
      purgeStaleTransformation( entry, objectTimeout, log, transformationMap );
    }

    for ( CarteObjectEntry entry : jobMap.getJobObjects() ) {
      purgeStaleJob( entry, objectTimeout, log, jobMap );
    }
  }

  private static void purgeStaleTransformation( final CarteObjectEntry entry, final int objectTimeout,
                                                final LogChannelInterface log,
                                                final TransformationMap transformationMap ) {
    try {
      Trans trans = transformationMap.getTransformation( entry );
      if ( trans == null || !( trans.isFinished() || trans.isStopped() ) ) {
        return;
      }

      Date logDate = trans.getLogDate();
      if ( logDate == null ) {
        return;
      }

      long diffInMinutes = ( System.currentTimeMillis() - logDate.getTime() ) / 60_000L;
      if ( diffInMinutes < objectTimeout ) {
        return;
      }

      clearTransformationRepository( trans, entry, log );

      transformationMap.removeTransformation( entry );

      String logChannelId = trans.getLogChannelId();
      if ( logChannelId != null ) {
        KettleLogStore.discardLines( logChannelId, false );
      }

      log.logMinimal( "Cleaned up transformation "
        + entry.getName() + LOG_WITH_ID + entry.getId() + " from " + logDate
        + ", diff=" + diffInMinutes );
    } catch ( Exception e ) {
      logPurgeError( log, "Error purging transformation " + entry.getName() + LOG_WITH_ID + entry.getId(), e );
    }
  }

  private static void clearTransformationRepository( Trans trans, CarteObjectEntry entry, LogChannelInterface log ) {
    // Clean up repository resources to prevent memory leaks
    // This is critical for releasing JackRabbit CachingHierarchyManager instances
    try {
      if ( trans.getRepository() != null && trans.getTransMeta() != null ) {
        trans.getTransMeta().setRepository( null );
        log.logMinimal( "Cleaned any cached repository metadata" );
      }
      trans.setRepository( null );
    } catch ( Exception e ) {
      log.logError( "Error cleaning up repository resources for transformation " + entry.getName(), e );
    }
  }

  private static void purgeStaleJob( final CarteObjectEntry entry, final int objectTimeout,
                                     final LogChannelInterface log, final JobMap jobMap ) {
    try {
      Job job = jobMap.getJob( entry );
      if ( job == null || !( job.isFinished() || job.isStopped() ) ) {
        return;
      }

      Date logDate = job.getLogDate();
      if ( logDate == null ) {
        return;
      }

      long diffInMinutes = ( System.currentTimeMillis() - logDate.getTime() ) / 60_000L;
      if ( diffInMinutes < objectTimeout ) {
        return;
      }

      String id = job.getLogChannelId();
      if ( id != null ) {
        LoggingRegistry.getInstance().removeLogChannelFileWriterBuffer( id );
      }

      clearJobRepository( job, entry, log );

      jobMap.removeJob( entry );

      if ( id != null ) {
        KettleLogStore.discardLines( id, false );
      }

      log.logMinimal( "Cleaned up job "
        + entry.getName() + LOG_WITH_ID + entry.getId() + " from " + logDate );
    } catch ( Exception e ) {
      logPurgeError( log, "Error purging job " + entry.getName() + LOG_WITH_ID + entry.getId(), e );
    }
  }

  private static void clearJobRepository( Job job, CarteObjectEntry entry, LogChannelInterface log ) {
    // Clean up repository resources to prevent memory leaks
    // This is critical for releasing JackRabbit CachingHierarchyManager instances
    try {
      if ( job.getRep() != null && job.getJobMeta() != null ) {
        job.getJobMeta().setRepository( null );
        log.logMinimal( "Cleaned any cached repository metadata" );
      }
      job.setRepository( null );
    } catch ( Exception e ) {
      log.logError( "Error cleaning up repository resources for job " + entry.getName(), e );
    }
  }

  public static CarteSingleton getInstance() {
    try {
      if ( carteSingleton == null ) {
        if ( slaveServerConfig == null ) {
          slaveServerConfig = new SlaveServerConfig();
          SlaveServer slaveServer = new SlaveServer();
          slaveServerConfig.setSlaveServer( slaveServer );
        }

        carteSingleton = new CarteSingleton( slaveServerConfig );

        String carteObjectId = UUID.randomUUID().toString();
        SimpleLoggingObject servletLoggingObject
          = new SimpleLoggingObject( "CarteSingleton", LoggingObjectType.CARTE, null );
        servletLoggingObject.setContainerObjectId( carteObjectId );
        servletLoggingObject.setLogLevel( LogLevel.BASIC );

        return carteSingleton;
      } else {
        return carteSingleton;
      }
    } catch ( KettleException ke ) {
      throw new RuntimeException( ke );
    }
  }

  public TransformationMap getTransformationMap() {
    return transformationMap;
  }

  public void setTransformationMap( TransformationMap transformationMap ) {
    this.transformationMap = transformationMap;
  }

  public JobMap getJobMap() {
    return jobMap;
  }

  public void setJobMap( JobMap jobMap ) {
    this.jobMap = jobMap;
  }

  public List<SlaveServerDetection> getDetections() {
    return detections;
  }

  public void setDetections( List<SlaveServerDetection> detections ) {
    this.detections = detections;
  }

  public SocketRepository getSocketRepository() {
    return socketRepository;
  }

  public void setSocketRepository( SocketRepository socketRepository ) {
    this.socketRepository = socketRepository;
  }

  public static SlaveServerConfig getSlaveServerConfig() {
    return slaveServerConfig;
  }

  public static void setSlaveServerConfig( SlaveServerConfig slaveServerConfig ) {
    CarteSingleton.slaveServerConfig = slaveServerConfig;
  }

  public static void setCarte( Carte carte ) {
    CarteSingleton.carte = carte;
  }

  public static Carte getCarte() {
    return CarteSingleton.carte;
  }

  public LogChannelInterface getLog() {
    return log;
  }
}
