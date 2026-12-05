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

package org.pentaho.di.trans.steps.logtableinput;

/**
 * Column sets of the standard PDI log tables, used to pre-fill the step's column grid. Each entry is
 * { source column, alternate source column (or empty), output field name, type }.
 */
public enum LogTableDefaults {
  TRANSFORMATION_AND_JOB( "REPLAYDATE", new String[][] {
    { "ID_BATCH", "ID_JOB", "ID_BATCH", "Integer" }, { "CHANNEL_ID", "", "CHANNEL_ID", "String" },
    { "TRANSNAME", "JOBNAME", "TRANSNAME", "String" }, { "STATUS", "", "STATUS", "String" },
    { "LINES_READ", "", "LINES_READ", "Integer" }, { "LINES_WRITTEN", "", "LINES_WRITTEN", "Integer" },
    { "LINES_UPDATED", "", "LINES_UPDATED", "Integer" }, { "LINES_INPUT", "", "LINES_INPUT", "Integer" },
    { "LINES_OUTPUT", "", "LINES_OUTPUT", "Integer" }, { "LINES_REJECTED", "", "LINES_REJECTED", "Integer" },
    { "ERRORS", "", "ERRORS", "Integer" }, { "STARTDATE", "", "STARTDATE", "Date" },
    { "ENDDATE", "", "ENDDATE", "Date" }, { "LOGDATE", "", "LOGDATE", "Date" },
    { "DEPDATE", "", "DEPDATE", "Date" }, { "REPLAYDATE", "", "REPLAYDATE", "Date" },
    { "LOG_FIELD", "", "LOG_FIELD", "String" }, { "EXECUTING_SERVER", "", "EXECUTING_SERVER", "String" },
    { "EXECUTING_USER", "", "EXECUTING_USER", "String" }, { "CLIENT", "", "CLIENT", "String" } } ),

  STEP( "LOG_DATE", new String[][] {
    { "ID_BATCH", "", "ID_BATCH", "Integer" }, { "CHANNEL_ID", "", "CHANNEL_ID", "String" },
    { "LOG_DATE", "", "LOG_DATE", "Date" }, { "TRANSNAME", "", "TRANSNAME", "String" },
    { "STEPNAME", "", "STEPNAME", "String" }, { "STEP_COPY", "", "STEP_COPY", "Integer" },
    { "LINES_READ", "", "LINES_READ", "Integer" }, { "LINES_WRITTEN", "", "LINES_WRITTEN", "Integer" },
    { "LINES_UPDATED", "", "LINES_UPDATED", "Integer" }, { "LINES_INPUT", "", "LINES_INPUT", "Integer" },
    { "LINES_OUTPUT", "", "LINES_OUTPUT", "Integer" }, { "LINES_REJECTED", "", "LINES_REJECTED", "Integer" },
    { "ERRORS", "", "ERRORS", "Integer" } } ),

  JOB_ENTRY( "LOG_DATE", new String[][] {
    { "ID_BATCH", "", "ID_BATCH", "Integer" }, { "CHANNEL_ID", "", "CHANNEL_ID", "String" },
    { "LOG_DATE", "", "LOG_DATE", "Date" }, { "TRANSNAME", "", "TRANSNAME", "String" },
    { "STEPNAME", "", "STEPNAME", "String" }, { "LINES_READ", "", "LINES_READ", "Integer" },
    { "LINES_WRITTEN", "", "LINES_WRITTEN", "Integer" }, { "LINES_UPDATED", "", "LINES_UPDATED", "Integer" },
    { "LINES_INPUT", "", "LINES_INPUT", "Integer" }, { "LINES_OUTPUT", "", "LINES_OUTPUT", "Integer" },
    { "LINES_REJECTED", "", "LINES_REJECTED", "Integer" }, { "ERRORS", "", "ERRORS", "Integer" },
    { "RESULT", "", "RESULT", "String" }, { "NR_RESULT_ROWS", "", "NR_RESULT_ROWS", "Integer" },
    { "NR_RESULT_FILES", "", "NR_RESULT_FILES", "Integer" } } ),

  PERFORMANCE( "LOGDATE", new String[][] {
    { "ID_BATCH", "", "ID_BATCH", "Integer" }, { "SEQ_NR", "", "SEQ_NR", "Integer" },
    { "LOGDATE", "", "LOGDATE", "Date" }, { "TRANSNAME", "", "TRANSNAME", "String" },
    { "STEPNAME", "", "STEPNAME", "String" }, { "STEP_COPY", "", "STEP_COPY", "Integer" },
    { "LINES_READ", "", "LINES_READ", "Integer" }, { "LINES_WRITTEN", "", "LINES_WRITTEN", "Integer" },
    { "LINES_UPDATED", "", "LINES_UPDATED", "Integer" }, { "LINES_INPUT", "", "LINES_INPUT", "Integer" },
    { "LINES_OUTPUT", "", "LINES_OUTPUT", "Integer" }, { "LINES_REJECTED", "", "LINES_REJECTED", "Integer" },
    { "ERRORS", "", "ERRORS", "Integer" }, { "INPUT_BUFFER_ROWS", "", "INPUT_BUFFER_ROWS", "Integer" },
    { "OUTPUT_BUFFER_ROWS", "", "OUTPUT_BUFFER_ROWS", "Integer" } } );

  private final String filterColumn;
  private final String[][] columns;

  LogTableDefaults( String filterColumn, String[][] columns ) {
    this.filterColumn = filterColumn;
    this.columns = columns;
  }

  public String getFilterColumn() {
    return filterColumn;
  }

  public String[][] getColumns() {
    return columns;
  }

  /** Fills the column grid and the filter column of the meta with this log table's standard layout. */
  public void applyTo( LogTableInputMeta meta ) {
    int n = columns.length;
    String[] source = new String[n];
    String[] alternate = new String[n];
    String[] names = new String[n];
    String[] types = new String[n];
    for ( int i = 0; i < n; i++ ) {
      source[i] = columns[i][0];
      alternate[i] = columns[i][1];
      names[i] = columns[i][2];
      types[i] = columns[i][3];
    }
    meta.setSourceColumns( source );
    meta.setAlternateColumns( alternate );
    meta.setFieldNames( names );
    meta.setFieldTypes( types );
    meta.setFilterColumn( filterColumn );
  }
}
