package com.reprise.routine.dto.request;

import java.util.UUID;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * What a caller may say about the routine it is creating from a session. All fields are optional
 * and the body itself may be absent.
 *
 * <p>{@code name} is bounded and non-blank <em>when present</em>, matching {@code
 * CreateRoutineRequest}'s effective floor and ceiling — {@code routines.name} is a {@code
 * varchar(120) NOT NULL}. A blank name is refused rather than falling through to the derived one: a
 * caller that sent the field meant to name it.
 *
 * <p><b>Not literally {@code @NotBlank}, though a first draft of this record used it and a test
 * caught the mistake.</b> {@code @NotBlank}'s own contract is "must not be {@code null} and must
 * contain at least one non-whitespace character" — it rejects {@code null} too, and {@code null}
 * here is the ordinary "the body omitted a name" case that has to fall through to the derivation
 * chain rather than be refused. {@link PatchRoutineRequest} already carries this exact correction
 * and states the reasoning at length: {@code @Pattern} and {@code @Size}, unlike {@code @NotBlank},
 * are null-safe by the Bean Validation convention that a constraint considers a null element valid
 * unless it is itself a not-null family constraint. The bound below is stated the same way that
 * record states it: one {@code @Pattern} requiring a non-whitespace character, {@code DOTALL} so a
 * name containing a newline is judged on its contents rather than on the newline, not paired with a
 * {@code @Size(min = 1)} the pattern already subsumes.
 *
 * <p>{@code id} is optional. Given, the new routine takes it and a repeat is {@code 409
 * DUPLICATE_RESOURCE} through {@code RoutineFieldWriter.insert}'s primary-key translation, which is
 * what makes a repeated MCP confirm safe; absent, the server mints one. A dry run does not check
 * it.
 */
public record DraftRoutineRequest(
    UUID id,
    @Size(max = 120)
        @Pattern(regexp = ".*\\S.*", flags = Pattern.Flag.DOTALL, message = "must not be blank")
        String name,
    String description) {}
