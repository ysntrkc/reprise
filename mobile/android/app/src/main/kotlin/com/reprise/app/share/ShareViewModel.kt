package com.reprise.app.share

import android.util.Patterns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reprise.app.data.api.ProblemException
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.settings.OfflineException
import com.reprise.core.api.model.OutgoingShareResponse
import com.reprise.core.api.model.OutgoingShareResponse.Kind
import com.reprise.core.api.model.OutgoingShareResponse.Status
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl

enum class ShareMode { EMAIL, LINK }

class ShareViewModel(
    private val routineId: String,
    private val api: ShareApi,
    apiBaseUrl: String,
    val online: Flow<Boolean>,
    outbox: OutboxRepository,
) : ViewModel() {
    private val base = apiBaseUrl.toHttpUrl()
    val pending = outbox.observePending("ROUTINE", routineId)

    var opened by mutableStateOf(false)
        private set
    var mode by mutableStateOf(ShareMode.EMAIL)
        private set
    var history by mutableStateOf(false)
        private set
    var email by mutableStateOf("")
        private set
    var sent by mutableStateOf(false)
        private set
    var reusable by mutableStateOf(false)
        private set
    var days by mutableStateOf(7)
        private set

    // This one-time credential stays in memory and is cleared as soon as its result is left.
    var url by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var outgoing by mutableStateOf(emptyList<OutgoingShareResponse>())
    private var operation: Job? = null

    val links get() = outgoing.filter { it.kind == Kind.LINK }
    val answered get() =
        outgoing.filter {
            it.kind == Kind.EMAIL && it.status in
                setOf(
                    Status.ACCEPTED,
                    Status.DECLINED,
                )
        }
    val emailValid get() = Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()

    fun open() {
        opened = true
    }

    fun close() {
        operation?.cancel()
        operation = null
        opened = false
        mode = ShareMode.EMAIL
        history = false
        email = ""
        sent = false
        reusable = false
        days = 7
        url = null
        busy = false
        error = null
        outgoing = emptyList()
    }

    fun changeMode(value: ShareMode) {
        if (busy || mode == value) return
        mode = value
        url = null
        error = null
    }

    fun changeEmail(value: String) {
        email = value
        sent = false
    }

    fun changeAudience(value: Boolean) {
        if (!busy && url == null) reusable = value
    }

    fun changeDays(value: Int) {
        if (!busy && url == null && value in listOf(1, 7, 30)) days = value
    }

    fun send() {
        if (!emailValid || mode != ShareMode.EMAIL || history) return
        val address = email.trim()
        runOnline {
            api.sendByEmail(routineId, address)
            email = ""
            sent = true
        }
    }

    fun create() {
        if (mode != ShareMode.LINK || history || url != null) return
        runOnline {
            val raw = api.createLink(routineId, reusable, days).url
            val absolute = raw?.takeIf(String::isNotBlank)?.let(base::resolve)
            url = absolute?.toString() ?: throw MissingShareLink()
        }
    }

    fun showHistory() {
        if (busy || !opened) return
        url = null
        history = true
        runOnline { refresh() }
    }

    fun exitHistory() {
        operation?.cancel()
        busy = false
        history = false
        error = null
    }

    fun revoke(id: String) {
        if (!history || links.none { it.id == id && it.status == Status.PENDING }) return
        runOnline {
            api.revoke(id)
            // A successful revocation is final even if refreshing the list then fails.
            outgoing = outgoing.map { if (it.id == id) it.copy(status = Status.REVOKED) else it }
            refresh()
        }
    }

    private suspend fun refresh() {
        outgoing = api.listOutgoing(routineId)
    }

    private fun runOnline(action: suspend () -> Unit) {
        if (busy || !opened) return
        busy = true
        error = null
        operation =
            viewModelScope.launch {
                try {
                    if (!online.first()) throw OfflineException(SHARE_NEEDS_CONNECTION)
                    action()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: ProblemException) {
                    error =
                        if (failure.problem.status ==
                            429
                        ) {
                            "Too many shares today. Try again tomorrow."
                        } else {
                            failure.problem.detail
                        }
                } catch (_: OfflineException) {
                    error = SHARE_NEEDS_CONNECTION
                } catch (_: MissingShareLink) {
                    error = "The server did not return the share link."
                } catch (_: Exception) {
                    error = "Sharing failed. Try again."
                } finally {
                    if (isActive) busy = false
                }
            }
    }
}

private class MissingShareLink : Exception()
