package com.reprise.oauth;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.reprise.oauth.dto.GrantResponse;
import com.reprise.security.CurrentUser;

import lombok.RequiredArgsConstructor;

/** Settings routes for connected assistants. JWT only: the route table denies OAuth tokens. */
@RestController
@RequestMapping("/api/v1/oauth/grants")
@RequiredArgsConstructor
class GrantController {

  private final GrantService service;

  @GetMapping
  List<GrantResponse> list(@AuthenticationPrincipal CurrentUser currentUser) {
    return service.list(CurrentUser.require(currentUser).userId());
  }

  @DeleteMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void revoke(@AuthenticationPrincipal CurrentUser currentUser, @PathVariable UUID id) {
    service.revoke(CurrentUser.require(currentUser).userId(), id);
  }
}
