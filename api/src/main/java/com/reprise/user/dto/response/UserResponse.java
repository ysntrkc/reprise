package com.reprise.user.dto.response;

import java.time.Instant;
import java.util.UUID;

import com.reprise.user.Role;
import com.reprise.user.UnitSystem;

/** The profile as the client sees it. Deliberately has no field able to carry a credential. */
public record UserResponse(
    UUID id,
    String email,
    String displayName,
    String locale,
    UnitSystem unitSystem,
    String timezone,
    Role role,
    Instant createdAt,
    Instant deletionScheduledFor) {}
