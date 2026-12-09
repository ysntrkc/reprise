package com.reprise;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/**
 * {@code UserDetailsServiceAutoConfiguration} is excluded because nothing here implements {@code
 * UserDetailsService}: {@code AuthService} verifies a password directly against the stored hash,
 * and the filter chain authenticates by JWT or API token. Left alone, that auto-configuration sees
 * the absence and helpfully supplies an {@code InMemoryUserDetailsManager} holding a user named
 * {@code user} with a random password, which it prints at WARN on every start.
 *
 * <p>{@code SecurityConfig} declares neither {@code formLogin} nor {@code httpBasic}, so that
 * account has no way in and this is not a live credential. It is removed anyway on two grounds: an
 * unreachable default account is still surface, kept alive only by nobody adding {@code httpBasic}
 * later; and the warning printed on every context start — every run of the application and every
 * one of the integration-test contexts — is the kind of expected noise that teaches a reader to
 * skim past warnings, which is how a real one gets missed.
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@ConfigurationPropertiesScan
public class RepriseApplication {

  public static void main(String[] args) {
    SpringApplication.run(RepriseApplication.class, args);
  }
}
