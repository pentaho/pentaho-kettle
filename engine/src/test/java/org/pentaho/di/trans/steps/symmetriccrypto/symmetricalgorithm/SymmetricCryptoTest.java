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


package org.pentaho.di.trans.steps.symmetriccrypto.symmetricalgorithm;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.di.core.bowl.DefaultBowl;

public class SymmetricCryptoTest {

  private static final String SCHEME = "AES/ECB/NoPadding";

  @Rule public TemporaryFolder folder = new TemporaryFolder();

  @Test
  public void setSecretKeyFromFileUsesFileContents() throws Exception {
    byte[] keyA = "0123456789abcdef".getBytes( StandardCharsets.US_ASCII );
    byte[] keyB = "fedcba9876543210".getBytes( StandardCharsets.US_ASCII );
    byte[] block = "sixteen byte msg".getBytes( StandardCharsets.US_ASCII );

    byte[] encryptedA = encryptWithKeyFile( "keyA.bin", keyA, block );
    byte[] encryptedB = encryptWithKeyFile( "keyB.bin", keyB, block );

    assertArrayEquals( encryptWithKey( keyA, block ), encryptedA );
    assertArrayEquals( encryptWithKey( keyB, block ), encryptedB );
    assertFalse( "Different key files must yield different keys", Arrays.equals( encryptedA, encryptedB ) );
  }

  private byte[] encryptWithKeyFile( String fileName, byte[] key, byte[] data ) throws Exception {
    File keyFile = folder.newFile( fileName );
    Files.write( keyFile.toPath(), key );

    SymmetricCrypto crypto = new SymmetricCrypto( new SymmetricCryptoMeta( SymmetricCryptoMeta.ALGORYTHM_AES ), SCHEME );
    crypto.setSecretKeyFromFile( DefaultBowl.getInstance(), keyFile.toURI().toString() );
    crypto.setEncryptMode();
    return crypto.encrDecryptData( data );
  }

  private static byte[] encryptWithKey( byte[] key, byte[] data ) throws Exception {
    Cipher cipher = Cipher.getInstance( SCHEME );
    cipher.init( Cipher.ENCRYPT_MODE, new SecretKeySpec( key, "AES" ) );
    return cipher.doFinal( data );
  }
}
