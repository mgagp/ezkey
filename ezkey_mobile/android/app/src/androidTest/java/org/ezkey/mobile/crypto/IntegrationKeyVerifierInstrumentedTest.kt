/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * File: IntegrationKeyVerifierInstrumentedTest.kt
 * Description: Ed25519 verification on a real Android platform with no bundled provider (#1744).
 * Security Context: The app relies on the platform JCA provider for Ed25519, which only works
 * from API 37 (measured: absent on 33 and 34, Keystore-only factory on 35 and 36). RFC 8032
 * vectors guard against a platform that cannot verify, which would break every pending response.
 * @since 2026
 */

package org.ezkey.mobile.crypto

import android.os.Build
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.security.Security
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IntegrationKeyVerifierInstrumentedTest {

  private fun hexToBase64Url(hex: String): String =
      Base64.encodeToString(
          ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() },
          Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

  @Test
  fun runsOnTheSupportedFloorOrNewer() {
    assertTrue("floor is API 37", Build.VERSION.SDK_INT >= 37)
  }

  @Test
  fun noBundledProviderIsInstalled() {
    // The platform provider is named "AndroidOpenSSL"; the bundled one was named "Conscrypt".
    val names = Security.getProviders().map { it.name }
    assertFalse("no bundled Conscrypt provider: $names", names.contains("Conscrypt"))
  }

  @Test
  fun verifiesRfc8032Vector1EmptyMessage() {
    val pub = hexToBase64Url("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a")
    val sig =
        hexToBase64Url(
            "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b")
    assertTrue(IntegrationKeyVerifier.verify("", sig, pub))
  }

  @Test
  fun verifiesRfc8032Vector2OneByteMessage() {
    val pub = hexToBase64Url("3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c")
    val sig =
        hexToBase64Url(
            "92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00")
    assertTrue(IntegrationKeyVerifier.verify("r", sig, pub))
    assertFalse(IntegrationKeyVerifier.verify("s", sig, pub))
  }

  @Test
  fun rejectsATruncatedSignature() {
    val pub = hexToBase64Url("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a")
    assertEquals(false, IntegrationKeyVerifier.verify("", hexToBase64Url("e5564300"), pub))
  }
}
