package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.reprise.common.dto.CursorRequest;
import com.reprise.common.util.CursorCodec;
import com.reprise.common.util.CursorCodec.InstantPosition;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.InvalidRequestException;
import com.reprise.sync.dto.response.PullResponse;

import tools.jackson.databind.ObjectMapper;

/**
 * {@link PullAssembler} is the class that matters most in the change feed: the safety lag it
 * applies to the returned cursor is what keeps a row whose transaction committed after the pull ran
 * from being silently skipped forever. See the class's own javadoc for the full argument; these
 * tests pin both directions of it, plus the merge and tombstone-separation behaviour the assembler
 * is also responsible for.
 */
class PullAssemblerTest {

  private static final Instant FROZEN = Instant.parse("2026-08-21T12:00:00Z");
  private static final UUID USER = UuidV7.generate();
  private static final UUID ID = UuidV7.generate();
  private static final UUID OTHER_ID = UuidV7.generate();
  private static final UUID ZERO_ID = new UUID(0L, 0L);

  /** What a caller that named no types is resolved to before the assembler ever sees it. */
  private static final Set<SyncEntityType> ALL = EnumSet.allOf(SyncEntityType.class);

  private final SyncHandler handler = mock(SyncHandler.class);
  private SyncHandlerFactory factory;
  private PullAssembler assembler;

  @BeforeEach
  void setUp() {
    // The factory indexes handlers by type in its constructor, so the stub must be in place
    // before it runs, or it indexes a null key.
    when(handler.type()).thenReturn(SyncEntityType.ROUTINE);
    factory = new SyncHandlerFactory(List.of(handler));
    assembler = new PullAssembler(factory, Clock.fixed(FROZEN, ZoneOffset.UTC), new ObjectMapper());
  }

  @Test
  void should_rewindTheCursor_when_theLastRowIsNewerThanTheLagHorizon() {
    // given: a row updated 1 second ago, inside the 5-second lag window
    Instant recent = FROZEN.minusSeconds(1);
    when(handler.pull(eq(USER), any(), anyInt())).thenReturn(List.of(record(recent, ID)));

    // when
    PullResponse response = assembler.pull(USER, null, 50, false, ALL);

    // then: the cursor sits at the horizon, not at the row — a transaction that flushed
    // before this pull but commits after it must come back rather than be skipped
    assertThat(CursorCodec.decodeInstant(response.nextCursor()).updatedAt())
        .isEqualTo(FROZEN.minusSeconds(5));
    // and its tie-break is the all-zero id, the lowest there is: the next pull resumes strictly
    // after (horizon, zeroId), so every row actually stamped at the horizon is still ahead of it.
    // Carrying the row's own id here would cut every sibling sharing that instant with a lower one.
    assertThat(CursorCodec.decodeInstant(response.nextCursor()).id()).isEqualTo(ZERO_ID);
  }

  @Test
  void should_useTheLastRow_when_itIsOlderThanTheLagHorizon() {
    // given: a row from an hour ago, well outside the window
    Instant old = FROZEN.minusSeconds(3600);
    when(handler.pull(eq(USER), any(), anyInt())).thenReturn(List.of(record(old, ID)));

    // when
    PullResponse response = assembler.pull(USER, null, 50, false, ALL);

    // then: no reason to rewind past real progress
    assertThat(CursorCodec.decodeInstant(response.nextCursor()).updatedAt()).isEqualTo(old);
    assertThat(CursorCodec.decodeInstant(response.nextCursor()).id()).isEqualTo(ID);
  }

  @Test
  void should_separateTombstonesFromChanges_when_bothArePresent() {
    // given: one live row and one tombstone, both old enough to escape the lag
    Instant old = FROZEN.minusSeconds(3600);
    SyncRecord live =
        new SyncRecord(SyncEntityType.ROUTINE, ID, old, null, Map.of("value", "live payload"));
    SyncRecord gone =
        new SyncRecord(SyncEntityType.ROUTINE, OTHER_ID, old.plusMillis(1), old, null);
    when(handler.pull(eq(USER), any(), anyInt())).thenReturn(List.of(live, gone));

    // when
    PullResponse response = assembler.pull(USER, null, 50, false, ALL);

    // then: a tombstone carries an id and a deletedAt, and never a payload
    assertThat(response.changes()).hasSize(1);
    assertThat(response.changes().getFirst().fields()).containsEntry("value", "live payload");
    assertThat(response.deletions()).hasSize(1);
    assertThat(response.deletions().get(0).entityId()).isEqualTo(OTHER_ID);
    assertThat(response.deletions().get(0).deletedAt()).isEqualTo(old);
  }

  @Test
  void should_reportHasMore_when_theHandlerReturnsMoreThanThePageSize() {
    // given: three rows though only two were asked for. The assembler over-fetches by one per
    // handler — the same trick CursorPage.ofEncoded uses for every other list endpoint — so
    // "exactly enough" and "more waiting" are never confused by a page that merely happens to
    // land exactly on the limit.
    Instant old = FROZEN.minusSeconds(3600);
    List<SyncRecord> overfetched =
        IntStream.range(0, 3).mapToObj(i -> record(old.plusMillis(i), UuidV7.generate())).toList();
    when(handler.pull(eq(USER), any(), eq(3))).thenReturn(overfetched);

    // when
    PullResponse response = assembler.pull(USER, null, 2, false, ALL);

    // then: the extra row proves more exists but is never itself returned
    assertThat(response.changes()).hasSize(2);
    assertThat(response.hasMore()).isTrue();
  }

  @Test
  void should_preserveBothRows_when_twoHandlersShareAnUpdatedAtToTheMicrosecond() {
    // given: a second handler registered alongside the first, and two records — one from each
    // handler — sharing the same instant to the microsecond. Only their ids differ.
    SyncHandler otherHandler = mock(SyncHandler.class);
    when(otherHandler.type()).thenReturn(SyncEntityType.WORKOUT_SESSION);
    SyncHandlerFactory twoHandlerFactory = new SyncHandlerFactory(List.of(handler, otherHandler));
    PullAssembler twoHandlerAssembler =
        new PullAssembler(
            twoHandlerFactory, Clock.fixed(FROZEN, ZoneOffset.UTC), new ObjectMapper());

    Instant tied = FROZEN.minusSeconds(3600);
    UUID lowerId = new UUID(0L, 1L);
    UUID higherId = new UUID(0L, 2L);
    SyncRecord fromFirstHandler =
        new SyncRecord(
            SyncEntityType.ROUTINE, lowerId, tied, null, Map.of("value", "routine payload"));
    SyncRecord fromSecondHandler =
        new SyncRecord(
            SyncEntityType.WORKOUT_SESSION,
            higherId,
            tied,
            null,
            Map.of("value", "session payload"));
    when(handler.pull(eq(USER), any(), anyInt())).thenReturn(List.of(fromFirstHandler));
    when(otherHandler.pull(eq(USER), any(), anyInt())).thenReturn(List.of(fromSecondHandler));

    // when
    PullResponse response = twoHandlerAssembler.pull(USER, null, 50, false, ALL);

    // then: both survive the merge, in id order rather than handler-registration order. The two
    // orders are made to disagree on purpose: SyncEntityType declares WORKOUT_SESSION before
    // ROUTINE and SyncHandlerFactory hands back its EnumMap values in declaration order, so the
    // session's rows reach the merge first. Only the id tie-break can put the routine ahead of it
    // — give the session the lower id instead and this expectation holds with no tie-break at all.
    assertThat(response.changes())
        .extracting(change -> change.fields().get("value"))
        .containsExactly("routine payload", "session payload");
  }

  @Test
  void should_deriveTheHorizonFromTheReadingTakenBeforeTheFanOut_when_theFanOutTakesTime() {
    // given: a clock that advances a minute after its first reading, and a handler whose query
    // consumes a reading of its own — the fan-out runs at some instant, and every reading taken
    // after it is newer than the snapshot those queries actually saw.
    AdvancingClock advancing = new AdvancingClock();
    PullAssembler advancingAssembler = new PullAssembler(factory, advancing, new ObjectMapper());
    Instant recent = FROZEN.minusSeconds(1);
    when(handler.pull(eq(USER), any(), anyInt()))
        .thenAnswer(
            invocation -> {
              advancing.instant();
              return List.of(record(recent, ID));
            });

    // when
    PullResponse response = advancingAssembler.pull(USER, null, 50, false, ALL);

    // then: both the reported serverTime and the horizon come from the reading taken *before* the
    // queries ran. Reading after them shortens the effective margin by however long the fan-out
    // took, and a row committing inside that difference is skipped for good.
    assertThat(response.serverTime()).isEqualTo(FROZEN);
    assertThat(CursorCodec.decodeInstant(response.nextCursor()).updatedAt())
        .isEqualTo(FROZEN.minus(PullAssembler.LAG));
  }

  @Test
  void should_advanceTheCursorToTheHorizon_when_thePageIsEmptyAndTheHeldPositionIsAncient() {
    // given: a client holding an hour-old watermark, and nothing new to send it
    InstantPosition held = new InstantPosition(FROZEN.minusSeconds(3600), ID);
    when(handler.pull(eq(USER), any(), anyInt())).thenReturn(List.of());

    // when
    PullResponse response = assembler.pull(USER, CursorCodec.encode(held), 50, false, ALL);

    // then: never null — null means "end of list" everywhere else in this codebase, and a client
    // that read it that way and fell back to serverTime would step over exactly the in-flight
    // transactions the lag exists to protect. And not the stale position echoed back either: an
    // empty page means no row was withheld, and by the lag's guarantee nothing stamped at or
    // before the horizon can still be uncommitted, so the horizon cannot skip. Echoing would
    // leave an ancient cursor ancient forever, one useless page at a time.
    assertThat(response.nextCursor()).isNotNull();
    assertThat(CursorCodec.decodeInstant(response.nextCursor()))
        .isEqualTo(new InstantPosition(FROZEN.minus(PullAssembler.LAG), ZERO_ID));
  }

  @Test
  void should_keepTheHeldPosition_when_thePageIsEmptyAndItIsNewerThanTheHorizon() {
    // given: a watermark inside the lag window, ahead of the horizon this pull would offer
    InstantPosition held = new InstantPosition(FROZEN.minusSeconds(1), ID);
    when(handler.pull(eq(USER), any(), anyInt())).thenReturn(List.of());

    // when
    PullResponse response = assembler.pull(USER, CursorCodec.encode(held), 50, false, ALL);

    // then: the later of the two, not the horizon unconditionally. Handing back a position older
    // than the one the caller already holds would re-serve pages it has read, every poll, forever.
    assertThat(CursorCodec.decodeInstant(response.nextCursor())).isEqualTo(held);
  }

  @Test
  void should_returnTheHorizon_when_thePageIsEmptyOnAFirstEverPull() {
    // given: a client with no watermark at all, and nothing to send it
    when(handler.pull(eq(USER), any(), anyInt())).thenReturn(List.of());

    // when
    PullResponse response = assembler.pull(USER, null, 50, false, ALL);

    // then: with no position of the caller's to be later than it, the horizon is the answer —
    // and still not null, so the caller has a watermark to store rather than an "end of list"
    // it would have to replace with serverTime, stepping over the lag window as it did so.
    assertThat(CursorCodec.decodeInstant(response.nextCursor()))
        .isEqualTo(new InstantPosition(FROZEN.minus(PullAssembler.LAG), ZERO_ID));
  }

  @Test
  void should_startFromTheBeginning_when_theCursorParameterIsPresentButEmpty() {
    // given: `?cursor=` in the query string, which Spring binds as "" rather than null — a client
    // that always writes the parameter and leaves it empty before its first successful pull
    when(handler.pull(eq(USER), any(), anyInt())).thenReturn(List.of(record(FROZEN, ID)));

    // when
    PullResponse response = assembler.pull(USER, "", 50, false, ALL);

    // then: treated as no position at all, not handed to the codec — which refuses a blank string
    // and would turn a first pull into a 400 the client cannot act on
    ArgumentCaptor<InstantPosition> position = ArgumentCaptor.forClass(InstantPosition.class);
    verify(handler).pull(eq(USER), position.capture(), anyInt());
    assertThat(position.getValue()).isNull();
    assertThat(response.changes()).hasSize(1);
  }

  @Test
  void should_rewindToTheHorizon_when_theLastRowSitsExactlyOnIt() {
    // given: a row stamped at the horizon instant itself, to the microsecond
    Instant onTheHorizon = FROZEN.minus(PullAssembler.LAG);
    when(handler.pull(eq(USER), any(), anyInt())).thenReturn(List.of(record(onTheHorizon, ID)));

    // when
    PullResponse response = assembler.pull(USER, null, 50, false, ALL);

    // then: the boundary belongs to the horizon branch, so the zero-id tie-break still applies.
    // Treating it as the row's own position would resume strictly after (horizon, ID), and a
    // sibling sharing that instant with a lower id would be cut by the keyset predicate's id half.
    assertThat(CursorCodec.decodeInstant(response.nextCursor()).updatedAt())
        .isEqualTo(onTheHorizon);
    assertThat(CursorCodec.decodeInstant(response.nextCursor()).id()).isEqualTo(ZERO_ID);
  }

  @Test
  void should_notReportHasMore_when_thePageLandsExactlyOnTheLimit() {
    // given: exactly two rows for a page of two, though three were asked for. The other half of
    // the over-fetch contract: the extra row is the only signal, so its absence must read as "no
    // more" — a full page is not by itself evidence that anything was truncated.
    Instant old = FROZEN.minusSeconds(3600);
    List<SyncRecord> exactlyEnough =
        IntStream.range(0, 2).mapToObj(i -> record(old.plusMillis(i), UuidV7.generate())).toList();
    when(handler.pull(eq(USER), any(), eq(3))).thenReturn(exactlyEnough);

    // when
    PullResponse response = assembler.pull(USER, null, 2, false, ALL);

    // then
    assertThat(response.changes()).hasSize(2);
    assertThat(response.hasMore()).isFalse();
  }

  @Test
  void should_askTheHandlerForTheClampedLimitPlusOne_when_theLimitIsOutOfRange() {
    // given: limit 0, which CursorRequest reads as "unspecified" and replaces with its default of
    // 50 — the feed is a list endpoint and does not get to disagree about how big a page may be
    when(handler.pull(eq(USER), any(), anyInt())).thenReturn(List.of());

    // when
    assembler.pull(USER, null, 0, false, ALL);

    // then: 51 rather than 1, so the over-fetch rides on the limit CursorRequest decided and not
    // on the raw parameter
    verify(handler).pull(USER, null, CursorRequest.DEFAULT_LIMIT + 1);
  }

  @Test
  void should_ignoreTheCursor_when_fullIsRequested() {
    // given: a client holding a perfectly valid cursor that nonetheless predates the tombstone
    // horizon, so an incremental pull from it would silently miss deletions it can never learn
    // about — the one case spec §4.4 says has to reload wholesale
    InstantPosition stale = new InstantPosition(FROZEN.minusSeconds(3600), ID);
    when(handler.pull(eq(USER), any(), anyInt())).thenReturn(List.of());

    // when
    PullResponse response = assembler.pull(USER, CursorCodec.encode(stale), 50, true, ALL);

    // then: the handler is walked from no position at all, not from the cursor that was sent
    ArgumentCaptor<InstantPosition> position = ArgumentCaptor.forClass(InstantPosition.class);
    verify(handler).pull(eq(USER), position.capture(), anyInt());
    assertThat(position.getValue()).isNull();

    // and: nothing is echoed back. Handing the discarded watermark back would tell the caller the
    // position it asked to ignore is still good. With no position to be later than it, the
    // empty-page rule gives the same answer a first-ever pull gets — the horizon, and never null:
    // this caller is the one furthest behind, and it is the one that can least afford to read
    // "end of list" and fall back to serverTime across the window the lag exists to protect.
    assertThat(CursorCodec.decodeInstant(response.nextCursor()))
        .isEqualTo(new InstantPosition(FROZEN.minus(PullAssembler.LAG), ZERO_ID));
  }

  @Test
  void should_tolerateAnUnreadableCursor_when_fullIsRequested() {
    // given: the client this route exists for — one whose stored cursor is corrupt, or is a
    // version-1 one from a much older build. Refusing it with a 400 would leave the only client
    // that has no alternative to a full reload unable to ask for one.
    when(handler.pull(eq(USER), any(), anyInt())).thenReturn(List.of());

    // when / then: not decoded at all on this path, so it cannot be refused. Decoding it and
    // discarding the result would pass every other test in this class and still fail this one.
    assertThatCode(() -> assembler.pull(USER, "bm90LWEtY3Vyc29y", 50, true, ALL))
        .doesNotThrowAnyException();
  }

  @Test
  void should_refuseAnUnreadableCursor_when_thePullIsIncremental() {
    // given: the same unreadable payload on the incremental path, where it is the client's own
    // corrupt state and not a request to start over
    when(handler.pull(eq(USER), any(), anyInt())).thenReturn(List.of());

    // when / then: a 400 through GlobalExceptionHandler. Swallowing it and walking from no
    // position would answer 200 with the entire feed and no indication anything was wrong —
    // silently converting one client's broken cursor into a full resync it never asked for.
    assertThatThrownBy(() -> assembler.pull(USER, "bm90LWEtY3Vyc29y", 50, false, ALL))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void should_resumeFromTheCursorAFullPullReturned_when_theFollowUpPullIsIncremental() {
    // given: page one of a full reload, ending on a row old enough to escape the lag
    Instant old = FROZEN.minusSeconds(3600);
    when(handler.pull(eq(USER), any(), anyInt())).thenReturn(List.of(record(old, ID)));
    PullResponse firstPage = assembler.pull(USER, null, 50, true, ALL);

    // when: the continuation. full is flipped off — re-sending full=true with this cursor would
    // ignore it and hand back page one again, forever, since full ignores the cursor on every
    // page and not only on the first.
    assembler.pull(USER, firstPage.nextCursor(), 50, false, ALL);

    // then: the second call resumes exactly where the first stopped
    ArgumentCaptor<InstantPosition> position = ArgumentCaptor.forClass(InstantPosition.class);
    verify(handler, times(2)).pull(eq(USER), position.capture(), anyInt());
    assertThat(position.getAllValues().get(0)).isNull();
    assertThat(position.getAllValues().get(1)).isEqualTo(new InstantPosition(old, ID));
  }

  @Test
  void should_declareTheEntityTypeOnEveryChange_when_assemblingAPage() {
    // given: one live routine row
    when(handler.pull(eq(USER), any(), anyInt()))
        .thenReturn(List.of(record(FROZEN.minusSeconds(30), ID)));

    // when
    PullResponse response = assembler.pull(USER, null, 50, false, ALL);

    // then: the type the handler already knew survives into the response
    assertThat(response.changes()).hasSize(1);
    assertThat(response.changes().getFirst().entityType()).isEqualTo(SyncEntityType.ROUTINE);
  }

  private static SyncRecord record(Instant updatedAt, UUID id) {
    return new SyncRecord(
        SyncEntityType.ROUTINE, id, updatedAt, null, Map.of("marker", "payload " + id));
  }

  /**
   * Reads {@link #FROZEN} once and a minute later on every reading after that. A fixed clock cannot
   * express the one question this needs answered — <em>which</em> of two readings the assembler
   * used — and {@link Clock} is a class with a documented contract, so it is subclassed rather than
   * mocked.
   */
  private static final class AdvancingClock extends Clock {

    private boolean alreadyRead;

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      if (alreadyRead) {
        return FROZEN.plusSeconds(60);
      }
      alreadyRead = true;
      return FROZEN;
    }
  }

  /**
   * The feed is one merged cursor over every type, so a client too old to read one of them used to
   * have only bad options: mirror it wrongly, drop it, or stall the whole feed on it. Naming the
   * types it understands lets the server withhold the rest — and say what it withheld, so "you are
   * behind" becomes something the server states rather than something the client infers from its
   * own failure to classify a row.
   */
  @Test
  void should_askOnlyTheHandlersTheCallerCanRead_when_someTypesAreWithheld() {
    // given: two handlers, and a caller that can read only one of the types
    SyncHandler places = mock(SyncHandler.class);
    when(places.type()).thenReturn(SyncEntityType.PLACE);
    when(handler.pull(any(), any(), anyInt())).thenReturn(List.of());
    PullAssembler subset = assemblerOf(handler, places);

    // when
    subset.pull(USER, null, 10, false, Set.of(SyncEntityType.ROUTINE));

    // then: the handler for the type the caller cannot read is never asked. Not filtered after the
    // fact — the query is never issued, so a withheld type costs nothing to serve.
    verify(handler).pull(eq(USER), any(), anyInt());
    verify(places, times(0)).pull(any(), any(), anyInt());
  }

  @Test
  void should_nameWhatItWithheld_when_someTypesAreNotRequested() {
    // given
    SyncHandler places = mock(SyncHandler.class);
    when(places.type()).thenReturn(SyncEntityType.PLACE);
    when(handler.pull(any(), any(), anyInt())).thenReturn(List.of());
    PullAssembler subset = assemblerOf(handler, places);

    // when
    PullResponse response = subset.pull(USER, null, 10, false, Set.of(SyncEntityType.ROUTINE));

    // then: withholding without saying so would turn a loud stall into a table that is silently
    // and permanently empty — strictly worse than the failure this parameter removes
    assertThat(response.omittedTypes()).containsExactly(SyncEntityType.PLACE);
  }

  @Test
  void should_withholdAndNameBothSymptomTypes_when_theClientCannotReadThem() {
    // Given
    SyncHandler entry = mock(SyncHandler.class);
    SyncHandler issue = mock(SyncHandler.class);
    when(entry.type()).thenReturn(SyncEntityType.SYMPTOM_ENTRY);
    when(issue.type()).thenReturn(SyncEntityType.SYMPTOM_ISSUE);
    when(handler.pull(eq(USER), any(), anyInt())).thenReturn(List.of());
    PullAssembler subject = assemblerOf(handler, entry, issue);

    // When
    PullResponse response = subject.pull(USER, null, 10, false, Set.of(SyncEntityType.ROUTINE));

    // Then
    verify(entry, times(0)).pull(any(), any(), anyInt());
    verify(issue, times(0)).pull(any(), any(), anyInt());
    assertThat(response.omittedTypes())
        .containsExactly(SyncEntityType.SYMPTOM_ENTRY, SyncEntityType.SYMPTOM_ISSUE);
  }

  @Test
  void should_askEveryHandlerAndOmitNothing_when_theCallerCanReadEveryType() {
    // given: the resolved form of a request that named no types at all
    SyncHandler places = mock(SyncHandler.class);
    when(places.type()).thenReturn(SyncEntityType.PLACE);
    when(places.pull(any(), any(), anyInt())).thenReturn(List.of());
    when(handler.pull(any(), any(), anyInt())).thenReturn(List.of());
    PullAssembler subset = assemblerOf(handler, places);

    // when
    PullResponse response = subset.pull(USER, null, 10, false, ALL);

    // then
    verify(handler).pull(eq(USER), any(), anyInt());
    verify(places).pull(eq(USER), any(), anyInt());
    assertThat(response.omittedTypes()).isEmpty();
  }

  @Test
  void should_omitOnlyTypesItActuallyServes_when_theCallerCanReadMoreThanThisServerHas() {
    // given: a client deployed ahead of the server, naming a type no handler here implements
    when(handler.pull(any(), any(), anyInt())).thenReturn(List.of());

    // when
    PullResponse response = assembler.pull(USER, null, 10, false, ALL);

    // then: `omittedTypes` is a statement about this server's own handlers, not about the enum.
    // Listing a type it cannot serve would tell the client to go looking for a newer bundle that
    // would not help it.
    assertThat(response.omittedTypes()).isEmpty();
  }

  @Test
  void should_serveNothingAndOmitEverything_when_theCallerCanReadNoTypeThisServerHas() {
    // given: the far end of that skew. Falling back to "send everything" here would hand the
    // client exactly the rows it has just said it cannot read.
    when(handler.pull(any(), any(), anyInt()))
        .thenReturn(List.of(record(FROZEN.minusSeconds(60), ID)));

    // when
    PullResponse response = assembler.pull(USER, null, 10, false, Set.of());

    // then
    assertThat(response.changes()).isEmpty();
    assertThat(response.omittedTypes()).containsExactly(SyncEntityType.ROUTINE);
  }

  @Test
  void should_leaveTheCursorWhereItWas_when_noHandlerWasQueried() {
    // given: a caller whose every named type this server does not have, so nothing is asked and
    // nothing is served. The empty-page rule normally answers with the lag horizon — correct when
    // handlers *were* asked and genuinely had nothing, and the one way an ancient cursor converges.
    // Here it would march the caller's watermark past every row the server holds without serving
    // one of them, which is the original data loss in a new shape: the client's own repair keys on
    // its readable set growing, and that set has not changed.
    InstantPosition held = new InstantPosition(FROZEN.minusSeconds(3600), ID);

    // when
    PullResponse response = assembler.pull(USER, CursorCodec.encode(held), 50, false, Set.of());

    // then: exactly where it started
    assertThat(CursorCodec.decodeInstant(response.nextCursor())).isEqualTo(held);
  }

  @Test
  void should_reportAPositionBeforeEveryRow_when_noHandlerWasQueriedAndTheCallerHasNoCursor() {
    // given: the same state on a device that has never synced. `nextCursor` is never null, so it
    // has to be *something* — and the only honest something is a position ahead of no row at all.
    // The horizon would tell a device that has read nothing that it is caught up.
    when(handler.pull(any(), any(), anyInt()))
        .thenReturn(List.of(record(FROZEN.minusSeconds(60), ID)));

    // when
    PullResponse response = assembler.pull(USER, null, 50, false, Set.of());

    // then
    assertThat(CursorCodec.decodeInstant(response.nextCursor()))
        .isEqualTo(new InstantPosition(Instant.EPOCH, ZERO_ID));
  }

  private PullAssembler assemblerOf(SyncHandler... registered) {
    return new PullAssembler(
        new SyncHandlerFactory(List.of(registered)),
        Clock.fixed(FROZEN, ZoneOffset.UTC),
        new ObjectMapper());
  }
}
