package com.reprise.auth;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.reprise.auth.dto.request.CreateInviteRequest;
import com.reprise.auth.dto.response.InviteResponse;
import com.reprise.auth.dto.response.InviteSummaryResponse;
import com.reprise.security.CurrentUser;

import lombok.RequiredArgsConstructor;

/**
 * Administration of the invite-only boundary. There is no authorisation check in this class: {@code
 * SecurityConfig} restricts {@code /api/v1/invites/**} to {@code ADMIN}, so a caller without that
 * role never reaches a handler here — one rule in one place, rather than a second copy per method
 * that somebody can forget to write.
 */
@RestController
@RequestMapping("/api/v1/invites")
@RequiredArgsConstructor
class InviteController {

  private final InviteService inviteService;

  /**
   * The one response in which the raw code exists. It is stored as a digest and cannot be recovered
   * afterwards, so an administrator who loses it issues another invitation rather than looking this
   * one up.
   *
   * <p>Through {@link CurrentUser#require} rather than dereferenced: the argument resolver answers
   * null for a principal of another type, so this was a 500 for a caller the chain had admitted.
   */
  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  InviteResponse create(
      @AuthenticationPrincipal CurrentUser currentUser,
      @Valid @RequestBody CreateInviteRequest request) {
    return inviteService.issue(CurrentUser.require(currentUser).userId(), request);
  }

  /** Summaries only: state, never the credential. Unpaged — see {@link InviteRepository}. */
  @GetMapping
  List<InviteSummaryResponse> list() {
    return inviteService.list();
  }

  @DeleteMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void revoke(@PathVariable UUID id) {
    inviteService.revoke(id);
  }
}
