/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * File: MainActivity.kt
 * Description: Entry point activity that hosts the React Native surface for Ezkey Mobile.
 * Security Context: Maintains the bridge to the React Navigation stack that drives secure enrollment
 * and authentication flows.
 * @since 2025
 */

package org.ezkey.mobile

import android.content.res.Configuration
import android.os.Bundle
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.facebook.react.ReactActivity
import com.facebook.react.ReactActivityDelegate
import com.facebook.react.defaults.DefaultNewArchitectureEntryPoint.fabricEnabled
import com.facebook.react.defaults.DefaultReactActivityDelegate
import org.ezkey.mobile.appearance.EzkeyAppearanceModule

/**
 * Hosts the Ezkey React Native application surface.
 *
 * @since 2025
 */
class MainActivity : ReactActivity() {

  /**
   * Installs the native splash screen (through androidx.core.splashscreen, for the post-splash theme switch)
   * before the React Native surface attaches, then transitions to [AppTheme]. Keeps the splash
   * visible only while React Native bootstraps to avoid the default white/black flash.
   *
   * @since 2025
   */
  override fun onCreate(savedInstanceState: Bundle?) {
    installSplashScreen()
    super.onCreate(savedInstanceState)
    EzkeyAppearanceModule.applySystemBarIcons(this)
  }

  /**
   * `uiMode` is in the manifest `configChanges`, so a theme switch does not recreate the
   * activity: React Native receives the new color scheme here and the bar icons follow it.
   *
   * @since 2026
   */
  override fun onConfigurationChanged(newConfig: Configuration) {
    super.onConfigurationChanged(newConfig)
    EzkeyAppearanceModule.applySystemBarIcons(this)
  }

  /**
   * Returns the main React Native component name used by the navigation host.
   *
   * @since 2025
   */
  override fun getMainComponentName(): String = "EzkeyMobile"

  /**
   * Returns the instance of the [ReactActivityDelegate]. We use [DefaultReactActivityDelegate]
   * which allows you to enable New Architecture with a single boolean flags [fabricEnabled]
   *
   * @since 2025
   */
  override fun createReactActivityDelegate(): ReactActivityDelegate =
      DefaultReactActivityDelegate(this, mainComponentName, fabricEnabled)
}
