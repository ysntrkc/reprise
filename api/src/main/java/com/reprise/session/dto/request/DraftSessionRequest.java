package com.reprise.session.dto.request;

import java.time.LocalDate;
import java.util.UUID;

import jakarta.validation.constraints.Size;

/**
 * What a caller may say about the session it is drafting from a routine. Every field is optional
 * and the body itself may be absent.
 *
 * <p><b>{@code id} is accepted because the other route that creates a session accepts one.</b>
 * {@code POST /workout-sessions} takes an optional client id so a client can key its local mirror
 * before the response arrives; a second route creating the same kind of row should not have a
 * different identity contract, or the client's rule for minting session ids becomes per-route.
 *
 * <p>Note what that reason is <em>not</em>. It would be tempting to write "so a session drafted
 * offline keeps its identity" — but a client with no network cannot call this route at all.
 * Anything drafted offline is composed locally and arrives later through {@code POST
 * /workout-sessions}, which is where that argument applies.
 *
 * <p>There is no {@code status} field. The route always drafts a {@code DRAFT}: a {@code COMPLETED}
 * session composed from a template is a record of something that did not happen.
 */
public record DraftSessionRequest(
    UUID id, LocalDate performedOn, UUID placeId, @Size(max = 2000) String note) {}
