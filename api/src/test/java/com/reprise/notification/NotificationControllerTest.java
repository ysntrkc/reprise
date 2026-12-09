package com.reprise.notification;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.context.WebApplicationContext;

import com.reprise.common.util.UuidV7;
import com.reprise.exception.DuplicateResourceException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.security.CurrentUser;
import com.reprise.user.Role;

/**
 * Controller-slice tests for {@link NotificationController}: status codes, validation, the feature
 * switch and the caller's id reaching every service call. Who may see what is the services' job and
 * is proved against two users in {@code NotificationIT}.
 */
@WebMvcTest(controllers = NotificationController.class)
@AutoConfigureMockMvc(addFilters = false)
class NotificationControllerTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000bb");
  private static final String BASE = "/api/v1/notifications";
  private static final String SUBSCRIPTION =
      """
      {"endpoint":"https://fcm.googleapis.com/fcm/send/abc","keys":{"p256dh":"BAAA","auth":"AAAA"},\
      "userAgent":"Safari"}""";
  private static final String REMINDER =
      "{\"daysOfWeek\":[1,3],\"timeOfDay\":\"18:00\",\"timeZone\":\"Europe/Istanbul\","
          + "\"enabled\":true}";

  @Autowired private MockMvc mockMvc;
  @Autowired private WebApplicationContext context;
  @MockitoBean private VapidKeys keys;
  @MockitoBean private PushSubscriptionService subscriptions;
  @MockitoBean private ReminderService reminders;

  @BeforeEach
  void signIn() {
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken(
            new CurrentUser(USER, "ada@example.com", Role.USER), null, List.of()));
    given(keys.enabled()).willReturn(true);
  }

  @AfterEach
  void forgetTheCaller() {
    TestSecurityContextHolder.clearContext();
  }

  private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
    return request.contentType(MediaType.APPLICATION_JSON).content(body);
  }

  @Test
  void should_return200WithThePublicKey_when_theKeysAreSet() throws Exception {
    // given
    given(keys.publicKeyBase64Url()).willReturn("BPublicKeyPoint");

    // when / then
    mockMvc
        .perform(get(BASE + "/vapid-key"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.publicKey").value("BPublicKeyPoint"));
  }

  static Stream<Arguments> pushRoutes() {
    UUID id = UuidV7.generate();
    return Stream.of(
        Arguments.of(HttpMethod.GET, BASE + "/vapid-key", null),
        Arguments.of(HttpMethod.GET, BASE + "/subscriptions", null),
        Arguments.of(HttpMethod.POST, BASE + "/subscriptions", SUBSCRIPTION),
        Arguments.of(HttpMethod.DELETE, BASE + "/subscriptions/" + id, null),
        Arguments.of(HttpMethod.POST, BASE + "/test", null));
  }

  // The Android app fires reminders from its own alarms, so the schedule must not need Web Push
  // keys.
  static Stream<Arguments> reminderRoutes() {
    UUID id = UuidV7.generate();
    return Stream.of(
        Arguments.of(HttpMethod.GET, BASE + "/reminders", null, 200),
        Arguments.of(HttpMethod.POST, BASE + "/reminders", REMINDER, 201),
        Arguments.of(HttpMethod.PATCH, BASE + "/reminders/" + id, "{\"enabled\":false}", 200),
        Arguments.of(HttpMethod.DELETE, BASE + "/reminders/" + id, null, 204));
  }

  @ParameterizedTest
  @MethodSource("reminderRoutes")
  void should_reachTheReminderService_when_noKeysAreConfigured(
      HttpMethod method, String path, String body, int expected) throws Exception {
    // given
    given(keys.enabled()).willReturn(false);
    MockHttpServletRequestBuilder request = requestFor(method, path);
    if (body != null) {
      request = json(request, body);
    }

    // when / then
    mockMvc.perform(request).andExpect(status().is(expected));
    verifyNoInteractions(subscriptions);
  }

  @ParameterizedTest
  @MethodSource("pushRoutes")
  void should_return403FeatureDisabled_when_noKeysAreConfigured(
      HttpMethod method, String path, String body) throws Exception {
    // given
    given(keys.enabled()).willReturn(false);
    MockHttpServletRequestBuilder request = requestFor(method, path);
    if (body != null) {
      request = json(request, body);
    }

    // when / then
    mockMvc
        .perform(request)
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.type").value("https://reprise.io/errors/feature-disabled"))
        .andExpect(jsonPath("$.code").value("FEATURE_DISABLED"));
    verifyNoInteractions(subscriptions, reminders);
  }

  private static MockHttpServletRequestBuilder requestFor(HttpMethod method, String path) {
    return switch (method.name()) {
      case "GET" -> get(path);
      case "POST" -> post(path);
      case "PATCH" -> patch(path);
      default -> delete(path);
    };
  }

  @Test
  void should_return200WithSummaryItems_when_listingSubscriptions() throws Exception {
    // Given
    UUID id = UuidV7.generate();
    String created = "2026-11-03T12:00:00Z";
    String sent = "2026-12-07T12:00:00Z";
    given(subscriptions.list(USER))
        .willReturn(
            List.of(
                new SubscriptionSummaryResponse(
                    id, "Chrome · Android", Instant.parse(created), Instant.parse(sent))));

    // When / Then
    mockMvc
        .perform(get(BASE + "/subscriptions"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].length()").value(4))
        .andExpect(jsonPath("$[0].id").value(id.toString()))
        .andExpect(jsonPath("$[0].label").value("Chrome · Android"))
        .andExpect(jsonPath("$[0].createdAt").value(created))
        .andExpect(jsonPath("$[0].lastSuccessAt").value(sent));
  }

  @Test
  void should_return401_when_listingSubscriptionsAnonymously() throws Exception {
    // Given: enable the slice's security filters for this request.
    TestSecurityContextHolder.clearContext();
    var secured = webAppContextSetup(context).apply(springSecurity()).build();

    // When / Then
    secured.perform(get(BASE + "/subscriptions")).andExpect(status().isUnauthorized());
    verifyNoInteractions(subscriptions);
  }

  @Test
  void should_return403AndTouchNothing_when_listingWithANonUserPrincipal() throws Exception {
    // Given
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken("someone", null, List.of()));

    // When / Then
    mockMvc.perform(get(BASE + "/subscriptions")).andExpect(status().isForbidden());
    verifyNoInteractions(subscriptions);
  }

  @Test
  void should_return201WithTheId_when_subscribing() throws Exception {
    // given
    UUID id = UuidV7.generate();
    given(subscriptions.subscribe(any(UUID.class), any(CreateSubscriptionRequest.class)))
        .willReturn(id);

    // when / then
    mockMvc
        .perform(json(post(BASE + "/subscriptions"), SUBSCRIPTION))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").value(id.toString()));
    verify(subscriptions)
        .subscribe(
            USER,
            new CreateSubscriptionRequest(
                "https://fcm.googleapis.com/fcm/send/abc",
                new SubscriptionKeys("BAAA", "AAAA"),
                "Safari"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{}",
        "{\"endpoint\":\"\",\"keys\":{\"p256dh\":\"BAAA\",\"auth\":\"AAAA\"}}",
        "{\"endpoint\":\"https://fcm.googleapis.com/x\"}",
        "{\"endpoint\":\"https://fcm.googleapis.com/x\",\"keys\":{\"p256dh\":\"\",\"auth\":\"AAAA\"}}",
        "{\"endpoint\":\"https://fcm.googleapis.com/x\",\"keys\":{\"p256dh\":\"BAAA\"}}"
      })
  void should_return400_when_theSubscriptionBodyIsIncomplete(String body) throws Exception {
    // given / when / then
    mockMvc.perform(json(post(BASE + "/subscriptions"), body)).andExpect(status().isBadRequest());
    verifyNoInteractions(subscriptions);
  }

  @Test
  void should_return204AndPassTheCallersId_when_unsubscribing() throws Exception {
    // given
    UUID id = UuidV7.generate();

    // when / then
    mockMvc.perform(delete(BASE + "/subscriptions/" + id)).andExpect(status().isNoContent());
    verify(subscriptions).unsubscribe(USER, id);
  }

  @Test
  void should_return404_when_theSubscriptionIsNotTheCallers() throws Exception {
    // given
    UUID id = UuidV7.generate();
    willThrow(new ResourceNotFoundException("No such subscription"))
        .given(subscriptions)
        .unsubscribe(USER, id);

    // when / then
    mockMvc.perform(delete(BASE + "/subscriptions/" + id)).andExpect(status().isNotFound());
  }

  @Test
  void should_return400_when_theSubscriptionIdIsNotAUuid() throws Exception {
    // given / when / then
    mockMvc.perform(delete(BASE + "/subscriptions/not-a-uuid")).andExpect(status().isBadRequest());
    verifyNoInteractions(subscriptions);
  }

  @Test
  void should_return200WithTheCallersReminders_when_listing() throws Exception {
    // given
    UUID id = UuidV7.generate();
    given(reminders.list(USER))
        .willReturn(List.of(new ReminderResponse(id, List.of(1, 3), "18:00", "UTC", true)));

    // when / then
    mockMvc
        .perform(get(BASE + "/reminders"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].id").value(id.toString()))
        .andExpect(jsonPath("$[0].daysOfWeek[1]").value(3))
        .andExpect(jsonPath("$[0].timeOfDay").value("18:00"))
        .andExpect(jsonPath("$[0].timeZone").value("UTC"))
        .andExpect(jsonPath("$[0].enabled").value(true));
  }

  @Test
  void should_return201WithTheReminder_when_creating() throws Exception {
    // given
    UUID id = UuidV7.generate();
    ReminderRequest expected = new ReminderRequest(List.of(1, 3), "18:00", "Europe/Istanbul", true);
    given(reminders.create(USER, expected))
        .willReturn(new ReminderResponse(id, List.of(1, 3), "18:00", "Europe/Istanbul", true));

    // when / then
    mockMvc
        .perform(json(post(BASE + "/reminders"), REMINDER))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").value(id.toString()))
        .andExpect(jsonPath("$.timeZone").value("Europe/Istanbul"));
  }

  @Test
  void should_return409_when_theCallerAlreadyHasAReminder() throws Exception {
    // given
    given(reminders.create(any(UUID.class), any(ReminderRequest.class)))
        .willThrow(new DuplicateResourceException("You already have a reminder"));

    // when / then
    mockMvc
        .perform(json(post(BASE + "/reminders"), REMINDER))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.type").value("https://reprise.io/errors/duplicate-resource"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{\"daysOfWeek\":[],\"timeOfDay\":\"18:00\",\"timeZone\":\"UTC\"}",
        "{\"daysOfWeek\":[0],\"timeOfDay\":\"18:00\",\"timeZone\":\"UTC\"}",
        "{\"daysOfWeek\":[8],\"timeOfDay\":\"18:00\",\"timeZone\":\"UTC\"}",
        "{\"daysOfWeek\":[null],\"timeOfDay\":\"18:00\",\"timeZone\":\"UTC\"}",
        "{\"daysOfWeek\":[1,2,3,4,5,6,7,1],\"timeOfDay\":\"18:00\",\"timeZone\":\"UTC\"}",
        "{\"daysOfWeek\":[1],\"timeOfDay\":\"24:00\",\"timeZone\":\"UTC\"}",
        "{\"daysOfWeek\":[1],\"timeOfDay\":\"9:00\",\"timeZone\":\"UTC\"}",
        "{\"daysOfWeek\":[1],\"timeOfDay\":\"18:00:30\",\"timeZone\":\"UTC\"}",
        "{\"daysOfWeek\":[1],\"timeOfDay\":\"18:00\",\"timeZone\":\"\"}"
      })
  void should_return400_when_theReminderIsOutOfRange(String body) throws Exception {
    // given / when / then
    mockMvc.perform(json(post(BASE + "/reminders"), body)).andExpect(status().isBadRequest());
    mockMvc
        .perform(json(patch(BASE + "/reminders/" + UuidV7.generate()), body))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(reminders);
  }

  @Test
  void should_return200_when_patchingOnlyTheSwitch() throws Exception {
    // given
    UUID id = UuidV7.generate();
    given(reminders.update(USER, id, new ReminderRequest(null, null, null, false)))
        .willReturn(new ReminderResponse(id, List.of(1), "18:00", "UTC", false));

    // when / then
    mockMvc
        .perform(json(patch(BASE + "/reminders/" + id), "{\"enabled\":false}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.enabled").value(false));
  }

  @Test
  void should_return404_when_theReminderIsNotTheCallers() throws Exception {
    // given
    UUID id = UuidV7.generate();
    given(reminders.update(any(UUID.class), any(UUID.class), any(ReminderRequest.class)))
        .willThrow(new ResourceNotFoundException("No such reminder"));
    willThrow(new ResourceNotFoundException("No such reminder")).given(reminders).delete(USER, id);

    // when / then
    mockMvc
        .perform(json(patch(BASE + "/reminders/" + id), "{\"enabled\":false}"))
        .andExpect(status().isNotFound());
    mockMvc.perform(delete(BASE + "/reminders/" + id)).andExpect(status().isNotFound());
  }

  @Test
  void should_return204AndPassTheCallersId_when_deletingAReminder() throws Exception {
    // given
    UUID id = UuidV7.generate();

    // when / then
    mockMvc.perform(delete(BASE + "/reminders/" + id)).andExpect(status().isNoContent());
    verify(reminders).delete(USER, id);
  }

  @Test
  void should_return204AndSendToTheCaller_when_testing() throws Exception {
    // given / when / then
    mockMvc.perform(post(BASE + "/test")).andExpect(status().isNoContent());
    verify(subscriptions).sendTest(USER);
  }

  @Test
  void should_return403AndTouchNothing_when_thePrincipalIsNotAUser() throws Exception {
    // given
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken("someone", null, List.of()));

    // when / then
    mockMvc.perform(post(BASE + "/test")).andExpect(status().isForbidden());
    verify(subscriptions, never()).sendTest(any());
  }
}
