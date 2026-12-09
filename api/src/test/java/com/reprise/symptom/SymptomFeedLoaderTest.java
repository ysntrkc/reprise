package com.reprise.symptom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.reprise.common.util.UuidV7;
import com.reprise.fixture.CapturedLog;
import com.reprise.security.crypto.FieldDecryptionException;
import com.reprise.sync.SyncEntityType;
import com.reprise.sync.SyncRecord;

import ch.qos.logback.classic.Level;

class SymptomFeedLoaderTest {

  private static final SyncEntityType TYPE = SyncEntityType.SYMPTOM_ENTRY;
  private static final Instant NOW = Instant.parse("2026-09-20T09:00:00Z");

  @Test
  void should_returnEmptyList_when_idsIsEmpty() {
    List<SyncRecord> records =
        SymptomFeedLoader.load(
            TYPE, List.of(), ids -> List.of(), id -> Optional.empty(), item -> null, item -> null);

    assertThat(records).isEmpty();
  }

  @Test
  void should_rethrowOriginalFailure_when_bulkLoadThrowsNonDecryptionException() {
    UUID id = UuidV7.generate();
    IllegalStateException failure = new IllegalStateException("database timeout");
    AtomicInteger singleCalls = new AtomicInteger();

    assertThatThrownBy(
            () ->
                SymptomFeedLoader.load(
                    TYPE,
                    List.of(id),
                    ids -> {
                      throw failure;
                    },
                    probeId -> {
                      singleCalls.incrementAndGet();
                      return Optional.empty();
                    },
                    item -> null,
                    item -> null))
        .isSameAs(failure);

    assertThat(singleCalls.get()).isZero();
  }

  @Test
  void should_retryOneAtATimeAndLogBadId_when_bulkLoadHitsDecryptionFailure() {
    UUID goodId = UuidV7.generate();
    UUID badId = UuidV7.generate();
    List<UUID> ids = List.of(goodId, badId);

    FieldDecryptionException decryptFailure = new FieldDecryptionException();
    RuntimeException bulkException = new RuntimeException("wrapped bulk", decryptFailure);
    RuntimeException singleException = new RuntimeException("wrapped single", decryptFailure);

    try (CapturedLog log = CapturedLog.raisingToDebug()) {
      assertThatThrownBy(
              () ->
                  SymptomFeedLoader.load(
                      TYPE,
                      ids,
                      batch -> {
                        throw bulkException;
                      },
                      id -> {
                        if (id.equals(badId)) {
                          throw singleException;
                        }
                        return Optional.of(id.toString());
                      },
                      item -> null,
                      item -> null))
          .isSameAs(singleException);

      assertThat(log.events())
          .anySatisfy(
              event -> {
                assertThat(event.getLevel()).isEqualTo(Level.ERROR);
                assertThat(event.getLoggerName())
                    .isEqualTo("com.reprise.symptom.SymptomFeedLoader");
                assertThat(event.getFormattedMessage()).contains("SYMPTOM_ENTRY", badId.toString());
              });
    }
  }

  @Test
  void should_rethrowBulkFailure_when_noSingleLoadReproducesDecryptionFailure() {
    UUID id = UuidV7.generate();
    FieldDecryptionException decryptFailure = new FieldDecryptionException();
    RuntimeException bulkException = new RuntimeException("wrapped bulk", decryptFailure);

    assertThatThrownBy(
            () ->
                SymptomFeedLoader.load(
                    TYPE,
                    List.of(id),
                    batch -> {
                      throw bulkException;
                    },
                    probeId -> Optional.of("recovered"),
                    item -> id,
                    item -> new SyncRecord(TYPE, id, NOW, null, null)))
        .isSameAs(bulkException);
  }
}
