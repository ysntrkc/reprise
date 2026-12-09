package com.reprise.common.entity;

import java.time.Instant;

/** Implemented by roots that store the client timestamp and the version that wrote it. */
public interface ClientStamped {

  Instant getClientUpdatedAt();

  void setClientStampVersion(Integer version);
}
