package com.reprise.user.dto.request;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import com.reprise.user.UnitSystem;

/**
 * Every field is optional: null means "leave it alone", which is what PATCH means.
 *
 * <p>There is deliberately no email and no role here. A patch DTO is the whole authorisation model
 * for what a caller may change about themselves, so a field that does not exist is a privilege that
 * cannot be self-granted.
 *
 * <p>The upper bounds are the column widths V1 declares — {@code varchar(80)}, {@code varchar(10)},
 * {@code varchar(64)}. Without them an over-long value would reach the insert and turn a bad
 * request into a 500.
 *
 * <p>The floor underneath them was missing: bounds-only validation let {@code {"displayName": ""}}
 * through to blank a field {@code RegisterRequest} marks {@code @NotBlank}, so a patch could reach
 * a state registration cannot produce. {@code @NotBlank} itself is not available here — it rejects
 * null, and null is the request every client makes — so the rule is stated as "if you name it, it
 * must say something", by one pattern requiring one non-whitespace character. {@code DOTALL} so a
 * value with a newline in it is judged on its contents rather than on the newline.
 *
 * <p>One constraint and not two. The first version of this paired the pattern with {@code @Size(min
 * = 1)}, which the pattern already subsumes — {@code ""} has no non-whitespace character either —
 * so an empty value produced two field errors for one mistake, "size must be between 1 and 80"
 * alongside "must not be blank". {@code UserControllerTest} pins the count as well as the message,
 * so the pair cannot come back quietly.
 *
 * <p>The message is written out rather than left to {@code @Pattern}'s default, which quotes the
 * regexp into the response — informative here, and a habit worth not having on a DTO that one day
 * validates something whose shape is a secret. It is deliberately word-for-word {@code @NotBlank}'s
 * own default, so a client sees one wording for one rule across this API.
 */
public record UpdateProfileRequest(
    @Size(max = 80)
        @Pattern(regexp = ".*\\S.*", flags = Pattern.Flag.DOTALL, message = "must not be blank")
        String displayName,
    @Size(max = 10)
        @Pattern(regexp = ".*\\S.*", flags = Pattern.Flag.DOTALL, message = "must not be blank")
        String locale,
    UnitSystem unitSystem,
    @Size(max = 64)
        @Pattern(regexp = ".*\\S.*", flags = Pattern.Flag.DOTALL, message = "must not be blank")
        String timezone) {}
