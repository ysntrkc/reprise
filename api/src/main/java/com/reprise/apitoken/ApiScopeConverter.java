package com.reprise.apitoken;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * JPA attribute converter for {@link ApiScope} that serialises each scope to its wire string
 * allowed by {@code chk_api_token_scopes_scope} ({@code V7__create_api_tokens.sql}, widened by
 * {@code V23__add_places_read_scope.sql}).
 *
 * <p>A converter is required rather than {@code @Enumerated(EnumType.STRING)} because standard JPA
 * string enum mapping would write the Java enum constant name (e.g. {@code SESSIONS_READ}),
 * violating the {@code chk_api_token_scopes_scope} check constraint which accepts only lowercase
 * colon-delimited wire names (e.g. {@code sessions:read}).
 */
@Converter(autoApply = true)
class ApiScopeConverter implements AttributeConverter<ApiScope, String> {

  @Override
  public String convertToDatabaseColumn(ApiScope scope) {
    return scope == null ? null : scope.wire();
  }

  @Override
  public ApiScope convertToEntityAttribute(String wire) {
    return wire == null ? null : ApiScope.fromWire(wire);
  }
}
