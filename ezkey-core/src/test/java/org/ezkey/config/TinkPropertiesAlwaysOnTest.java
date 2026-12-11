/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: TinkPropertiesAlwaysOnTest
 * Description: Guard against reintroducing an off-switch for at-rest encryption (#942).
 */

package org.ezkey.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/**
 * CI guard for #942: at-rest encryption has no off-switch.
 *
 * <p>Binding {@code ezkey.encryption.enabled=false} or {@code ezkey.encryption.required=false}
 * (property or environment variable) fails, which stops startup with a message naming #942. {@code
 * true} still binds, so existing configuration keeps working. {@link TinkProperties} exposes no
 * getter a caller could branch on.
 *
 * @since 2026
 */
class TinkPropertiesAlwaysOnTest {

  @ParameterizedTest
  @ValueSource(strings = {"ezkey.encryption.enabled", "ezkey.encryption.required"})
  @DisplayName("binding false for a removed switch fails with a message naming #942")
  void bindingFalseFails(String property) {
    Binder binder = new Binder(new MapConfigurationPropertySource(Map.of(property, "false")));

    assertThatThrownBy(() -> binder.bind("ezkey.encryption", Bindable.of(TinkProperties.class)))
        .isInstanceOf(BindException.class)
        .rootCause()
        .hasMessageContaining("#942")
        .hasMessageContaining(property);
  }

  @ParameterizedTest
  @ValueSource(strings = {"ezkey.encryption.enabled", "ezkey.encryption.required"})
  @DisplayName("binding true for a removed switch is accepted as a no-op")
  void bindingTrueIsAccepted(String property) {
    Binder binder = new Binder(new MapConfigurationPropertySource(Map.of(property, "true")));

    assertThat(binder.bind("ezkey.encryption", Bindable.of(TinkProperties.class)).isBound())
        .isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {"isEnabled", "isRequired", "getEnabled", "getRequired"})
  @DisplayName("no getter exposes an encryption on/off state")
  void noOffSwitchGetter(String name) {
    assertThat(Arrays.stream(TinkProperties.class.getMethods()).map(m -> m.getName()))
        .doesNotContain(name);
  }
}
