package com.reprise.core.share

import com.reprise.core.exercise.jsTrim

private val SHARE_TOKEN = Regex("[A-Za-z0-9_-]{43}")
private val SHARE_URL = Regex("(?i:https)://([^/?#\\s]+)/share/([A-Za-z0-9_-]{43})(?:[?#][\\s\\S]*)?")
private val HOST = Regex("(?:\\[[0-9a-fA-F:.]+]|[^\\s\\[\\]\\\\/:?#@<>^|%]+)(?::([0-9]+))?")

fun isShareToken(value: String?): Boolean = value != null && SHARE_TOKEN.matches(value)

/** Only HTTPS links with the exact share path, or a bare token, can open a share preview. */
fun tokenFromPaste(text: String): String? {
    val value = jsTrim(text)
    if (isShareToken(value)) return value
    val match = SHARE_URL.matchEntire(value) ?: return null
    val host = HOST.matchEntire(match.groupValues[1].substringAfterLast('@')) ?: return null
    val port = host.groupValues[1]
    if (port.isNotEmpty() && (port.toIntOrNull() ?: return null) !in 0..65535) return null
    return match.groupValues[2]
}
