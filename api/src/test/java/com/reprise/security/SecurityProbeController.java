package com.reprise.security;

import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Test-only. Gives the security chain something authenticated to protect. */
@RestController
@RequestMapping("/api/v1/probe")
class SecurityProbeController {

  @GetMapping("/whoami")
  UUID whoami(@AuthenticationPrincipal CurrentUser currentUser) {
    return currentUser.userId();
  }
}
