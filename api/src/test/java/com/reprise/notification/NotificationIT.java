package com.reprise.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.security.KeyPair;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.security.JwtService;
import com.reprise.user.Role;
import com.sun.net.httpserver.HttpServer;

/**
 * The notification routes through the real security chain with two users, the reminder job against
 * a local stand-in for a push service, and the two database guards. The keys are configured, so the
 * routes are live; the job's own schedule is turned off ({@code -}) so a real tick can never race a
 * test that drives it with a fixed clock.
 */
@AutoConfigureMockMvc
class NotificationIT extends AbstractIntegrationTest {

  private static final KeyPair VAPID = generate();
  private static final String FCM = "https://fcm.googleapis.com/fcm/send/";

  // A Monday. The reminders below are due at 18:00 UTC and were saved days earlier.
  private static final Instant SAVED_AT = Instant.parse("2026-10-01T09:00:00Z");
  private static final Instant OCCURRENCE = Instant.parse("2026-10-05T18:00:00Z");
  private static final Instant TWO_MINUTES_LATER = OCCURRENCE.plusSeconds(120);

  @DynamicPropertySource
  static void vapid(DynamicPropertyRegistry registry) {
    registry.add("app.push.public-key", () -> VapidTestKeys.publicPoint(VAPID));
    registry.add("app.push.private-key", () -> VapidTestKeys.privateScalar(VAPID));
    registry.add("app.push.subject", () -> VapidTestKeys.SUBJECT);
    registry.add("app.notifications.reminder-cron", () -> "-");
  }

  private static KeyPair generate() {
    try {
      return VapidTestKeys.generate();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;
  @Autowired private VapidKeys keys;
  @Autowired private VapidSigner signer;
  @Autowired private WebPushEncryptor encryptor;
  @Autowired private PushSubscriptionRepository subscriptions;
  @Autowired private ReminderRepository reminders;

  private PushStub pushService;

  @BeforeEach
  void startPushService() throws IOException {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    pushService = new PushStub();
  }

  @AfterEach
  void stopPushService() {
    pushService.close();
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  // --- the routes, through the chain, with two users

  private String bearer(UUID userId) {
    String email =
        jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, userId);
    return "Bearer " + AccessTokens.forStoredUser(jdbc, jwtService, userId, email, Role.USER);
  }

  private ResultActions call(UUID caller, MockHttpServletRequestBuilder request, String body)
      throws Exception {
    request.header("Authorization", bearer(caller));
    if (body != null) {
      request.contentType(MediaType.APPLICATION_JSON).content(body);
    }
    return mockMvc.perform(request);
  }

  private String subscriptionBody(String endpoint) throws Exception {
    return "{\"endpoint\":\""
        + endpoint
        + "\",\"keys\":{\"p256dh\":\""
        + VapidTestKeys.publicPoint(VapidTestKeys.generate())
        + "\",\"auth\":\"AAAAAAAAAAAAAAAAAAAAAA\"},\"userAgent\":\"Safari\"}";
  }

  @Test
  void should_listOnlyTheCallersSubscriptions_when_twoRealUsersHaveBrowsers() throws Exception {
    // Given
    UUID first = fixture.user().id();
    UUID second = fixture.user().id();
    UUID firstBrowser = seedSubscription(first, FCM + "list-first");
    UUID secondBrowser = seedSubscription(second, FCM + "list-second");
    UUID olderBrowser = seedSubscription(first, FCM + "list-older");
    jdbc.update(
        "UPDATE push_subscriptions SET created_at = ? WHERE id = ?",
        java.sql.Timestamp.from(SAVED_AT),
        olderBrowser);

    // When / Then: both callers can see their own row, and neither can see the other's row.
    String route = "/api/v1/notifications/subscriptions";
    call(first, get(route), null)
        .andExpect(status().isOk())
        .andExpect(
            jsonPath("$[*].id")
                .value(
                    org.hamcrest.Matchers.contains(
                        olderBrowser.toString(), firstBrowser.toString())));
    call(second, get(route), null)
        .andExpect(status().isOk())
        .andExpect(
            jsonPath("$[*].id").value(org.hamcrest.Matchers.contains(secondBrowser.toString())));
  }

  @Test
  void should_publishTheConfiguredKey_when_signedIn() throws Exception {
    // given
    UUID user = fixture.user().id();

    // when / then
    call(user, get("/api/v1/notifications/vapid-key"), null)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.publicKey").value(VapidTestKeys.publicPoint(VAPID)));
  }

  @Test
  void should_refuseWithUnauthorised_when_signedOut() throws Exception {
    // given / when / then
    mockMvc.perform(get("/api/v1/notifications/vapid-key")).andExpect(status().isUnauthorized());
  }

  @Test
  void should_answer400AndStoreNothing_when_theEndpointIsHttpOrNotAPushService() throws Exception {
    // given
    UUID user = fixture.user().id();

    // when / then
    for (String endpoint :
        new String[] {"http://fcm.googleapis.com/fcm/send/a", "https://169.254.169.254/latest"}) {
      call(user, post("/api/v1/notifications/subscriptions"), subscriptionBody(endpoint))
          .andExpect(status().isBadRequest());
    }
    assertThat(jdbc.queryForObject("SELECT count(*) FROM push_subscriptions", Integer.class))
        .isZero();
  }

  @Test
  void should_scopeSubscriptionsToTheirOwner_when_twoUsersSubscribe() throws Exception {
    // given
    UUID ada = fixture.user().id();
    UUID grace = fixture.user().id();
    String endpoint = FCM + UuidV7.generate();

    // when: Ada subscribes
    String created =
        call(ada, post("/api/v1/notifications/subscriptions"), subscriptionBody(endpoint))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    UUID id = UUID.fromString(created.replaceAll(".*\"id\":\"([^\"]+)\".*", "$1"));

    // then: Grace cannot delete it, and it is still Ada's
    call(grace, delete("/api/v1/notifications/subscriptions/" + id), null)
        .andExpect(status().isNotFound());
    assertThat(
            jdbc.queryForObject(
                "SELECT user_id FROM push_subscriptions WHERE id = ?", UUID.class, id))
        .isEqualTo(ada);

    // when: Grace subscribes the same device, signed in on it now
    call(grace, post("/api/v1/notifications/subscriptions"), subscriptionBody(endpoint))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").value(id.toString()));

    // then: one row, moved to her, and Ada can no longer delete it
    assertThat(jdbc.queryForObject("SELECT count(*) FROM push_subscriptions", Integer.class))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT user_id FROM push_subscriptions WHERE id = ?", UUID.class, id))
        .isEqualTo(grace);
    call(ada, delete("/api/v1/notifications/subscriptions/" + id), null)
        .andExpect(status().isNotFound());
    call(grace, delete("/api/v1/notifications/subscriptions/" + id), null)
        .andExpect(status().isNoContent());
    assertThat(jdbc.queryForObject("SELECT count(*) FROM push_subscriptions", Integer.class))
        .isZero();
  }

  @Test
  void should_allowOneReminderPerAccount_when_twoUsersCreateTheirs() throws Exception {
    // given
    UUID ada = fixture.user().id();
    UUID grace = fixture.user().id();
    String body = "{\"daysOfWeek\":[1],\"timeOfDay\":\"18:00\",\"timeZone\":\"UTC\"}";
    call(ada, post("/api/v1/notifications/reminders"), body).andExpect(status().isCreated());

    // when / then: Ada's second is a conflict and stores nothing; Grace's first is fine
    call(ada, post("/api/v1/notifications/reminders"), body)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.type").value("https://reprise.io/errors/duplicate-resource"));
    call(grace, post("/api/v1/notifications/reminders"), body).andExpect(status().isCreated());
    assertThat(jdbc.queryForObject("SELECT count(*) FROM reminders", Integer.class)).isEqualTo(2);
  }

  @Test
  void should_refuseASecondReminderRow_when_insertingDirectly() {
    // given: the unique index is what closes the race the service's own check leaves open
    UUID user = fixture.user().id();
    seedReminder(user, true);

    // when / then
    assertThatThrownBy(() -> seedReminder(user, true))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void should_scopeRemindersToTheirOwner_when_twoUsersHaveSome() throws Exception {
    // given
    UUID ada = fixture.user().id();
    UUID grace = fixture.user().id();

    // when: Ada creates one
    String created =
        call(
                ada,
                post("/api/v1/notifications/reminders"),
                "{\"daysOfWeek\":[3,1],\"timeOfDay\":\"18:00\",\"timeZone\":\"Europe/Istanbul\"}")
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.daysOfWeek[0]").value(1))
            .andExpect(jsonPath("$.enabled").value(true))
            .andReturn()
            .getResponse()
            .getContentAsString();
    UUID id = UUID.fromString(created.replaceAll(".*\"id\":\"([^\"]+)\".*", "$1"));

    // then: Grace sees none of it and cannot change or delete it
    call(grace, get("/api/v1/notifications/reminders"), null)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(0));
    call(grace, patch("/api/v1/notifications/reminders/" + id), "{\"enabled\":false}")
        .andExpect(status().isNotFound());
    call(grace, delete("/api/v1/notifications/reminders/" + id), null)
        .andExpect(status().isNotFound());
    assertThat(
            jdbc.queryForObject("SELECT is_enabled FROM reminders WHERE id = ?", Boolean.class, id))
        .isTrue();

    // when: Ada switches it off and lists
    call(ada, patch("/api/v1/notifications/reminders/" + id), "{\"enabled\":false}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.enabled").value(false))
        .andExpect(jsonPath("$.timeOfDay").value("18:00"));
    call(ada, get("/api/v1/notifications/reminders"), null)
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].timeZone").value("Europe/Istanbul"));

    // then: she can delete it
    call(ada, delete("/api/v1/notifications/reminders/" + id), null)
        .andExpect(status().isNoContent());
    assertThat(jdbc.queryForObject("SELECT count(*) FROM reminders", Integer.class)).isZero();
  }

  @Test
  void should_sendTheSampleToTheCallersOwnSubscriptionsOnly_when_testing() throws Exception {
    // given
    UUID ada = fixture.user().id();
    UUID grace = fixture.user().id();
    seedSubscription(ada, pushService.endpoint("ada-phone"));
    seedSubscription(grace, pushService.endpoint("grace-phone"));

    // when
    call(ada, post("/api/v1/notifications/test"), null).andExpect(status().isNoContent());

    // then
    assertThat(pushService.paths()).containsExactly("/push/ada-phone");
  }

  // --- the job, against a local stand-in for a push service

  private ReminderJob jobAt(Instant now) {
    Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    PushSender sender =
        new PushSender(signer, encryptor, subscriptions, clock, PushSender.newClient());
    return new ReminderJob(keys, reminders, sender, clock);
  }

  private UUID seedSubscription(UUID user, String endpoint) throws Exception {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO push_subscriptions (id, user_id, endpoint, p256dh_key, auth_key)"
            + " VALUES (?, ?, ?, ?, 'AAAAAAAAAAAAAAAAAAAAAA')",
        id,
        user,
        endpoint,
        VapidTestKeys.publicPoint(VapidTestKeys.generate()));
    return id;
  }

  private UUID seedReminder(UUID user, boolean enabled) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO reminders (id, user_id, days_of_week, time_of_day, timezone, is_enabled,"
            + " created_at, updated_at) VALUES (?, ?, '{1,2,3,4,5,6,7}'::smallint[],"
            + " '18:00'::time, 'UTC', ?, ?, ?)",
        id,
        user,
        enabled,
        Timestamp.from(SAVED_AT),
        Timestamp.from(SAVED_AT));
    return id;
  }

  private Instant lastSentAt(UUID reminder) {
    Timestamp sent =
        jdbc.queryForObject(
            "SELECT last_sent_at FROM reminders WHERE id = ?", Timestamp.class, reminder);
    return sent == null ? null : sent.toInstant();
  }

  @Test
  void should_refuseAStaleClaim_when_theReminderChangesAfterSelection() {
    // Given
    UUID user = fixture.user().id();
    UUID id = seedReminder(user, true);
    Reminder selected = reminders.findSendable().getFirst();

    // When: disabling does not rely on the timestamp check.
    jdbc.update("UPDATE reminders SET is_enabled = false WHERE id = ?", id);

    // Then
    assertThat(reminders.claim(selected.getId(), OCCURRENCE, selected.getUpdatedAt())).isZero();
    assertThat(lastSentAt(id)).isNull();

    // When: the row is enabled but its schedule has been edited since selection.
    jdbc.update(
        "UPDATE reminders SET is_enabled = true, time_of_day = '19:00', updated_at = ? WHERE id = ?",
        Timestamp.from(TWO_MINUTES_LATER),
        id);

    // Then
    assertThat(reminders.claim(selected.getId(), OCCURRENCE, selected.getUpdatedAt())).isZero();
    assertThat(lastSentAt(id)).isNull();
  }

  @Test
  void should_refuseAStaleClaim_when_theAccountRequestsDeletionAfterSelection() {
    // Given
    UUID user = fixture.user().id();
    UUID id = seedReminder(user, true);
    Reminder selected = reminders.findSendable().getFirst();

    // When
    jdbc.update(
        "UPDATE users SET deletion_requested_at = ? WHERE id = ?",
        Timestamp.from(TWO_MINUTES_LATER),
        user);

    // Then
    assertThat(reminders.claim(selected.getId(), OCCURRENCE, selected.getUpdatedAt())).isZero();
    assertThat(lastSentAt(id)).isNull();
  }

  @Test
  void should_sendOnceAndClaimTheOccurrence_when_theJobRunsTwiceInTheSameMinute() throws Exception {
    // given
    UUID user = fixture.user().id();
    UUID subscription = seedSubscription(user, pushService.endpoint("phone"));
    UUID reminder = seedReminder(user, true);
    ReminderJob job = jobAt(TWO_MINUTES_LATER);

    // when
    job.sweep();
    job.sweep();

    // then: one push, the claim recorded, and the delivery stamped on the subscription
    assertThat(pushService.paths()).containsExactly("/push/phone");
    assertThat(lastSentAt(reminder)).isEqualTo(OCCURRENCE);
    assertThat(
            jdbc.queryForObject(
                "SELECT last_success_at FROM push_subscriptions WHERE id = ?",
                Timestamp.class,
                subscription))
        .isEqualTo(Timestamp.from(TWO_MINUTES_LATER));
    assertThat(pushService.authorizations()).singleElement().asString().startsWith("vapid t=");
  }

  @Test
  void should_sendNothing_when_theUserHasAPendingDeletion() throws Exception {
    // given
    UUID user = fixture.user().id();
    seedSubscription(user, pushService.endpoint("phone"));
    UUID reminder = seedReminder(user, true);
    jdbc.update(
        "UPDATE users SET deletion_requested_at = ? WHERE id = ?",
        Timestamp.from(OCCURRENCE.minusSeconds(86_400)),
        user);

    // when
    jobAt(TWO_MINUTES_LATER).sweep();

    // then
    assertThat(pushService.paths()).isEmpty();
    assertThat(lastSentAt(reminder)).isNull();
  }

  @Test
  void should_sendNothing_when_theReminderIsSwitchedOff() throws Exception {
    // given
    UUID user = fixture.user().id();
    seedSubscription(user, pushService.endpoint("phone"));
    seedReminder(user, false);

    // when
    jobAt(TWO_MINUTES_LATER).sweep();

    // then
    assertThat(pushService.paths()).isEmpty();
  }

  @Test
  void should_sendNothing_when_theOccurrenceIsPastTheGraceWindow() throws Exception {
    // given
    UUID user = fixture.user().id();
    seedSubscription(user, pushService.endpoint("phone"));
    seedReminder(user, true);

    // when: the job was down and comes back eleven minutes late
    jobAt(OCCURRENCE.plusSeconds(11 * 60)).sweep();

    // then
    assertThat(pushService.paths()).isEmpty();
  }

  @Test
  void should_sendOnlyToTheRemindedUsersDevices_when_anotherUserHasSubscriptions()
      throws Exception {
    // given
    UUID ada = fixture.user().id();
    UUID grace = fixture.user().id();
    seedSubscription(ada, pushService.endpoint("ada-phone"));
    seedSubscription(ada, pushService.endpoint("ada-tablet"));
    seedSubscription(grace, pushService.endpoint("grace-phone"));
    seedReminder(ada, true);

    // when
    jobAt(TWO_MINUTES_LATER).sweep();

    // then
    assertThat(pushService.paths())
        .containsExactlyInAnyOrder("/push/ada-phone", "/push/ada-tablet");
  }

  @Test
  void should_deleteTheSubscription_when_thePushServiceAnswers410() throws Exception {
    // given
    UUID user = fixture.user().id();
    UUID subscription = seedSubscription(user, pushService.endpoint("gone"));
    seedReminder(user, true);
    pushService.answer(410);

    // when
    jobAt(TWO_MINUTES_LATER).sweep();

    // then
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM push_subscriptions WHERE id = ?",
                Integer.class,
                subscription))
        .isZero();
  }

  @Test
  void should_stampFailureAndKeepTheRow_when_thePushServiceAnswers500() throws Exception {
    // given
    UUID user = fixture.user().id();
    UUID subscription = seedSubscription(user, pushService.endpoint("flaky"));
    seedReminder(user, true);
    pushService.answer(500);

    // when
    jobAt(TWO_MINUTES_LATER).sweep();

    // then
    assertThat(
            jdbc.queryForObject(
                "SELECT last_failure_at FROM push_subscriptions WHERE id = ?",
                Timestamp.class,
                subscription))
        .isEqualTo(Timestamp.from(TWO_MINUTES_LATER));
    assertThat(
            jdbc.queryForObject(
                "SELECT last_success_at FROM push_subscriptions WHERE id = ?",
                Timestamp.class,
                subscription))
        .isNull();
  }

  // --- the database guards

  @Test
  void should_refuseADaysArrayOutsideOneToSeven_when_insertingDirectly() {
    // given
    UUID user = fixture.user().id();

    // when / then: empty, out of range, and more than seven all violate the CHECK
    for (String days : new String[] {"{}", "{0}", "{8}", "{1,2,3,4,5,6,7,1}"}) {
      assertThatThrownBy(
              () ->
                  jdbc.update(
                      "INSERT INTO reminders (id, user_id, days_of_week, time_of_day, timezone)"
                          + " VALUES (?, ?, ?::smallint[], '09:00', 'UTC')",
                      UuidV7.generate(),
                      user,
                      days))
          .as(days)
          .isInstanceOf(DataIntegrityViolationException.class);
    }
  }

  @Test
  void should_writeEachColumnByName_when_aReminderAndASubscriptionAreSaved() {
    // given
    UUID user = fixture.user().id();
    Reminder reminder = new Reminder();
    reminder.setId(UuidV7.generate());
    reminder.setUserId(user);
    reminder.setDaysOfWeek(List.of((short) 2, (short) 4));
    reminder.setTimeOfDay(java.time.LocalTime.of(7, 45));
    reminder.setTimezone("Europe/Istanbul");
    reminder.setMessage("Leg day");
    reminder.setEnabled(false);
    reminder.setLastSentAt(OCCURRENCE);
    reminders.save(reminder);
    PushSubscription subscription = new PushSubscription();
    subscription.setId(UuidV7.generate());
    subscription.setUserId(user);
    subscription.setEndpoint(FCM + "mapping");
    subscription.setP256dhKey("the-key");
    subscription.setAuthKey("the-auth");
    subscription.setUserAgent("Safari");
    subscriptions.save(subscription);
    subscriptions.markSuccess(subscription.getId(), OCCURRENCE);
    UUID second = UuidV7.generate();
    jdbc.update(
        "INSERT INTO push_subscriptions (id, user_id, endpoint, p256dh_key, auth_key)"
            + " VALUES (?, ?, 'https://fcm.googleapis.com/fcm/send/second', 'k', 'a')",
        second,
        user);
    subscriptions.markFailure(second, OCCURRENCE.plusSeconds(1));

    // when / then: read back by column name, not through the entity
    var row =
        jdbc.queryForMap(
            "SELECT days_of_week::text AS days, time_of_day::text AS at, timezone, message,"
                + " is_enabled, last_sent_at FROM reminders WHERE id = ?",
            reminder.getId());
    assertThat(row.get("days")).isEqualTo("{2,4}");
    assertThat(row.get("at")).isEqualTo("07:45:00");
    assertThat(row.get("timezone")).isEqualTo("Europe/Istanbul");
    assertThat(row.get("message")).isEqualTo("Leg day");
    assertThat(row.get("is_enabled")).isEqualTo(false);
    assertThat(((Timestamp) row.get("last_sent_at")).toInstant()).isEqualTo(OCCURRENCE);
    var stored =
        jdbc.queryForMap(
            "SELECT endpoint, p256dh_key, auth_key, user_agent, last_success_at, last_failure_at"
                + " FROM push_subscriptions WHERE id = ?",
            subscription.getId());
    assertThat(stored.get("endpoint")).isEqualTo(FCM + "mapping");
    assertThat(stored.get("p256dh_key")).isEqualTo("the-key");
    assertThat(stored.get("auth_key")).isEqualTo("the-auth");
    assertThat(stored.get("user_agent")).isEqualTo("Safari");
    assertThat(((Timestamp) stored.get("last_success_at")).toInstant()).isEqualTo(OCCURRENCE);
    assertThat(stored.get("last_failure_at")).isNull();
    var failed =
        jdbc.queryForMap(
            "SELECT last_success_at, last_failure_at FROM push_subscriptions WHERE id = ?", second);
    assertThat(failed.get("last_success_at")).isNull();
    assertThat(((Timestamp) failed.get("last_failure_at")).toInstant())
        .isEqualTo(OCCURRENCE.plusSeconds(1));
  }

  /** A push service on a loopback port that records what it was asked and answers as told. */
  private static final class PushStub implements AutoCloseable {

    private final HttpServer server;
    private final AtomicInteger status = new AtomicInteger(201);
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private final List<String> authorizations = new CopyOnWriteArrayList<>();

    PushStub() throws IOException {
      server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.createContext(
          "/",
          exchange -> {
            paths.add(exchange.getRequestURI().getPath());
            authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(status.get(), -1);
            exchange.close();
          });
      server.start();
    }

    String endpoint(String name) {
      return "http://127.0.0.1:" + server.getAddress().getPort() + "/push/" + name;
    }

    void answer(int code) {
      status.set(code);
    }

    List<String> paths() {
      return paths;
    }

    List<String> authorizations() {
      return authorizations;
    }

    @Override
    public void close() {
      server.stop(0);
    }
  }
}
