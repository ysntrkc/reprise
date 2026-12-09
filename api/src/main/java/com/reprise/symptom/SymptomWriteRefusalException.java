package com.reprise.symptom;

import com.reprise.sync.ConflictReason;

final class SymptomWriteRefusalException extends RuntimeException {

  private final ConflictReason reason;
  private final Integer serverVersion;

  SymptomWriteRefusalException(ConflictReason reason, Integer serverVersion) {
    super("Symptom write refused");
    this.reason = reason;
    this.serverVersion = serverVersion;
  }

  ConflictReason reason() {
    return reason;
  }

  Integer serverVersion() {
    return serverVersion;
  }
}
