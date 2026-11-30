/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.admin.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.ServletWebRequest;

@DisplayName("Admin pagination limit")
class AdminPaginationConfigTest {

  @Test
  @DisplayName("oversized page request is capped at 100")
  void customizerCapsPageSize() throws Exception {
    PageableHandlerMethodArgumentResolver resolver = new PageableHandlerMethodArgumentResolver();
    new AdminPaginationConfig().customize(resolver);

    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addParameter("page", "0");
    request.addParameter("size", "100000");
    NativeWebRequest webRequest = new ServletWebRequest(request);
    MethodParameter parameter =
        new MethodParameter(
            AdminPaginationConfigTest.class.getDeclaredMethod("pageable", Pageable.class), 0);

    Pageable pageable = resolver.resolveArgument(parameter, null, webRequest, null);

    assertEquals(AdminPaginationConfig.MAX_PAGE_SIZE, pageable.getPageSize());
  }

  @SuppressWarnings("unused")
  private static void pageable(Pageable pageable) {}
}
