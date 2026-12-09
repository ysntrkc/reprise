package com.reprise.routine.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;

public record CreateRoutineShareRequest(@Email @Size(max = 255) String email, @Valid Link link) {
  public record Link(boolean reusable, Integer expiresInDays) {}
}
