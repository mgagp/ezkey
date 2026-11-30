/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.admin.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import java.math.BigDecimal;
import java.util.List;
import org.ezkey.exception.AdminApiProblemCatalog;
import org.springdoc.core.customizers.OpenApiCustomizer;

/**
 * Publishes the Admin API page-size contract in the generated spec (#1586 E4): every operation with
 * Spring Data {@code page} and {@code size} query parameters gets {@code size.maximum} from {@link
 * AdminPaginationConfig#MAX_PAGE_SIZE} and a 400 {@code application/problem+json} response naming
 * {@link AdminApiProblemCatalog#TYPE_PAGE_SIZE_EXCEEDED}.
 *
 * @since 2026
 */
public final class AdminPageSizeOpenApiCustomizer implements OpenApiCustomizer {

  static final String BAD_REQUEST_DESCRIPTION =
      "Invalid parameters, or size above "
          + AdminPaginationConfig.MAX_PAGE_SIZE
          + " ("
          + AdminApiProblemCatalog.TYPE_PAGE_SIZE_EXCEEDED
          + ")";

  private static final String PROBLEM_DETAIL_REF = "#/components/schemas/ProblemDetail";
  private static final String PROBLEM_JSON = "application/problem+json";

  @Override
  public void customise(OpenAPI openApi) {
    if (openApi == null || openApi.getPaths() == null) {
      return;
    }
    openApi
        .getPaths()
        .values()
        .forEach(item -> {
          if (item != null) {
            item.readOperations().forEach(AdminPageSizeOpenApiCustomizer::customiseOperation);
          }
        });
  }

  private static void customiseOperation(Operation operation) {
    List<Parameter> parameters = operation.getParameters();
    if (parameters == null || queryParameter(parameters, "page") == null) {
      return;
    }
    Parameter size = queryParameter(parameters, "size");
    if (size == null) {
      return;
    }
    Schema<?> schema = size.getSchema();
    if (schema == null) {
      schema = new IntegerSchema();
      size.setSchema(schema);
    }
    schema.setMaximum(BigDecimal.valueOf(AdminPaginationConfig.MAX_PAGE_SIZE));

    ApiResponses responses = operation.getResponses();
    if (responses == null) {
      responses = new ApiResponses();
      operation.setResponses(responses);
    }
    MediaType problem = new MediaType().schema(new Schema<>().$ref(PROBLEM_DETAIL_REF));
    responses.addApiResponse(
        "400",
        new ApiResponse()
            .description(BAD_REQUEST_DESCRIPTION)
            .content(new Content().addMediaType(PROBLEM_JSON, problem)));
  }

  private static Parameter queryParameter(List<Parameter> parameters, String name) {
    return parameters.stream()
        .filter(p -> p != null && "query".equals(p.getIn()) && name.equals(p.getName()))
        .findFirst()
        .orElse(null);
  }
}
