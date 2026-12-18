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

import org.pentaho.di.trans.step.BaseStepData;
import org.pentaho.di.trans.step.StepDataInterface;
import org.pentaho.di.core.database.Database;
import org.pentaho.di.core.row.RowMetaInterface;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class LogTableInputData extends BaseStepData implements StepDataInterface {
  public RowMetaInterface outputRowMeta;
  public int inputSize;

  /** Indexes of the grid rows that contribute a column. */
  public List<Integer> activeColumns;

  public int connectionIndex = -1;
  public int schemaIndex = -1;
  public int tableIndex = -1;
  public int objectTypeIndex = -1;
  public int lastRunDateIndex = -1;

  /** One open connection per distinct (resolved) connection name, closed in dispose(). */
  public Map<String, Database> databases = new HashMap<>();
}
