package org.pentaho.di.it;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/** Collects opt-in execution evidence separately for each test invocation. */
public final class PdiEvidence implements BeforeEachCallback, AfterEachCallback {
  private static final InheritableThreadLocal<Path> DIRECTORY = new InheritableThreadLocal<>();

  /**
   * Creates the evidence directory for the current parameterized test invocation.
   *
   * @param context current JUnit invocation
   * @throws IOException if the evidence directory cannot be created
   */
  @Override
  public void beforeEach( ExtensionContext context ) throws IOException {
    String root = System.getenv( "PDI_IT_EVIDENCE_DIR" );
    if ( root == null || root.isBlank() ) {
      return;
    }
    String test = context.getRequiredTestClass().getSimpleName() + "."
      + context.getRequiredTestMethod().getName();
    Path directory = Path.of( root ).toAbsolutePath().resolve( test )
      .resolve( UUID.randomUUID().toString() );
    Files.createDirectories( directory );
    Files.writeString( directory.resolve( "test.txt" ), test + "\n" + context.getDisplayName() + "\n",
      StandardCharsets.UTF_8 );
    DIRECTORY.set( directory );
  }

  /**
   * Clears the current invocation after its test has completed.
   *
   * @param context current JUnit invocation
   */
  @Override
  public void afterEach( ExtensionContext context ) {
    DIRECTORY.remove();
  }

  /**
   * Selects basic runtime logging when evidence collection is enabled.
   *
   * @return PDI logging level
   */
  static String level() {
    return DIRECTORY.get() == null ? "Error" : "Basic";
  }

  /**
   * Copies a generated runtime asset or process log into the current invocation's evidence.
   *
   * @param source file to retain
   * @param name evidence filename
   * @throws IOException if the file cannot be retained
   */
  static void copy( Path source, String name ) throws IOException {
    Path directory = DIRECTORY.get();
    if ( directory != null && Files.isRegularFile( source ) ) {
      Files.copy( source, directory.resolve( name ), StandardCopyOption.REPLACE_EXISTING );
    }
  }

  /**
   * Retains a runtime log in the current invocation's evidence.
   *
   * @param name evidence filename
   * @param content log content
   * @throws IOException if the log cannot be retained
   */
  static void write( String name, String content ) throws IOException {
    Path directory = DIRECTORY.get();
    if ( directory != null ) {
      Files.writeString( directory.resolve( name ), content, StandardCharsets.UTF_8 );
    }
  }
}