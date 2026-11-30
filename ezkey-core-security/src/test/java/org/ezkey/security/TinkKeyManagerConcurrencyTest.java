/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: TinkKeyManagerConcurrencyTest
 * Description: Verifies SEC-009 concurrent read-path behavior for getAeadPrimitive().
 */

package org.ezkey.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.google.crypto.tink.Aead;
import com.google.crypto.tink.CleartextKeysetHandle;
import com.google.crypto.tink.JsonKeysetWriter;
import com.google.crypto.tink.KeyTemplates;
import com.google.crypto.tink.KeysetHandle;
import com.google.crypto.tink.RegistryConfiguration;
import com.google.crypto.tink.TinkJsonProtoKeysetFormat;
import com.google.crypto.tink.subtle.AesGcmJce;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.ezkey.config.TinkProperties;
import org.ezkey.security.domain.entity.KeysetBlob;
import org.ezkey.security.domain.repository.KeysetBlobRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Concurrency and reload tests for {@link TinkKeyManager} read-path locking (SEC-009).
 *
 * @since 2026
 */
class TinkKeyManagerConcurrencyTest {

  @Test
  @DisplayName("getAeadPrimitive concurrent calls do not block on slow database version check")
  void getAeadPrimitive_concurrentReaders_completeWithoutSerializingOnDbCheck(@TempDir Path tempDir)
      throws Exception {
    TinkFixture fixture = TinkFixture.databaseWithRepository(tempDir, slowVersionRepository(400));

    int threadCount = 12;
    int iterationsPerThread = 25;
    CountDownLatch startLatch = new CountDownLatch(1);
    CountDownLatch doneLatch = new CountDownLatch(threadCount);
    AtomicInteger failures = new AtomicInteger(0);

    ExecutorService executor = Executors.newFixedThreadPool(threadCount);
    try {
      for (int i = 0; i < threadCount; i++) {
        executor.submit(() -> {
          try {
            startLatch.await();
            for (int j = 0; j < iterationsPerThread; j++) {
              assertNotNull(fixture.manager().getAeadPrimitive());
            }
          } catch (Exception e) {
            failures.incrementAndGet();
          } finally {
            doneLatch.countDown();
          }
        });
      }

      assertTimeout(
          Duration.ofSeconds(5),
          () -> {
            startLatch.countDown();
            doneLatch.await();
          });

      if (failures.get() > 0) {
        throw new AssertionError("Concurrent getAeadPrimitive failures: " + failures.get());
      }
    } finally {
      executor.shutdownNow();
      fixture.close();
    }
  }

  @Test
  @DisplayName("database version bump reloads keyset under write lock")
  void runKeysetVersionCheck_whenDatabaseVersionIncreases_reloadsKeyset(@TempDir Path tempDir)
      throws Exception {
    Path masterKeyPath = tempDir.resolve("master.key");
    Path keysetPath = tempDir.resolve("keyset.json.encrypted");
    writeMasterKey(masterKeyPath);

    AtomicReference<KeysetBlob> storedBlob = new AtomicReference<>();
    KeysetBlobRepository repository = versionedRepository(storedBlob);

    TinkKeyManager manager =
        initializeManager(
            masterKeyPath, keysetPath, TinkProperties.Keyset.StorageMode.DATABASE, repository);
    long primaryAtStartup = manager.getCurrentPrimaryKeyId();

    manager.saveKeysetToDatabase("TEST_INIT");
    KeysetBlob stalePrimaryBlob = copyBlob(storedBlob.get());

    long rotatedPrimary = manager.rotateKey();
    KeysetBlob rotatedBlob = copyBlob(storedBlob.get());

    assertNotEquals(primaryAtStartup, rotatedPrimary);

    storedBlob.set(stalePrimaryBlob);
    manager.loadKeysetFromDatabase();
    assertEquals(primaryAtStartup, manager.getCurrentPrimaryKeyId());

    storedBlob.set(rotatedBlob);
    manager.setDatabaseKeysetVersionForTests(stalePrimaryBlob.getVersion());
    manager.runKeysetVersionCheckSynchronouslyForTests();

    assertEquals(rotatedPrimary, manager.getCurrentPrimaryKeyId());
    manager.shutdownKeysetCheckExecutor();
  }

  @Test
  @DisplayName("refreshKeysetIfStale reloads a peer's newer keyset on the caller thread (#1431)")
  void refreshKeysetIfStale_whenDatabaseVersionIncreases_reloadsBeforeReturning(
      @TempDir Path tempDir) throws Exception {
    Path masterKeyPath = tempDir.resolve("master.key");
    Path keysetPath = tempDir.resolve("keyset.json.encrypted");
    writeMasterKey(masterKeyPath);

    AtomicReference<KeysetBlob> storedBlob = new AtomicReference<>();
    KeysetBlobRepository repository = versionedRepository(storedBlob);

    TinkKeyManager manager =
        initializeManager(
            masterKeyPath, keysetPath, TinkProperties.Keyset.StorageMode.DATABASE, repository);
    long primaryAtStartup = manager.getCurrentPrimaryKeyId();
    manager.saveKeysetToDatabase("TEST_INIT");
    KeysetBlob stalePrimaryBlob = copyBlob(storedBlob.get());
    long rotatedPrimary = manager.rotateKey();
    KeysetBlob rotatedBlob = copyBlob(storedBlob.get());

    // This node still serves the old primary; a peer has since published the rotated keyset.
    storedBlob.set(stalePrimaryBlob);
    manager.loadKeysetFromDatabase();
    storedBlob.set(rotatedBlob);
    manager.setDatabaseKeysetVersionForTests(stalePrimaryBlob.getVersion());
    assertEquals(primaryAtStartup, manager.getCurrentPrimaryKeyId());

    manager.refreshKeysetIfStale();

    assertEquals(rotatedPrimary, manager.getCurrentPrimaryKeyId());
    manager.shutdownKeysetCheckExecutor();
  }

  @Test
  @DisplayName("idle node: the first encrypt after a peer rotation uses the peer's primary (#1551)")
  void encrypt_onIdleNodeWithOverdueCheck_reloadsBeforeEncrypting(@TempDir Path tempDir)
      throws Exception {
    Path masterKeyPath = tempDir.resolve("master.key");
    Path keysetPath = tempDir.resolve("keyset.json.encrypted");
    writeMasterKey(masterKeyPath);

    AtomicReference<KeysetBlob> storedBlob = new AtomicReference<>();
    KeysetBlobRepository repository = versionedRepository(storedBlob);

    TinkKeyManager manager =
        initializeManager(
            masterKeyPath, keysetPath, TinkProperties.Keyset.StorageMode.DATABASE, repository);
    long primaryAtStartup = manager.getCurrentPrimaryKeyId();
    manager.saveKeysetToDatabase("TEST_INIT");
    KeysetBlob stalePrimaryBlob = copyBlob(storedBlob.get());
    long rotatedPrimary = manager.rotateKey();
    KeysetBlob rotatedBlob = copyBlob(storedBlob.get());

    // This node is idle on the old primary; a peer has published the rotated keyset since.
    storedBlob.set(stalePrimaryBlob);
    manager.loadKeysetFromDatabase();
    storedBlob.set(rotatedBlob);
    manager.setDatabaseKeysetVersionForTests(stalePrimaryBlob.getVersion());
    manager.resetDatabaseCheckThrottleForTests();
    assertEquals(primaryAtStartup, manager.getCurrentPrimaryKeyId());

    ObjectProvider<TinkProperties> noProperties = emptyProvider();
    ObjectProvider<org.ezkey.security.domain.repository.EncryptionKeyRepository> noRepository =
        emptyProvider();
    EncryptionService encryptionService =
        new EncryptionService(manager, noProperties, noRepository);

    String encrypted = encryptionService.encrypt("first write after idle");

    assertEquals(rotatedPrimary, encryptionService.parseKeyIdFromPrefix(encrypted));
    assertEquals("first write after idle", encryptionService.decrypt(encrypted));
    manager.shutdownKeysetCheckExecutor();
  }

  @Test
  @DisplayName("an encrypt waits for a version check another call already started (#1551)")
  void refreshKeysetBeforeEncryptIfOverdue_waitsForInFlightCheck(@TempDir Path tempDir)
      throws Exception {
    Path masterKeyPath = tempDir.resolve("master.key");
    Path keysetPath = tempDir.resolve("keyset.json.encrypted");
    writeMasterKey(masterKeyPath);
    AtomicReference<KeysetBlob> storedBlob = new AtomicReference<>();
    KeysetBlobRepository repository = versionedRepository(storedBlob);
    TinkKeyManager manager =
        initializeManager(
            masterKeyPath, keysetPath, TinkProperties.Keyset.StorageMode.DATABASE, repository);
    manager.saveKeysetToDatabase("TEST_INIT");
    KeysetBlob stalePrimaryBlob = copyBlob(storedBlob.get());
    long rotatedPrimary = manager.rotateKey();
    KeysetBlob rotatedBlob = copyBlob(storedBlob.get());
    storedBlob.set(stalePrimaryBlob);
    manager.loadKeysetFromDatabase();
    storedBlob.set(rotatedBlob);
    manager.setDatabaseKeysetVersionForTests(stalePrimaryBlob.getVersion());
    when(repository.findVersion())
        .thenAnswer(_ -> {
          Thread.sleep(300);
          return Optional.of(rotatedBlob.getVersion());
        });
    manager.resetDatabaseCheckThrottleForTests();

    manager.getAeadPrimitive(); // a decrypt starts the async check, no wait
    manager.refreshKeysetBeforeEncryptIfOverdue(); // not overdue any more, but in flight

    assertEquals(rotatedPrimary, manager.getCurrentPrimaryKeyId());
    manager.shutdownKeysetCheckExecutor();
  }

  @Test
  @DisplayName("pre-encrypt check is skipped while the last check is fresh (#1551)")
  void refreshKeysetBeforeEncryptIfOverdue_whenFresh_doesNotQuery(@TempDir Path tempDir)
      throws Exception {
    Path masterKeyPath = tempDir.resolve("master.key");
    Path keysetPath = tempDir.resolve("keyset.json.encrypted");
    writeMasterKey(masterKeyPath);
    AtomicReference<KeysetBlob> storedBlob = new AtomicReference<>();
    KeysetBlobRepository repository = versionedRepository(storedBlob);
    TinkKeyManager manager =
        initializeManager(
            masterKeyPath, keysetPath, TinkProperties.Keyset.StorageMode.DATABASE, repository);

    Mockito.clearInvocations(repository);
    manager.resetDatabaseCheckThrottleForTests();

    manager.refreshKeysetBeforeEncryptIfOverdue(); // overdue: one query
    manager.refreshKeysetBeforeEncryptIfOverdue(); // fresh: none

    Mockito.verify(repository, Mockito.times(1)).findVersion();
    manager.shutdownKeysetCheckExecutor();
  }

  @Test
  @DisplayName("addKeyWithoutPromotion allows concurrent getAeadPrimitive readers")
  void addKeyWithoutPromotion_whileConcurrentReaders_allSucceed(@TempDir Path tempDir)
      throws Exception {
    AtomicReference<KeysetBlob> storedBlob = new AtomicReference<>();
    TinkFixture fixture =
        TinkFixture.databaseWithRepository(tempDir, versionedRepository(storedBlob));

    int readerCount = 8;
    CountDownLatch startLatch = new CountDownLatch(1);
    CountDownLatch readersDone = new CountDownLatch(readerCount);
    AtomicInteger failures = new AtomicInteger(0);

    ExecutorService executor = Executors.newFixedThreadPool(readerCount + 1);
    try {
      for (int i = 0; i < readerCount; i++) {
        executor.submit(() -> {
          try {
            startLatch.await();
            for (int j = 0; j < 50; j++) {
              assertNotNull(fixture.manager().getAeadPrimitive());
            }
          } catch (Exception e) {
            failures.incrementAndGet();
          } finally {
            readersDone.countDown();
          }
        });
      }

      executor.submit(() -> {
        try {
          startLatch.await();
          Thread.sleep(10);
          fixture.manager().addKeyWithoutPromotion();
        } catch (Exception e) {
          failures.incrementAndGet();
        }
      });

      assertTimeout(
          Duration.ofSeconds(10),
          () -> {
            startLatch.countDown();
            readersDone.await();
          });

      if (failures.get() > 0) {
        throw new AssertionError("Concurrent read during key add failures: " + failures.get());
      }
    } finally {
      executor.shutdownNow();
      fixture.close();
    }
  }

  @Test
  @DisplayName("database keyset blob stores a Tink encrypted-keyset envelope")
  void saveKeysetToDatabase_storesTinkEncryptedKeysetEnvelope(@TempDir Path tempDir)
      throws Exception {
    Path masterKeyPath = tempDir.resolve("master.key");
    Path keysetPath = tempDir.resolve("keyset.json.encrypted");
    byte[] masterKey = writeMasterKey(masterKeyPath);
    AtomicReference<KeysetBlob> storedBlob = new AtomicReference<>();

    TinkKeyManager manager =
        initializeManager(
            masterKeyPath,
            keysetPath,
            TinkProperties.Keyset.StorageMode.DATABASE,
            versionedRepository(storedBlob));

    try {
      KeysetBlob blob = storedBlob.get();
      assertNotNull(blob);

      String blobJson = new String(blob.getKeysetData(), StandardCharsets.UTF_8);
      assertTrue(blobJson.contains("\"encryptedKeyset\""));
      assertTrue(blobJson.contains("\"keysetInfo\""));
      assertTrue(blobJson.contains("\"primaryKeyId\""));

      Aead masterAead = new AesGcmJce(masterKey);
      assertThrows(
          GeneralSecurityException.class, () -> masterAead.decrypt(blob.getKeysetData(), null));

      KeysetHandle parsed =
          TinkJsonProtoKeysetFormat.parseEncryptedKeyset(
              blobJson, masterAead, new byte[0], RegistryConfiguration.get());
      assertEquals(
          manager.getCurrentPrimaryKeyId(), Integer.toUnsignedLong(parsed.getPrimary().getId()));
    } finally {
      manager.shutdownKeysetCheckExecutor();
    }
  }

  @Test
  @DisplayName("tampered database encrypted-keyset envelope fails closed (invariant 8)")
  void loadKeysetFromDatabase_whenEncryptedEnvelopeIsTampered_throws(@TempDir Path tempDir)
      throws Exception {
    Path masterKeyPath = tempDir.resolve("master.key");
    Path keysetPath = tempDir.resolve("keyset.json.encrypted");
    writeMasterKey(masterKeyPath);
    AtomicReference<KeysetBlob> storedBlob = new AtomicReference<>();

    TinkKeyManager manager =
        initializeManager(
            masterKeyPath,
            keysetPath,
            TinkProperties.Keyset.StorageMode.DATABASE,
            versionedRepository(storedBlob));

    try {
      long primaryKeyId = manager.getCurrentPrimaryKeyId();
      KeysetBlob tamperedBlob = copyBlob(storedBlob.get());
      String tamperedJson =
          tamperEncryptedKeyset(new String(tamperedBlob.getKeysetData(), StandardCharsets.UTF_8));
      tamperedBlob.setKeysetData(tamperedJson.getBytes(StandardCharsets.UTF_8));
      storedBlob.set(tamperedBlob);

      assertThrows(IllegalStateException.class, manager::loadKeysetFromDatabase);
      // Live primary unchanged until a successful load replaces it.
      assertEquals(primaryKeyId, manager.getCurrentPrimaryKeyId());
    } finally {
      manager.shutdownKeysetCheckExecutor();
    }
  }

  @Test
  @DisplayName("legacy keyset file alone does not initialize without a database blob")
  void initialize_whenOnlyLegacyKeysetFileExists_doesNotInitialize(@TempDir Path tempDir)
      throws Exception {
    Path masterKeyPath = tempDir.resolve("master.key");
    Path keysetPath = tempDir.resolve("keyset.json.encrypted");
    byte[] masterKey = writeMasterKey(masterKeyPath);
    writeLegacyEncryptedKeyset(keysetPath, masterKey);

    KeysetBlobRepository repository = Mockito.mock(KeysetBlobRepository.class);
    when(repository.findKeyset()).thenReturn(Optional.empty());
    when(repository.keysetExists()).thenReturn(false);
    when(repository.insertSingletonIfAbsent(any(), any(), any())).thenReturn(1);
    when(repository.findVersion()).thenReturn(Optional.of(1L));

    TinkProperties properties = new TinkProperties();
    properties.setEnabled(true);
    properties.setRequired(false);
    properties.setMasterKeyFile(masterKeyPath.toString());
    properties.setKeysetFile(keysetPath.toString());
    properties.getKeyset().setStorageMode(TinkProperties.Keyset.StorageMode.DATABASE);
    properties.getKeyset().setWriter(false);
    properties.getKeyset().setBootstrapWait(Duration.ZERO);

    TinkKeyManager manager = new TinkKeyManager(properties, fixedProvider(repository));
    try {
      manager.initialize();
      assertFalse(
          manager.isInitialized(),
          "non-writer must not adopt a leftover keyset file; blob is sole SOOT");
    } finally {
      manager.shutdownKeysetCheckExecutor();
    }
  }

  @Test
  @DisplayName("legacy outer-encrypted database blob fails startup without overwrite (invariant 8)")
  void initialize_whenLegacyDatabaseKeysetBlobExists_failsWithoutOverwrite(@TempDir Path tempDir)
      throws Exception {
    Path masterKeyPath = tempDir.resolve("master.key");
    Path keysetPath = tempDir.resolve("keyset.json.encrypted");
    byte[] masterKey = writeMasterKey(masterKeyPath);
    LegacyDatabaseKeyset legacyKeyset = legacyEncryptedDatabaseKeyset(masterKey);
    byte[] originalBytes = legacyKeyset.blob().getKeysetData().clone();
    AtomicReference<KeysetBlob> storedBlob = new AtomicReference<>(legacyKeyset.blob());

    TinkProperties properties = new TinkProperties();
    properties.setEnabled(true);
    properties.setRequired(true);
    properties.setMasterKeyFile(masterKeyPath.toString());
    properties.setKeysetFile(keysetPath.toString());
    properties.getKeyset().setStorageMode(TinkProperties.Keyset.StorageMode.DATABASE);
    properties.getKeyset().setWriter(true);

    TinkKeyManager manager =
        new TinkKeyManager(properties, fixedProvider(versionedRepository(storedBlob)));
    try {
      assertThrows(IllegalStateException.class, manager::initialize);
      assertFalse(manager.isInitialized());
      assertTrue(
          java.util.Arrays.equals(originalBytes, storedBlob.get().getKeysetData()),
          "legacy blob row must not be overwritten");
    } finally {
      manager.shutdownKeysetCheckExecutor();
    }
  }

  private static KeysetBlobRepository slowVersionRepository(int sleepMs) {
    KeysetBlobRepository repository = Mockito.mock(KeysetBlobRepository.class);
    when(repository.findKeyset()).thenReturn(Optional.empty());
    when(repository.keysetExists()).thenReturn(false);
    when(repository.insertSingletonIfAbsent(any(), any(), any())).thenReturn(1);
    when(repository.findVersion())
        .thenAnswer(_ -> {
          Thread.sleep(sleepMs);
          return Optional.of(0L);
        });
    return repository;
  }

  private static KeysetBlobRepository versionedRepository(AtomicReference<KeysetBlob> storedBlob) {
    KeysetBlobRepository repository = Mockito.mock(KeysetBlobRepository.class);
    when(repository.findKeyset()).thenAnswer(_ -> Optional.ofNullable(storedBlob.get()));
    when(repository.keysetExists()).thenAnswer(_ -> storedBlob.get() != null);
    when(repository.insertSingletonIfAbsent(any(), any(), any()))
        .thenAnswer(invocation -> {
          if (storedBlob.get() != null) {
            return 0;
          }
          KeysetBlob blob = new KeysetBlob(invocation.getArgument(0), invocation.getArgument(2));
          blob.setLastUpdatedAt(invocation.getArgument(1));
          blob.setVersion(1L);
          storedBlob.set(blob);
          return 1;
        });
    when(repository.findVersion())
        .thenAnswer(_ -> Optional.ofNullable(storedBlob.get()).map(KeysetBlob::getVersion));
    org.mockito.stubbing.Answer<KeysetBlob> bumpVersion =
        invocation -> {
          KeysetBlob blob = invocation.getArgument(0);
          long version = storedBlob.get() == null ? 1L : storedBlob.get().getVersion() + 1;
          blob.setVersion(version);
          storedBlob.set(blob);
          return blob;
        };
    when(repository.save(any(KeysetBlob.class))).thenAnswer(bumpVersion);
    when(repository.saveAndFlush(any(KeysetBlob.class))).thenAnswer(bumpVersion);
    return repository;
  }

  private static TinkKeyManager initializeManager(
      Path masterKeyPath,
      Path keysetPath,
      TinkProperties.Keyset.StorageMode storageMode,
      KeysetBlobRepository repository)
      throws Exception {
    TinkProperties properties = new TinkProperties();
    properties.setEnabled(true);
    properties.setRequired(false);
    properties.setMasterKeyFile(masterKeyPath.toString());
    properties.setKeysetFile(keysetPath.toString());
    properties.getKeyset().setStorageMode(storageMode);
    properties.getKeyset().setWriter(true);

    TinkKeyManager manager = new TinkKeyManager(properties, fixedProvider(repository));
    manager.initialize();
    manager.resetDatabaseCheckThrottleForTests();
    return manager;
  }

  private static byte[] writeMasterKey(Path masterKeyPath) throws Exception {
    return TestMasterKeys.write(masterKeyPath);
  }

  @SuppressWarnings("deprecation")
  private static long writeLegacyEncryptedKeyset(Path keysetPath, byte[] masterKey)
      throws Exception {
    com.google.crypto.tink.aead.AeadConfig.register(); // test order: no manager may have run yet
    Aead masterAead = new AesGcmJce(masterKey);
    KeysetHandle legacyHandle =
        KeysetHandle.generateNew(
            KeyTemplates.get("AES256_GCM").toParameters(), RegistryConfiguration.get());
    try (var outputStream = Files.newOutputStream(keysetPath)) {
      legacyHandle.write(JsonKeysetWriter.withOutputStream(outputStream), masterAead);
    }
    return Integer.toUnsignedLong(legacyHandle.getPrimary().getId());
  }

  @SuppressWarnings("deprecation")
  private static LegacyDatabaseKeyset legacyEncryptedDatabaseKeyset(byte[] masterKey)
      throws Exception {
    Aead masterAead = new AesGcmJce(masterKey);
    KeysetHandle legacyHandle =
        KeysetHandle.generateNew(
            KeyTemplates.get("AES256_GCM").toParameters(), RegistryConfiguration.get());
    byte[] keysetJson;
    try (ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {
      CleartextKeysetHandle.write(legacyHandle, JsonKeysetWriter.withOutputStream(outputStream));
      keysetJson = outputStream.toByteArray();
    }
    KeysetBlob blob = new KeysetBlob(masterAead.encrypt(keysetJson, null), "TEST_LEGACY");
    blob.setVersion(1L);
    return new LegacyDatabaseKeyset(
        blob, Integer.toUnsignedLong(legacyHandle.getPrimary().getId()));
  }

  private static ObjectProvider<KeysetBlobRepository> fixedProvider(KeysetBlobRepository repo) {
    return new ObjectProvider<>() {
      @Override
      public KeysetBlobRepository getObject(Object... args) {
        return repo;
      }

      @Override
      public KeysetBlobRepository getIfAvailable() {
        return repo;
      }

      @Override
      public KeysetBlobRepository getIfUnique() {
        return repo;
      }

      @Override
      public KeysetBlobRepository getObject() {
        return repo;
      }
    };
  }

  private static KeysetBlob copyBlob(KeysetBlob source) {
    KeysetBlob copy = new KeysetBlob(source.getKeysetData(), source.getUpdatedBy());
    copy.setVersion(source.getVersion());
    return copy;
  }

  private static String tamperEncryptedKeyset(String encryptedKeysetJson) {
    int fieldIndex = encryptedKeysetJson.indexOf("\"encryptedKeyset\"");
    int colonIndex = encryptedKeysetJson.indexOf(':', fieldIndex);
    int valueStart = encryptedKeysetJson.indexOf('"', colonIndex) + 1;
    char original = encryptedKeysetJson.charAt(valueStart);
    char replacement = original == 'A' ? 'B' : 'A';
    return encryptedKeysetJson.substring(0, valueStart)
        + replacement
        + encryptedKeysetJson.substring(valueStart + 1);
  }

  @Test
  @DisplayName("saveKeysetToDatabase throws IllegalStateException when repository returns null")
  void saveKeysetToDatabase_whenRepositoryReturnsNull_throwsIllegalStateException(
      @TempDir Path tempDir) throws Exception {
    Path masterKeyPath = tempDir.resolve("master.key");
    Path keysetPath = tempDir.resolve("keyset.json.encrypted");
    writeMasterKey(masterKeyPath);

    KeysetBlobRepository repository = Mockito.mock(KeysetBlobRepository.class);
    when(repository.findKeyset()).thenReturn(Optional.empty());
    when(repository.keysetExists()).thenReturn(false);
    when(repository.insertSingletonIfAbsent(any(), any(), any())).thenReturn(1);
    when(repository.findVersion()).thenReturn(Optional.of(1L));
    when(repository.save(any(KeysetBlob.class))).thenReturn(null);
    when(repository.saveAndFlush(any(KeysetBlob.class))).thenReturn(null);

    TinkKeyManager manager =
        initializeManager(
            masterKeyPath, keysetPath, TinkProperties.Keyset.StorageMode.DATABASE, repository);

    try {
      IllegalStateException exception =
          assertThrows(
              IllegalStateException.class, () -> manager.saveKeysetToDatabase("TEST_NULL_SAVE"));
      assertTrue(
          exception.getMessage().contains("repository returned null"),
          "Exception message should mention null repository return");
    } finally {
      manager.shutdownKeysetCheckExecutor();
    }
  }

  private record LegacyDatabaseKeyset(KeysetBlob blob, long primaryKeyId) {}

  private record TinkFixture(TinkKeyManager manager) {
    static TinkFixture databaseWithRepository(Path tempDir, KeysetBlobRepository repository)
        throws Exception {
      Path masterKeyPath = tempDir.resolve("master.key");
      Path keysetPath = tempDir.resolve("keyset.json.encrypted");
      writeMasterKey(masterKeyPath);
      return new TinkFixture(
          initializeManager(
              masterKeyPath, keysetPath, TinkProperties.Keyset.StorageMode.DATABASE, repository));
    }

    void close() {
      manager.shutdownKeysetCheckExecutor();
    }
  }

  @SuppressWarnings("unchecked")
  private static <T> ObjectProvider<T> emptyProvider() {
    ObjectProvider<T> provider = Mockito.mock(ObjectProvider.class);
    when(provider.getIfAvailable()).thenReturn(null);
    return provider;
  }
}
