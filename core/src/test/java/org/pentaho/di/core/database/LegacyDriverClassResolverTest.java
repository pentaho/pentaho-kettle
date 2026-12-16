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

import org.junit.Test;
import org.pentaho.di.core.logging.LogChannelInterface;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

public class LegacyDriverClassResolverTest {

  @Test
  public void resolvesRemovedSnowflakeDriverAndWarns() {
    LogChannelInterface log = mock( LogChannelInterface.class );

    String resolved = LegacyDriverClassResolver.resolve(
      LegacyDriverClassResolver.SNOWFLAKE_REMOVED_DRIVER_CLASS, "sf", log );

    assertEquals( LegacyDriverClassResolver.SNOWFLAKE_DRIVER_CLASS, resolved );
    verify( log ).logMinimal( contains( LegacyDriverClassResolver.SNOWFLAKE_REMOVED_DRIVER_CLASS ) );
  }

  @Test
  public void resolvesDeprecatedSnowflakeDriverWithWhitespace() {
    LogChannelInterface log = mock( LogChannelInterface.class );

    String resolved = LegacyDriverClassResolver.resolve(
      " " + LegacyDriverClassResolver.SNOWFLAKE_DEPRECATED_DRIVER_CLASS + " ", "sf", log );

    assertEquals( LegacyDriverClassResolver.SNOWFLAKE_DRIVER_CLASS, resolved );
    verify( log ).logMinimal( contains( LegacyDriverClassResolver.SNOWFLAKE_DRIVER_CLASS ) );
  }

  @Test
  public void resolvesMixedCaseLegacySnowflakeDriversAndWarns() {
    String[] legacyDrivers = {
      "com.Snowflake.client.jdbc.snowflakedriver",
      " net.Snowflake.client.jdbc.snowflakedriver "
    };
    for ( String driverClass : legacyDrivers ) {
      LogChannelInterface log = mock( LogChannelInterface.class );

      assertTrue( LegacyDriverClassResolver.isLegacy( driverClass ) );
      assertEquals( LegacyDriverClassResolver.SNOWFLAKE_DRIVER_CLASS,
        LegacyDriverClassResolver.resolve( driverClass, "sf", log ) );
      verify( log ).logMinimal( contains( driverClass.trim() ) );
    }
  }

  @Test
  public void keepsCurrentAndUnknownDriversWithoutWarning() {
    LogChannelInterface log = mock( LogChannelInterface.class );

    assertEquals( LegacyDriverClassResolver.SNOWFLAKE_DRIVER_CLASS,
      LegacyDriverClassResolver.resolve( LegacyDriverClassResolver.SNOWFLAKE_DRIVER_CLASS, "sf", log ) );
    assertEquals( "org.h2.Driver", LegacyDriverClassResolver.resolve( "org.h2.Driver", "h2", log ) );
    assertEquals( "ORG.H2.driver", LegacyDriverClassResolver.resolve( "ORG.H2.driver", "h2", log ) );
    assertNull( LegacyDriverClassResolver.resolve( null, "none", log ) );
    assertFalse( LegacyDriverClassResolver.isLegacy( "org.h2.Driver" ) );
    assertTrue( LegacyDriverClassResolver.isLegacy( LegacyDriverClassResolver.SNOWFLAKE_DEPRECATED_DRIVER_CLASS ) );
    verify( log, never() ).logMinimal( anyString() );
  }
}
