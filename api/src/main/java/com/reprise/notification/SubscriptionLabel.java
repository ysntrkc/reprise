package com.reprise.notification;

import java.util.regex.Pattern;

final class SubscriptionLabel {

  private static final Pattern EDGE = Pattern.compile("Edg(?:A|iOS|e)?/");
  private static final Pattern OPERA = Pattern.compile("(?:OPR|Opera|OPiOS)/");
  private static final Pattern CHROME = Pattern.compile("(?:Chrome|CriOS)/");
  private static final Pattern FIREFOX = Pattern.compile("(?:Firefox|FxiOS)/");

  private SubscriptionLabel() {}

  static String fromUserAgent(String userAgent) {
    if (userAgent == null || userAgent.isBlank()) {
      return "Browser";
    }
    String browser = browser(userAgent);
    String platform = platform(userAgent);
    if (browser.isEmpty()) {
      return platform.isEmpty() ? "Browser" : platform;
    }
    return platform.isEmpty() ? browser : browser + " · " + platform;
  }

  private static String browser(String userAgent) {
    if (EDGE.matcher(userAgent).find()) return "Edge";
    if (userAgent.contains("SamsungBrowser/")) return "Samsung Internet";
    if (OPERA.matcher(userAgent).find()) return "Opera";
    if (FIREFOX.matcher(userAgent).find()) return "Firefox";
    if (CHROME.matcher(userAgent).find()) return "Chrome";
    if (userAgent.contains("Safari/")) return "Safari";
    return "";
  }

  private static String platform(String userAgent) {
    if (userAgent.contains("iPad")) return "iPad";
    if (userAgent.contains("iPhone")) return "iPhone";
    if (userAgent.contains("Android")) return "Android";
    if (userAgent.contains("Windows")) return "Windows";
    if (userAgent.contains("Macintosh") || userAgent.contains("Mac OS X")) return "macOS";
    if (userAgent.contains("Linux")) return "Linux";
    return "";
  }
}
