package com.reprise.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.reprise.user.CredentialsChangeRecorder;
import com.reprise.user.Role;
import com.reprise.user.User;
import com.reprise.user.UserRepository;

class AccountPurgeJobTest {

  private static final Instant NOW = Instant.parse("2026-09-27T03:30:00Z");
  private static final Instant CUTOFF = NOW.minus(30, ChronoUnit.DAYS);

  @Test
  void should_purgeExactlyDueUser_when_swept() {
    // Given
    UUID due = UUID.randomUUID();
    RecordingService service = new RecordingService(null);

    // When
    new AccountPurgeJob(dueUsers(List.of(due)), service, Clock.fixed(NOW, ZoneOffset.UTC)).sweep();

    // Then
    assertThat(service.purged).containsExactly(due);
    assertThat(service.cutoffs).containsExactly(CUTOFF);
  }

  @Test
  void should_continueWithLaterUsers_when_onePurgeFails() {
    // Given
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();
    RecordingService service = new RecordingService(first);

    // When
    new AccountPurgeJob(dueUsers(List.of(first, second)), service, Clock.fixed(NOW, ZoneOffset.UTC))
        .sweep();

    // Then
    assertThat(service.purged).containsExactly(first, second);
    assertThat(service.cutoffs).containsExactly(CUTOFF, CUTOFF);
  }

  @Test
  void should_purgeInForeignKeyOrderAndForgetBeforeDeletingUser_when_exactlyDue() {
    // Given
    ServiceFixture fixture = new ServiceFixture();
    UUID a = fixture.user(Role.USER, CUTOFF);
    UUID b = fixture.user(Role.USER, null);

    // When
    fixture.service().purgeDueUser(a, CUTOFF);

    // Then
    assertThat(fixture.events)
        .containsExactly(
            "purger1", "purger2", "purger3", "purger4", "purger5", "purger6", "purger7", "purger8",
            "purger9", "forget", "users");
    assertThat(fixture.users).doesNotContainKey(a).containsKey(b);
  }

  @Test
  void should_keepTheLastAdmin_when_roleChangedAfterRequest() {
    // Given
    ServiceFixture fixture = new ServiceFixture();
    UUID admin = fixture.user(Role.ADMIN, CUTOFF);
    UUID other = fixture.user(Role.USER, null);

    // When
    fixture.service().purgeDueUser(admin, CUTOFF);

    // Then
    assertThat(fixture.events).isEmpty();
    assertThat(fixture.users).containsKeys(admin, other);
  }

  private UserRepository dueUsers(List<UUID> ids) {
    return (UserRepository)
        Proxy.newProxyInstance(
            UserRepository.class.getClassLoader(),
            new Class<?>[] {UserRepository.class},
            (proxy, method, arguments) -> {
              if (method.getName().equals("findDueIds")) {
                assertThat(arguments).containsExactly(CUTOFF);
                return ids;
              }
              throw new UnsupportedOperationException(method.getName());
            });
  }

  private static final class RecordingService extends AccountPurgeService {
    private final UUID failureId;
    private final List<UUID> purged = new ArrayList<>();
    private final List<Instant> cutoffs = new ArrayList<>();

    private RecordingService(UUID failureId) {
      super(null, List.of(), null);
      this.failureId = failureId;
    }

    @Override
    public void purgeDueUser(UUID userId, Instant cutoff) {
      purged.add(userId);
      cutoffs.add(cutoff);
      if (userId.equals(failureId)) {
        throw new IllegalStateException("private data");
      }
    }
  }

  private static final class ServiceFixture {
    private final Map<UUID, User> users = new ConcurrentHashMap<>();
    private final List<String> events = new ArrayList<>();

    private UUID user(Role role, Instant requestedAt) {
      UUID id = UUID.randomUUID();
      User user = new User();
      user.setId(id);
      user.setRole(role);
      user.setDeletionRequestedAt(requestedAt);
      users.put(id, user);
      return id;
    }

    private AccountPurgeService service() {
      AccountPurgeService service = new AccountPurgeService(repository(), purgers(), recorder());
      service.validatePurgers();
      return service;
    }

    private UserRepository repository() {
      return (UserRepository)
          Proxy.newProxyInstance(
              UserRepository.class.getClassLoader(),
              new Class<?>[] {UserRepository.class},
              (proxy, method, arguments) ->
                  switch (method.getName()) {
                    case "findByIdForUpdate" -> Optional.ofNullable(users.get(arguments[0]));
                    case "countByRole" ->
                        users.values().stream()
                            .filter(user -> user.getRole() == arguments[0])
                            .count();
                    case "purgeById" -> {
                      events.add("users");
                      yield users.remove(arguments[0]) == null ? 0 : 1;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                  });
    }

    private List<AccountPurger> purgers() {
      return IntStream.rangeClosed(1, 9)
          .<AccountPurger>mapToObj(
              position ->
                  new AccountPurger() {
                    @Override
                    public int order() {
                      return position;
                    }

                    @Override
                    public int purgeUser(UUID userId) {
                      events.add("purger" + position);
                      return 1;
                    }
                  })
          .toList();
    }

    private CredentialsChangeRecorder recorder() {
      return new CredentialsChangeRecorder() {
        @Override
        public void recordChange(User user, Instant at) {
          throw new UnsupportedOperationException();
        }

        @Override
        public void forget(UUID userId) {
          events.add("forget");
        }
      };
    }
  }
}
