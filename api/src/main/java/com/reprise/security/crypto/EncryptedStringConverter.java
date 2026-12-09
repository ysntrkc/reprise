package com.reprise.security.crypto;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

@Component
@Converter(autoApply = false)
@RequiredArgsConstructor
public class EncryptedStringConverter implements AttributeConverter<String, byte[]> {

  private final FieldCipher cipher;

  @Override
  public byte[] convertToDatabaseColumn(String attribute) {
    return cipher.encrypt(attribute);
  }

  @Override
  public String convertToEntityAttribute(byte[] databaseValue) {
    return cipher.decrypt(databaseValue);
  }
}
