package org.pentaho.di.it;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** End-to-end XBase checks against each explicitly selected real PDI runtime. */
@ExtendWith( PdiEvidence.class )
class XBaseExecutionIT {
  /**
   * Selects configured execution types and rejects missing or unknown selections.
   *
   * @return configured execution types
   */
  static Stream<String> executionTypes() {
    String modes = required( "PDI_IT_MODES" );
    return Arrays.stream( modes.split( ",", -1 ) ).map( String::trim )
      .map( mode -> mode.toUpperCase( Locale.ROOT ) ).map( mode -> {
        if ( !mode.equals( "PAN" ) && !mode.equals( "CARTE" ) && !mode.equals( "SERVER" ) ) {
          throw new IllegalArgumentException( "Unknown PDI_IT_MODES value: " + mode );
        }
        return mode;
      } );
  }

  /**
   * A valid local DBF must produce all 257 expected records in the selected runtime.
   *
   * @param mode selected execution type
   * @throws Exception if execution or output verification fails
   */
  @ParameterizedTest(name = "{0}: local DBF matches the baseline")
  @MethodSource("executionTypes")
  void readsLocalDbf( String mode ) throws Exception {
    XBasePanIT.run( arguments( mode ), false );
  }

  /**
  * A missing DBF must fail execution with the XBase missing-file diagnostic.
   *
   * @param mode selected execution type
   */
  @ParameterizedTest(name = "{0}: missing DBF fails")
  @MethodSource("executionTypes")
  void rejectsMissingDbf( String mode ) {
    Exception error = assertThrows( Exception.class, () -> XBasePanIT.run( arguments( mode ), true ) );
    assertTrue( error.toString().contains( "XBase input" )
      && error.toString().contains( "No file(s) specified" ), error.toString() );
    assertEquals( 0, error.getSuppressed().length, "Cleanup failed after the expected execution error" );
  }

  /**
   * Maps runtime environment settings to the standalone fixture's arguments.
   *
   * @param mode selected execution type
   * @return fixture arguments
   */
  static String[] arguments( String mode ) {
    String resources = required( "PDI_IT_RESOURCES" );
    if ( "PAN".equals( mode ) ) {
      return new String[] { required( "PDI_IT_PAN" ), resources };
    }
    return new String[] { mode, required( "PDI_IT_" + mode + "_URL" ), resources,
      required( "PDI_IT_SHARED_DIR" ), required( "PDI_IT_" + mode + "_SHARED_DIR" ) };
  }

  /**
   * Reads a required nonempty environment setting.
   *
   * @param name environment variable name
   * @return configured value
   */
  static String required( String name ) {
    String value = System.getenv( name );
    if ( value == null || value.isBlank() ) {
      throw new IllegalArgumentException( "Set " + name );
    }
    return value;
  }
}