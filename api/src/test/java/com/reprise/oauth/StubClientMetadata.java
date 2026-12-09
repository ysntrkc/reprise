package com.reprise.oauth;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import tools.jackson.databind.ObjectMapper;

/**
 * Replaces the HTTP fetcher in integration tests with the three real client documents. Import with
 * {@code @Import(StubClientMetadata.class)}. {@link #CALLS} counts fetches; add a URL to {@link
 * #FAILING} to make that document unreadable.
 */
@TestConfiguration
public class StubClientMetadata {

  public static final String CHATGPT = "https://chatgpt.com/oauth/client.json";
  public static final String CLAUDE = "https://claude.ai/oauth/mcp-oauth-client-metadata";
  public static final String CLAUDE_CODE = "https://claude.ai/oauth/claude-code-client-metadata";

  public static final AtomicInteger CALLS = new AtomicInteger();
  public static final Set<String> FAILING = ConcurrentHashMap.newKeySet();

  private static final Map<String, String> DOCUMENTS =
      Map.of(
          CHATGPT,
          "{\"client_id\":\"https://chatgpt.com/oauth/client.json\",\"client_uri\":\"https://chatgpt.com/\",\"redirect_uris\":[\"https://chatgpt.com/connector_platform_oauth_redirect\"],\"token_endpoint_auth_method\":\"private_key_jwt\",\"token_endpoint_auth_methods_supported\":[\"none\",\"private_key_jwt\"],\"grant_types\":[\"authorization_code\",\"refresh_token\"],\"response_types\":[\"code\"],\"client_name\":\"ChatGPT\"}",
          CLAUDE,
          "{\"client_id\":\"https://claude.ai/oauth/mcp-oauth-client-metadata\",\"client_name\":\"Claude\",\"client_uri\":\"https://claude.ai\",\"redirect_uris\":[\"https://claude.ai/api/mcp/auth_callback\"],\"grant_types\":[\"authorization_code\",\"refresh_token\",\"urn:ietf:params:oauth:grant-type:jwt-bearer\"],\"response_types\":[\"code\"],\"token_endpoint_auth_method\":\"none\"}",
          CLAUDE_CODE,
          "{\"client_id\":\"https://claude.ai/oauth/claude-code-client-metadata\",\"client_name\":\"Claude Code\",\"client_uri\":\"https://claude.ai\",\"redirect_uris\":[\"http://localhost/callback\",\"http://127.0.0.1/callback\"],\"grant_types\":[\"authorization_code\",\"refresh_token\"],\"response_types\":[\"code\"],\"token_endpoint_auth_method\":\"none\"}");

  /**
   * Clears {@link #CALLS} and {@link #FAILING}. These statics outlive a Spring context, so an IT
   * that touches either must call this in both {@code @BeforeEach} and {@code @AfterEach}. If it
   * used {@link #FAILING}, it should also call {@code ClientRegistry#clearCaches()}.
   */
  public static void reset() {
    CALLS.set(0);
    FAILING.clear();
  }

  @Bean
  @Primary
  ClientMetadataFetcher stubClientMetadataFetcher(ObjectMapper mapper) {
    return url -> {
      CALLS.incrementAndGet();
      String json = DOCUMENTS.get(url);
      if (json == null || FAILING.contains(url)) {
        throw new UntrustedClientException("The assistant's client document could not be read");
      }
      return mapper.readValue(json, ClientDocument.class);
    };
  }
}
