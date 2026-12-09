package com.reprise.user;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.reprise.user.dto.response.UserResponse;

@Mapper(componentModel = "spring")
public interface UserMapper {

  default Instant deletionScheduledFor(User user) {
    return user.getDeletionRequestedAt() == null
        ? null
        : user.getDeletionRequestedAt().plus(30, ChronoUnit.DAYS);
  }

  @Mapping(target = "deletionScheduledFor", expression = "java(deletionScheduledFor(user))")
  UserResponse toResponse(User user);
}
