/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.admin.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.data.web.config.PageableHandlerMethodArgumentResolverCustomizer;

/** Caps Admin API collection reads at a product-sized page. */
@Configuration
public class AdminPaginationConfig implements PageableHandlerMethodArgumentResolverCustomizer {

  static final int MAX_PAGE_SIZE = 100;

  @Override
  public void customize(
      org.springframework.data.web.PageableHandlerMethodArgumentResolver resolver) {
    resolver.setMaxPageSize(MAX_PAGE_SIZE);
  }
}
