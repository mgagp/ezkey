/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Interface: Sleeper
 * Description: Pause between polls, replaceable in tests that drive a fake clock.
 */

package org.ezkey.util;

/**
 * Pauses the calling thread between two polls of a wait loop.
 *
 * <p>Wait loops read time from an injected {@link java.time.Clock} and pause through this
 * interface, so a unit test can advance a fake clock instead of sleeping and still compare elapsed
 * times between two paths without measuring wall-clock durations.
 *
 * @since 2026
 */
@FunctionalInterface
public interface Sleeper {

  /**
   * Pauses for the given duration.
   *
   * @param millis pause duration in milliseconds
   * @throws InterruptedException when the thread is interrupted while paused
   */
  void sleep(long millis) throws InterruptedException;
}
