package com.reprise.app.update

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private const val NOTES = "Log workouts in the app: sessions, rest timer on the lock screen, History."
private val APK = "pretend this is an APK".toByteArray()
private val APK_SHA = MessageDigest.getInstance("SHA-256").digest(APK).joinToString("") { "%02x".format(it) }

class UpdateCheckerTest {
    @get:Rule val folder = TemporaryFolder()
    private val server = MockWebServer()
    private val store = MemoryUpdateStore()
    private var now = Instant.parse("2026-11-13T09:00:00Z")

    private fun checker(current: String = "0.1.0") =
        UpdateChecker(
            latestUrl = server.url("/repos/ysntrkc/reprise/releases/latest").toString(),
            currentVersion = current,
            store = store,
            now = { now },
        )

    @After
    fun tearDown() = server.shutdown()

    private fun release(
        tag: String = "android-v0.2.0",
        body: String = "$NOTES\\n\\nSHA-256: $APK_SHA",
        assets: String =
            """[{"name":"reprise-0.2.0.apk","size":14200000,""" +
                """"browser_download_url":"${server.url("/download/reprise-0.2.0.apk")}"}]""",
    ) = MockResponse().setHeader("Content-Type", "application/json").setBody(
        """{"tag_name":"$tag","body":"$body","assets":$assets}""",
    )

    private fun check(
        current: String = "0.1.0",
        byHand: Boolean = false,
    ) = runBlocking { checker(current).check(byHand) }

    @Test
    fun should_offerTheRelease_when_aNewerTagIsPublished() {
        // Given
        server.enqueue(release())

        // When
        val status = check()

        // Then
        assertEquals(
            UpdateStatus.Available(
                Release(
                    version = "0.2.0",
                    notes = NOTES,
                    apkUrl = server.url("/download/reprise-0.2.0.apk").toString(),
                    apkBytes = 14_200_000,
                    sha256 = APK_SHA,
                ),
            ),
            status,
        )
        val request = server.takeRequest()
        assertEquals("/repos/ysntrkc/reprise/releases/latest", request.path)
        assertEquals("application/vnd.github+json", request.getHeader("Accept"))
    }

    @Test
    fun should_sayUpToDate_when_theTagIsTheSameOrOlder() {
        for (tag in listOf("android-v0.1.0", "android-v0.0.9")) {
            // Given
            store.clear()
            server.enqueue(release(tag = tag))

            // When / Then
            assertEquals(tag, UpdateStatus.UpToDate, check())
        }
    }

    @Test
    fun should_compareEachPartAsANumber_when_versionsHaveTwoDigits() {
        // Given
        server.enqueue(release(tag = "android-v0.10.0"))

        // When / Then: as text, "0.10.0" sorts before "0.9.0"
        assertTrue(check(current = "0.9.0") is UpdateStatus.Available)
    }

    @Test
    fun should_stayQuietAndWaitADay_when_theRepositoryIsPrivate() {
        // Given: a private repository answers 404 (plan P3)
        server.enqueue(MockResponse().setResponseCode(404))

        // When / Then: nothing known, no error, and no second request the same day
        assertEquals(UpdateStatus.Unknown, check())
        assertEquals(UpdateStatus.Unknown, check())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun should_askAtMostOnceADay_when_startedAgain() {
        // Given
        server.enqueue(release())
        check()

        // When: the app starts again an hour later
        now += 1.hours
        val again = check()

        // Then: the remembered answer, without a request
        assertTrue(again is UpdateStatus.Available)
        assertEquals(1, server.requestCount)

        // When: a day has passed
        server.enqueue(release(tag = "android-v0.1.0"))
        now += 24.hours

        // Then
        assertEquals(UpdateStatus.UpToDate, check())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun should_askGitHubAgain_when_theUserChecksWithinTheDay() {
        // Given: "up to date" an hour before 0.2.0 was published
        server.enqueue(release(tag = "android-v0.1.0"))
        assertEquals(UpdateStatus.UpToDate, check())
        now += 1.hours
        server.enqueue(release())

        // When / Then: the user's own check does not wait for the day to pass
        assertTrue(check(byHand = true) is UpdateStatus.Available)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun should_offerNothing_when_theRememberedReleaseIsNowInstalled() {
        // Given: 0.2.0 was offered this morning, and the user installed it
        server.enqueue(release())
        check(current = "0.1.0")
        now += 1.hours

        // When: the new build starts, within the same day
        val status = check(current = "0.2.0")

        // Then: it is the release now running, not an offer
        assertEquals(UpdateStatus.UpToDate, status)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun should_tryAgainOnTheNextStart_when_theNetworkFails() {
        // Given
        val checker = checker()
        server.shutdown()

        // When
        val status = runBlocking { checker.check() }

        // Then: a failed attempt is not a check
        assertEquals(UpdateStatus.Unknown, status)
        assertEquals(null, runBlocking { store.lastCheckedAt() })
    }

    @Test
    fun should_keepTheRememberedOfferAndAskAgain_when_GitHubFailsForAMoment() {
        // Given: 0.2.0 was offered yesterday
        server.enqueue(release())
        check()
        now += 25.hours

        // When: GitHub answers 503 (or 403, its rate limit) today
        server.enqueue(MockResponse().setResponseCode(503))
        val failed = check()

        // Then: not a check, so the offer is still remembered and the next start asks again
        assertEquals(UpdateStatus.Unknown, failed)
        assertTrue(runBlocking { store.status() } is UpdateStatus.Available)
        server.enqueue(release())
        assertTrue(check() is UpdateStatus.Available)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun should_notOfferARelease_when_itCannotBeVerified() {
        // Given: no checksum, or no APK, means nothing this app could check before installing
        for (response in listOf(release(body = "Notes only."), release(assets = "[]"))) {
            store.clear()
            server.enqueue(response)

            // When / Then
            assertEquals(UpdateStatus.Unknown, check())
        }
    }

    @Test
    fun should_ignoreTheRelease_when_itIsNotAnAndroidTag() {
        // Given: `releases/latest` is the repository's latest release, whatever it is for
        server.enqueue(release(tag = "v2026.11.0"))

        // When / Then
        assertEquals(UpdateStatus.Unknown, check())
    }

    @Test
    fun should_keepTheFile_when_itsChecksumMatches() {
        // Given: GitHub redirects an asset download to its storage host
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/blob").toString()))
        server.enqueue(MockResponse().setBody(Buffer().write(APK)))
        val url = server.url("/download/reprise-0.2.0.apk").toString()
        val release = Release("0.2.0", "", url, APK.size.toLong(), APK_SHA)

        // When
        val file = runBlocking { checker().download(release, folder.root) }

        // Then
        assertTrue(file.readBytes().contentEquals(APK))
    }

    @Test
    fun should_removeOlderDownloads_when_aNewOneArrives() {
        // Given: last release's APK, already installed, still in the cache
        val old = folder.newFile("reprise-0.1.0.apk").apply { writeText("installed long ago") }
        server.enqueue(MockResponse().setBody(Buffer().write(APK)))
        val release = Release("0.2.0", "", server.url("/a.apk").toString(), APK.size.toLong(), APK_SHA)

        // When
        val file = runBlocking { checker().download(release, folder.root) }

        // Then: only the new file is left
        assertEquals(listOf(file), folder.root.listFiles()!!.toList())
        assertTrue(!old.exists())
    }

    @Test
    fun should_deleteTheFileAndRefuse_when_theChecksumDiffers() {
        // Given
        server.enqueue(MockResponse().setBody(Buffer().write("tampered".toByteArray())))
        val release = Release("0.2.0", "", server.url("/download/reprise-0.2.0.apk").toString(), 8, APK_SHA)

        // When
        val thrown = runCatching { runBlocking { checker().download(release, folder.root) } }.exceptionOrNull()

        // Then: nothing unverified is left to install
        assertTrue(thrown is ChecksumMismatchException)
        assertFalse(folder.root.walk().any { it.isFile })
    }
}
