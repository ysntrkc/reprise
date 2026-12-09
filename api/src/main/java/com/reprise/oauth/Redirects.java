package com.reprise.oauth;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** Builds the redirect an assistant is sent back to, always carrying {@code iss} (RFC 9207). */
final class Redirects {

  private Redirects() {}

  static String success(String redirectUri, String code, String state, String issuer) {
    char separator = redirectUri.contains("?") ? '&' : '?';
    StringBuilder url = new StringBuilder(redirectUri);
    url.append(separator).append("code=").append(encode(code));
    return finish(url, state, issuer);
  }

  static String error(
      String redirectUri, String error, String description, String state, String issuer) {
    StringBuilder url = new StringBuilder(redirectUri);
    char separator = redirectUri.contains("?") ? '&' : '?';
    url.append(separator).append("error=").append(encode(error));
    if (description != null) {
      url.append("&error_description=").append(encode(description));
    }
    return finish(url, state, issuer);
  }

  private static String finish(StringBuilder url, String state, String issuer) {
    if (state != null) {
      url.append("&state=").append(encode(state));
    }
    return url.append("&iss=").append(encode(issuer)).toString();
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
  }
}
