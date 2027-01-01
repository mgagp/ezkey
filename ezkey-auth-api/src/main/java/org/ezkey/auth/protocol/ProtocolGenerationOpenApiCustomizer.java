/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Class: ProtocolGenerationOpenApiCustomizer
 * Description: Documents the protocol generation header on the device operations.
 */

package org.ezkey.auth.protocol;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.HeaderParameter;
import org.springdoc.core.customizers.OpenApiCustomizer;

/**
 * Adds the optional {@link ProtocolGenerations#HEADER} parameter to every device operation.
 *
 * <p>The schema is a plain string with no enum and no pattern, on purpose. The same document feeds
 * the edge schema: a constraint there would block an unknown generation at the edge, and the app
 * would never receive the problem that explains it.
 *
 * @since 2026
 */
public final class ProtocolGenerationOpenApiCustomizer implements OpenApiCustomizer {

  private static final String DESCRIPTION =
      "Protocol generation the device speaks. Absent means 1. An unsupported or malformed value is"
          + " refused with HTTP 400, problem type"
          + " `https://ezkey.io/problems/auth/unsupported-protocol-generation`, and the extension"
          + " property `supportedGenerations`, before any state change.";

  @Override
  public void customise(OpenAPI openApi) {
    if (openApi == null || openApi.getPaths() == null) {
      return;
    }
    openApi
        .getPaths()
        .forEach((path, item) -> {
          if (ProtocolGenerationWebConfiguration.isDevicePath(path) && item.getPost() != null) {
            item.getPost()
                .addParametersItem(
                    new HeaderParameter()
                        .name(ProtocolGenerations.HEADER)
                        .description(DESCRIPTION)
                        .required(false)
                        .schema(new StringSchema())
                        .example("1"));
          }
        });
  }
}
