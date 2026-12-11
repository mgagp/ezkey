/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Component: LegacyIntegrityCapKeyWarning
 * Description: Startup warning when the retired max-sync-window-days key is still configured.
 */

package org.ezkey.audit.integrity;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Warns at startup when the retired {@code ezkey.audit.integrity.max-sync-window-days} key (or its
 * environment variable) is still set: it was renamed {@code max-seal-window-days} in #784 and the
 * old value is no longer read, so the seal-archive cap silently falls back to its default.
 *
 * @since 2026
 */
@Component
public class LegacyIntegrityCapKeyWarning {

  private static final Logger LOG = LoggerFactory.getLogger(LegacyIntegrityCapKeyWarning.class);

  static final String LEGACY_KEY = "ezkey.audit.integrity.max-sync-window-days";

  private final Environment environment;

  /**
   * Creates the warning bean.
   *
   * @param environment Spring environment, read for the retired key
   */
  public LegacyIntegrityCapKeyWarning(Environment environment) {
    this.environment = environment;
  }

  /** Logs one WARN when the retired key is present. */
  @PostConstruct
  void warnIfLegacyKeyPresent() {
    if (environment.containsProperty(LEGACY_KEY)) {
      LOG.warn(
          "{} is no longer read (renamed ezkey.audit.integrity.max-seal-window-days in #784);"
              + " the seal-archive window cap uses its own setting or the default of 8 days.",
          LEGACY_KEY);
    }
  }
}
