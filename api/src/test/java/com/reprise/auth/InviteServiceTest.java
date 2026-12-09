package com.reprise.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.auth.dto.request.CreateInviteRequest;
import com.reprise.auth.dto.response.InviteSummaryResponse;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.BusinessRuleException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.security.AuthProperties;
import com.reprise.user.UserRepository;

@ExtendWith(MockitoExtension.class)
class InviteServiceTest {

  private static final Instant NOW = Instant.parse("2026-08-11T09:00:00Z");

  /** Bound by AuthProperties; nothing in this class reads it. */
  private static final String RESET_URL = "https://app.reprise.io/reset-password";

  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  @Mock private InviteRepository inviteRepository;
  @Mock private UserRepository userRepository;

  private InviteService serviceWithBootstrap(String bootstrapCode) {
    AuthProperties properties =
        new AuthProperties(
            bootstrapCode,
            Duration.ofMinutes(30),
            RESET_URL,
            5,
            Duration.ofMinutes(15),
            20,
            Duration.ofMinutes(15),
            5,
            Duration.ofMinutes(15),
            Duration.ofDays(30),
            Duration.ofDays(7));
    return new InviteService(inviteRepository, userRepository, properties, CLOCK);
  }

  private Invite openInvite(String rawCode, String boundEmail, Instant expiresAt) {
    Invite invite = new Invite();
    invite.setId(UuidV7.generate());
    invite.setCodeHash(TokenHasher.sha256Hex(rawCode));
    invite.setCreatedBy(UuidV7.generate());
    invite.setEmail(boundEmail);
    invite.setExpiresAt(expiresAt);
    return invite;
  }

  @Test
  void should_acceptTheBootstrapCode_when_noUserExistsYet() {
    // given
    given(userRepository.existsBy()).willReturn(false);

    // when / then
    assertThat(serviceWithBootstrap("first-admin").isBootstrapCode("first-admin")).isTrue();
  }

  @Test
  void should_refuseTheBootstrapCode_when_anAccountAlreadyExists() {
    // given: the code disables itself permanently once the system has an owner
    given(userRepository.existsBy()).willReturn(true);

    // when / then
    assertThat(serviceWithBootstrap("first-admin").isBootstrapCode("first-admin")).isFalse();
  }

  @Test
  void should_refuseTheBootstrapCode_when_aDifferentCodeIsPresented() {
    // given / when / then: an empty users table is a precondition, not the whole check — the
    // configured value is still one specific secret and nothing else opens the system
    assertThat(serviceWithBootstrap("first-admin").isBootstrapCode("not-the-code")).isFalse();
  }

  @Test
  void should_refuseTheBootstrapCode_when_noneIsConfigured() {
    // given / when / then: an unset property must never mean "any code works"
    assertThat(serviceWithBootstrap(null).isBootstrapCode("anything")).isFalse();
    assertThat(serviceWithBootstrap("").isBootstrapCode("")).isFalse();
  }

  @Test
  void should_returnTheInvite_when_codeIsOpenAndUnbound() {
    // given
    Invite invite = openInvite("code-1", null, NOW.plus(Duration.ofDays(7)));
    given(inviteRepository.findByCodeHash(TokenHasher.sha256Hex("code-1")))
        .willReturn(Optional.of(invite));

    // when / then
    assertThat(serviceWithBootstrap(null).requireOpenInvite("code-1", "anyone@example.com"))
        .isSameAs(invite);
  }

  @Test
  void should_rejectInvite_when_codeIsUnknown() {
    // given
    given(inviteRepository.findByCodeHash(any())).willReturn(Optional.empty());

    // when / then
    assertThatThrownBy(
            () -> serviceWithBootstrap(null).requireOpenInvite("nope", "someone@example.com"))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_rejectInvite_when_itHasExpired() {
    // given: expired one second ago
    Invite invite = openInvite("code-2", null, NOW.minusSeconds(1));
    given(inviteRepository.findByCodeHash(TokenHasher.sha256Hex("code-2")))
        .willReturn(Optional.of(invite));

    // when / then
    assertThatThrownBy(
            () -> serviceWithBootstrap(null).requireOpenInvite("code-2", "someone@example.com"))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_rejectInvite_when_itWasAlreadyAccepted() {
    // given
    Invite invite = openInvite("code-3", null, NOW.plus(Duration.ofDays(7)));
    invite.setAcceptedAt(NOW.minusSeconds(60));
    invite.setAcceptedBy(UuidV7.generate());
    given(inviteRepository.findByCodeHash(TokenHasher.sha256Hex("code-3")))
        .willReturn(Optional.of(invite));

    // when / then: an invite is a single seat, not a shared password
    assertThatThrownBy(
            () -> serviceWithBootstrap(null).requireOpenInvite("code-3", "someone@example.com"))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_rejectInvite_when_boundToADifferentAddress() {
    // given
    Invite invite = openInvite("code-4", "intended@example.com", NOW.plus(Duration.ofDays(7)));
    given(inviteRepository.findByCodeHash(TokenHasher.sha256Hex("code-4")))
        .willReturn(Optional.of(invite));

    // when / then
    assertThatThrownBy(
            () ->
                serviceWithBootstrap(null).requireOpenInvite("code-4", "someone.else@example.com"))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_answerIdentically_when_theInviteIsUnknownExpiredOrSpent() {
    // given: the three ways an invite can be unusable, all reached through the same call
    Invite expired = openInvite("expired", null, NOW.minusSeconds(1));
    Invite spent = openInvite("spent", null, null);
    spent.setAcceptedAt(NOW.minusSeconds(1));
    spent.setAcceptedBy(UuidV7.generate());
    given(inviteRepository.findByCodeHash(TokenHasher.sha256Hex("unknown")))
        .willReturn(Optional.empty());
    given(inviteRepository.findByCodeHash(TokenHasher.sha256Hex("expired")))
        .willReturn(Optional.of(expired));
    given(inviteRepository.findByCodeHash(TokenHasher.sha256Hex("spent")))
        .willReturn(Optional.of(spent));
    InviteService service = serviceWithBootstrap(null);

    // when
    String unknownMessage = messageFrom(service, "unknown");
    String expiredMessage = messageFrom(service, "expired");
    String spentMessage = messageFrom(service, "spent");

    // then: a caller must not be able to tell a wrong code from a used one, or it becomes an
    // oracle for probing which invite codes exist
    assertThat(unknownMessage).isEqualTo(expiredMessage).isEqualTo(spentMessage);
  }

  private String messageFrom(InviteService service, String rawCode) {
    try {
      service.requireOpenInvite(rawCode, "someone@example.com");
      throw new AssertionError("expected " + rawCode + " to be refused");
    } catch (UnauthenticatedException e) {
      return e.getMessage();
    }
  }

  @Test
  void should_acceptInvite_when_boundAddressMatchesIgnoringCase() {
    // given: the column is citext, so the comparison in Java must agree with the database
    Invite invite = openInvite("code-5", "Intended@Example.com", NOW.plus(Duration.ofDays(7)));
    given(inviteRepository.findByCodeHash(TokenHasher.sha256Hex("code-5")))
        .willReturn(Optional.of(invite));

    // when / then
    assertThat(serviceWithBootstrap(null).requireOpenInvite("code-5", "intended@example.com"))
        .isSameAs(invite);
  }

  @Test
  void should_acceptInvite_when_itHasNoExpiry() {
    // given: expires_at is nullable and null means "does not expire"
    Invite invite = openInvite("code-6", null, null);
    given(inviteRepository.findByCodeHash(TokenHasher.sha256Hex("code-6")))
        .willReturn(Optional.of(invite));

    // when / then
    assertThat(serviceWithBootstrap(null).requireOpenInvite("code-6", "someone@example.com"))
        .isSameAs(invite);
  }

  @Test
  void should_storeOnlyTheDigest_when_inviteIsIssued() {
    // given
    UUID admin = UuidV7.generate();
    given(inviteRepository.save(any(Invite.class))).willAnswer(call -> call.getArgument(0));

    // when
    var response = serviceWithBootstrap(null).issue(admin, new CreateInviteRequest(null, 14));

    // then: the caller receives the raw code exactly once, and it is not what was saved
    assertThat(response.code()).isNotBlank();
    var saved = ArgumentCaptor.forClass(Invite.class);
    verify(inviteRepository).save(saved.capture());
    assertThat(saved.getValue().getCodeHash()).isEqualTo(TokenHasher.sha256Hex(response.code()));
    assertThat(saved.getValue().getCodeHash()).isNotEqualTo(response.code());
    assertThat(saved.getValue().getExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(14)));
  }

  @Test
  void should_recordTheIssuerAndTheBinding_when_theInviteNamesAnAddress() {
    // given
    UUID admin = UuidV7.generate();
    given(inviteRepository.save(any(Invite.class))).willAnswer(call -> call.getArgument(0));

    // when
    var response =
        serviceWithBootstrap(null).issue(admin, new CreateInviteRequest("Invited@Example.com", 7));

    // then: created_by is a NOT NULL foreign key and the binding has to survive into the response
    var saved = ArgumentCaptor.forClass(Invite.class);
    verify(inviteRepository).save(saved.capture());
    assertThat(saved.getValue().getCreatedBy()).isEqualTo(admin);
    assertThat(saved.getValue().getEmail()).isEqualTo("Invited@Example.com");
    assertThat(saved.getValue().getId()).isNotNull();
    assertThat(response.id()).isEqualTo(saved.getValue().getId());
    assertThat(response.email()).isEqualTo("Invited@Example.com");
  }

  @Test
  void should_issueADifferentCode_when_calledTwice() {
    // given
    given(inviteRepository.save(any(Invite.class))).willAnswer(call -> call.getArgument(0));
    InviteService service = serviceWithBootstrap(null);
    UUID admin = UuidV7.generate();

    // when
    var first = service.issue(admin, new CreateInviteRequest(null, 1));
    var second = service.issue(admin, new CreateInviteRequest(null, 1));

    // then: one seat per invite depends on the codes being unrelated
    assertThat(first.code()).isNotEqualTo(second.code());
  }

  @Test
  void should_markAcceptedExactlyOnce_when_inviteIsRedeemed() {
    // given
    Invite invite = openInvite("code-7", null, null);
    UUID userId = UuidV7.generate();
    given(inviteRepository.markAccepted(invite.getId(), userId, NOW)).willReturn(1);

    // when
    serviceWithBootstrap(null).markAccepted(invite, userId);

    // then
    assertThat(invite.getAcceptedAt()).isEqualTo(NOW);
    assertThat(invite.getAcceptedBy()).isEqualTo(userId);
    verify(inviteRepository, never()).delete(any());
  }

  @Test
  void should_refuseAcceptance_when_theSeatIsNoLongerOpen() {
    // given: the conditional update matched nothing, which is every way the seat can have
    // gone since it was checked — taken by a concurrent registration, or revoked
    Invite invite = openInvite("code-12", null, null);
    given(inviteRepository.markAccepted(any(), any(), any())).willReturn(0);

    // when / then: the same refusal as an unknown code, and no half-consumed state left behind
    assertThatThrownBy(() -> serviceWithBootstrap(null).markAccepted(invite, UuidV7.generate()))
        .isInstanceOf(UnauthenticatedException.class)
        .hasMessage(InviteService.REFUSAL);
    assertThat(invite.getAcceptedAt()).isNull();
  }

  @Test
  void should_rejectInvite_when_theInviteIsBoundAndNoEmailIsGiven() {
    // given
    Invite invite = openInvite("code-13", "intended@example.com", null);
    given(inviteRepository.findByCodeHash(TokenHasher.sha256Hex("code-13")))
        .willReturn(Optional.of(invite));

    // when / then: a null address must be refused, not thrown on. A NullPointerException here
    // becomes a 500 while every other bad code answers 401 — which is itself the distinction
    // the refusal is written to avoid.
    assertThatThrownBy(() -> serviceWithBootstrap(null).requireOpenInvite("code-13", null))
        .isInstanceOf(UnauthenticatedException.class)
        .hasMessage(InviteService.REFUSAL);
  }

  @Test
  void should_takeTheBootstrapLockBeforeReadingTheTable_when_theCodeMatches() {
    // given
    given(userRepository.existsBy()).willReturn(false);

    // when
    serviceWithBootstrap("first-admin").isBootstrapCode("first-admin");

    // then: "no account exists yet" is a check whose act is creating an administrator. Read
    // first and lock afterwards and two racers both read an empty table, so both are admitted.
    InOrder inOrder = inOrder(userRepository);
    inOrder.verify(userRepository).lockBootstrap();
    inOrder.verify(userRepository).existsBy();
  }

  @Test
  void should_notTakeTheBootstrapLock_when_aDifferentCodeIsPresented() {
    // given / when: the path every ordinary registration takes
    serviceWithBootstrap("first-admin").isBootstrapCode("rpi_ordinary");

    // then: serialising every registration behind a gate that is already shut would be a
    // lock held for nothing
    verify(userRepository, never()).lockBootstrap();
  }

  @Test
  void should_listNewestFirstWithoutTheCode_when_invitesAreSummarised() {
    // given
    Invite spent = openInvite("code-8", "taken@example.com", null);
    spent.setAcceptedAt(NOW.minusSeconds(30));
    spent.setAcceptedBy(UuidV7.generate());
    Invite open = openInvite("code-9", null, NOW.plus(Duration.ofDays(3)));
    given(inviteRepository.findAllByOrderByCreatedAtDesc()).willReturn(List.of(spent, open));

    // when
    List<InviteSummaryResponse> summaries = serviceWithBootstrap(null).list();

    // then: the listing carries state, never the credential
    assertThat(summaries)
        .extracting(InviteSummaryResponse::id)
        .containsExactly(spent.getId(), open.getId());
    assertThat(summaries.get(0).email()).isEqualTo("taken@example.com");
    assertThat(summaries.get(0).acceptedAt()).isEqualTo(NOW.minusSeconds(30));
    assertThat(summaries.get(1).expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(3)));
    assertThat(summaries.get(1).acceptedAt()).isNull();
    assertThat(summaries.toString())
        .doesNotContain(spent.getCodeHash())
        .doesNotContain(open.getCodeHash());
  }

  @Test
  void should_deleteTheInvite_when_itIsStillOpen() {
    // given
    Invite invite = openInvite("code-10", null, null);
    given(inviteRepository.findById(invite.getId())).willReturn(Optional.of(invite));

    // when
    serviceWithBootstrap(null).revoke(invite.getId());

    // then
    verify(inviteRepository).delete(invite);
  }

  @Test
  void should_refuseRevocation_when_theInviteWasAlreadyAccepted() {
    // given
    Invite invite = openInvite("code-11", null, null);
    invite.setAcceptedAt(NOW.minusSeconds(1));
    invite.setAcceptedBy(UuidV7.generate());
    given(inviteRepository.findById(invite.getId())).willReturn(Optional.of(invite));

    // when / then: an accepted invite records who was let in, and that record has to survive
    assertThatThrownBy(() -> serviceWithBootstrap(null).revoke(invite.getId()))
        .isInstanceOf(BusinessRuleException.class);
    verify(inviteRepository, never()).delete(any());
  }

  @Test
  void should_refuseRevocation_when_noSuchInviteExists() {
    // given
    UUID id = UuidV7.generate();
    given(inviteRepository.findById(id)).willReturn(Optional.empty());

    // when / then
    assertThatThrownBy(() -> serviceWithBootstrap(null).revoke(id))
        .isInstanceOf(ResourceNotFoundException.class);
  }
}
