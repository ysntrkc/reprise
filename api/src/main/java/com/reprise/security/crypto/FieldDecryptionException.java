package com.reprise.security.crypto;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

public class FieldDecryptionException extends RuntimeException {

  public FieldDecryptionException() {
    super("Encrypted field could not be read");
  }

  /**
   * Returns whether {@code failure} or any of its causes is a field-decryption failure.
   *
   * <p>A repeated cause ends the search, so malformed exception graphs cannot make the caller loop
   * forever.
   */
  public static boolean inCauseChain(Throwable failure) {
    Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    for (Throwable cause = failure; cause != null && seen.add(cause); cause = cause.getCause()) {
      if (cause instanceof FieldDecryptionException) {
        return true;
      }
    }
    return false;
  }
}
