package com.reprise.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.reprise.apitoken.ApiScope;

class GrantableScopesTest {

  @Test
  void should_excludeSymptomScopes_when_listingAll() {
    // Given / When / Then
    assertThat(GrantableScopes.ALL).hasSize(10);
    assertThat(GrantableScopes.ALL).doesNotContain(ApiScope.SYMPTOMS_READ, ApiScope.SYMPTOMS_WRITE);
  }

  @Test
  void should_sortWireNames_when_listed() {
    // Given
    List<String> names = GrantableScopes.wireNames();

    // When / Then
    assertThat(names).hasSize(10).isSorted();
    assertThat(new ArrayList<>(names)).doesNotContain("symptoms:read", "symptoms:write");
  }

  @Test
  void should_keepGrantableAndReportSymptoms_when_parsing() {
    // Given / When
    GrantableScopes.Requested requested =
        GrantableScopes.parse("sessions:read symptoms:read offline_access bogus exercises:read");

    // Then
    assertThat(requested.grantable())
        .containsExactlyInAnyOrder(ApiScope.SESSIONS_READ, ApiScope.EXERCISES_READ);
    assertThat(requested.unavailable()).containsExactly("symptoms:read");
  }

  @Test
  void should_returnEmpty_when_scopeAbsentOrBlank() {
    // Given / When / Then
    for (String param : new String[] {null, "  "}) {
      GrantableScopes.Requested requested = GrantableScopes.parse(param);
      assertThat(requested.grantable()).isEmpty();
      assertThat(requested.unavailable()).isEmpty();
    }
  }
}
