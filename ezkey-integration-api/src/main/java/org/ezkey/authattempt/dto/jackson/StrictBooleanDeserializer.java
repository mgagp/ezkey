/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Deserializer: StrictBooleanDeserializer
 * Description: Rejects non-boolean JSON tokens for Boolean fields (no string/number coercion).
 */

package org.ezkey.authattempt.dto.jackson;

import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/**
 * Field-scoped boolean deserializer that rejects Jackson's default coercions (#1892).
 *
 * <p>Accepts only the JSON literals {@code true} and {@code false}. Strings ({@code "true"}),
 * numbers ({@code 1}) and explicit {@code null} fail deserialization, so Spring maps them to the
 * same generic HTTP 400 as a non-integer {@code ttlSeconds}. An absent property is not deserialized
 * and stays {@code null}, which the create treats as {@code false}.
 *
 * @author Ezkey contributors
 * @since 2026
 */
public final class StrictBooleanDeserializer extends ValueDeserializer<Boolean> {

  @Override
  public Boolean deserialize(JsonParser p, DeserializationContext ctxt) throws JacksonException {
    JsonToken token = p.currentToken();
    if (token == JsonToken.VALUE_TRUE) {
      return Boolean.TRUE;
    }
    if (token == JsonToken.VALUE_FALSE) {
      return Boolean.FALSE;
    }
    return (Boolean) ctxt.handleUnexpectedToken(Boolean.class, p);
  }

  /**
   * Absent property → {@code null} (no known-browser signal).
   *
   * @param ctxt deserialization context
   * @return {@code null}
   */
  @Override
  public Boolean getAbsentValue(DeserializationContext ctxt) {
    return null;
  }

  /**
   * Explicit JSON {@code null} must fail (same generic 400 path as a string).
   *
   * @param ctxt deserialization context
   * @return never returns normally
   */
  @Override
  public Boolean getNullValue(DeserializationContext ctxt) {
    return ctxt.reportInputMismatch(
        Boolean.class, "JSON null is not allowed; omit the field to send no signal");
  }
}
