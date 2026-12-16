package com.reprise.app.util

import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** A time-ordered client id, shared by the data layer and every feature that creates a row. */
@OptIn(ExperimentalUuidApi::class)
internal fun uuidV7(): String = Uuid.generateV7().toString()
