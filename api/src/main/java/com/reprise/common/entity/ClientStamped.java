package com.reprise.common.entity;

import java.time.Instant;
import java.util.UUID;

/** Roots that store the client timestamp, version and mutation id of a stamped write. */
public interface ClientStamped {

  Instant getClientUpdatedAt();

  void setClientStampVersion(Integer version);

  void setClientMutationId(UUID mutationId);
}
