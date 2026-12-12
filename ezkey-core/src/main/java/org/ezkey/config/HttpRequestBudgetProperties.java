/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Configuration: HttpRequestBudgetProperties
 * Description: One request budget shared by the Admin, Authentication and Integration APIs.
 */

package org.ezkey.config;

import jakarta.annotation.PostConstruct;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * The longest time any HTTP request to an Ezkey API is allowed to take, in seconds: one value for
 * the Admin API, the Authentication API and the Integration API (#789, #784).
 *
 * <p>A request that could outlive the budget is cut short by the server, never by the proxy. Long
 * waits are served in slices: a slice never exceeds {@link #maxWaitSeconds()} and tells the client
 * to ask again. Heavy actions stay asynchronous jobs (202 and a polled job).
 *
 * <p><b>Invariant</b> along the path, with the default values:
 *
 * <pre>
 * wait slice (80) &lt; request budget (90) &lt; reverse proxy response header timeout (95)
 *     &lt; Cloudflare Free origin timeout (100, HTTP 524, not raisable)
 * </pre>
 *
 * <p>An adopter without Cloudflare can raise the budget, as long as the proxy timeout in front of
 * the APIs stays above it (see {@code docs/REQUEST_BUDGET.md}).
 *
 * @since 2026
 */
@ConfigurationProperties(prefix = "ezkey.http")
@Validated
public class HttpRequestBudgetProperties {

  private static final Logger LOG = LoggerFactory.getLogger(HttpRequestBudgetProperties.class);

  /** Response header timeout of the reference Caddy configuration (seconds). */
  static final int REFERENCE_PROXY_TIMEOUT_SECONDS = 95;

  /**
   * Default request budget: under the Caddy timeout (95 s) and the Cloudflare Free limit (100 s).
   */
  public static final int DEFAULT_REQUEST_BUDGET_SECONDS = 90;

  /** Largest wait the auth-attempt wait service accepts (its own validation limit). */
  public static final int MAX_WAIT_SLICE_SECONDS = 300;

  /** Seconds kept between the longest wait slice and the budget (database, serialisation, GC). */
  public static final int WAIT_MARGIN_SECONDS = 10;

  /**
   * Request budget in seconds. Primitive {@code int} so an empty environment value cannot remove
   * the bound. The upper bound only keeps the value sane for an adopter without Cloudflare; on the
   * reference deployment the budget must stay below the proxy timeout (95 s), see the startup
   * warning.
   */
  @Min(20)
  @Max(3600)
  private int requestBudgetSeconds = DEFAULT_REQUEST_BUDGET_SECONDS;

  /**
   * Returns the request budget.
   *
   * @return seconds
   */
  public int getRequestBudgetSeconds() {
    return requestBudgetSeconds;
  }

  /**
   * Sets the request budget.
   *
   * @param requestBudgetSeconds seconds, 20 to 3600
   */
  public void setRequestBudgetSeconds(int requestBudgetSeconds) {
    this.requestBudgetSeconds = requestBudgetSeconds;
  }

  /**
   * Longest wait slice a long-poll endpoint may hold a request: the budget minus a safety margin,
   * never above the 300 s the auth-attempt wait service accepts.
   *
   * @return seconds, 10 to 300
   */
  public int maxWaitSeconds() {
    return Math.min(MAX_WAIT_SLICE_SECONDS, requestBudgetSeconds - WAIT_MARGIN_SECONDS);
  }

  /** Logs the effective budget once at startup, and warns when it exceeds the reference proxy. */
  @PostConstruct
  void logEffectiveBudget() {
    LOG.info(
        "HTTP request budget: {} s (longest wait slice {} s); keep the reverse proxy timeout above"
            + " it",
        requestBudgetSeconds,
        maxWaitSeconds());
    if (requestBudgetSeconds >= REFERENCE_PROXY_TIMEOUT_SECONDS) {
      LOG.warn(
          "ezkey.http.request-budget-seconds={} is not below the reference proxy timeout ({} s):"
              + " raise the proxy response_header_timeout above it (docs/REQUEST_BUDGET.md)",
          requestBudgetSeconds,
          REFERENCE_PROXY_TIMEOUT_SECONDS);
    }
  }
}
