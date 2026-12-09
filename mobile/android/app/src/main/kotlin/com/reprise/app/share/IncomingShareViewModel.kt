package com.reprise.app.share

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reprise.app.data.api.ProblemException
import com.reprise.app.settings.OfflineException
import com.reprise.core.api.model.SharedRoutinePayload
import com.reprise.core.share.isShareToken
import com.reprise.core.share.tokenFromPaste
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

internal sealed interface ShareDestination {
    data object Paste : ShareDestination

    class Incoming(
        val id: String,
    ) : ShareDestination

    class Link(
        val token: String,
    ) : ShareDestination
}

internal class IncomingShareViewModel(
    private val api: ShareApi,
    val online: Flow<Boolean>,
    private val pullAfterWrite: suspend () -> Unit,
) : ViewModel() {
    var destination by mutableStateOf<ShareDestination?>(null)
        private set
    var preview by mutableStateOf<SharedRoutinePayload?>(null)
        private set
    var unavailable by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var refusedPaste by mutableStateOf(false)
        private set
    private var previewError by mutableStateOf<String?>(null)
    private var responseError by mutableStateOf<String?>(null)
    private var load: Job? = null
    private var response: Job? = null

    val error get() = responseError ?: previewError

    fun openPaste() {
        if (!busy) {
            reset()
            destination = ShareDestination.Paste
        }
    }

    fun clearRefusal() {
        refusedPaste = false
    }

    fun paste(text: String) {
        if (destination != ShareDestination.Paste) return
        val token = tokenFromPaste(text)
        if (token == null) refusedPaste = true else openLink(token)
    }

    fun openLink(token: String) {
        if (isShareToken(token)) openPreview(ShareDestination.Link(token))
    }

    fun openIncoming(id: String) = openPreview(ShareDestination.Incoming(id))

    fun close() {
        if (!busy) reset()
    }

    fun reset() {
        load?.cancel()
        load = null
        response?.cancel()
        response = null
        destination = null
        preview = null
        unavailable = false
        busy = false
        refusedPaste = false
        previewError = null
        responseError = null
    }

    private fun openPreview(source: ShareDestination) {
        if (busy) return
        reset()
        destination = source
        load =
            viewModelScope.launch {
                online.distinctUntilChanged().collectLatest { connected ->
                    if (connected && preview == null && !unavailable) loadPreview(source)
                }
            }
    }

    private suspend fun loadPreview(source: ShareDestination) {
        previewError = null
        try {
            preview =
                when (source) {
                    is ShareDestination.Incoming -> api.previewIncoming(source.id)
                    is ShareDestination.Link -> api.previewLink(source.token)
                    ShareDestination.Paste -> return
                }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            unavailable = failure.isNotFound()
            previewError = failure.messageFor(source)
        }
    }

    fun respond(
        accept: Boolean,
        onAnswered: (String) -> Unit,
        onAdded: (String) -> Unit,
    ) {
        val source = destination ?: return
        if (busy || unavailable || (accept && preview == null)) return
        val incoming = source as? ShareDestination.Incoming
        if (!accept && incoming == null) return
        busy = true
        responseError = null
        response =
            viewModelScope.launch {
                val copy =
                    try {
                        respondToShare(source, accept).also {
                            if (it != null) pullAfterWrite()
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        if (destination === source) {
                            unavailable = failure.isNotFound()
                            responseError = failure.messageFor(source)
                            busy = false
                            if (unavailable && incoming != null) onAnswered(incoming.id)
                        }
                        return@launch
                    }
                response = null
                reset()
                incoming?.let { onAnswered(it.id) }
                copy?.let(onAdded)
            }
    }

    private suspend fun respondToShare(
        source: ShareDestination,
        accept: Boolean,
    ): String? =
        when (source) {
            is ShareDestination.Link -> {
                api.acceptLink(source.token)
            }

            is ShareDestination.Incoming -> {
                if (accept) {
                    api.acceptIncoming(source.id)
                } else {
                    api.declineIncoming(source.id)
                    null
                }
            }

            ShareDestination.Paste -> {
                null
            }
        }
}

private fun Exception.isNotFound() = this is ProblemException && problem.status == 404

private fun Exception.messageFor(source: ShareDestination): String? =
    when (this) {
        is OfflineException -> {
            null
        }

        is ProblemException -> {
            when {
                problem.code == "CANNOT_ACCEPT_OWN_SHARE" -> "You can’t add your own shared routine."
                source is ShareDestination.Link -> problem.detail.replace(source.token, "[redacted]")
                else -> problem.detail
            }
        }

        else -> {
            "Sharing failed. Try again."
        }
    }
