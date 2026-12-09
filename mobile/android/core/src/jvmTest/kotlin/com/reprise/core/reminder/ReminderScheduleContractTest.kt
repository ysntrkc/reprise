package com.reprise.core.reminder

import com.reprise.core.api.model.ReminderResponse
import com.reprise.core.decoded
import com.reprise.core.runCases
import com.reprise.core.text
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test

class ReminderScheduleContractTest {
    @Test
    fun should_matchTheWebSchedule_when_theSharedCasesRun() {
        // Given / When / Then
        runCases(
            "reminder-schedule.json",
            mapOf(
                "describeSchedule" to { c ->
                    describeSchedule(c["reminders"]?.let { it.decoded<List<ReminderResponse>>() })
                        ?.let(::JsonPrimitive) ?: JsonNull
                },
                "toggleDay" to { c ->
                    val days = c.getValue("days").jsonArray.map { it.jsonPrimitive.content.toInt() }
                    toggleDay(
                        days,
                        c
                            .getValue("day")
                            .jsonPrimitive.content
                            .toInt(),
                    )?.let { JsonArray(it.map(::JsonPrimitive)) } ?: JsonNull
                },
                "placeOf" to { c -> JsonPrimitive(placeOf(c.text("zone"))) },
            ),
        )
    }
}
