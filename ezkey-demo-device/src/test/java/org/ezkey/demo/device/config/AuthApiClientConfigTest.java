/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AuthApiClientConfigTest
 * Description: The Demo Device names its protocol generation on Auth API calls.
 */

package org.ezkey.demo.device.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.ezkey.demo.device.service.AuthApiService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Proves that both the default and the per-enrollment client send the generation header (#2036).
 *
 * @since 2026
 */
class AuthApiClientConfigTest {

  @Test
  @DisplayName("default and per-enrollment clients send Ezkey-Protocol-Generation: 1")
  void bothClientsNameTheProtocolGeneration() throws Exception {
    List<String> seen = new CopyOnWriteArrayList<>();
    HttpServer server =
        HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/",
        exchange -> {
          seen.add(
              String.valueOf(exchange.getRequestHeaders().getFirst("Ezkey-Protocol-Generation")));
          exchange.sendResponseHeaders(204, -1);
          exchange.close();
        });
    server.start();
    try {
      String baseUrl =
          "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
      AuthApiService service =
          new AuthApiService(new AuthApiClientConfig().ezkeyAuthApiClient(baseUrl));

      service.bind("token", null).block();
      service.bind("token", baseUrl).block();
    } finally {
      server.stop(0);
    }

    assertEquals(List.of("1", "1"), seen);
  }
}
