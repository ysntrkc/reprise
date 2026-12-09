package com.reprise.app.tools

import com.reprise.app.data.api.decodeBody
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement

internal inline fun <reified T> JsonElement?.decodeOneTimeSecret(): T =
    try {
        decodeBody()
    } catch (_: SerializationException) {
        // A decoding exception can include the response, including the newly issued secret.
        error("The server returned an invalid creation response.")
    }
