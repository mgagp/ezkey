package org.ezkey.demo.device.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * Configuration for Ezkey Auth API WebClient.
 *
 * @since 2025
 */
@Configuration
public class AuthApiClientConfig {

  /** Request header that names the protocol generation of this device (#2036). */
  public static final String PROTOCOL_GENERATION_HEADER = "Ezkey-Protocol-Generation";

  /** Protocol generation this device speaks. */
  public static final String PROTOCOL_GENERATION = "1";

  /**
   * Builds an Auth API client that names the protocol generation on every request.
   *
   * @param baseUrl Auth API base URL
   * @return configured client
   */
  public static WebClient buildClient(String baseUrl) {
    return WebClient.builder()
        .baseUrl(baseUrl)
        .defaultHeader(PROTOCOL_GENERATION_HEADER, PROTOCOL_GENERATION)
        .build();
  }

  @Bean(name = "ezkeyAuthApiClient")
  public WebClient ezkeyAuthApiClient(
      @Value("${ezkey.auth.api.url:http://localhost:8080}") String baseUrl) {
    return buildClient(baseUrl);
  }
}
