package com.reprise.core.exercise

private val ALLOWED_IMAGE = Regex("[A-Za-z0-9_-]+/[0-9]+\\.(jpg|jpeg|png|gif)")
private const val URI_COMPONENT_SAFE = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.!~*'()"
private const val HEX = "0123456789ABCDEF"

private fun encodeSegment(segment: String): String =
    buildString {
        for (byte in segment.encodeToByteArray()) {
            val value = byte.toInt() and 255
            if (value.toChar() in URI_COMPONENT_SAFE) {
                append(value.toChar())
            } else {
                append('%')
                append(HEX[value shr 4])
                append(HEX[value and 15])
            }
        }
    }

/** Refused mirror paths never become requests. Encoding follows the web's encodeURIComponent. */
fun imageUrl(name: String): String? {
    if (!ALLOWED_IMAGE.matches(name)) return null
    return "/media/exercises/" + name.split('/').joinToString("/", transform = ::encodeSegment)
}
