/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Configuration: AdminSecurityProperties
 * Description: Configuration properties for admin security limits and constraints.
 */

package org.ezkey.admin.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Configuration properties for admin security limits and constraints.
 *
 * <p>These properties control the maximum and minimum number of administrators allowed in the
 * system to balance security (redundancy) with operational simplicity.
 *
 * <p><b>Configuration Example:</b>
 *
 * <pre>
 * ezkey.security.admin.max-global-admins=3
 * ezkey.security.admin.min-global-admins=1
 * ezkey.security.admin.max-tenant-admins-per-tenant=3
 * ezkey.security.admin.min-tenant-admins-per-tenant=1
 * ezkey.security.admin.login-response-floor-ms=250
 * ezkey.security.admin.max-concurrent-waits=100
 * ezkey.security.admin.max-concurrent-waits-per-ip=10
 * </pre>
 *
 * <p><b>Security Rationale:</b>
 *
 * <ul>
 *   <li><b>Maximum Limits:</b> Prevent excessive admin proliferation while allowing redundancy for
 *       operational continuity
 *   <li><b>Minimum Limits:</b> Safety floor to prevent accidental lockout (cannot deactivate below
 *       minimum)
 * </ul>
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @author Ezkey contributors
 * @since 2025
 */
@Component
@ConfigurationProperties(prefix = "ezkey.security.admin")
public class AdminSecurityProperties {

  /**
   * Maximum number of global administrators allowed in the system.
   *
   * <p>Default: 3. This limit prevents excessive global admin proliferation while allowing
   * redundancy for operational continuity. Each global admin requires Ezkey MFA enrollment,
   * providing strong security.
   */
  private int maxGlobalAdmins = 3;

  /**
   * Minimum number of global administrators required in the system.
   *
   * <p>Default: 1. This is a safety floor to prevent accidental lockout. Deactivation operations
   * cannot reduce the number of active global admins below this minimum.
   */
  private int minGlobalAdmins = 1;

  /**
   * Maximum number of tenant administrators allowed per tenant.
   *
   * <p>Default: 3. This limit prevents excessive tenant admin proliferation while allowing
   * redundancy for operational continuity within each tenant.
   */
  private int maxTenantAdminsPerTenant = 3;

  /**
   * Minimum number of tenant administrators required per tenant.
   *
   * <p>Default: 1. This is a safety floor to prevent accidental lockout within a tenant.
   * Deactivation operations cannot reduce the number of active tenant admins below this minimum.
   */
  private int minTenantAdminsPerTenant = 1;

  /**
   * Minimum time, in milliseconds, before {@code POST /api/v1/admin/auth/login} and {@code POST
   * /api/v1/admin/auth/passwordless-cancel} answer.
   *
   * <p>Default: 250. A real pending login and the decoy for a refused one both wait out this floor,
   * so their first response takes the same time while the work stays under it (#1586 R4); their
   * cancels too (#1586 R10). {@code 0} disables it.
   */
  private long loginResponseFloorMs = 250L;

  /**
   * Base64 secret of at least 32 bytes from which the login decoy key is derived.
   *
   * <p>Every admin-api replica must receive the same value (environment variable {@code
   * EZKEY_ADMIN_LOGIN_DECOY_KEY}), so a decoy issued by one replica ends on another one like a real
   * attempt. Blank: the key is derived from the audit HMAC key, or drawn per process with a startup
   * warning when that key is not active (#1586 R8).
   */
  private String loginDecoyKey;

  /**
   * Maximum number of admin login waits (blocking {@code POST /login} and {@code POST
   * /passwordless-wait}) running at once in this process.
   *
   * <p>Default: 100, a third of the Admin API's {@code server.tomcat.threads.max=300}, so waits
   * never take the threads every other route needs. Each wait keeps a request thread for up to the
   * attempt TTL; beyond the cap the request gets HTTP 429 before any lookup (#1603). {@code 0}
   * disables it.
   */
  private int maxConcurrentWaits = 100;

  /**
   * Maximum number of admin login waits running at once for one client IP in this process.
   *
   * <p>Default: 10. An administrator needs one wait at a time; ten leaves room for a few
   * administrators behind one NAT while one source cannot take the whole global cap (#1603). {@code
   * 0} disables it.
   */
  private int maxConcurrentWaitsPerIp = 10;

  /**
   * Gets the maximum number of global administrators.
   *
   * @return the maximum number of global administrators
   */
  public int getMaxGlobalAdmins() {
    return maxGlobalAdmins;
  }

  /**
   * Sets the maximum number of global administrators.
   *
   * @param maxGlobalAdmins the maximum number of global administrators
   */
  public void setMaxGlobalAdmins(int maxGlobalAdmins) {
    this.maxGlobalAdmins = maxGlobalAdmins;
  }

  /**
   * Gets the minimum number of global administrators.
   *
   * @return the minimum number of global administrators
   */
  public int getMinGlobalAdmins() {
    return minGlobalAdmins;
  }

  /**
   * Sets the minimum number of global administrators.
   *
   * @param minGlobalAdmins the minimum number of global administrators
   */
  public void setMinGlobalAdmins(int minGlobalAdmins) {
    this.minGlobalAdmins = minGlobalAdmins;
  }

  /**
   * Gets the maximum number of tenant administrators per tenant.
   *
   * @return the maximum number of tenant administrators per tenant
   */
  public int getMaxTenantAdminsPerTenant() {
    return maxTenantAdminsPerTenant;
  }

  /**
   * Sets the maximum number of tenant administrators per tenant.
   *
   * @param maxTenantAdminsPerTenant the maximum number of tenant administrators per tenant
   */
  public void setMaxTenantAdminsPerTenant(int maxTenantAdminsPerTenant) {
    this.maxTenantAdminsPerTenant = maxTenantAdminsPerTenant;
  }

  /**
   * Gets the minimum number of tenant administrators per tenant.
   *
   * @return the minimum number of tenant administrators per tenant
   */
  public int getMinTenantAdminsPerTenant() {
    return minTenantAdminsPerTenant;
  }

  /**
   * Sets the minimum number of tenant administrators per tenant.
   *
   * @param minTenantAdminsPerTenant the minimum number of tenant administrators per tenant
   */
  public void setMinTenantAdminsPerTenant(int minTenantAdminsPerTenant) {
    this.minTenantAdminsPerTenant = minTenantAdminsPerTenant;
  }

  /**
   * Gets the login response floor.
   *
   * @return the floor in milliseconds; 0 when disabled
   */
  public long getLoginResponseFloorMs() {
    return loginResponseFloorMs;
  }

  /**
   * Sets the login response floor.
   *
   * @param loginResponseFloorMs the floor in milliseconds; 0 disables it
   */
  public void setLoginResponseFloorMs(long loginResponseFloorMs) {
    this.loginResponseFloorMs = loginResponseFloorMs;
  }

  /**
   * Gets the shared login decoy secret.
   *
   * @return the Base64 secret, or null when not configured
   */
  public String getLoginDecoyKey() {
    return loginDecoyKey;
  }

  /**
   * Sets the shared login decoy secret.
   *
   * @param loginDecoyKey Base64 secret of at least 32 bytes; blank leaves it unset
   */
  public void setLoginDecoyKey(String loginDecoyKey) {
    this.loginDecoyKey = loginDecoyKey;
  }

  /**
   * Gets the global cap on concurrent admin login waits.
   *
   * @return the cap; 0 when disabled
   */
  public int getMaxConcurrentWaits() {
    return maxConcurrentWaits;
  }

  /**
   * Sets the global cap on concurrent admin login waits.
   *
   * @param maxConcurrentWaits the cap; 0 disables it
   */
  public void setMaxConcurrentWaits(int maxConcurrentWaits) {
    this.maxConcurrentWaits = maxConcurrentWaits;
  }

  /**
   * Gets the per-IP cap on concurrent admin login waits.
   *
   * @return the cap; 0 when disabled
   */
  public int getMaxConcurrentWaitsPerIp() {
    return maxConcurrentWaitsPerIp;
  }

  /**
   * Sets the per-IP cap on concurrent admin login waits.
   *
   * @param maxConcurrentWaitsPerIp the cap; 0 disables it
   */
  public void setMaxConcurrentWaitsPerIp(int maxConcurrentWaitsPerIp) {
    this.maxConcurrentWaitsPerIp = maxConcurrentWaitsPerIp;
  }

  @Override
  public String toString() {
    return "AdminSecurityProperties[maxGlobalAdmins="
        + maxGlobalAdmins
        + ", minGlobalAdmins="
        + minGlobalAdmins
        + ", maxTenantAdminsPerTenant="
        + maxTenantAdminsPerTenant
        + ", minTenantAdminsPerTenant="
        + minTenantAdminsPerTenant
        + ", loginResponseFloorMs="
        + loginResponseFloorMs
        + ", maxConcurrentWaits="
        + maxConcurrentWaits
        + ", maxConcurrentWaitsPerIp="
        + maxConcurrentWaitsPerIp
        + ", loginDecoyKey=[PROTECTED]]";
  }
}
