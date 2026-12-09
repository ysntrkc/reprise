package com.reprise.session.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * The body of {@code POST /workout-sessions/{id}/complete} — one optional field, the same shape
 * BR-02 already spared this route from having to state twice.
 *
 * <p>No {@code status} and no {@code completedAt}: this route <em>is</em> the governed path to
 * {@code COMPLETED} that {@link PatchSessionRequest}'s own javadoc names, so both are the
 * transition's own to assign — {@code completedAt} from the server's {@code Clock}, never the
 * client's — and a body naming either would be a second, ungoverned way to set them. {@code
 * perceivedEffort} carries {@code chk_sessions_effort}'s bound, 1–10, declared here with
 * {@code @Min}/{@code @Max} so a value outside it refuses at Task 13's controller with a 400 rather
 * than reaching the constraint as a 500 {@code INTERNAL_ERROR} — the same
 * wrong-status-for-the-wrong-reason {@link ExerciseSetFields} already documents — the same bound
 * {@link CreateSessionRequest#perceivedEffort}, {@link ReplaceSessionRequest#perceivedEffort} and
 * {@link PatchSessionRequest#perceivedEffort} now carry too, since {@code SessionFieldWriter}
 * writes this field from all four requests. It is optional for the same reason theirs are: a
 * session completed without a caller-reported effort is still a valid completion.
 *
 * <p>No {@code exercises} field either, for the reason {@link PatchSessionRequest} carries none: a
 * state transition cannot touch the child list.
 */
public record CompleteSessionRequest(@Min(1) @Max(10) Short perceivedEffort) {}
