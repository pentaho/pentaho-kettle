package org.pentaho.di.connections;

import org.pentaho.di.core.bowl.Bowl;

public final class IsolatedConnectionManager {
  private IsolatedConnectionManager() {
  }

  public static ConnectionManager create( Bowl bowl ) {
    return new ConnectionManager( bowl );
  }
}
