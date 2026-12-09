package com.reprise.auth;

import java.time.Clock;
import java.time.Instant;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

import com.reprise.apitoken.ApiTokenRevoker;
import com.reprise.auth.dto.request.ForgotPasswordRequest;
import com.reprise.auth.dto.request.ResetPasswordRequest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.oauth.OAuthGrantRevoker;
import com.reprise.security.AuthProperties;
import com.reprise.user.CredentialsChangeRecorder;
import com.reprise.user.User;
import com.reprise.user.UserRepository;

import lombok.RequiredArgsConstructor;

/**
 * Forgotten-password recovery. Separate from {@link AuthService}: a different job, different
 * collaborators, and folding it in would give that class a second reason to change.
 *
 * <p>The type is package-private while its transactional methods are public, for the reason {@code
 * InviteService} records: Spring computes no transaction attribute for a non-public method, so a
 * package-private {@code @Transactional} would silently run with no transaction at all.
 */
@Service
@RequiredArgsConstructor
class PasswordResetService {

  private static final String SUBJECT = "Reset your Reprise password";

  /**
   * The single answer to an unknown token, an expired one and a spent one. Which of the three it
   * was is exactly what whoever guessed the value must not learn.
   */
  private static final String INVALID = "This reset link is no longer valid";

  private final UserRepository userRepository;
  private final PasswordResetTokenRepository resetTokenRepository;
  private final RefreshTokenRepository refreshTokenRepository;
  private final PasswordEncoder passwordEncoder;
  private final CredentialsChangeRecorder credentialsChangeRecorder;
  private final ApplicationEventPublisher events;
  private final AuthProperties properties;
  private final Clock clock;
  private final ApiTokenRevoker apiTokenRevoker;
  private final OAuthGrantRevoker oauthGrantRevoker;

  /**
   * Always succeeds, whether or not the address is known. Reporting "no such account" would turn
   * this endpoint into a membership oracle for a small, identifiable group of people.
   *
   * <p>The response time must not answer it either, which is why the mail send is dispatched off
   * the request thread by {@code SmtpEmailSender}: an SMTP round trip is hundreds of milliseconds
   * next to the microseconds an unknown address costs, and one request would be enough to tell them
   * apart. What is left is one INSERT, under the noise floor of the request itself, so seeing it at
   * all takes repeated sampling of the same address.
   *
   * <p>What bounds that sampling is the <em>per-account</em> counter, not the per-client one.
   * {@code AuthController.forgotPassword} consults both budgets before this method is entered, and
   * the account budget is keyed on the submitted address itself, so one address can be probed at
   * most {@code app.auth.account-attempts} times per window — twenty per fifteen minutes today —
   * however many client addresses the attacker holds. Buying more IPs raises how much of that
   * shared budget they can reach, not the budget. This paragraph used to say the opposite, that
   * sampling cost only a supply of client IPs because the limiter counted per IP and not per
   * address; the per-account counter was added after it was written and it was never revisited.
   *
   * <p>The oracle is narrowed rather than closed, and that is the accepted position: the timing
   * difference is still real, and twenty samples a window is not nothing against a user base of
   * single digits. It is the cost {@code AuthRateLimiter.checkAccount}'s residual note compares
   * itself against, so the two rationales now agree.
   */
  @Transactional
  public void requestReset(ForgotPasswordRequest request) {
    // findByEmail casts the parameter to citext, so "Ada@Example.com" finds the account stored as
    // "ada@example.com"; a derived query would silently miss it and answer 204 to its owner.
    userRepository.findByEmail(request.email()).ifPresent(this::issueToken);
  }

  private void issueToken(User user) {
    String raw = TokenHasher.newRawToken();
    PasswordResetToken token = new PasswordResetToken();
    token.setId(UuidV7.generate());
    token.setUserId(user.getId());
    token.setTokenHash(TokenHasher.sha256Hex(raw));
    token.setExpiresAt(clock.instant().plus(properties.passwordResetTtl()));
    resetTokenRepository.save(token);
    // The raw token exists in this method and in the message it composes, nowhere else: the row
    // holds only its digest, so a copy of the database cannot be redeemed, and nothing logs it.
    //
    // Published rather than sent. This runs inside a transaction, and a message handed to the
    // mail port here leaves whether or not the row it names survives the commit — so a rollback
    // mailed somebody a link that was never valid, which they cannot tell from a link they were
    // too slow with, because both are refused in the same words on purpose. PasswordResetMailer
    // holds it until the commit; the composition stays here, because the raw token does.
    events.publishEvent(
        new PasswordResetMailEvent(
            user.getEmail(),
            SUBJECT,
            "Open this link to choose a new password. It expires in "
                + properties.passwordResetTtl().toMinutes()
                + " minutes and can be used once.\n\n"
                + resetLink(raw)));
  }

  /**
   * Built rather than concatenated. {@code app.auth.reset-url} is guarded only as an absolute
   * http(s) URL, so a reset page that carries a parameter of its own is a value this application
   * accepts — and {@code url + "?token=" + raw} turns one into {@code ...?lang=en?token=…}, a
   * single parameter whose value ends in the token and a page that receives no token at all.
   * Nothing reports that: the mail is sent, the row is written, and the owner simply cannot get
   * back in.
   *
   * <p>{@code build().toUriString()} and not the builder's own {@code toUriString()}, which encodes
   * what it is given. There is nothing here to encode — {@link TokenHasher#newRawToken} returns
   * base64url (RFC 4648 §5), whose alphabet is unreserved in RFC 3986 — while re-encoding the
   * configured URL would turn an escape it already carries into a double escape, sending the owner
   * somewhere else. Both halves have a test.
   *
   * <p>One behaviour did change with the switch, and it is pinned rather than left to be found: a
   * URI orders its query before its fragment, so a fragment-carrying {@code APP_RESET_URL} now
   * emits {@code .../?token=…#/reset-password} where concatenation emitted {@code
   * ...#/reset-password?token=…}. Every reset-url this repository ships is path-shaped — the {@code
   * application.yml} default and the production example in {@code
   * docs/reprise-environment-config.md} — so no configuration here is affected. It is a constraint
   * on whatever client is eventually written to read the link: the token is in the query, and a
   * page that looked for it in the fragment would find nothing. Hence a sentence beside {@code
   * APP_RESET_URL} in that document, and a test here.
   *
   * <p>That the value can be parsed at all is guaranteed at bind time by {@code
   * AuthProperties.resetUrl}'s {@code @ParseableUrl}: this method runs per request and only for an
   * address that has an account, so throwing here would answer 500 to a member and 204 to a
   * stranger.
   */
  private String resetLink(String rawToken) {
    return UriComponentsBuilder.fromUriString(properties.resetUrl())
        .queryParam("token", rawToken)
        .build()
        .toUriString();
  }

  /**
   * Spends the token and ends every session the account has — the refresh tokens by sweeping them,
   * and the access token whoever holds the account is using right now by stamping {@code
   * users.credentials_changed_at}, which every access token carries as a claim and the JWT filter
   * checks. A sweep cannot reach an access token: nothing consults a table for a signed JWT.
   *
   * <p>The sweep runs under {@link RefreshTokenRepository#lockUser}, taken before anything is
   * written. Without it a rotation in flight commits a successor after the sweep's single snapshot
   * was taken and one session survives the password change — which is the one thing recovery exists
   * to prevent.
   *
   * <p>Single use is enforced by {@link PasswordResetTokenRepository#markUsed}, not by the read
   * above it: the read is an early refusal for the ordinary case of a link followed twice, and the
   * conditional update is the decision. Two requests presenting the same live link both pass the
   * read — the second one before the first has committed — and the loser's password would silently
   * replace the winner's.
   *
   * <p>A login already in flight is covered too, but not by anything written here. It reads the old
   * hash without locking the row and spends roughly 200 ms verifying it, so it can reach its insert
   * after this transaction has committed and swept; {@code AuthService.login} closes that by taking
   * the same lock after the verification and refusing if the stored hash has moved under it. That
   * re-read is worth something only while every transaction that changes an existing hash keeps
   * taking the lock before its first write, as this one does: it is what lets a login holding the
   * lock conclude that no change is <em>in flight</em>, rather than merely that none has committed
   * yet. {@link RefreshTokenRepository#lockUser} enumerates who that binds and who is excepted —
   * there are two of each, and one of the exceptions holds only because {@code User} is
   * {@code @DynamicUpdate}.
   */
  @Transactional
  public void reset(ResetPasswordRequest request) {
    Instant now = clock.instant();
    PasswordResetToken token =
        resetTokenRepository
            .findByTokenHash(TokenHasher.sha256Hex(request.token()))
            .orElseThrow(() -> new UnauthenticatedException(INVALID));
    if (token.getUsedAt() != null || !token.getExpiresAt().isAfter(now)) {
      throw new UnauthenticatedException(INVALID);
    }
    // Keyed by the user, and taken before anything is written — that ordering is load-bearing
    // twice over. It is what makes the sweep's snapshot later than any rotation in flight, and it
    // is also what keeps a blocked reset holding no row locks, which is the only thing standing
    // between this and a deadlock across the two lock kinds: see lockUser. Moving this line below
    // a write breaks both — including below the spend two lines down, which is a write.
    refreshTokenRepository.lockUser(token.getUserId());

    // Spending the offer is the decision, not the check above: two requests presenting the same
    // live link both pass that check — the second reads used_at before the first has committed
    // it — and both would set a password, the loser's silently replacing the winner's. The
    // conditional update lets exactly one of them through, and a zero return is refused in the
    // same words as an unknown link, so nothing here tells the two apart.
    if (resetTokenRepository.markUsed(token.getId(), now) == 0) {
      throw new UnauthenticatedException(INVALID);
    }
    // That statement bypasses the persistence context, so the loaded copy is brought level with
    // the row by hand rather than left claiming this offer is still open — the same treatment
    // RefreshRotationService.refresh gives a spent generation, and for the same reason.
    token.setUsedAt(now);

    User user =
        userRepository
            .findById(token.getUserId())
            .orElseThrow(() -> new UnauthenticatedException(INVALID));
    user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
    // Stamped with the hash and never without it: an access token the thief is holding is checked
    // against this column, and the sweep below cannot reach one — nothing consults a table for a
    // signed JWT. Both columns move together, so no state exists in which the credential is new
    // and the tokens minted against the old one still pass.
    credentialsChangeRecorder.recordChange(user, now);
    userRepository.save(user);
    // Recovery is what someone does when they fear their account is taken: end every session.
    refreshTokenRepository.revokeAllForUser(user.getId(), now);
    apiTokenRevoker.revokeAll(user.getId());
    oauthGrantRevoker.revokeAll(user.getId());
  }
}
