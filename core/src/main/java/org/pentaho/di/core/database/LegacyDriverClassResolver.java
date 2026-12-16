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

package org.pentaho.di.core.database;

import org.pentaho.di.core.logging.LogChannelInterface;
import org.pentaho.di.i18n.BaseMessages;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * Maps JDBC driver class names removed or deprecated by bundled drivers to their replacements.
 */
public final class LegacyDriverClassResolver {

  private static final Class<?> PKG = Database.class;

  public static final String SNOWFLAKE_DRIVER_CLASS = "net.snowflake.client.api.driver.SnowflakeDriver";
  public static final String SNOWFLAKE_REMOVED_DRIVER_CLASS = "com.snowflake.client.jdbc.SnowflakeDriver";
  public static final String SNOWFLAKE_DEPRECATED_DRIVER_CLASS = "net.snowflake.client.jdbc.SnowflakeDriver";

  private static final Map<String, String> REPLACEMENTS;

  static {
    Map<String, String> replacements = new TreeMap<>( String.CASE_INSENSITIVE_ORDER );
    replacements.put( SNOWFLAKE_REMOVED_DRIVER_CLASS, SNOWFLAKE_DRIVER_CLASS );
    replacements.put( SNOWFLAKE_DEPRECATED_DRIVER_CLASS, SNOWFLAKE_DRIVER_CLASS );
    REPLACEMENTS = Collections.unmodifiableMap( replacements );
  }

  private LegacyDriverClassResolver() {
  }

  public static boolean isLegacy( String driverClass ) {
    return driverClass != null && REPLACEMENTS.containsKey( driverClass.trim() );
  }

  /**
   * @return the replacement class for a legacy driver class, or the given class unchanged
   */
  public static String resolve( String driverClass ) {
    if ( driverClass == null ) {
      return null;
    }
    String replacement = REPLACEMENTS.get( driverClass.trim() );
    return replacement != null ? replacement : driverClass;
  }

  /**
   * Resolves a legacy driver class and logs a deprecation warning when a replacement is used.
   */
  public static String resolve( String driverClass, String connectionName, LogChannelInterface log ) {
    String resolved = resolve( driverClass );
    if ( log != null && isLegacy( driverClass ) ) {
      log.logMinimal( BaseMessages.getString( PKG, "Database.Warning.LegacyDriverClass", connectionName,
        driverClass.trim(), resolved ) );
    }
    return resolved;
  }
}
