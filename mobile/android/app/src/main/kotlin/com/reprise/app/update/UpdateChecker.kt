package com.reprise.app.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** The repository's latest release (plan P3; spec §5.5). */
const val LATEST_RELEASE_URL = "https://api.github.com/repos/ysntrkc/reprise/releases/latest"

private const val TAG_PREFIX = "android-v"
private val CHECK_EVERY = 24.hours
private val CHECKSUM_LINE = Regex("""(?im)^\s*SHA-256:\s*([0-9a-f]{64})\s*$""")

@Serializable
data class Release(
    val version: String,
    val notes: String,
    val apkUrl: String,
    val apkBytes: Long,
    val sha256: String,
)

sealed interface UpdateStatus {
    /** No answer yet, a private repository, or a release this app cannot verify. Never shown as an error. */
    data object Unknown : UpdateStatus

    data object UpToDate : UpdateStatus

    data class Available(
        val release: Release,
    ) : UpdateStatus
}

/** The last answer and when it came; not personal data, so sign-out leaves it. */
interface UpdateStore {
    suspend fun lastCheckedAt(): Instant?

    suspend fun status(): UpdateStatus

    suspend fun record(
        checkedAt: Instant,
        status: UpdateStatus,
    )
}

class ChecksumMismatchException : IOException("The download did not match its checksum.")

/** Asset downloads redirect to GitHub's storage host; nothing here carries a credential. */
private fun updateClient(): OkHttpClient =
    OkHttpClient
        .Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

/**
 * Asks GitHub for the latest release at most once a day, or at once when the user asks, and offers it when its tag is newer than
 * this build's `versionName`. A release is offered only with an APK and a SHA-256 to verify it by;
 * [download] deletes anything that does not match.
 */
class UpdateChecker(
    private val latestUrl: String,
    private val currentVersion: String,
    private val store: UpdateStore,
    private val now: () -> Instant,
    private val http: OkHttpClient = updateClient(),
) {
    suspend fun check(byHand: Boolean = false): UpdateStatus {
        val last = store.lastCheckedAt()
        if (last != null && !byHand && now() - last < CHECK_EVERY) return stillNewer(store.status())
        val status =
            try {
                fetch()
            } catch (_: IOException) {
                // Not a check: the next time the app opens tries again.
                return UpdateStatus.Unknown
            }
        store.record(now(), status)
        return status
    }

    /** A remembered offer the phone has since installed is no longer an offer. */
    private fun stillNewer(status: UpdateStatus) =
        if (status is UpdateStatus.Available &&
            !isNewer(status.release.version, currentVersion)
        ) {
            UpdateStatus.UpToDate
        } else {
            status
        }

    private suspend fun fetch(): UpdateStatus =
        withContext(Dispatchers.IO) {
            val request =
                Request
                    .Builder()
                    .url(latestUrl)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "Reprise-Android")
                    .build()
            http.newCall(request).execute().use { response ->
                // 404 is an answer (a private repository, or no release yet). Anything else is GitHub
                // failing for a moment, which is no more a check than a dropped connection.
                if (response.code == 404) return@withContext UpdateStatus.Unknown
                if (!response.isSuccessful) throw IOException("GitHub answered ${response.code}")
                val body = runCatching { Json.parseToJsonElement(response.body.string()).jsonObject }.getOrNull()
                body?.let(::statusOf) ?: UpdateStatus.Unknown
            }
        }

    private fun statusOf(release: JsonObject): UpdateStatus {
        val tag = release.text("tag_name")?.takeIf { it.startsWith(TAG_PREFIX) } ?: return UpdateStatus.Unknown
        val version = tag.removePrefix(TAG_PREFIX)
        if (!isNewer(version, currentVersion)) return UpdateStatus.UpToDate
        val notes = release.text("body").orEmpty()
        val sha =
            CHECKSUM_LINE
                .find(notes)
                ?.groupValues
                ?.get(1)
                ?.lowercase() ?: return UpdateStatus.Unknown
        val apk =
            (release["assets"] as? JsonArray)
                ?.mapNotNull { it as? JsonObject }
                ?.firstOrNull { it.text("name")?.endsWith(".apk") == true }
                ?: return UpdateStatus.Unknown
        val url = apk.text("browser_download_url") ?: return UpdateStatus.Unknown
        val bytes = (apk["size"] as? JsonPrimitive)?.longOrNull ?: 0
        return UpdateStatus.Available(Release(version, notes.replace(CHECKSUM_LINE, "").trim(), url, bytes, sha))
    }

    /** Into [directory], verified; a mismatch or a failed download leaves no file behind. */
    suspend fun download(
        release: Release,
        directory: File,
    ): File =
        withContext(Dispatchers.IO) {
            // Earlier downloads are installed or abandoned by now; each is several megabytes.
            directory.listFiles()?.forEach { it.delete() }
            directory.mkdirs()
            val file = File(directory, "reprise-${release.version}.apk")
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                val request =
                    Request
                        .Builder()
                        .url(release.apkUrl)
                        .header("User-Agent", "Reprise-Android")
                        .build()
                http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("Download failed with ${response.code}")
                    response.body.byteStream().use { input ->
                        file.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                digest.update(buffer, 0, read)
                                output.write(buffer, 0, read)
                            }
                        }
                    }
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (actual != release.sha256) throw ChecksumMismatchException()
                file
            } catch (failure: Exception) {
                file.delete()
                throw failure
            }
        }

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
}

/** Numeric, part by part: "0.10.0" is newer than "0.9.0". A part that is not a number counts as 0. */
internal fun isNewer(
    candidate: String,
    current: String,
): Boolean {
    val a = candidate.split('.').map { it.toIntOrNull() ?: 0 }
    val b = current.split('.').map { it.toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(a.size, b.size)) {
        val diff = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
        if (diff != 0) return diff > 0
    }
    return false
}
