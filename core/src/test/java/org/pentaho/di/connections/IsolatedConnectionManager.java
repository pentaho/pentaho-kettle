package org.pentaho.di.connections;

import org.pentaho.di.core.bowl.Bowl;
import org.pentaho.metastore.api.IMetaStore;

public final class IsolatedConnectionManager {
  private IsolatedConnectionManager() {
  }

  public static ConnectionManager create( Bowl bowl, IMetaStore metastore ) {
    return new ConnectionManager( () -> metastore, bowl );
  }
}
