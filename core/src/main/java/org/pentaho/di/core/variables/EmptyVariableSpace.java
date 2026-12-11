package org.pentaho.di.core.variables;

import java.util.Map;

/**
 * Immutable {@link Variables} instance.
 */
public final class EmptyVariableSpace extends Variables {
  public static final VariableSpace INSTANCE = new EmptyVariableSpace();

  private EmptyVariableSpace() {
  }

  @Override
  public void setVariable( String variableName, String variableValue ) {
    throw new UnsupportedOperationException();
  }

  @Override
  public void setParentVariableSpace( VariableSpace parent ) {
    throw new UnsupportedOperationException();
  }

  @Override
  public void initializeVariablesFrom( VariableSpace parent ) {
    throw new UnsupportedOperationException();
  }

  @Override
  public void copyVariablesFrom( VariableSpace space ) {
    throw new UnsupportedOperationException();
  }

  @Override
  public void shareVariablesWith( VariableSpace space ) {
    throw new UnsupportedOperationException();
  }

  @Override
  public void injectVariables( Map<String, String> prop ) {
    throw new UnsupportedOperationException();
  }
}
