package com.reprise.symptom;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.reprise.security.crypto.FieldDecryptionException;
import com.reprise.sync.SyncEntityType;
import com.reprise.sync.SyncRecord;

/**
 * Loads the selected feed rows in their keyset-query order.
 *
 * <p>When a bulk load fails because an encrypted field cannot be decrypted, the batch is retried
 * one id at a time solely to log the failing entity type and id at ERROR. The pull still fails as a
 * whole and returns no records or cursor.
 */
final class SymptomFeedLoader {

  private static final Logger LOG = LoggerFactory.getLogger(SymptomFeedLoader.class);

  private SymptomFeedLoader() {}

  static <T> List<SyncRecord> load(
      SyncEntityType type,
      List<UUID> ids,
      Function<List<UUID>, List<T>> bulkLoad,
      Function<UUID, Optional<T>> singleLoad,
      Function<T, UUID> idOf,
      Function<T, SyncRecord> toRecord) {
    if (ids.isEmpty()) {
      return List.of();
    }
    List<T> loaded;
    try {
      loaded = bulkLoad.apply(ids);
    } catch (RuntimeException failure) {
      if (!FieldDecryptionException.inCauseChain(failure)) {
        throw failure;
      }
      for (UUID id : ids) {
        try {
          singleLoad.apply(id);
        } catch (RuntimeException one) {
          if (FieldDecryptionException.inCauseChain(one)) {
            LOG.error("Field decryption failed: type={} id={}", type, id);
          }
          throw one;
        }
      }
      throw failure;
    }
    Map<UUID, T> rows = loaded.stream().collect(Collectors.toMap(idOf, Function.identity()));
    return ids.stream().map(rows::get).filter(Objects::nonNull).map(toRecord).toList();
  }
}
