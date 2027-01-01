/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: ProtocolGenerationOpenApiCustomizerTest
 * Description: The generation header is documented without a constraint the edge could enforce.
 */

package org.ezkey.auth.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.parameters.Parameter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link ProtocolGenerationOpenApiCustomizer}. */
class ProtocolGenerationOpenApiCustomizerTest {

  @Test
  @DisplayName("device operations get an optional header without enum or pattern")
  void deviceOperationsDocumentAnUnconstrainedHeader() {
    OpenAPI openApi = new OpenAPI();
    Paths paths = new Paths();
    paths.addPathItem("/api/v1/enrollments/bind", new PathItem().post(new Operation()));
    paths.addPathItem("/api/v1/auth-attempts/respond", new PathItem().post(new Operation()));
    paths.addPathItem("/api/v1/public/instance-info", new PathItem().get(new Operation()));
    openApi.setPaths(paths);

    new ProtocolGenerationOpenApiCustomizer().customise(openApi);

    for (String path : new String[] {"/api/v1/enrollments/bind", "/api/v1/auth-attempts/respond"}) {
      Parameter header = paths.get(path).getPost().getParameters().getFirst();
      assertEquals(ProtocolGenerations.HEADER, header.getName());
      assertEquals("header", header.getIn());
      assertFalse(header.getRequired());
      // A constraint here would reach the edge schema and hide the problem from the app.
      assertNull(header.getSchema().getEnum());
      assertNull(header.getSchema().getPattern());
    }
    assertNull(paths.get("/api/v1/public/instance-info").getGet().getParameters());
  }
}
