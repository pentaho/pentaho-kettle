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

package com.pentaho.repository.importexport;

import org.apache.commons.vfs2.FileObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedConstruction;
import org.pentaho.di.core.variables.VariableSpace;
import org.pentaho.di.repository.utils.IRepositoryFactory;
import org.pentaho.di.trans.TransMeta;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class PdiContentProviderUserSetVariablesTest {

  private final List<VariableSpace> metadataParents = new ArrayList<>();
  private final List<TransMeta> transMetas = new ArrayList<>();
  private FileObject transformation;

  @Before
  public void setUp() throws Exception {
    PDIImportUtil.setRepositoryFactory( mock( IRepositoryFactory.class ) );
    transformation = mock( FileObject.class, RETURNS_DEEP_STUBS );
    when( transformation.getName().getBaseName() ).thenReturn( "demo.ktr" );
    when( transformation.getContent().getInputStream() ).thenReturn( new ByteArrayInputStream( new byte[ 0 ] ) );
  }

  @After
  public void tearDown() {
    PDIImportUtil.setRepositoryFactory( new IRepositoryFactory.CachingRepositoryFactory() );
  }

  @Test
  public void getVariablesSetsUserSetVariablesBeforeAndAfterLoad() {
    Map<String, String> variables;
    try ( MockedConstruction<TransMeta> ignored = mockTransMetaConstruction() ) {
      variables = new PdiContentProvider().getVariables( (Object) transformation,
        Map.of( "userVar", "/user/value", "blankVar", "" ) );
    }

    assertEquals( 1, metadataParents.size() );
    assertEquals( "/user/value", metadataParents.get( 0 ).getVariable( "userVar" ) );
    assertNull( metadataParents.get( 0 ).getVariable( "blankVar" ) );
    verify( transMetas.get( 0 ) ).setVariable( "userVar", "/user/value" );
    verify( transMetas.get( 0 ), never() ).setVariable( "blankVar", "" );
    assertTrue( variables.containsKey( "VariableTest" ) );
    assertTrue( variables.containsKey( "userVar" ) );
  }

  @Test
  public void getVariablesWithoutUserSetVariablesSetsNoVariable() {
    try ( MockedConstruction<TransMeta> ignored = mockTransMetaConstruction() ) {
      new PdiContentProvider().getVariables( (Object) transformation );
    }

    assertEquals( 1, metadataParents.size() );
    assertNull( metadataParents.get( 0 ).getVariable( "userVar" ) );
    verify( transMetas.get( 0 ), never() ).setVariable( org.mockito.ArgumentMatchers.anyString(),
      org.mockito.ArgumentMatchers.anyString() );
  }

  @Test
  public void getVariablesDoesNotSetInternalUserSetVariables() {
    try ( MockedConstruction<TransMeta> ignored = mockTransMetaConstruction() ) {
      new PdiContentProvider().getVariables( (Object) transformation,
        Map.of( "Internal.Job.Filename.Directory", "/stale/dir" ) );
    }

    assertNull( metadataParents.get( 0 ).getVariable( "Internal.Job.Filename.Directory" ) );
    verify( transMetas.get( 0 ), never() ).setVariable( "Internal.Job.Filename.Directory", "/stale/dir" );
  }

  private MockedConstruction<TransMeta> mockTransMetaConstruction() {
    return mockConstruction( TransMeta.class, ( transMeta, context ) -> {
      VariableSpace parent = (VariableSpace) context.arguments().get( 3 );
      metadataParents.add( parent );
      transMetas.add( transMeta );
      when( transMeta.listVariables() ).thenReturn( new String[ 0 ] );
      when( transMeta.getUsedVariables() ).thenReturn( List.of( "userVar", "VariableTest" ) );
    } );
  }
}
