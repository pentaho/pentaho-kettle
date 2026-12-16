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

package org.pentaho.di.metastore;

import org.junit.Before;
import org.junit.ClassRule;
import org.junit.Test;
import org.pentaho.di.core.KettleClientEnvironment;
import org.pentaho.di.core.database.DatabaseMeta;
import org.pentaho.di.core.database.LegacyDriverClassResolver;
import org.pentaho.di.core.exception.KettlePluginException;
import org.pentaho.di.junit.rules.RestorePDIEnvironment;
import org.pentaho.metastore.api.IMetaStoreElement;
import org.pentaho.metastore.stores.memory.MemoryMetaStore;

import static org.junit.Assert.assertEquals;

public class DatabaseMetaStoreUtilTest {

  @ClassRule public static RestorePDIEnvironment env = new RestorePDIEnvironment();

  private MemoryMetaStore metaStore;

  @Before
  public void setUp() throws Exception {
    KettleClientEnvironment.init();
    metaStore = new MemoryMetaStore();
  }

  @Test
  public void infersSnowflakePluginFromRemovedDriver() throws Exception {
    assertSnowflakePlugin( LegacyDriverClassResolver.SNOWFLAKE_REMOVED_DRIVER_CLASS );
  }

  @Test
  public void infersSnowflakePluginFromDeprecatedDriver() throws Exception {
    assertSnowflakePlugin( LegacyDriverClassResolver.SNOWFLAKE_DEPRECATED_DRIVER_CLASS );
  }

  @Test
  public void infersSnowflakePluginFromCurrentDriver() throws Exception {
    assertSnowflakePlugin( LegacyDriverClassResolver.SNOWFLAKE_DRIVER_CLASS );
  }

  @Test
  public void infersSnowflakePluginFromLegacyDriverWithWhitespace() throws Exception {
    assertSnowflakePlugin( " " + LegacyDriverClassResolver.SNOWFLAKE_REMOVED_DRIVER_CLASS + " " );
  }

  @Test
  public void infersSnowflakePluginFromMixedCaseLegacyDrivers() throws Exception {
    assertSnowflakePlugin( "com.Snowflake.client.jdbc.snowflakedriver" );
    assertSnowflakePlugin( " net.Snowflake.client.jdbc.snowflakedriver " );
  }

  @Test
  public void infersUnrelatedPluginFromDriver() throws Exception {
    DatabaseMeta databaseMeta = DatabaseMetaStoreUtil.loadDatabaseMetaFromDatabaseElement(
      metaStore, newElement( "org.h2.Driver" ) );

    assertEquals( "H2", databaseMeta.getPluginId() );
  }

  @Test
  public void explicitPluginIdTakesPrecedenceOverDriver() throws Exception {
    IMetaStoreElement element = newElement( LegacyDriverClassResolver.SNOWFLAKE_REMOVED_DRIVER_CLASS );
    element.addChild( metaStore.newAttribute( MetaStoreConst.DB_ATTR_ID_PLUGIN_ID, "H2" ) );

    DatabaseMeta databaseMeta = DatabaseMetaStoreUtil.loadDatabaseMetaFromDatabaseElement( metaStore, element );

    assertEquals( "H2", databaseMeta.getPluginId() );
  }

  @Test( expected = KettlePluginException.class )
  public void rejectsUnknownDriverWithoutPluginId() throws Exception {
    DatabaseMetaStoreUtil.loadDatabaseMetaFromDatabaseElement( metaStore, newElement( "unknown.Driver" ) );
  }

  @Test( expected = KettlePluginException.class )
  public void rejectsMissingDriverAndPluginId() throws Exception {
    DatabaseMetaStoreUtil.loadDatabaseMetaFromDatabaseElement( metaStore, newElement( null ) );
  }

  private void assertSnowflakePlugin( String driverClass ) throws Exception {
    IMetaStoreElement element = newElement( driverClass );

    DatabaseMeta databaseMeta = DatabaseMetaStoreUtil.loadDatabaseMetaFromDatabaseElement( metaStore, element );

    assertEquals( "SNOWFLAKEHV", databaseMeta.getPluginId() );
    assertEquals( LegacyDriverClassResolver.SNOWFLAKE_DRIVER_CLASS, databaseMeta.getDriverClass() );
    assertEquals( "imported-connection", databaseMeta.getName() );
    assertEquals( driverClass, element.getChild( MetaStoreConst.DB_ATTR_DRIVER_CLASS ).getValue() );
  }

  private IMetaStoreElement newElement( String driverClass ) throws Exception {
    IMetaStoreElement element = metaStore.newElement(
      metaStore.newElementType( "pentaho" ), "imported-connection", null );
    element.setName( "imported-connection" );
    element.addChild( metaStore.newAttribute( MetaStoreConst.DB_ATTR_DRIVER_CLASS, driverClass ) );
    return element;
  }
}
