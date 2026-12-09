package com.reprise.common.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.reprise.common.util.CursorCodec.InstantPosition;
import com.reprise.common.util.CursorCodec.Position;
import com.reprise.exception.InvalidRequestException;

class CursorCodecTest {

  private static final Position POSITION =
      new Position(
          LocalDate.of(2026, 8, 9), UUID.fromString("018f5b10-0000-7000-8000-000000000001"));

  private static final UUID ID = UuidV7.generate();

  @Test
  void should_returnOriginalPosition_when_encodedThenDecoded() {
    // given
    String cursor = CursorCodec.encode(POSITION);

    // when
    Position decoded = CursorCodec.decode(cursor);

    // then
    assertThat(decoded).isEqualTo(POSITION);
  }

  @Test
  void should_produceUrlSafeBase64_when_encoded() {
    // given / when
    String cursor = CursorCodec.encode(POSITION);

    // then: safe to place in a query string without escaping
    assertThat(cursor).matches("^[A-Za-z0-9_-]+$");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "   ", "not-base64!!", "Zm9vYmFy", "////"})
  void should_rejectCursor_when_valueWasNotProducedByTheCodec(String tampered) {
    // given / when / then: never silently ignored
    assertThatThrownBy(() -> CursorCodec.decode(tampered))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void should_rejectCursor_when_payloadIsWellFormedBase64ButWrongShape() {
    // given
    String cursor = Base64.getUrlEncoder().withoutPadding().encodeToString("2026-08-09".getBytes());

    // when / then
    assertThatThrownBy(() -> CursorCodec.decode(cursor))
        .isInstanceOf(InvalidRequestException.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"1|not-a-date|018f5b10-0000-7000-8000-000000000001", "1|2026-08-09|not-a-uuid"})
  void should_rejectCursor_when_shapeIsRightButFieldsDoNotParse(String payload) {
    // given: the separator count is correct, so only the field values give the tampering away
    String cursor =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(payload.getBytes(StandardCharsets.UTF_8));

    // when / then
    assertThatThrownBy(() -> CursorCodec.decode(cursor))
        .isInstanceOf(InvalidRequestException.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        // the pre-versioning shape: date|id with no version field
        "2026-08-09|018f5b10-0000-7000-8000-000000000001",
        // a version this codec has never produced
        "9|2026-08-09|018f5b10-0000-7000-8000-000000000001"
      })
  void should_rejectCursor_when_formatVersionIsMissingOrUnknown(String payload) {
    // given: without a version field, a cursor surviving from before any future encoding
    // change would be indistinguishable from a tampered one — the version makes the
    // difference diagnosable instead of a mystery 400
    String cursor =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(payload.getBytes(StandardCharsets.UTF_8));

    // when / then
    assertThatThrownBy(() -> CursorCodec.decode(cursor))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void should_rejectCursor_when_valueIsNull() {
    // given / when / then: a decode of nothing is a caller bug, not "start from the beginning"
    assertThatThrownBy(() -> CursorCodec.decode(null)).isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void should_roundTripANameCursor_when_theSortKeyIsAName() {
    // given
    UUID id = UUID.fromString("018f2c00-0000-7000-8000-000000000001");
    CursorCodec.NamePosition position = new CursorCodec.NamePosition("seated cable rows", id);

    // when
    CursorCodec.NamePosition decoded = CursorCodec.decodeName(CursorCodec.encode(position));

    // then
    assertThat(decoded).isEqualTo(position);
  }

  @Test
  void should_surviveASeparatorInTheName_when_theNameContainsAPipe() {
    // given: the payload is pipe-delimited, so an unescaped name would split into the wrong fields
    UUID id = UUID.fromString("018f2c00-0000-7000-8000-000000000002");
    CursorCodec.NamePosition position = new CursorCodec.NamePosition("row | machine", id);

    // when
    CursorCodec.NamePosition decoded = CursorCodec.decodeName(CursorCodec.encode(position));

    // then
    assertThat(decoded.name()).isEqualTo("row | machine");
  }

  @Test
  void should_refuseADateCursor_when_aNameCursorIsExpected() {
    // given: a version-1 cursor handed to the version-2 reader is malformed, not tampered
    String dateCursor = CursorCodec.encode(POSITION);

    // when / then
    assertThatThrownBy(() -> CursorCodec.decodeName(dateCursor))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("Cursor is malformed");
  }

  @Test
  void should_stillDecodeADateCursor_when_theNameShapeExists() {
    // given: a literal version-1 cursor as it was issued before the name shape existed. Decoding
    // it through encode() would only prove the codec agrees with itself; the point is that a
    // cursor a long-offline client stored on disk keeps working, so the wire format is pinned.
    String storedByAnOfflineClient =
        "MXwyMDI2LTA4LTA5fDAxOGY1YjEwLTAwMDAtNzAwMC04MDAwLTAwMDAwMDAwMDAwMQ";

    // when
    Position decoded = CursorCodec.decode(storedByAnOfflineClient);

    // then
    assertThat(decoded).isEqualTo(POSITION);
  }

  @Test
  void should_refuseANameCursor_when_aDateCursorIsExpected() {
    // given: a name that is itself a valid date, so nothing but the version field can tell the
    // two shapes apart — without it this cursor would decode as a date and the page would
    // silently resume from the wrong place instead of failing
    String nameCursor =
        CursorCodec.encode(new CursorCodec.NamePosition("2026-08-09", POSITION.id()));

    // when / then
    assertThatThrownBy(() -> CursorCodec.decode(nameCursor))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("Cursor is malformed");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "   ", "not-base64!!", "Zm9vYmFy", "////"})
  void should_rejectNameCursor_when_valueWasNotProducedByTheCodec(String tampered) {
    // given / when / then: never silently ignored
    assertThatThrownBy(() -> CursorCodec.decodeName(tampered))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void should_rejectNameCursor_when_valueIsNull() {
    // given / when / then: a decode of nothing is a caller bug, not "start from the beginning"
    assertThatThrownBy(() -> CursorCodec.decodeName(null))
        .isInstanceOf(InvalidRequestException.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        // the version and separator count are right, so only the field values give it away
        "2|seated+cable+rows|not-a-uuid",
        // a percent escape the decoder cannot complete
        "2|seated%ZZrows|018f5b10-0000-7000-8000-000000000001"
      })
  void should_rejectNameCursor_when_shapeIsRightButFieldsDoNotParse(String payload) {
    // given
    String cursor =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(payload.getBytes(StandardCharsets.UTF_8));

    // when / then
    assertThatThrownBy(() -> CursorCodec.decodeName(cursor))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void should_refuseToBuildAPosition_when_theSortKeyIsBlank() {
    // given / when / then: guarding one direction only is worth little. A producer that hands over
    // an empty sort key builds a cursor this codec's own decoder then refuses, so the 400 lands on
    // the client instead of on the bug that caused it. Refused at construction, which is the one
    // point both directions pass through.
    assertThatThrownBy(() -> new CursorCodec.NamePosition("  ", POSITION.id()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        // an empty sort key
        "2||018f5b10-0000-7000-8000-000000000001",
        // and one that is only whitespace: URLEncoder writes a space as '+'
        "2|+|018f5b10-0000-7000-8000-000000000001"
      })
  void should_rejectNameCursor_when_theSortKeyIsBlank(String payload) {
    // given: a shape no encoder here can produce — the only name-ordered list is the exercise
    // catalogue, whose sort key is NOT NULL and is derived by a normaliser that refuses a name
    // folding to nothing. So a blank sort key is corruption or tampering, and it is the one
    // malformed cursor that does its damage quietly: it is below every stored name, so the keyset
    // predicate it feeds matches everything and paging silently restarts at the first page rather
    // than failing. Rejected here rather than at each call site because the codec is the one place
    // every name cursor passes through, and a rule spread over call sites is a rule the next
    // feature forgets.
    String cursor =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(payload.getBytes(StandardCharsets.UTF_8));

    // when / then
    assertThatThrownBy(() -> CursorCodec.decodeName(cursor))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("Cursor is malformed");
  }

  @Test
  void should_roundTrip_when_theCursorIsInstantOrdered() {
    // given
    InstantPosition position =
        new InstantPosition(Instant.parse("2026-08-21T12:04:31.117Z"), UuidV7.generate());

    // when
    InstantPosition decoded = CursorCodec.decodeInstant(CursorCodec.encode(position));

    // then
    assertThat(decoded).isEqualTo(position);
  }

  @Test
  void should_preserveMicrosecondPrecision_when_encodingAnInstant() {
    // given: Postgres timestamptz keeps microseconds; a cursor that truncates them
    // re-serves or skips rows at a page boundary
    Instant precise = Instant.parse("2026-08-21T12:04:31.117931Z");

    // when
    InstantPosition decoded =
        CursorCodec.decodeInstant(CursorCodec.encode(new InstantPosition(precise, ID)));

    // then
    assertThat(decoded.updatedAt()).isEqualTo(precise);
  }

  @Test
  void should_refuseADateOrderedCursor_when_decodingAsInstantOrdered() {
    // given: a version-1 cursor from a long-offline client
    String version1 = CursorCodec.encode(new Position(LocalDate.of(2026, 3, 14), ID));

    // when / then: refused as malformed, which is the point of the version field —
    // an old cursor and a tampered one must not be the same undiagnosable 400
    assertThatThrownBy(() -> CursorCodec.decodeInstant(version1))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("malformed");
  }

  @Test
  void should_refuseAnInstantCursor_when_decodingAsDateOrdered() {
    // given
    String version3 = CursorCodec.encode(new InstantPosition(Instant.EPOCH, ID));

    // when / then
    assertThatThrownBy(() -> CursorCodec.decode(version3))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("malformed");
  }

  @Test
  void should_refuseToBuildAPosition_when_theInstantIsNull() {
    // given / when / then: a null instant reaching encode() is this codebase's bug, not the
    // client's — IllegalArgumentException, not the client-facing InvalidRequestException,
    // exactly as NamePosition refuses a blank sort key
    assertThatThrownBy(() -> new InstantPosition(null, ID))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        // an empty instant field
        "3||018f5b10-0000-7000-8000-000000000001",
        // and one that does not parse as an Instant
        "3|not-an-instant|018f5b10-0000-7000-8000-000000000001"
      })
  void should_rejectInstantCursor_when_shapeIsRightButFieldsDoNotParse(String payload) {
    // given: the separator count and version are correct, so only the field value gives the
    // tampering away; this proves the IllegalArgumentException from InstantPosition's compact
    // constructor is still converted to InvalidRequestException at the decode boundary
    String cursor =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(payload.getBytes(StandardCharsets.UTF_8));

    // when / then
    assertThatThrownBy(() -> CursorCodec.decodeInstant(cursor))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("Cursor is malformed");
  }

  static Stream<Arguments> rejectedByEveryDecoder() {
    String extraField = "|018f5b10-0000-7000-8000-000000000001";
    return Stream.of(
            Map.entry("1", (Function<String, Object>) CursorCodec::decode),
            Map.entry("2", (Function<String, Object>) CursorCodec::decodeName),
            Map.entry("3", (Function<String, Object>) CursorCodec::decodeInstant))
        .flatMap(
            decoder ->
                Stream.of(
                    Arguments.of(decoder.getValue(), null, "Cursor must not be blank"),
                    Arguments.of(decoder.getValue(), " ", "Cursor must not be blank"),
                    Arguments.of(decoder.getValue(), "not-base64!!", "Cursor is not valid base64"),
                    Arguments.of(
                        decoder.getValue(),
                        base64(decoder.getKey() + "|" + validFieldFor(decoder.getKey())),
                        "Cursor is malformed"),
                    Arguments.of(
                        decoder.getValue(),
                        base64(
                            decoder.getKey()
                                + "|"
                                + validFieldFor(decoder.getKey())
                                + extraField
                                + extraField),
                        "Cursor is malformed"),
                    Arguments.of(
                        decoder.getValue(),
                        base64("4|" + validFieldFor(decoder.getKey()) + extraField),
                        "Cursor is malformed")));
  }

  private static String validFieldFor(String version) {
    return switch (version) {
      case "1" -> "2026-08-09";
      case "2" -> "seated+cable+rows";
      default -> "2026-08-09T10:15:30.123456Z";
    };
  }

  private static String base64(String payload) {
    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
  }

  @ParameterizedTest
  @MethodSource("rejectedByEveryDecoder")
  void should_rejectWithItsOwnMessage_when_anyDecoderGetsABadCursor(
      Function<String, Object> decoder, String cursor, String message) {
    // given: blank, not base64, too few fields, too many fields, or an unknown version —
    // every decoder refuses each the same way, so a shared framing step cannot drift per shape

    // when / then
    assertThatThrownBy(() -> decoder.apply(cursor))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage(message);
  }

  @Test
  void should_keepEachWireFormat_when_encodingEveryShape() {
    // given
    UUID id = UUID.fromString("018f5b10-0000-7000-8000-000000000001");
    Instant at = Instant.parse("2026-08-09T10:15:30.123456Z");

    // when
    String date = decodedPayload(CursorCodec.encode(new Position(LocalDate.of(2026, 8, 9), id)));
    String name = decodedPayload(CursorCodec.encode(new CursorCodec.NamePosition("row | m", id)));
    String instant = decodedPayload(CursorCodec.encode(new InstantPosition(at, id)));

    // then: version tag, field format and escaping, exactly as long-offline clients hold them
    assertThat(date).isEqualTo("1|2026-08-09|" + id);
    assertThat(name).isEqualTo("2|row+%7C+m|" + id);
    assertThat(instant).isEqualTo("3|2026-08-09T10:15:30.123456Z|" + id);
  }

  private static String decodedPayload(String cursor) {
    return new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
  }

  @Test
  void should_sitBeforeEveryRow_when_theFeedStartsWithNoCursor() {
    // given / when
    InstantPosition start = InstantPosition.orStart(null);

    // then: the epoch and the all-zero id, the position every feed reader starts an absent
    // cursor from
    assertThat(start).isSameAs(InstantPosition.START);
    assertThat(start.updatedAt()).isEqualTo(Instant.EPOCH);
    assertThat(start.id()).isEqualTo(new UUID(0L, 0L));
  }
}
