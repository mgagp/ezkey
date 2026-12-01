/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.admin.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Admin page-size OpenAPI customizer (#1586 E4)")
class AdminPageSizeOpenApiCustomizerTest {

  private static Parameter query(String name) {
    return new Parameter().in("query").name(name).schema(new IntegerSchema());
  }

  @Test
  @DisplayName("paginated GET gets size.maximum 100 and a 400 problem+json response")
  void paginatedOperationIsDocumented() {
    Operation list =
        new Operation()
            .addParametersItem(query("page"))
            .addParametersItem(query("size"))
            .addParametersItem(query("sort"))
            .responses(
                new ApiResponses()
                    .addApiResponse(
                        "400",
                        new ApiResponse()
                            .description("Invalid parameters")
                            .content(
                                new Content()
                                    .addMediaType(
                                        "*/*",
                                        new MediaType()
                                            .schema(
                                                new Schema<>()
                                                    .$ref("#/components/schemas/PagedModelX"))))));
    OpenAPI openApi = new OpenAPI().paths(new Paths().addPathItem("/x", new PathItem().get(list)));

    new AdminPageSizeOpenApiCustomizer().customise(openApi);

    assertEquals(BigDecimal.valueOf(100), list.getParameters().get(1).getSchema().getMaximum());
    ApiResponse badRequest = list.getResponses().get("400");
    assertEquals(
        AdminPageSizeOpenApiCustomizer.BAD_REQUEST_DESCRIPTION, badRequest.getDescription());
    assertNotNull(badRequest.getContent().get("application/problem+json"));
    assertNull(badRequest.getContent().get("*/*"));
    assertEquals(
        "#/components/schemas/ProblemDetail",
        badRequest.getContent().get("application/problem+json").getSchema().get$ref());
  }

  @Test
  @DisplayName("operation without page/size is left alone")
  void nonPaginatedOperationIsUntouched() {
    Operation get = new Operation().addParametersItem(query("size"));
    OpenAPI openApi = new OpenAPI().paths(new Paths().addPathItem("/y", new PathItem().get(get)));

    new AdminPageSizeOpenApiCustomizer().customise(openApi);

    assertNull(get.getParameters().get(0).getSchema().getMaximum());
    assertNull(get.getResponses());
  }
}
