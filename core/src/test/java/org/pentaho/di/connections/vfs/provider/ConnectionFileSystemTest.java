package org.pentaho.di.connections.vfs.provider;

import org.apache.commons.vfs2.FileName;
import org.apache.commons.vfs2.FileObject;
import org.apache.commons.vfs2.FileSystem;
import org.apache.commons.vfs2.FileSystemConfigBuilder;
import org.apache.commons.vfs2.FileSystemOptions;
import org.apache.commons.vfs2.impl.DefaultFileSystemManager;
import org.apache.commons.vfs2.provider.sftp.SftpFileSystemConfigBuilder;
import org.junit.Test;
import org.pentaho.di.connections.ConnectionManager;
import org.pentaho.di.connections.IsolatedConnectionManager;
import org.pentaho.di.connections.common.bucket.TestConnectionWithBucketsDetails;
import org.pentaho.di.connections.common.bucket.TestConnectionWithBucketsProvider;
import org.pentaho.di.connections.common.bucket.TestFileWithBucketsProvider;
import org.pentaho.di.connections.common.bucket.TestFileWithBucketsSystem;
import org.pentaho.di.connections.vfs.VFSConnectionFileNameTransformer;
import org.pentaho.di.connections.vfs.VFSLookupFilter;
import org.pentaho.di.core.bowl.BaseBowl;
import org.pentaho.di.core.bowl.Bowl;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.variables.VariableSpace;
import org.pentaho.di.core.variables.Variables;
import org.pentaho.di.core.vfs.IKettleVFS;
import org.pentaho.di.core.vfs.KettleVFS;
import org.pentaho.di.shared.SharedObjectsIO;
import org.pentaho.metastore.api.IMetaStore;
import org.pentaho.metastore.stores.memory.MemoryMetaStore;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ConnectionFileSystemTest {
  private static final String CONNECTION_A = "connection-A";
  private static final String CONNECTION_B = "connection-B";
  private static final long TIMEOUT_SECONDS = 10;

  private static FileObject createChild( ConnectionFileObject file ) throws Exception {
    FileObject providerChild = file.getResolvedFileObject().resolveFile( "child" );
    return ( (ConnectionFileSystem) file.getFileSystem() ).createChild( file, providerChild );
  }

  private static IKettleVFS createVfs( CountDownLatch aTranslated, CountDownLatch resumeA ) throws Exception {
    return createVfs( aTranslated, resumeA, "credential-A", "${bucket}" );
  }

  private static IKettleVFS createVfs( CountDownLatch aTranslated, CountDownLatch resumeA, String credentialA,
                                       String rootPathA ) throws Exception {
    Bowl bowl = createBowl();
    ConnectionManager manager = bowl.getManager( ConnectionManager.class );
    manager.addLookupFilter( new VFSLookupFilter() );
    manager.addConnectionProvider( TestConnectionWithBucketsProvider.SCHEME,
      new CredentialConnectionProvider( aTranslated, resumeA ) );
    saveConnection( manager, CONNECTION_A, credentialA, rootPathA );
    saveConnection( manager, CONNECTION_B, "credential-B", "${bucket}" );
    registerFileProviders();
    return KettleVFS.getInstance( bowl );
  }

  private static Bowl createBowl() {
    IMetaStore metastore = new MemoryMetaStore();
    return new BaseBowl() {
      private final ConnectionManager manager = IsolatedConnectionManager.create( this );

      @Override
      public <T> T getManager( Class<T> managerClass ) throws KettleException {
        return managerClass == ConnectionManager.class ? managerClass.cast( manager ) :
          super.getManager( managerClass );
      }

      @Override
      public IMetaStore getMetastore() {
        return metastore;
      }

      @Override
      public VariableSpace getADefaultVariableSpace() {
        return new Variables();
      }

      @Override
      public SharedObjectsIO getSharedObjectsIO() {
        return null;
      }
    };
  }

  private static void saveConnection( ConnectionManager manager, String name, String credential, String rootPath ) {
    TestConnectionWithBucketsDetails details = new TestConnectionWithBucketsDetails();
    details.setName( name );
    // The test provider treats this field as a literal credential.
    details.setDescription( credential );
    details.setRootPath( rootPath );
    assertTrue( "Could not save " + name, manager.save( details ) );
  }

  private static void registerFileProviders() throws Exception {
    DefaultFileSystemManager manager = (DefaultFileSystemManager) KettleVFS.getInstance().getFileSystemManager();
    if ( !manager.hasProvider( ConnectionFileProvider.SCHEME ) ) {
      manager.addProvider( ConnectionFileProvider.SCHEME, new ConnectionFileProvider() );
    }
    if ( !manager.hasProvider( TestFileWithBucketsProvider.SCHEME ) ) {
      manager.addProvider( TestFileWithBucketsProvider.SCHEME, new TestFileWithBucketsProvider() );
    }
  }

  @Test
  public void concurrentResolutionsUseTheirOwnConnectionOptions() throws Exception {
    CountDownLatch aTranslated = new CountDownLatch( 1 );
    CountDownLatch resumeA = new CountDownLatch( 1 );
    CountDownLatch bFinished = new CountDownLatch( 1 );
    IKettleVFS vfs = createVfs( aTranslated, resumeA );
    Variables sharedSpace = new Variables();
    sharedSpace.setVariable( "bucket", "shared-bucket" );
    ExecutorService executor = Executors.newFixedThreadPool( 2 );
    try {
      Future<ConnectionFileObject> a = executor.submit(
        () -> (ConnectionFileObject) vfs.getFileObject( "pvfs://" + CONNECTION_A + "/object", sharedSpace ) );
      assertTrue( "Connection A did not reach filename translation",
        aTranslated.await( TIMEOUT_SECONDS, TimeUnit.SECONDS ) );
      Future<ConnectionFileObject> b = executor.submit( () -> {
        try {
          return (ConnectionFileObject) vfs.getFileObject( "pvfs://" + CONNECTION_B + "/object", sharedSpace );
        } finally {
          bFinished.countDown();
        }
      } );
      // Allow a correct implementation to serialize the resolutions.
      bFinished.await( TIMEOUT_SECONDS / 2, TimeUnit.SECONDS );
      resumeA.countDown();
      ConnectionFileObject fileB = b.get( TIMEOUT_SECONDS, TimeUnit.SECONDS );
      ConnectionFileObject fileA = a.get( TIMEOUT_SECONDS, TimeUnit.SECONDS );

      FileObject delegateA = fileA.getResolvedFileObject();
      FileObject delegateB = fileB.getResolvedFileObject();
      assertEquals( "test://shared-bucket/object", delegateA.getName().getURI() );
      assertEquals( delegateA.getName().getURI(), delegateB.getName().getURI() );
      assertEquals( "credential-B", CredentialOptions.INSTANCE.getCredential( delegateB.getFileSystem() ) );
      assertEquals( "Connection A used the wrong options; shared provider filesystem: "
          + ( delegateA.getFileSystem() == delegateB.getFileSystem() ),
        "credential-A", CredentialOptions.INSTANCE.getCredential( delegateA.getFileSystem() ) );
      assertNotSame( delegateA.getFileSystem(), delegateB.getFileSystem() );
      assertNull( "PVFS must not change the caller's connection variable", sharedSpace.getVariable( "connection" ) );
      FileObject direct = vfs.getFileObject( "test://shared-bucket/object", sharedSpace );
      assertNull( CredentialOptions.INSTANCE.getCredential( direct.getFileSystem() ) );
    } finally {
      resumeA.countDown();
      executor.shutdownNow();
      assertTrue( "Resolution threads did not terminate",
        executor.awaitTermination( TIMEOUT_SECONDS, TimeUnit.SECONDS ) );
    }
  }

  @Test
  public void pvfsResolutionPreservesExistingConnectionVariable() throws Exception {
    IKettleVFS vfs = createVfs( new CountDownLatch( 0 ), new CountDownLatch( 0 ), "credential-A", "shared-bucket" );
    Variables sharedSpace = new Variables();
    sharedSpace.setVariable( "bucket", "shared-bucket" );
    sharedSpace.setVariable( "connection", CONNECTION_B );

    ConnectionFileObject file =
      (ConnectionFileObject) vfs.getFileObject( "pvfs://" + CONNECTION_A + "/object", sharedSpace );

    assertEquals( "credential-A",
      CredentialOptions.INSTANCE.getCredential( file.getResolvedFileObject().getFileSystem() ) );
    assertEquals( CONNECTION_B, sharedSpace.getVariable( "connection" ) );

    FileObject child = createChild( file );
    assertEquals( "pvfs://" + CONNECTION_A + "/object/child", child.getName().getURI() );
    assertEquals( CONNECTION_B, sharedSpace.getVariable( "connection" ) );

    FileObject direct = vfs.getFileObject( "test://shared-bucket/object", sharedSpace );
    assertEquals( "credential-B", CredentialOptions.INSTANCE.getCredential( direct.getFileSystem() ) );
  }

  @Test
  public void bucketRootPreservesCallerConnectionVariable() throws Exception {
    IKettleVFS vfs = createVfs( new CountDownLatch( 0 ), new CountDownLatch( 0 ), "credential-A", null );
    Variables sharedSpace = new Variables();
    sharedSpace.setVariable( "connection", CONNECTION_B );

    ConnectionFileObject root = (ConnectionFileObject) vfs.getFileObject( "pvfs://" + CONNECTION_A, sharedSpace );
    assertNull( root.getResolvedFileObject() );
    assertEquals( CONNECTION_B, sharedSpace.getVariable( "connection" ) );
  }

  /**
   * Caller vfs.* variables (like vfs.sftp.*) must not bleed into a PVFS connection's provider options.
   */
  @Test
  public void pvfsIgnoresCallerVfsVariables() throws Exception {
    IKettleVFS vfs = createVfs( new CountDownLatch( 0 ), new CountDownLatch( 0 ) );
    Variables callerSpace = new Variables();
    callerSpace.setVariable( "bucket", "shared-bucket" );
    callerSpace.setVariable( "vfs.sftp.userDirIsRoot", "false" );

    ConnectionFileObject file =
      (ConnectionFileObject) vfs.getFileObject( "pvfs://" + CONNECTION_A + "/object", callerSpace );

    FileSystemOptions providerOptions = file.getResolvedFileObject().getFileSystem().getFileSystemOptions();
    assertEquals( Boolean.TRUE, SftpFileSystemConfigBuilder.getInstance().getUserDirIsRoot( providerOptions ) );
  }

  private static class CredentialConnectionProvider extends TestConnectionWithBucketsProvider {
    private final CountDownLatch aTranslated;
    private final CountDownLatch resumeA;

    CredentialConnectionProvider( CountDownLatch aTranslated, CountDownLatch resumeA ) {
      this.aTranslated = aTranslated;
      this.resumeA = resumeA;
    }

    @Override
    public FileSystemOptions getOpts( TestConnectionWithBucketsDetails details ) {
      FileSystemOptions options = new FileSystemOptions();
      CredentialOptions.INSTANCE.setCredential( options, getVar( details.getDescription(), getSpace( details ) ) );
      return options;
    }

    @Override
    public VFSConnectionFileNameTransformer<TestConnectionWithBucketsDetails> getFileNameTransformer(
      ConnectionManager manager ) {
      VFSConnectionFileNameTransformer<TestConnectionWithBucketsDetails> delegate =
        super.getFileNameTransformer( manager );
      return new VFSConnectionFileNameTransformer<TestConnectionWithBucketsDetails>() {
        @Override
        public FileName toProviderFileName( ConnectionFileName name, TestConnectionWithBucketsDetails details )
          throws KettleException {
          FileName result = delegate.toProviderFileName( name, details );
          if ( CONNECTION_A.equals( details.getName() ) ) {
            aTranslated.countDown();
            try {
              if ( !resumeA.await( TIMEOUT_SECONDS, TimeUnit.SECONDS ) ) {
                throw new KettleException( "Timed out waiting to resume connection A" );
              }
            } catch ( InterruptedException e ) {
              Thread.currentThread().interrupt();
              throw new KettleException( e );
            }
          }
          return result;
        }

        @Override
        public ConnectionFileName toPvfsFileName( FileName name, TestConnectionWithBucketsDetails details )
          throws KettleException {
          return delegate.toPvfsFileName( name, details );
        }
      };
    }
  }

  private static class CredentialOptions extends FileSystemConfigBuilder {
    private static final CredentialOptions INSTANCE = new CredentialOptions();

    @Override
    protected Class<? extends FileSystem> getConfigClass() {
      return TestFileWithBucketsSystem.class;
    }

    void setCredential( FileSystemOptions options, String credential ) {
      setParam( options, "credential", credential );
    }

    String getCredential( FileSystem fileSystem ) {
      return (String) getParam( fileSystem.getFileSystemOptions(), "credential" );
    }
  }
}
