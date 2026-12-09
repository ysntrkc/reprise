package com.reprise.app.auth

import com.reprise.app.data.api.ProblemException
import com.reprise.core.api.FieldError
import com.reprise.core.api.Problem
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class AuthRulesTest {
    private fun problem(
        status: Int,
        traceId: String? = null,
        type: String? = null,
        retryAfterSeconds: Long? = null,
        errors: List<FieldError> = emptyList(),
    ) = ProblemException(
        Problem(
            status = status,
            type = type,
            title = "t",
            detail = "Server said no.",
            traceId = traceId,
            retryAfterSeconds = retryAfterSeconds,
            errors = errors,
        ),
    )

    @Test
    fun should_askForBothFields_when_signInIsBlank() {
        // Given / When: whitespace is blank too, and sign in does not check the email's shape
        val errors = validateSignIn(email = "  ", password = "   ")

        // Then
        assertEquals(
            mapOf(AuthField.EMAIL to "Enter your email.", AuthField.PASSWORD to "Enter your password."),
            errors,
        )
        assertEquals(emptyMap<AuthField, String>(), validateSignIn(email = "not-an-email", password = "x"))
    }

    @Test
    fun should_checkEachRegisterFieldInFormOrder_when_creatingAnAccount() {
        // Given / When
        val blank = validateRegister(inviteCode = " ", displayName = "", email = "", password = "short")
        val long =
            validateRegister(
                inviteCode = "c".repeat(121),
                displayName = "d".repeat(81),
                email = "e".repeat(250) + "@b.com",
                password = "p".repeat(201),
            )

        // Then: the first failing rule per field, in the order the fields appear
        assertEquals(
            listOf(
                AuthField.INVITE_CODE to "Enter your invite code.",
                AuthField.DISPLAY_NAME to "Enter your display name.",
                AuthField.EMAIL to "Enter your email.",
                AuthField.PASSWORD to "Use at least 12 characters. This one has 5.",
            ),
            blank.toList(),
        )
        assertEquals(
            mapOf(
                AuthField.INVITE_CODE to "Use at most 120 characters.",
                AuthField.DISPLAY_NAME to "Use at most 80 characters.",
                AuthField.EMAIL to "Use at most 255 characters.",
                AuthField.PASSWORD to "Use at most 200 characters.",
            ),
            long,
        )
    }

    @Test
    fun should_acceptTheBoundaries_when_lengthsAreExactlyAtTheLimits() {
        // Given / When
        val errors =
            validateRegister(
                inviteCode = "c".repeat(120),
                displayName = "d".repeat(80),
                email = "e".repeat(249) + "@b.com",
                password = "p".repeat(12),
            )

        // Then
        assertEquals(emptyMap<AuthField, String>(), errors)
        assertEquals(emptyMap<AuthField, String>(), validateRegister("c", "d", "a@b.co", "p".repeat(200)))
    }

    @Test
    fun should_refuseAWhitespacePassword_when_itIsLongEnough() {
        assertEquals(
            mapOf(AuthField.PASSWORD to "Enter your password."),
            validateRegister("c", "d", "a@b.co", " ".repeat(12)),
        )
    }

    @Test
    fun should_matchThePwaEmailShape_when_validating() {
        // Given: zod 3.25's email pattern, case-insensitive, checked after trimming
        val valid = listOf("a@b.co", " a@b.co ", "o'k@b.de", "a@b-.de", "A.B+tag@Sub.Example.COM")
        val invalid = listOf("a", "a..b@c.de", ".a@b.de", "a@b.c", "ö@b.de", "a@-b.de", "a.@b.de")

        // Then
        for (email in valid) assertEquals(email, emptyMap<AuthField, String>(), validateForgot(email))
        for (email in invalid) {
            assertEquals(
                email,
                mapOf(AuthField.EMAIL to "Enter a valid email address."),
                validateForgot(email),
            )
        }
        assertEquals(mapOf(AuthField.EMAIL to "Enter your email."), validateForgot(" "))
    }

    @Test
    fun should_classifyFailuresAsThePwaDoes_when_aRequestFails() {
        assertEquals(AuthFailure.Network, classifyAuthFailure(IOException("no route")))
        assertEquals(AuthFailure.Rate(47), classifyAuthFailure(problem(429, retryAfterSeconds = 47)))
        assertEquals(AuthFailure.Rate(60), classifyAuthFailure(problem(429)))
        // A 5xx that is not one of ours (a proxy page) never reached the API.
        assertEquals(AuthFailure.Network, classifyAuthFailure(problem(502)))
        assertEquals(
            AuthFailure.Refused("Server said no.", 500, emptyList()),
            classifyAuthFailure(problem(500, traceId = "abc")),
        )
        assertEquals(
            AuthFailure.Refused("Server said no.", 503, emptyList()),
            classifyAuthFailure(problem(503, type = "about:blank")),
        )
        val fields = listOf(FieldError("email", "Already used."))
        assertEquals(
            AuthFailure.Refused("Server said no.", 400, fields),
            classifyAuthFailure(problem(400, errors = fields)),
        )
    }

    @Test
    fun should_countDownToTheDeadline_when_timeIsShown() {
        assertEquals("0:47", timeText(47))
        assertEquals("1:05", timeText(65))
        assertEquals("0:00", timeText(0))
        assertEquals(47, secondsUntil(deadlineMillis = 47_000, nowMillis = 0))
        // Part of a second still counts as one, so the button is never released early.
        assertEquals(1, secondsUntil(deadlineMillis = 1_000, nowMillis = 1))
        // A phone resumed after the deadline releases the button.
        assertEquals(0, secondsUntil(deadlineMillis = 1_000, nowMillis = 9_000))
    }
}
