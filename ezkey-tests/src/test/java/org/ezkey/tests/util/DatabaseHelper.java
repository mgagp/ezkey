/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Utility: DatabaseHelper
 * Description: Helper for opportunistic database access in E2E tests
 */

package org.ezkey.tests.util;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Helper class for opportunistic database access in E2E tests.
 *
 * <p>Provides methods to query and update PostgreSQL database directly via docker exec, avoiding
 * API authentication requirements when appropriate. This is suitable for functional E2E tests in
 * clean room Docker environment.
 *
 * <p><b>Usage Context:</b> Use for:
 *
 * <ul>
 *   <li>State verification (faster than API calls)
 *   <li>Finding existing entities before creating new ones
 *   <li>Cleanup operations
 *   <li>Resetting state for test idempotence
 * </ul>
 *
 * <p><b>Database Configuration:</b> Automatically detects PostgreSQL container:
 *
 * <ul>
 *   <li>HA mode: "ezkey-postgres-ha" (when HA containers are present)
 *   <li>Standard mode: "ezkey-postgres" (default)
 * </ul>
 *
 * <p>Database: "ezkey_db", User: "postgres"
 *
 * @since 2025
 */
public class DatabaseHelper {

  private static final Logger log = LoggerFactory.getLogger(DatabaseHelper.class);

  private static final String DOCKER_CONTAINER_STANDARD = "ezkey-postgres";
  private static final String DOCKER_CONTAINER_HA = "ezkey-postgres-ha";
  private static final String DATABASE = "ezkey_db";
  private static final String USER = "postgres";

  /**
   * Detects which PostgreSQL container to use based on environment (standard or HA mode).
   *
   * @return Container name to use for database operations
   */
  private String detectPostgresContainer() {
    // Check if HA mode container exists
    if (containerExists(DOCKER_CONTAINER_HA)) {
      log.debug("HA mode detected: Using PostgreSQL container {}", DOCKER_CONTAINER_HA);
      return DOCKER_CONTAINER_HA;
    }

    // Fallback to standard mode
    if (containerExists(DOCKER_CONTAINER_STANDARD)) {
      log.debug("Standard mode detected: Using PostgreSQL container {}", DOCKER_CONTAINER_STANDARD);
      return DOCKER_CONTAINER_STANDARD;
    }

    // Default to standard (will fail with clear error if container doesn't exist)
    log.warn(
        "Neither {} nor {} found, defaulting to {}",
        DOCKER_CONTAINER_HA,
        DOCKER_CONTAINER_STANDARD,
        DOCKER_CONTAINER_STANDARD);
    return DOCKER_CONTAINER_STANDARD;
  }

  /**
   * Starts an interactive PostgreSQL session for a test that owns a transaction.
   *
   * @return the running psql process, which the caller must close
   * @throws java.io.IOException if psql could not be started
   */
  public Process startPsqlSession() throws java.io.IOException {
    return new ProcessBuilder(
            "docker",
            "exec",
            "-i",
            detectPostgresContainer(),
            "psql",
            "-XAtq",
            "-v",
            "ON_ERROR_STOP=1",
            "-U",
            USER,
            "-d",
            DATABASE)
        .redirectErrorStream(true)
        .start();
  }

  /**
   * Checks if a Docker container exists.
   *
   * @param containerName Container name to check
   * @return true if container exists, false otherwise
   */
  private boolean containerExists(String containerName) {
    try {
      ProcessBuilder processBuilder = new ProcessBuilder("docker", "inspect", containerName);
      processBuilder.redirectErrorStream(true);
      Process process = processBuilder.start();

      // Consume output to avoid blocking
      try (BufferedReader reader =
          new BufferedReader(new InputStreamReader(process.getInputStream()))) {
        while (reader.readLine() != null) {
          // Consume output
        }
      }

      int exitCode = process.waitFor();
      return exitCode == 0;
    } catch (Exception e) {
      log.debug("Container {} does not exist: {}", containerName, e.getMessage());
      return false;
    }
  }

  /**
   * Executes a SQL query and returns the result as a list of strings (one per row).
   *
   * @param sqlQuery SQL query to execute
   * @return List of result rows (trimmed strings), empty list if no results or error
   */
  public List<String> executeQuery(String sqlQuery) {
    log.debug("Executing SQL query: {}", sqlQuery);

    try {
      String containerName = detectPostgresContainer();
      ProcessBuilder processBuilder =
          new ProcessBuilder(
              "docker",
              "exec",
              containerName,
              "psql",
              "-U",
              USER,
              "-d",
              DATABASE,
              "-t",
              "-A",
              "-c",
              sqlQuery);
      processBuilder.redirectErrorStream(true);

      Process process = processBuilder.start();

      List<String> results = new ArrayList<>();
      StringBuilder output = new StringBuilder();
      try (BufferedReader reader =
          new BufferedReader(new InputStreamReader(process.getInputStream()))) {
        String line;
        while ((line = reader.readLine()) != null) {
          output.append(line).append("\n");
          String trimmed = line.trim();
          if (!trimmed.isEmpty()) {
            results.add(trimmed);
          }
        }
      }

      int exitCode = process.waitFor();
      if (exitCode != 0) {
        log.warn(
            "SQL query failed with exit code: {} (container: {}). Output:\n{}",
            exitCode,
            containerName,
            output);
        return new ArrayList<>();
      }

      log.debug("Query returned {} rows", results.size());
      return results;
    } catch (Exception e) {
      log.warn("Failed to execute SQL query: {}", e.getMessage());
      return new ArrayList<>();
    }
  }

  /**
   * Executes a SQL query and returns the first result value as a string.
   *
   * @param sqlQuery SQL query to execute (should return single value)
   * @return First result value, or null if no results or error
   */
  public String executeQuerySingleValue(String sqlQuery) {
    List<String> results = executeQuery(sqlQuery);
    return results.isEmpty() ? null : results.get(0);
  }

  /**
   * Executes a SQL update/delete/insert statement.
   *
   * @param sqlStatement SQL statement to execute
   * @return true if successful, false otherwise
   */
  public boolean executeUpdate(String sqlStatement) {
    log.debug("Executing SQL update: {}", sqlStatement);

    try {
      String containerName = detectPostgresContainer();
      ProcessBuilder processBuilder =
          new ProcessBuilder(
              "docker",
              "exec",
              containerName,
              "psql",
              "-U",
              USER,
              "-d",
              DATABASE,
              "-c",
              sqlStatement);
      processBuilder.redirectErrorStream(true);

      Process process = processBuilder.start();

      // Read output for debugging
      StringBuilder output = new StringBuilder();
      try (BufferedReader reader =
          new BufferedReader(new InputStreamReader(process.getInputStream()))) {
        String line;
        while ((line = reader.readLine()) != null) {
          output.append(line).append("\n");
        }
      }

      int exitCode = process.waitFor();
      if (exitCode != 0) {
        log.error(
            "SQL update failed with exit code: {} (container: {}): {}",
            exitCode,
            containerName,
            output);
        return false;
      }

      log.debug("SQL update successful");
      return true;
    } catch (Exception e) {
      log.error("Failed to execute SQL update: {}", e.getMessage(), e);
      return false;
    }
  }

  /**
   * Checks enrollment status in database.
   *
   * @param enrollmentId Enrollment ID to check
   * @return Enrollment status (CREATED, BOUND, VERIFIED, INVALID) or null if not found
   */
  public String getEnrollmentStatus(Integer enrollmentId) {
    String sqlQuery =
        "SELECT enrollment_status FROM ezkey_enrollment WHERE enrollment_id = %d;"
            .formatted(enrollmentId);
    return executeQuerySingleValue(sqlQuery);
  }

  /**
   * Checks if an enrollment is linked to an admin account.
   *
   * <p>This is used to prevent resetting admin enrollments in tests, which would break
   * authentication. Admin enrollments should persist across test runs for idempotence.
   *
   * @param enrollmentId Enrollment ID to check
   * @return true if enrollment is linked to an admin, false otherwise
   */
  public boolean isAdminEnrollment(Integer enrollmentId) {
    String sqlQuery =
        "SELECT COUNT(*) FROM ezkey_admin WHERE enrollment_id = %d;".formatted(enrollmentId);
    String count = executeQuerySingleValue(sqlQuery);
    return count != null && Integer.parseInt(count) > 0;
  }

  /**
   * Gets enrollment proof token hash from database.
   *
   * @param enrollmentId Enrollment ID to check
   * @return Enrollment proof token hash (SHA-256 hex) or null if not found
   */
  public String getEnrollmentProofTokenHash(Integer enrollmentId) {
    String sqlQuery =
        "SELECT enrollment_proof_token_hash FROM ezkey_enrollment WHERE enrollment_id = %d;"
            .formatted(enrollmentId);
    return executeQuerySingleValue(sqlQuery);
  }

  /**
   * Returns enrollment IDs whose proof token is stored as plaintext (no ENC: prefix).
   *
   * <p>Used for opportunistic verification of encryption-at-rest: all enrollment proof tokens
   * should be encrypted with Google Tink (format ENC:keyID:Base64). Any row not matching that
   * format indicates a bypass of EncryptionEntityListener (e.g. raw SQL INSERT) or encryption
   * unavailable at persist time.
   *
   * <p><b>Diagnostic query (run in BD to see what plaintext enrollments have in common):</b>
   *
   * <pre>{@code
   * SELECT enrollment_id,
   *        integration_id,
   *        enrollment_name,
   *        enrollment_status,
   *        enrollment_proof_token_hash IS NOT NULL AS has_hash,
   *        LEFT(enrollment_proof_token, 60) AS token_preview,
   *        created_at
   * FROM ezkey_enrollment
   * WHERE enrollment_proof_token NOT LIKE '%ENC%'
   * ORDER BY enrollment_id;
   * }</pre>
   *
   * <p>Compare with encrypted rows (WHERE enrollment_proof_token LIKE 'ENC:%') to see patterns:
   * e.g. same enrollment_name, NULL hash, or created_at clustering.
   *
   * <p><b>Typical diagnostic result:</b> Plaintext rows often have {@code has_hash = t} (hash set).
   * Those were created via the application (JPA always sets the hash in setEnrollmentProofToken).
   * Only rows with {@code plaintext AND enrollment_proof_token_hash IS NULL} can come from test raw
   * SQL INSERTs (e.g. pre-fix EnrollmentUniquenessIntegrationTest). Use {@link
   * #getEnrollmentIdsWithPlaintextProofTokenAndNullHash()} to assert only on that test-code
   * pattern.
   *
   * @return list of enrollment_id values where enrollment_proof_token NOT LIKE 'ENC:%', empty if
   *     none
   */
  public List<Integer> getEnrollmentIdsWithPlaintextProofToken() {
    String sqlQuery =
        "SELECT enrollment_id FROM ezkey_enrollment WHERE enrollment_proof_token NOT LIKE 'ENC:%';";
    List<String> raw = executeQuery(sqlQuery);
    List<Integer> ids = new ArrayList<>();
    for (String row : raw) {
      if (row == null || row.isBlank()) {
        continue;
      }
      try {
        ids.add(Integer.parseInt(row.trim()));
      } catch (NumberFormatException e) {
        log.debug("Skipping non-numeric row from enrollment_proof_token query: {}", row);
      }
    }
    return ids;
  }

  /**
   * Returns enrollment IDs whose proof token is plaintext and hash is NULL (test-code-only
   * pattern).
   *
   * <p>Enrollments created via the application (JPA entity) always set {@code
   * enrollment_proof_token_hash} in {@code setEnrollmentProofToken()}. Only raw SQL INSERTs from
   * test code could create rows with plaintext token and NULL hash (e.g. the pre-fix
   * EnrollmentUniquenessIntegrationTest INSERTs). This method is used by the elective encryption
   * integrity test to assert only on enrollments that can only come from test code, not from
   * application behavior.
   *
   * @return list of enrollment_id where enrollment_proof_token NOT LIKE 'ENC:%' AND
   *     enrollment_proof_token_hash IS NULL, empty if none
   */
  public List<Integer> getEnrollmentIdsWithPlaintextProofTokenAndNullHash() {
    String sqlQuery =
        "SELECT enrollment_id FROM ezkey_enrollment WHERE enrollment_proof_token NOT LIKE 'ENC:%'"
            + " AND enrollment_proof_token_hash IS NULL;";
    List<String> raw = executeQuery(sqlQuery);
    List<Integer> ids = new ArrayList<>();
    for (String row : raw) {
      if (row == null || row.isBlank()) {
        continue;
      }
      try {
        ids.add(Integer.parseInt(row.trim()));
      } catch (NumberFormatException e) {
        log.debug("Skipping non-numeric row from enrollment_proof_token query: {}", row);
      }
    }
    return ids;
  }

  /**
   * Gets the system integration ID (is_system_integration = true).
   *
   * <p>Used for tests that need to verify guards against bulk revocation of system integrations.
   *
   * @return System integration ID, or null if not found (bootstrap not yet run)
   */
  public Integer getSystemIntegrationId() {
    String sqlQuery =
        "SELECT integration_id FROM ezkey_integration WHERE is_system_integration = true LIMIT 1;";
    String result = executeQuerySingleValue(sqlQuery);
    return result != null ? Integer.parseInt(result.trim()) : null;
  }

  /**
   * Finds integration ID by name.
   *
   * <p>Note: This is a simple lookup. For more complex queries, use executeQuery directly.
   *
   * @param integrationName Integration name to find
   * @return Integration ID, or null if not found
   */
  public Integer findIntegrationIdByName(String integrationName) {
    String sqlQuery =
        String.format(
            "SELECT integration_id FROM ezkey_integration WHERE integration_name = '%s' LIMIT 1;",
            integrationName.replace("'", "''")); // SQL injection protection
    String result = executeQuerySingleValue(sqlQuery);
    return result != null ? Integer.parseInt(result.trim()) : null;
  }

  /**
   * Resets enrollment to CREATED state (clears device binding).
   *
   * <p>This is appropriate for functional E2E tests in clean room Docker environment.
   *
   * @param enrollmentId Enrollment ID to reset
   * @throws IllegalStateException if reset fails
   */
  public void resetEnrollment(Integer enrollmentId) {
    log.info("Resetting enrollment {} in database to CREATED state...", enrollmentId);

    String sqlUpdate =
        String.format(
            "UPDATE ezkey_enrollment SET enrollment_status = 'CREATED', device_public_key = NULL,"
                + " device_key_algorithm = NULL, device_public_key_hash = NULL WHERE enrollment_id"
                + " = %d;",
            enrollmentId);

    boolean success = executeUpdate(sqlUpdate);
    if (!success) {
      log.error("Failed to reset enrollment {} in database", enrollmentId);
      throw new IllegalStateException(
          "Failed to reset enrollment " + enrollmentId + " in database");
    }
    log.info("✅ Enrollment {} reset successfully in database", enrollmentId);
  }

  /**
   * Deletes integration and all related data (cascade).
   *
   * <p><b>Warning:</b> This deletes all related enrollments, API keys, etc. Use with caution.
   *
   * @param integrationId Integration ID to delete
   * @return true if successful, false otherwise
   */
  public boolean deleteIntegration(Integer integrationId) {
    String sqlDelete =
        "DELETE FROM ezkey_integration WHERE integration_id = %d;".formatted(integrationId);
    return executeUpdate(sqlDelete);
  }
}
