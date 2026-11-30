/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/



package org.pentaho.di.trans.steps.s3csvinput;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.MockedStatic;
import org.mockito.junit.MockitoJUnitRunner;
import org.pentaho.di.core.Const;
import org.pentaho.di.core.annotations.Step;
import org.pentaho.di.core.encryption.Encr;
import org.pentaho.di.core.encryption.TwoWayPasswordEncoderPluginType;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.plugins.PluginInterface;
import org.pentaho.di.core.plugins.PluginRegistry;
import org.pentaho.di.core.plugins.StepPluginType;
import org.pentaho.di.core.util.EnvUtil;
import org.pentaho.di.i18n.GlobalMessageUtil;
import org.pentaho.di.trans.step.StepMeta;
import org.pentaho.di.trans.steps.loadsave.LoadSaveTester;
import org.pentaho.di.trans.steps.loadsave.validator.ArrayLoadSaveValidator;
import org.pentaho.di.trans.steps.loadsave.validator.FieldLoadSaveValidator;
import org.pentaho.di.trans.steps.loadsave.validator.TextFileInputFieldValidator;
import org.pentaho.di.trans.steps.textfileinput.TextFileInputField;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * @author Tatsiana_Kasiankova
 *
 */
@SuppressWarnings( "deprecation" )
@RunWith( MockitoJUnitRunner.StrictStubs.class )
public class S3CsvInputMetaTest {

  private static final String TEST_AWS_SECRET_KEY = "TestAwsSecretKey";
  private static final String TEST_ACCESS_KEY = "TestAccessKey";
  private static final String TEST_AWS_SECRET_KEY_ENCRYPTED = "Encrypted 2eafddcbc2bd081b7ae1abc75cab9aac3";
  private static final String TEST_ACCESS_KEY_ENCRYPTED = "Encrypted 2be98af9c0fd486a5a81aab63cdb9aac3";
  private MockedStatic<EnvUtil> mockEnvUtil;

  @BeforeClass
  public static void once() throws KettleException {
    PluginRegistry.addPluginType( TwoWayPasswordEncoderPluginType.getInstance() );
    PluginRegistry.init( true );
    String passwordEncoderPluginID =
      Const.NVL( EnvUtil.getSystemProperty( Const.KETTLE_PASSWORD_ENCODER_PLUGIN ), "Kettle" );
    Encr.init( passwordEncoderPluginID );
  }

  @Before
  public void setup() {
    mockEnvUtil = mockStatic( EnvUtil.class );
  }

  @After
  public void tearDown() {
    mockEnvUtil.close();
  }

  @Test
  public void testSerialization() throws KettleException {
    List<String> attributes = Arrays.asList( "AwsAccessKey", "AwsSecretKey", "Bucket", "Filename", "FilenameField",
      "RowNumField", "IncludingFilename", "Delimiter", "Enclosure", "HeaderPresent", "MaxLineSize",
      "LazyConversionActive", "RunningInParallel", "InputFields" );

    Map<String, FieldLoadSaveValidator<?>> typeMap = new HashMap<>();
    typeMap.put( TextFileInputField[].class.getCanonicalName(),
      new ArrayLoadSaveValidator<>( new TextFileInputFieldValidator() ) );
    Map<String, String> getterMap = new HashMap<>();
    Map<String, String> setterMap = new HashMap<>();
    LoadSaveTester<S3CsvInputMeta> tester = new LoadSaveTester<>( S3CsvInputMeta.class, attributes,
      getterMap, setterMap, new HashMap<String, FieldLoadSaveValidator<?>>(), typeMap );
    tester.testSerialization();
  }

  @Test
  public void registersDeprecatedStepWithReplacement() throws KettleException {
    PluginRegistry registry = PluginRegistry.getInstance();
    PluginInterface previous = registry.findPluginWithId( StepPluginType.class, "S3CSVINPUT" );
    Locale previousLocale = GlobalMessageUtil.getLocale();
    if ( previous != null ) {
      registry.removePlugin( StepPluginType.class, previous );
    }
    try {
      GlobalMessageUtil.setLocale( Locale.US );
      StepPluginType.getInstance().handlePluginAnnotation( S3CsvInputMeta.class,
        S3CsvInputMeta.class.getAnnotation( Step.class ), Collections.emptyList(), false, null );

      PluginInterface plugin = registry.findPluginWithId( StepPluginType.class, "S3CSVINPUT" );
      assertNotNull( plugin );
      assertTrue( plugin.isDeprecated() );
      assertEquals( "Deprecated", plugin.getCategory() );
      assertEquals( "S3 CSV input (deprecated)", plugin.getName() );
      assertEquals( "ui/images/deprecated.svg", plugin.getImageFile() );
      assertEquals( "Text file input configured for CSV with an S3 VFS connection", plugin.getSuggestion() );

      StepMeta step = new StepMeta( "Existing step", new S3CsvInputMeta() );
      assertEquals( "S3CSVINPUT", step.getStepID() );
      assertEquals( "Existing step", step.getName() );
      assertTrue( step.isDeprecated() );
      assertEquals( plugin.getSuggestion(), step.getSuggestion() );
    } finally {
      PluginInterface registered = registry.findPluginWithId( StepPluginType.class, "S3CSVINPUT" );
      if ( registered != null ) {
        registry.removePlugin( StepPluginType.class, registered );
      }
      if ( previous != null ) {
        registry.registerPlugin( StepPluginType.class, previous );
      }
      GlobalMessageUtil.setLocale( previousLocale );
    }
  }

  @Test
  public void getUseAwsDefaultCredentialsWithoutCredentials() {
    S3CsvInputMeta meta = new S3CsvInputMeta();
    assertTrue( meta.getUseAwsDefaultCredentials() );
  }

  @Test
  public void getUseAwsDefaultCredentialsWithCredentials() {
    S3CsvInputMeta meta = new S3CsvInputMeta();
    meta.setAwsAccessKey( TEST_ACCESS_KEY_ENCRYPTED );
    meta.setAwsSecretKey( TEST_AWS_SECRET_KEY_ENCRYPTED );

    assertFalse( meta.getUseAwsDefaultCredentials() );
  }

  @Test
  public void getUseAwsDefaultCredentialsOverrideCredentials() {
    S3CsvInputMeta meta = new S3CsvInputMeta();
    meta.setAwsAccessKey( TEST_ACCESS_KEY_ENCRYPTED );
    meta.setAwsSecretKey( TEST_AWS_SECRET_KEY_ENCRYPTED );

    when( EnvUtil.getSystemProperty( Const.KETTLE_USE_AWS_DEFAULT_CREDENTIALS ) ).thenReturn( "Y" );
    assertTrue( meta.getUseAwsDefaultCredentials() );
  }
}
