package com.reprise.app.exercise

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reprise.core.exercise.CatalogueExercise
import com.reprise.core.exercise.imageUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import kotlin.coroutines.resumeWithException

class Pictures(
    baseUrl: String,
    cacheDir: File,
    http: OkHttpClient,
) {
    private val apiBase = baseUrl.toHttpUrl()
    private val client =
        http
            .newBuilder()
            .cache(Cache(File(cacheDir, "pictures"), 50L * 1024 * 1024))
            .addNetworkInterceptor { chain ->
                val response = chain.proceed(chain.request())
                // A missing file can appear after the catalogue mirror runs again.
                if (response.code == 200 || response.code == 304) {
                    response
                } else {
                    response.newBuilder().header("Cache-Control", "no-store").build()
                }
            }.build()

    suspend fun load(
        name: String,
        width: Int,
    ): Bitmap? {
        val path = imageUrl(name) ?: return null
        if (width <= 0) return null
        val request = Request.Builder().url(checkNotNull(apiBase.resolve(path))).build()
        return withContext(Dispatchers.IO) {
            try {
                val bytes = fetch(request)
                bytes?.let { decode(it, width) }
            } catch (_: IOException) {
                null
            }
        }
    }

    private suspend fun fetch(request: Request): ByteArray? {
        val cached = request.newBuilder().cacheControl(CacheControl.FORCE_CACHE).build()
        val (code, bytes) = readPicture(cached)
        return if (code == 504) readPicture(request).second else bytes
    }

    private suspend fun readPicture(request: Request): Pair<Int, ByteArray?> =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(
                        call: Call,
                        e: IOException,
                    ) = continuation.resumeWithException(e)

                    override fun onResponse(
                        call: Call,
                        response: Response,
                    ) {
                        val result =
                            runCatching {
                                response.use { it.code to if (it.code == 200) it.body.bytes() else null }
                            }
                        continuation.resumeWith(result)
                    }
                },
            )
        }

    private fun decode(
        bytes: ByteArray,
        width: Int,
    ): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 0) return null
        var sample = 1
        while (options.outWidth / sample / 2 >= width) sample *= 2
        options.inSampleSize = sample
        options.inJustDecodeBounds = false
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }
}

@Composable
internal fun ExercisePictures(
    exercise: CatalogueExercise,
    load: suspend (String, Int) -> Bitmap?,
) {
    val paths = exercise.imagePaths.filter { imageUrl(it) != null }
    if (paths.isEmpty()) return
    val gap = 8.dp
    var opened by rememberSaveable(exercise.id) { mutableStateOf<Int?>(null) }
    BoxWithConstraints {
        val cell = (maxWidth - gap) / 2
        val pixels = with(LocalDensity.current) { cell.roundToPx() }
        val pictures =
            paths.mapIndexedNotNull { index, path ->
                key(exercise.id, index, path, pixels) {
                    val bitmap by produceState<Bitmap?>(null) { value = load(path, pixels) }
                    bitmap?.let { LoadedPicture(index + 1, path, it) }
                }
            }
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            pictures.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    pair.forEach { picture ->
                        PictureCell(exercise.name, picture, Modifier.width(cell)) { opened = pictures.indexOf(picture) }
                    }
                }
            }
        }
        opened?.takeIf { pictures.isNotEmpty() }?.let { start ->
            PictureViewer(exercise, pictures, start.coerceIn(pictures.indices), load) { opened = null }
        }
    }
}

/** A picture that loaded, keeping its [position] in the exercise so its name does not shift when another fails. */
private class LoadedPicture(
    val position: Int,
    val path: String,
    val bitmap: Bitmap,
)

@Composable
private fun PictureCell(
    name: String,
    picture: LoadedPicture,
    modifier: Modifier,
    onOpen: () -> Unit,
) {
    Box(
        modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClickLabel = "Open full screen", role = Role.Button, onClick = onOpen),
    ) {
        Image(
            picture.bitmap.asImageBitmap(),
            "$name, position ${picture.position}",
            Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
        )
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(8.dp)
                .size(28.dp)
                .background(Color.Black.copy(alpha = 0.55f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.OpenInFull, contentDescription = null, Modifier.size(18.dp), tint = Color.White)
        }
    }
}

/** Full screen, over black: swipe between the loaded pictures; back or a downward drag closes. */
@Composable
private fun PictureViewer(
    exercise: CatalogueExercise,
    pictures: List<LoadedPicture>,
    start: Int,
    load: suspend (String, Int) -> Bitmap?,
    onClose: () -> Unit,
) = Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
    val pager = rememberPagerState(start) { pictures.size }
    val dim = Color.White.copy(alpha = 0.72f)
    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Row(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClose) { Icon(Icons.Rounded.Close, "Close", tint = Color.White) }
            Column(Modifier.weight(1f).padding(end = 16.dp)) {
                Text(
                    exercise.name,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val from = if (exercise.source == "FREE_EXERCISE_DB") " · From free-exercise-db" else ""
                Text(
                    "${pager.currentPage + 1} of ${pictures.size}$from",
                    color = dim,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val pixels = constraints.maxWidth
            var drag by remember { mutableFloatStateOf(0f) }
            val closeAfter = with(LocalDensity.current) { 120.dp.toPx() }
            HorizontalPager(
                pager,
                Modifier
                    .fillMaxSize()
                    .testTag(PICTURE_VIEWER)
                    .graphicsLayer { translationY = drag }
                    .draggable(
                        rememberDraggableState { drag = (drag + it).coerceAtLeast(0f) },
                        Orientation.Vertical,
                        onDragStopped = { if (drag > closeAfter) onClose() else drag = 0f },
                    ),
            ) { page ->
                val picture = pictures[page]
                // The grid's smaller copy shows until the screen-width one arrives, and stays if it never does.
                val full by produceState(picture.bitmap, picture.path, pixels) {
                    load(picture.path, pixels)?.let {
                        value =
                            it
                    }
                }
                Image(
                    full.asImageBitmap(),
                    "${exercise.name}, position ${picture.position}",
                    Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                )
            }
        }
        if (pictures.size > 1) {
            Row(
                Modifier.align(Alignment.CenterHorizontally).padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(pictures.size) { page ->
                    val color = if (page == pager.currentPage) Color.White else Color.White.copy(alpha = 0.38f)
                    Box(Modifier.size(8.dp).testTag(PICTURE_DOT).background(color, CircleShape))
                }
            }
        }
        Text(
            if (pictures.size >
                1
            ) {
                "Swipe for the next picture. Back or swipe down closes."
            } else {
                "Back or swipe down closes."
            },
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).padding(16.dp),
            color = dim,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
        )
    }
}

internal const val PICTURE_VIEWER = "picture viewer"
internal const val PICTURE_DOT = "picture dot"
