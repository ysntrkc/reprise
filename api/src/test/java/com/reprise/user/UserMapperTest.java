package com.reprise.user;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

import com.reprise.common.util.UuidV7;
import com.reprise.user.dto.response.UserResponse;

/**
 * CLAUDE.md says not to test generated mappers, and this is the documented exception: the assertion
 * is not about mapping logic but about the annotation-processor chain. If MapStruct ever runs
 * before Lombok, every field below comes back null and the build stays green.
 */
class UserMapperTest {

  private final UserMapper mapper = Mappers.getMapper(UserMapper.class);

  @Test
  void should_copyEveryExposedField_when_userIsMapped() {
    // given
    UUID id = UuidV7.generate();
    User user = new User();
    user.setId(id);
    user.setEmail("mapped@example.com");
    user.setPasswordHash("$2a$12$notarealhash");
    user.setDisplayName("Mapped User");
    user.setLocale("en-GB");
    user.setUnitSystem(UnitSystem.METRIC);
    user.setTimezone("Europe/Istanbul");
    user.setRole(Role.USER);

    // when
    UserResponse response = mapper.toResponse(user);

    // then
    assertThat(response.id()).isEqualTo(id);
    assertThat(response.email()).isEqualTo("mapped@example.com");
    assertThat(response.displayName()).isEqualTo("Mapped User");
    assertThat(response.locale()).isEqualTo("en-GB");
    assertThat(response.unitSystem()).isEqualTo(UnitSystem.METRIC);
    assertThat(response.timezone()).isEqualTo("Europe/Istanbul");
    assertThat(response.role()).isEqualTo(Role.USER);
    assertThat(response.deletionScheduledFor()).isNull();
  }

  @Test
  void should_mapDeletionScheduledFor_when_userHasDeletionRequestedAt() {
    // given
    User user = new User();
    user.setDeletionRequestedAt(Instant.parse("2026-09-27T10:00:00Z"));

    // when
    UserResponse response = mapper.toResponse(user);

    // then
    assertThat(response.deletionScheduledFor()).isEqualTo(Instant.parse("2026-10-27T10:00:00Z"));
  }

  @Test
  void should_haveNoFieldCapableOfCarryingTheHash_when_responseIsInspected() {
    // given / when: a response type with no such field cannot leak one by mistake later
    var fieldNames =
        java.util.Arrays.stream(UserResponse.class.getRecordComponents())
            .map(java.lang.reflect.RecordComponent::getName)
            .toList();

    // then
    assertThat(fieldNames).doesNotContain("passwordHash", "password");
  }
}
