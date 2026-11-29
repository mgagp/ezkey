/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.security;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Last check before a key is auto-disabled: no row may still name it in its ciphertext (#1551).
 *
 * <p>Key retirement reads the indexed {@code *_encryption_key_id} columns (I-2026-0029), while
 * decryption needs the key that really encrypted the bytes. The two can disagree on rows written
 * before #1431 or before the {@code ENC:} prefix was taken from Tink's own output prefix. This
 * check scans the four encrypted targets for rows whose {@code ENC:<id>:} prefix or embedded Tink
 * key id (bytes 1 to 4 of the ciphertext after a {@code 0x01} version byte) names the key, whatever
 * the companion column says.
 *
 * <p>When it finds any, each such row is realigned to its embedded id: the companion column and the
 * {@code ENC:} text change, the ciphertext bytes do not. A row is realigned only to a key id
 * present in {@code ezkey_encryption_key} (the column is a foreign key). If rows still name the key
 * after that (fail-closed), the key is not disabled and one WARN per target gives the counts (key
 * ids only, never values): the column-based re-encryption batch migrates the rows that really use
 * the key; rows with no known embedded id keep it enabled until repaired by hand. Rows whose
 * embedded id names a key already disabled are reported, not repaired (that key gets no batch).
 *
 * <p>Runs in its own transaction so a scan error does not doom the rotation job's transaction
 * (ADR-0020); a scan error counts as "rows found" and the key stays enabled.
 *
 * <p>Cost: one prefix scan per eligible key per target (two more where rows match), only when a key
 * is about to be disabled (once per rotation, inside the {@code KEY_ROTATION} lock of 10 minutes).
 * Acceptable at SME scale; a deployment with millions of auth attempts should watch the job time.
 *
 * @since 2026
 */
@Service
public class KeyRetirementCrossCheckService {

  private static final Logger logger =
      LoggerFactory.getLogger(KeyRetirementCrossCheckService.class);

  /**
   * One encrypted column and its companion key-id column. Fixed list: these names are SQL
   * identifiers and never come from a caller.
   *
   * @param table table name
   * @param column encrypted {@code ENC:} column
   * @param companionColumn companion indexed key-id column
   */
  record Target(String table, String column, String companionColumn) {}

  static final List<Target> TARGETS =
      List.of(
          new Target(
              "ezkey_enrollment",
              "integration_private_key",
              "integration_private_key_encryption_key_id"),
          new Target(
              "ezkey_enrollment",
              "enrollment_proof_token",
              "enrollment_proof_token_encryption_key_id"),
          new Target(
              "ezkey_auth_attempt",
              "auth_attempt_proof_token",
              "auth_attempt_proof_token_encryption_key_id"),
          new Target("ezkey_api_key", "secret_key_hash", "secret_key_hash_encryption_key_id"));

  private final JdbcTemplate jdbc;
  private final TransactionTemplate ownTransaction;

  /**
   * Creates the service.
   *
   * @param dataSource application data source
   * @param transactionManager transaction manager; the check runs in a new transaction
   */
  public KeyRetirementCrossCheckService(
      DataSource dataSource, PlatformTransactionManager transactionManager) {
    this.jdbc = new JdbcTemplate(dataSource);
    this.ownTransaction = new TransactionTemplate(transactionManager);
    this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  /**
   * Whether a key with no row left in its key-id columns can be disabled.
   *
   * <p>Returns {@code false} when any row still names the key by prefix or embedded Tink id, after
   * realigning those rows, or when the scan fails.
   *
   * @param keyId unsigned Tink key id about to be disabled
   * @return {@code true} only when no row names the key and the scan succeeded
   */
  public boolean allowsDisable(long keyId) {
    try {
      Boolean clean = ownTransaction.execute(_ -> scanAndRealign(keyId));
      return Boolean.TRUE.equals(clean);
    } catch (DataAccessException | TransactionException e) {
      logger.warn(
          "Key {} not disabled: the ciphertext cross-check failed, will retry on the next run: {}",
          Long.toUnsignedString(keyId),
          e instanceof DataAccessException dae
              ? dae.getMostSpecificCause().getMessage()
              : e.getMessage());
      return false;
    }
  }

  private boolean scanAndRealign(long keyId) {
    String keyIdText = Long.toUnsignedString(keyId);
    boolean clean = true;
    for (Target target : TARGETS) {
      if (count(countSql(target), keyIdText, keyId) == 0L) {
        continue;
      }
      List<Long> realignedTo = jdbc.queryForList(realignSql(target), Long.class, keyIdText, keyId);
      reportDisabledTargets(target, realignedTo);
      long stillNaming = count(countSql(target), keyIdText, keyId);
      if (stillNaming == 0L) {
        logger.warn(
            "{} row(s) in {}.{} named key {} only in stale metadata; realigned to the key that"
                + " encrypted them, nothing needs key {} any more (#1551)",
            realignedTo.size(),
            target.table(),
            target.column(),
            keyIdText,
            keyIdText);
        continue;
      }
      clean = false;
      long unrepairable = count(unrepairableSql(target), keyIdText, keyId, keyId);
      logger.warn(
          "Key {} not disabled: {} row(s) in {}.{} still name it by ciphertext prefix or embedded"
              + " Tink key id ({} realigned now); {} will be migrated by the re-encryption batch,"
              + " {} have no known embedded key id and keep the key enabled until repaired by hand"
              + " (#1551)",
          keyIdText,
          stillNaming,
          target.table(),
          target.column(),
          realignedTo.size(),
          stillNaming - unrepairable,
          unrepairable);
    }
    return clean;
  }

  private long count(String sql, Object... args) {
    Long n = jdbc.queryForObject(sql, Long.class, args);
    return n == null ? 0L : n;
  }

  private void reportDisabledTargets(Target target, List<Long> realignedTo) {
    if (realignedTo.isEmpty()) {
      return;
    }
    Set<Long> distinct = new TreeSet<>(realignedTo);
    List<Long> disabled =
        jdbc.queryForList(
            "SELECT key_id FROM ezkey_encryption_key WHERE key_status = 'DISABLED'"
                + " AND key_id = ANY (?)",
            Long.class,
            (Object) distinct.toArray(new Long[0]));
    for (Long disabledKeyId : disabled) {
      long rows = realignedTo.stream().filter(disabledKeyId::equals).count();
      logger.warn(
          "{} row(s) in {}.{} are encrypted under key {}, which is already disabled; this check"
              + " cannot repair them (#1551)",
          rows,
          target.table(),
          target.column(),
          Long.toUnsignedString(disabledKeyId));
    }
  }

  /**
   * SQL expression for the key id Tink embedded in the ciphertext, or {@code NULL}.
   *
   * <p>Decodes only the first 8 Base64 characters (6 bytes, enough for the 5-byte prefix), so a
   * damaged tail cannot make the decode fail.
   */
  static String embeddedKeyIdSql(String column) {
    String head = "decode(substr(split_part(" + column + ", ':', 3), 1, 8), 'base64')";
    // Nested CASE: Postgres does not promise left-to-right AND, and the decode must only see
    // values the regex accepted.
    return "(CASE WHEN "
        + column
        + " ~ '^ENC:[0-9]+:[A-Za-z0-9+/]{8}[A-Za-z0-9+/=]*$' THEN CASE WHEN get_byte("
        + head
        + ", 0) = 1 THEN get_byte("
        + head
        + ", 1)::bigint * 16777216 + get_byte("
        + head
        + ", 2) * 65536 + get_byte("
        + head
        + ", 3) * 256 + get_byte("
        + head
        + ", 4) END END)";
  }

  private static String prefixSql(String column) {
    return "split_part(" + column + ", ':', 2)";
  }

  private static String namesKeyPredicate(Target target) {
    return target.column()
        + " LIKE 'ENC:%' AND ("
        + prefixSql(target.column())
        + " = ? OR "
        + embeddedKeyIdSql(target.column())
        + " = ?)";
  }

  static String countSql(Target target) {
    return "SELECT count(*) FROM " + target.table() + " WHERE " + namesKeyPredicate(target);
  }

  /** Rows that still name the key but that the column-based batch will not pick up. */
  static String unrepairableSql(Target target) {
    return countSql(target) + " AND " + target.companionColumn() + " IS DISTINCT FROM ?";
  }

  static String realignSql(Target target) {
    String c = target.column();
    String embedded = embeddedKeyIdSql(c);
    return "UPDATE "
        + target.table()
        + " SET "
        + target.companionColumn()
        + " = "
        + embedded
        + ", "
        + c
        + " = 'ENC:' || "
        + embedded
        + " || ':' || split_part("
        + c
        + ", ':', 3) WHERE "
        + namesKeyPredicate(target)
        + " AND "
        + embedded
        + " IN (SELECT key_id FROM ezkey_encryption_key) AND ("
        + target.companionColumn()
        + " IS DISTINCT FROM "
        + embedded
        + " OR "
        + prefixSql(c)
        + " <> "
        + embedded
        + "::text) RETURNING "
        + target.companionColumn();
  }
}
