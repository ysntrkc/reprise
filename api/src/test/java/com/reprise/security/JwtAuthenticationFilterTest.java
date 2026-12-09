package com.reprise.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

class JwtAuthenticationFilterTest {

  private final JwtService jwtService = mock(JwtService.class);
  private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService);
  private final MockHttpServletRequest request = new MockHttpServletRequest();
  private final MockHttpServletResponse response = new MockHttpServletResponse();
  private final MockFilterChain chain = new MockFilterChain();

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void should_skipParsing_when_theBearerValueStartsWithRpr() throws Exception {
    // given
    request.addHeader("Authorization", "Bearer rpr_live_secret");

    // when
    filter.doFilter(request, response, chain);

    // then
    verifyNoInteractions(jwtService);
    assertThat(chain.getRequest()).isSameAs(request);
    assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
  }

  @Test
  void should_notOverwrite_when_anAuthenticationIsAlreadyPresent() throws Exception {
    // given
    Authentication existing = new UsernamePasswordAuthenticationToken("existing", null, Set.of());
    SecurityContextHolder.getContext().setAuthentication(existing);
    request.addHeader("Authorization", "Bearer jwt.value");

    // when
    filter.doFilter(request, response, chain);

    // then
    assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(existing);
    verifyNoInteractions(jwtService);
  }
}
