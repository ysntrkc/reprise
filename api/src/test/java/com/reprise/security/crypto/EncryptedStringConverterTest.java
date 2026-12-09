package com.reprise.security.crypto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

class EncryptedStringConverterTest {

  @Configuration(proxyBeanMethods = false)
  @ComponentScan(basePackageClasses = EncryptedStringConverter.class)
  @EnableConfigurationProperties(EncryptionProperties.class)
  static class ConverterContext {}

  @Test
  void should_receiveTheSpringCipher_when_theConverterBeanIsCreated() {
    // Given
    ApplicationContextRunner runner =
        new ApplicationContextRunner()
            .withUserConfiguration(ConverterContext.class)
            .withPropertyValues(
                "app.encryption.active-key-id=1",
                "app.encryption.keys.1=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");

    // When / Then
    runner.run(
        context -> {
          assertThat(context).hasNotFailed();
          EncryptedStringConverter converter = context.getBean(EncryptedStringConverter.class);
          byte[] stored = converter.convertToDatabaseColumn("private knee note");
          assertThat(converter.convertToEntityAttribute(stored)).isEqualTo("private knee note");
          assertThat(converter.convertToDatabaseColumn(null)).isNull();
          assertThat(converter.convertToEntityAttribute(null)).isNull();
        });
  }
}
