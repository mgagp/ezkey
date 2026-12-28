/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: DemoPostureNoticeTest
 * Description: Every Demo Device page says it is a local demo tool, not an authenticator (#1944).
 */

package org.ezkey.demo.device.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.ezkey.demo.device.DemoDeviceApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * The Demo Device accepts a documented posture: a local demo tool whose pages carry no CSRF token
 * (#1944). That posture is only honest if the evaluator sees it on every screen, so a new page that
 * forgets the notice must fail here.
 *
 * @since 2026
 */
@SpringBootTest(classes = DemoDeviceApplication.class)
class DemoPostureNoticeTest {

  private static final String NOTICE_TEST_ID = "demo-device-limitations-banner";
  private static final String NOTICE_FRAGMENT = "fragments/lab-notice :: notice";

  @Autowired private WebApplicationContext context;

  @Test
  void theServedScreensShowTheNotice() throws Exception {
    MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();
    for (String path : List.of("/phone", "/phone/ezkey", "/phone/ezkey/enrollment/new")) {
      mvc.perform(get(path))
          .andExpect(status().isOk())
          .andExpect(content().string(org.hamcrest.Matchers.containsString(NOTICE_TEST_ID)))
          .andExpect(
              content().string(org.hamcrest.Matchers.containsString("not an authenticator")));
    }
  }

  @Test
  void everyPageTemplateIncludesTheNotice() throws IOException {
    List<String> missing = new ArrayList<>();
    Resource[] templates =
        new PathMatchingResourcePatternResolver()
            .getResources("classpath:/templates/phone/**/*.html");
    assertThat(templates).isNotEmpty();
    for (Resource template : templates) {
      String path = template.getURL().getPath();
      if (path.contains("/fragments/")) {
        continue;
      }
      String html = new String(template.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      if (!html.contains(NOTICE_FRAGMENT)) {
        missing.add(template.getFilename());
      }
    }
    assertThat(missing).as("page templates without the demo notice").isEmpty();
  }
}
