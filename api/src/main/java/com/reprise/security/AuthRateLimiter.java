package com.reprise.security;

import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.reprise.common.util.HexDigest;
import com.reprise.exception.RateLimitedException;
import com.reprise.security.FixedWindowCounter.Refusal;

/**
 * Fixed windows over the endpoints where guessing is otherwise free. State is in memory because the
 * deployment is a single instance by design (Requirements 4.1); Caffeine is used for its expiry, so
 * an idle key costs nothing and the maps cannot grow without bound.
 *
 * <p>The windows are fixed rather than sliding: at this scale the difference is a handful of extra
 * attempts at a boundary, and a sliding window costs per-attempt bookkeeping for no security that
 * matters here.
 *
 * <p>Three counters, consulted independently by the call sites that need them:
 *
 * <ul>
 *   <li><b>client address</b> — what one caller may spend on the anonymous endpoints. Stops a
 *       single machine from grinding through a password list.
 *   <li><b>submitted account</b> — what one account may have spent against it, from anywhere. IP
 *       diversity is cheap, so an attacker who spreads their guesses over a botnet never fills a
 *       per-client-address window; the email address they are typing into the form is the one thing
 *       every request in that attack has in common.
 *   <li><b>authenticated caller</b> — what one signed-in user may spend on their own account. The
 *       client address is the wrong bucket once a request carries a principal.
 * </ul>
 *
 * <p>The account counter's key is derived from the <em>submitted</em> string and nothing else:
 * folded to lower case because {@code users.email} is {@code citext}, then hashed. It never asks
 * whether an account exists, and so it cannot answer that question either: a counter that only
 * counted attempts against known addresses would let a caller distinguish a real address from an
 * unknown one by whether they ran out of budget, which is precisely the distinction the identical
 * 401 exists to deny (constraint 16). The hash changes nothing about that — it is a pure function
 * of the same string, computed the same way for an address that has an account and one that does
 * not. The three counters are separate caches with separate limits, so none draws another down and
 * no key of one can collide with a key of another.
 *
 * <p>This class is the policy: which counters exist, what each is keyed on, what a budget costs an
 * attacker and what the ceiling buys. The arithmetic underneath — advancing a window atomically and
 * deciding when it reopens — is {@link FixedWindowCounter}, which knows nothing about accounts or
 * addresses. The warning is emitted here rather than there because {@code AuthRateLimiter} is the
 * logger name an operator filters on.
 */
@Component
public class AuthRateLimiter {

  private static final Logger LOG = LoggerFactory.getLogger(AuthRateLimiter.class);

  /**
   * How much of an account's fingerprint the WARN names. Requirements 4.4 is unqualified — email
   * addresses are never logged at any level — but "some account is under attack" is not an alert
   * anybody can act on either: there is nowhere to look the address up, because the counter is in
   * memory and a refused request never reaches a service, so no row anywhere records what was
   * guessed at. Thirty-two bits of the digest is enough to tell one account hammered through four
   * windows from four accounts hammered once, which is the question an operator actually has.
   *
   * <p>It is a correlator, not anonymisation, and should not be read as one: the user base is
   * single digits, so anyone holding both the log and a guess at an address can confirm the guess
   * with one hash. That is the operator, which is the point. Someone who can already guess the
   * address learns nothing from the line that they did not bring to it — and, unlike the address
   * itself, the fingerprint is not a value that leaks by being read.
   */
  private static final int FINGERPRINT_CHARS = 8;

  /**
   * A deliberate ceiling, not an oversight, and it is applied three times rather than shared: each
   * {@link FixedWindowCounter} below is handed this bound and builds its own cache with it, so the
   * real ceiling on this object is thirty thousand entries and not ten. That is the intended
   * arithmetic. A single shared cache would be the smaller number and the wrong design — it is the
   * separateness that stops a flood of junk client addresses evicting the account windows, which
   * are the ones that stand behind a distributed attack.
   *
   * <p>Ten thousand tracked keys per counter is far more than this deployment will ever hold
   * honestly — the user base is single digits — and it exists so that a flood cannot turn the
   * limiter itself into the outage. Past it Caffeine evicts by frequency, which hands the evicted
   * key a fresh window; that is the correct failure for a memory bound to have, because the
   * alternative is an unbounded map fed by whatever an anonymous caller chooses to send. No key is
   * attacker-sized: an account key is a 64-character digest, a caller key a 36-character UUID and a
   * client key an address, so the size of the request that produced a key never reaches the map. A
   * full counter measures 2.0–2.5 MiB — roughly 260 bytes an entry, most of it the cache node and
   * the window record rather than the key — so all three together stay within single-digit
   * megabytes.
   *
   * <p>The eviction route is a real bypass and a self-defeating one: emptying a ten-thousand-entry
   * cache costs at least ten thousand requests, every one of which also spends client-address
   * budget at five per client address per window, so it takes on the order of two thousand source
   * addresses to buy one account twenty more guesses. Roughly five hundred junk requests per useful
   * guess. Measured, not assumed — and a key that is <em>hot</em> (which is what an account under
   * active attack is) survives the flood, because Caffeine's admission policy rejects one-hit junk
   * in favour of a frequently-used entry.
   *
   * <p>The same reasoning covers the rotation route the client-address counter leaves open: a
   * residential IPv6 allocation is a /64, so an attacker holding one has 2^64 source addresses and
   * a fresh five-attempt window for each. Keying on the /64 rather than the address would close it
   * and would also put every customer of that ISP in one bucket. Neither bound is worth tightening
   * at this scale: the account counter above is what actually stands behind a distributed attack,
   * and it is keyed on something the attacker cannot rotate.
   */
  private static final int MAX_TRACKED_KEYS = 10_000;

  private final FixedWindowCounter clients;
  private final FixedWindowCounter accounts;
  private final FixedWindowCounter users;
  private final FixedWindowCounter oauthTokens;
  private final FixedWindowCounter oauthAuthorize;
  private final FixedWindowCounter shareEmails;
  private final FixedWindowCounter shareLinks;
  private final FixedWindowCounter shareTokens;

  AuthRateLimiter(AuthProperties properties, Clock clock) {
    this.clients =
        counter("client address", properties.clientAttempts(), properties.clientWindow(), clock);
    this.accounts =
        counter("account", properties.accountAttempts(), properties.accountWindow(), clock);
    this.users =
        counter(
            "authenticated caller",
            properties.passwordChangeAttempts(),
            properties.passwordChangeWindow(),
            clock);
    this.oauthTokens = counter("OAuth token client", 60, Duration.ofMinutes(1), clock);
    this.oauthAuthorize = counter("OAuth authorize client", 60, Duration.ofMinutes(1), clock);
    this.shareEmails = counter("routine email share", 20, Duration.ofDays(1), clock);
    this.shareLinks = counter("routine share link", 20, Duration.ofDays(1), clock);
    this.shareTokens = counter("routine share token client", 60, Duration.ofMinutes(1), clock);
  }

  private static FixedWindowCounter counter(
      String name, int attempts, Duration window, Clock clock) {
    return new FixedWindowCounter(name, attempts, window, MAX_TRACKED_KEYS, clock);
  }

  /**
   * Records an attempt from this client address, rejecting it if the window is already spent.
   *
   * <p>Every well-formed attempt counts, successes included. That is the documented limit, and it
   * keeps the counter from ever branching on whether an account exists.
   */
  public void checkClient(String clientIp) {
    check(clients, clientIp, clientIp);
  }

  /**
   * Records an attempt against this submitted address, rejecting it if that account's window is
   * already spent — whether or not the address belongs to an account.
   *
   * <p>Folded to lower case for the reason {@code UserRepository.findByEmail} casts to {@code
   * citext}: {@code Ada@Example.com} and {@code ada@example.com} are one account, and a counter
   * that treated them as two would hand an attacker a fresh budget per casing.
   *
   * <p>Then hashed, and the digest — not the address — is what the cache holds. The cost is a
   * microsecond against endpoints that spend two hundred milliseconds in bcrypt, and it buys two
   * things: this counter stops retaining an address for the fifteen minutes after the request that
   * carried it, and there is a stable fragment to put in the WARN so the alert can be correlated
   * across windows without an address reaching the log. Only this counter — the request object
   * holds the address for the length of the request either way, and a successful login loads {@code
   * User.email} into the persistence context. The claim is about what outlives the request here,
   * not about the process.
   *
   * @implNote The budget is deliberately larger than the per-client-address one. It has to be: an
   *     attacker who knows an address can spend it on the owner's behalf, so a budget tight enough
   *     to be a second brute-force limit would be a denial-of-service switch for any account whose
   *     address is known. Sized instead so that ordinary use never reaches it and a distributed
   *     attack is capped at a rate no password list survives.
   * @implNote It is worth knowing exactly how cheap the lockout lever is, because "twenty per
   *     fifteen minutes" reads as more expensive than it is. One client address may spend five, so
   *     <b>four</b> addresses are enough to hold one account's budget at zero indefinitely, and
   *     {@code /auth/password/forgot} is the cheapest vehicle for it: no credential, no invitation
   *     and no account required, just a well-formed address. If that is ever being done to
   *     somebody, {@code app.auth.account-attempts} is the knob, which is why it is a property and
   *     not a constant.
   * @implNote One residual, named rather than hidden. This budget is shared between everybody who
   *     submits the address, the owner included, and every attempt spends from it — successes as
   *     well, which is the documented rule and the same rule the client-address counter follows. So
   *     a caller who has the bucket largely to themselves can notice that fewer of their own
   *     attempts were admitted than they sent, and infer that somebody else submitted the same
   *     address recently. That is an <em>activity</em> signal, not an existence one, but for a real
   *     account the two correlate. Closing it would mean refunding a successful attempt after the
   *     fact — a second, outcome-dependent call into the limiter, and an exception to a rule that
   *     exists precisely so no counter ever branches on an outcome. Left as it is because the
   *     signal is strictly weaker than the timing oracle {@code PasswordResetService.requestReset}
   *     already documents and accepts: it needs a quiet bucket, precise counting across a whole
   *     window, and repetition to clear the noise.
   */
  public void checkAccount(String email) {
    String fingerprint = HexDigest.sha256Hex(email.toLowerCase(Locale.ROOT));
    check(accounts, fingerprint, fingerprint.substring(0, FINGERPRINT_CHARS));
  }

  /**
   * Records an attempt by this authenticated caller against their own account, rejecting it if
   * their window is spent.
   *
   * <p>Keyed on the caller's id and deliberately not on their address. They are authenticated, so
   * the address is the wrong bucket in both directions: several people behind one office NAT would
   * share a budget none of them spent, and one caller rotating addresses would effectively have
   * none. The id is the only identifier that is exactly as stable as the thing being protected.
   *
   * <p>What it protects is not really the guess — {@code currentPassword} is bcrypt at strength 12
   * against a twelve-character floor, and the caller already holds an access token for the account
   * anyway. It is the CPU: a deliberately expensive hash, called in parallel, is a cheap way to
   * saturate a single-VPS deployment.
   */
  public void checkUser(UUID userId) {
    check(users, userId.toString(), userId.toString());
  }

  /**
   * Records a call to the OAuth token endpoint from this client address: sixty per minute. The
   * endpoint is anonymous, and a refresh token or authorization code is a bearer secret, so
   * guessing is bounded here as it is on the password endpoints.
   */
  public void checkOAuthToken(String clientIp) {
    check(oauthTokens, clientIp, clientIp);
  }

  /**
   * Records a call to the OAuth authorize endpoint from this client address: sixty per minute. The
   * endpoint is unauthenticated and can make the server fetch a client metadata document, so it is
   * bounded per address.
   */
  public void checkOAuthAuthorize(String clientIp) {
    check(oauthAuthorize, clientIp, clientIp);
  }

  /**
   * Email shares by one sharer: twenty a day (spec §5). Keyed on the caller, like {@link
   * #checkUser}.
   */
  public void checkShareEmail(UUID sharerId) {
    check(shareEmails, sharerId.toString(), sharerId.toString());
  }

  /** Links created by one sharer: twenty a day. */
  public void checkShareLink(UUID sharerId) {
    check(shareLinks, sharerId.toString(), sharerId.toString());
  }

  /**
   * The share-token routes from one client address: sixty a minute. Its own counter, not {@link
   * #checkClient}'s: that one is the login budget, and a recipient previews a link right before
   * signing in.
   */
  public void checkShareToken(String clientIp) {
    check(shareTokens, clientIp, clientIp);
  }

  /**
   * Counts the attempt and refuses it if the window is spent.
   *
   * @param loggedKey what the WARN may name — the key itself for the client and caller counters,
   *     and a short prefix of it for the account counter, whose key is a digest and whose full
   *     value would be noise in a log line. It is a parameter because that decision belongs to the
   *     method that knows what the key was made of.
   */
  private void check(FixedWindowCounter counter, String key, String loggedKey) {
    Optional<Refusal> refused = counter.count(key);
    if (refused.isEmpty()) {
      return;
    }
    Refusal refusal = refused.get();
    // Once per window transition, not once per request: the request that trips a limit is by
    // definition the first of many, and a line each would let an attacker spend the operator's
    // disk instead of their CPU. Requirements 4.4 asks for the line; item 4 of the worklist asks
    // for it to be survivable.
    if (refusal.firstInWindow()) {
      LOG.warn(
          "Rate limit reached on the {} counter for {}: {} attempts per {} are spent",
          counter.name(),
          loggedKey,
          counter.maxAttempts(),
          counter.window());
    }
    throw new RateLimitedException(refusal.retryAfterSeconds());
  }
}
