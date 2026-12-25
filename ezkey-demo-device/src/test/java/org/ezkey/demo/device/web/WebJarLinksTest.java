/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: WebJarLinksTest
 * Description: Every webjar file linked from a template is served.
 */

package org.ezkey.demo.device.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
 * Loads each webjar URL found in the templates. Dependabot merges webjar updates on green CI, so a
 * link that no longer resolves must fail here and not on a page without styles.
 *
 * @since 2026
 */
@SpringBootTest(classes = DemoDeviceApplication.class)
class WebJarLinksTest {

  private static final Pattern WEBJAR_LINK = Pattern.compile("@\\{(/webjars/[^}]+)}");

  @Autowired private WebApplicationContext context;

  @Test
  void everyWebJarLinkInTheTemplatesIsServed() throws Exception {
    Set<String> links = webJarLinks();
    assertThat(links).isNotEmpty();
    MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();
    for (String link : links) {
      mvc.perform(get(link)).andExpect(status().isOk());
    }
  }

  private static Set<String> webJarLinks() throws IOException {
    Set<String> links = new TreeSet<>();
    Resource[] templates =
        new PathMatchingResourcePatternResolver().getResources("classpath:/templates/**/*.html");
    for (Resource template : templates) {
      Matcher matcher = WEBJAR_LINK.matcher(template.getContentAsString(StandardCharsets.UTF_8));
      while (matcher.find()) {
        links.add(matcher.group(1));
      }
    }
    return links;
  }
}
