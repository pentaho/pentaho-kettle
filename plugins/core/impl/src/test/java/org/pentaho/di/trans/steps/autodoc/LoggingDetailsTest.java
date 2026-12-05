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



package org.pentaho.di.trans.steps.autodoc;

import org.junit.BeforeClass;
import org.junit.Test;
import org.pentaho.di.core.KettleEnvironment;
import org.pentaho.di.job.JobMeta;
import org.pentaho.di.trans.TransMeta;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class LoggingDetailsTest {

  @BeforeClass
  public static void init() throws Exception {
    KettleEnvironment.init();
  }

  @Test
  public void transformationValuesAreSubstitutedAndEmptyIsNull() {
    TransMeta meta = new TransMeta();
    meta.addParameterDefinition( "SCHEMA", "audit", "" );
    meta.getTransLogTable().setConnectionName( "logdb" );
    meta.getTransLogTable().setTableName( "trans_log" );
    meta.getTransLogTable().setSchemaName( "${SCHEMA}" );
    meta.getStepLogTable().setTableName( "step_log" );

    Object[] r = LoggingDetails.extract( meta );

    assertEquals( LoggingDetails.FIELD_NAMES.length, r.length );
    assertEquals( "logdb", r[ 0 ] );
    assertEquals( "trans_log", r[ 1 ] );
    assertEquals( "audit", r[ 2 ] );
    assertNull( r[ 3 ] );
    assertEquals( "step_log", r[ 4 ] );
    assertNull( r[ 8 ] );
    assertNull( r[ 9 ] );
  }

  @Test
  public void jobUsesJobAndEntryTables() {
    JobMeta meta = new JobMeta();
    meta.getJobLogTable().setConnectionName( "logdb" );
    meta.getJobLogTable().setTableName( "job_log" );
    meta.getJobEntryLogTable().setTableName( "entry_log" );

    Object[] r = LoggingDetails.extract( meta );

    assertEquals( "job_log", r[ 1 ] );
    assertEquals( "entry_log", r[ 4 ] );
    assertNull( r[ 7 ] );
  }
}
