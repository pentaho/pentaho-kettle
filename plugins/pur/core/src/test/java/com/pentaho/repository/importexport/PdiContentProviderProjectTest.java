package com.pentaho.repository.importexport;

import org.junit.Test;

import static org.junit.Assert.assertNotNull;

public class PdiContentProviderProjectTest {

  @Test
  public void getVariablesHasProjectContextOverload() throws Exception {
    assertNotNull( PdiContentProvider.class.getDeclaredMethod( "getVariables", String.class, String.class ) );
  }
}
