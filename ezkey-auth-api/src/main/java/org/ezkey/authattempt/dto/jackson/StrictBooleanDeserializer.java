/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.authattempt.dto.jackson;

import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/**
 * Accepts only the JSON literals {@code true} and {@code false} for an optional boolean (#1892): a
 * string, a number or a structure is a validation failure. Absent and an explicit {@code null} both
 * mean "not sent".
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

  @Override
  public Boolean getAbsentValue(DeserializationContext ctxt) {
    return null;
  }

  @Override
  public Boolean getNullValue(DeserializationContext ctxt) {
    return null;
  }
}
