package com.reprise.common.util;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.UUID;

import com.reprise.exception.InvalidRequestException;

/**
 * Encodes and decodes the opaque list cursor. The payload format is private: clients receive it,
 * store it and hand it back, and never interpret it.
 */
public final class CursorCodec {

  private static final String SEPARATOR = "|";

  /**
   * First field of every payload. When the encoding changes, the new codec bumps this and can still
   * tell an old-format cursor held by a long-offline client apart from a tampered one — without it,
   * both would be the same undiagnosable 400.
   */
  private static final String FORMAT_VERSION = "1";

  /**
   * Second payload shape: a name-ordered list has no date to sort on. Version 1 still decodes — the
   * shape is additive, and refusing an old cursor held by a long-offline client would buy nothing.
   */
  private static final String NAME_FORMAT_VERSION = "2";

  /**
   * Third payload shape: the sync change feed orders by {@code updated_at}, an {@code Instant},
   * where the date-ordered shape cannot express a time and the name-ordered shape cannot express an
   * ordering. Versions 1 and 2 still decode through their own entry points; a version-3 cursor
   * handed to either is malformed, which is what the version field is for.
   *
   * <p>{@code Instant.toString} is used unchanged: it is ISO-8601 and keeps the microsecond
   * precision {@code timestamptz} stores, and it introduces no {@code |} that could be mistaken for
   * the separator. It needs no {@code URLEncoder} treatment either — {@link #encode} base64url-
   * encodes the whole payload, so no payload character ever reaches the URL.
   */
  private static final String INSTANT_FORMAT_VERSION = "3";

  private static final int FIELD_COUNT = 3;

  private CursorCodec() {}

  /** The sort key of the last record on a page: its date, tie-broken by id. */
  public record Position(LocalDate date, UUID id) {}

  public static String encode(Position position) {
    return encode(FORMAT_VERSION, position.date(), position.id());
  }

  public static Position decode(String cursor) {
    String[] parts = parts(cursor, FORMAT_VERSION);
    try {
      return new Position(LocalDate.parse(parts[1]), UUID.fromString(parts[2]));
    } catch (DateTimeParseException | IllegalArgumentException e) {
      throw new InvalidRequestException("Cursor is malformed");
    }
  }

  /**
   * The sort key of the last record on a name-ordered page: its normalised name, then its id.
   *
   * <p>A blank name is refused at construction, which covers the encoder and the decoder with one
   * check. It is the one bad sort key that does its damage quietly: it sorts below every stored
   * name, so the keyset predicate it feeds matches the whole list and paging silently restarts at
   * the first page — a client following {@code nextCursor} never terminates. Nothing legitimate
   * produces one, for two different reasons on the two name-ordered lists that exist. The exercise
   * catalogue's sort key is {@code NOT NULL} and comes from a normaliser that refuses a name
   * folding to nothing. Routines are the second list, and the column gives no such guarantee on its
   * own — {@code routines.name} is {@code varchar(120) NOT NULL} with no non-empty {@code CHECK},
   * so nothing at the table stops a blank value. What closes the gap instead is {@code @NotBlank}
   * on {@code CreateRoutineRequest} and {@code ReplaceRoutineRequest} and the non-blank
   * {@code @Pattern} on {@code PatchRoutineRequest}, all three enforced by {@code @Valid} at {@code
   * RoutineController} — and, on the fourth write path, by {@code RoutineSyncHandler}'s own {@code
   * bind}, which runs the same {@code @NotBlank} over a pushed payload because {@code @Valid} on
   * {@code POST /sync/push} stops at the envelope. That fourth path is not hypothetical: it
   * accepted a blank name until sub-project 3's review, the row landed in the column, and this
   * constructor then made the owner's own list route 500 on every page that needed a cursor. So
   * every write path a blank name could reach the column through refuses it before this codec ever
   * sees the row.
   *
   * <p>{@code IllegalArgumentException} rather than {@code InvalidRequestException}: reached from
   * {@code encode} it is this codebase's bug, not the client's. {@link #decodeName} converts it,
   * because arriving there it is a tampered payload.
   */
  public record NamePosition(String name, UUID id) {

    public NamePosition {
      if (name == null || name.isBlank()) {
        throw new IllegalArgumentException("Cursor sort key must not be blank");
      }
    }
  }

  public static String encode(NamePosition position) {
    // Percent-encoded because the payload is pipe-delimited and a name may contain a pipe.
    // URLEncoder emits %7C for it, so the separator can only ever appear as a separator.
    return encode(
        NAME_FORMAT_VERSION,
        URLEncoder.encode(position.name(), StandardCharsets.UTF_8),
        position.id());
  }

  public static NamePosition decodeName(String cursor) {
    String[] parts = parts(cursor, NAME_FORMAT_VERSION);
    try {
      // A blank sort key is refused by NamePosition itself, so it is not checked again here: with
      // the record's guard in place, an explicit check is unreachable duplication that no test can
      // tell from its absence — measured. It arrives here as a tampered payload rather than as a
      // bug in this codebase, and the catch below converts it with everything else that fails.
      String name = URLDecoder.decode(parts[1], StandardCharsets.UTF_8);
      return new NamePosition(name, UUID.fromString(parts[2]));
    } catch (IllegalArgumentException e) {
      throw new InvalidRequestException("Cursor is malformed");
    }
  }

  /**
   * The sort key of the last record on a change-feed page: its update instant, then its id.
   *
   * <p>{@code IllegalArgumentException} rather than {@code InvalidRequestException}, for the same
   * reason as {@link NamePosition}: reached from {@link #encode(InstantPosition)} a null field is
   * this codebase's bug, not the client's. {@link #decodeInstant} converts it, because arriving
   * there it is a tampered payload.
   */
  public record InstantPosition(Instant updatedAt, UUID id) {

    public static final InstantPosition START =
        new InstantPosition(Instant.EPOCH, new UUID(0L, 0L));

    public static InstantPosition orStart(InstantPosition from) {
      return from == null ? START : from;
    }

    public InstantPosition {
      if (updatedAt == null) {
        throw new IllegalArgumentException("Cursor position must carry an instant");
      }
      if (id == null) {
        throw new IllegalArgumentException("Cursor position must carry an id");
      }
    }
  }

  public static String encode(InstantPosition position) {
    return encode(INSTANT_FORMAT_VERSION, position.updatedAt(), position.id());
  }

  public static InstantPosition decodeInstant(String cursor) {
    String[] parts = parts(cursor, INSTANT_FORMAT_VERSION);
    try {
      return new InstantPosition(Instant.parse(parts[1]), UUID.fromString(parts[2]));
    } catch (DateTimeParseException | IllegalArgumentException e) {
      throw new InvalidRequestException("Cursor is malformed");
    }
  }

  /** {@code version|sortKey|id}, base64url-encoded without padding. */
  private static String encode(String version, Object sortKey, UUID id) {
    String payload = version + SEPARATOR + sortKey + SEPARATOR + id;
    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * The payload's fields, version first, once the cursor is known to be non-blank base64 carrying
   * exactly {@code version} and two fields more. The fields themselves are each decoder's to parse.
   */
  private static String[] parts(String cursor, String version) {
    if (cursor == null || cursor.isBlank()) {
      throw new InvalidRequestException("Cursor must not be blank");
    }
    String[] parts = decodeBase64(cursor).split("\\" + SEPARATOR, -1);
    if (parts.length != FIELD_COUNT || !version.equals(parts[0])) {
      throw new InvalidRequestException("Cursor is malformed");
    }
    return parts;
  }

  private static String decodeBase64(String cursor) {
    try {
      return new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
    } catch (IllegalArgumentException e) {
      throw new InvalidRequestException("Cursor is not valid base64");
    }
  }
}
