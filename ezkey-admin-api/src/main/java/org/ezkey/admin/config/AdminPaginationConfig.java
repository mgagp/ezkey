/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.admin.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.math.BigInteger;
import java.util.Arrays;
import org.ezkey.admin.exception.PageSizeExceededException;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.data.web.config.PageableHandlerMethodArgumentResolverCustomizer;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Admin API page-size contract: default 20, maximum {@value #MAX_PAGE_SIZE} rows per page.
 *
 * <p>A {@code size} above the maximum on any handler that takes a {@link Pageable} is refused with
 * {@link PageSizeExceededException} (400 {@code page-size-exceeded}) so a client never mistakes a
 * truncated page for the whole set (#1586 E1). The resolver clamp stays as a safety net only. An
 * omitted, non-numeric, zero or negative {@code size} keeps Spring Data's behaviour (the endpoint
 * default).
 */
@Configuration
public class AdminPaginationConfig
    implements PageableHandlerMethodArgumentResolverCustomizer, WebMvcConfigurer {

  /** Largest page the Admin API serves; the single source for this value. */
  public static final int MAX_PAGE_SIZE = 100;

  private static final String SIZE_PARAMETER = "size";
  private static final BigInteger MAX = BigInteger.valueOf(MAX_PAGE_SIZE);

  @Override
  public void customize(PageableHandlerMethodArgumentResolver resolver) {
    resolver.setMaxPageSize(MAX_PAGE_SIZE);
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    registry.addInterceptor(new PageSizeLimitInterceptor());
  }

  private static final class PageSizeLimitInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(
        HttpServletRequest request, HttpServletResponse response, Object handler) {
      if (handler instanceof HandlerMethod method && takesPageable(method)) {
        BigInteger requested = parse(request.getParameter(SIZE_PARAMETER));
        if (requested != null && requested.compareTo(MAX) > 0) {
          throw new PageSizeExceededException(MAX_PAGE_SIZE, requested);
        }
      }
      return true;
    }

    private static boolean takesPageable(HandlerMethod method) {
      return Arrays.stream(method.getMethodParameters())
          .anyMatch(p -> Pageable.class.isAssignableFrom(p.getParameterType()));
    }

    private static BigInteger parse(String value) {
      if (value == null) {
        return null;
      }
      try {
        return new BigInteger(value.trim());
      } catch (NumberFormatException ex) {
        return null;
      }
    }
  }
}
