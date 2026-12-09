package com.reprise.app.stats

import androidx.compose.material3.DateRangePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.reprise.app.auth.awaitText
import com.reprise.core.stats.StatsRange
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.util.TimeZone

@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
class CustomRangePickerTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun should_sendTheSelectedUtcDays_when_theDeviceIsInAuckland() = chooseRange("Pacific/Auckland")

    @Test
    fun should_sendTheSelectedUtcDays_when_theDeviceIsInLosAngeles() = chooseRange("America/Los_Angeles")

    private fun chooseRange(zone: String) {
        // Given
        val original = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        try {
            val from = Instant.parse("2026-09-01T00:00:00Z").toEpochMilli()
            val to = Instant.parse("2026-09-30T00:00:00Z").toEpochMilli()
            lateinit var picker: DateRangePickerState
            var applied: StatsRange.Custom? = null
            compose.setContent {
                picker = rememberDateRangePickerState(initialDisplayedMonthMillis = from)
                CustomRangePicker(picker, onClose = {}, onApply = { applied = it })
            }
            compose.awaitText("Custom range")
            compose.awaitText("Choose both dates.")
            compose.onNodeWithText("Apply").assertIsNotEnabled()

            // When
            compose.runOnIdle { picker.setSelection(from, null) }
            compose.onNodeWithText("Apply").assertIsNotEnabled()
            compose.runOnIdle { picker.setSelection(from, to) }
            compose.onNodeWithText("Apply").assertIsEnabled().performClick()

            // Then
            compose.runOnIdle { assertEquals(StatsRange.Custom("2026-09-01", "2026-09-30"), applied) }
        } finally {
            TimeZone.setDefault(original)
        }
    }
}
