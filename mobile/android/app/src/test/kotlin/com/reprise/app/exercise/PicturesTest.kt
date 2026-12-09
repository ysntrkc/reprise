package com.reprise.app.exercise

import android.graphics.Bitmap
import com.reprise.app.data.api.defaultHttpClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PicturesTest {
    @get:Rule val folder = TemporaryFolder()
    private val server = MockWebServer()

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun should_returnASubsampledPictureFromDisk_when_theServerIsDown() =
        runBlocking {
            // Given
            val pictures = pictures()
            server.enqueue(png())

            // When
            val first = pictures.load(NAME, width = 100)
            val request = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            server.shutdown()
            val second = pictures.load(NAME, width = 200)

            // Then
            assertEquals("/media/exercises/$NAME", request.path)
            assertNull(request.getHeader("Authorization"))
            assertEquals(128, first?.width)
            assertEquals(256, second?.width)
            assertEquals(1, server.requestCount)
        }

    @Test
    fun should_returnNullAndFetchAgain_when_theFirstResponseIs404() =
        runBlocking {
            // Given
            val pictures = pictures()
            server.enqueue(png().setResponseCode(404))
            server.enqueue(png())

            // When
            val missing = pictures.load(NAME, width = 100)
            val available = pictures.load(NAME, width = 100)

            // Then
            assertNull(missing)
            assertEquals(128, available?.width)
            assertEquals(2, server.requestCount)
        }

    @Test
    fun should_returnNullWithoutSendingARequest_when_theNameIsRefused() =
        runBlocking {
            // Given
            val pictures = pictures()
            server.enqueue(png())

            // When
            val refused = pictures.load("../secret.png", width = 100)

            // Then
            assertNull(refused)
            assertEquals(0, server.requestCount)
        }

    private fun pictures() = Pictures(server.url("/api/v1").toString(), folder.root, defaultHttpClient())

    private fun png(): MockResponse {
        val bytes = ByteArrayOutputStream()
        val bitmap = Bitmap.createBitmap(512, 256, Bitmap.Config.ARGB_8888)
        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes))
        bitmap.recycle()
        return MockResponse()
            .setHeader("Content-Type", "image/png")
            .setHeader("Cache-Control", "public, max-age=2592000")
            .setBody(Buffer().write(bytes.toByteArray()))
    }

    private companion object {
        const val NAME = "Sled_Drag/0.png"
    }
}

@RunWith(RobolectricTestRunner::class)
class PictureCancellationTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun should_cancelTheInFlightCall_when_thePictureLoadIsCancelled() =
        runBlocking {
            // Given
            val started = CompletableDeferred<Call>()
            val release = CountDownLatch(1)
            val http =
                defaultHttpClient()
                    .newBuilder()
                    .addInterceptor { chain ->
                        if (chain.request().cacheControl.onlyIfCached) {
                            chain.proceed(chain.request())
                        } else {
                            started.complete(chain.call())
                            release.await(5, TimeUnit.SECONDS)
                            throw IOException("Picture request ended")
                        }
                    }.build()
            val pictures = Pictures("https://example.test/api/v1", folder.root, http)
            val load = launch { pictures.load("Sled_Drag/0.png", width = 100) }
            try {
                val call = withTimeout(5_000) { started.await() }

                // When
                load.cancel()

                // Then
                assertTrue("Cancelling load should cancel the active HTTP call", call.isCanceled())
            } finally {
                release.countDown()
                load.join()
            }
        }
}
