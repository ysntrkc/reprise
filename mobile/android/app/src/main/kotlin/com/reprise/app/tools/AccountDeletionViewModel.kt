package com.reprise.app.tools

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reprise.app.settings.Units
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal class AccountDeletionViewModel(
    private val api: AccountApi,
    private val units: Units,
) : ViewModel() {
    val scheduledFor = units.deletionScheduledFor
    var busy by mutableStateOf(false)
        private set
    var requestError by mutableStateOf<String?>(null)
        private set
    var cancelError by mutableStateOf<String?>(null)
        private set

    init {
        viewModelScope.launch {
            scheduledFor.collect { schedule ->
                if (schedule == null) {
                    requestError = null
                    cancelError = null
                }
            }
        }
    }

    fun clearRequestError() {
        requestError = null
    }

    fun request(password: String) =
        submit(onError = { requestError = it }) {
            units.changeDeletionSchedule { api.requestDeletion(password).deletionScheduledFor }
        }

    fun cancel() =
        submit(onError = { cancelError = it }) {
            units.changeDeletionSchedule {
                api.cancelDeletion()
                null
            }
        }

    private fun submit(
        onError: (String?) -> Unit,
        action: suspend () -> Unit,
    ) {
        if (busy) return
        viewModelScope.launch {
            busy = true
            requestError = null
            cancelError = null
            try {
                action()
            } catch (cause: CancellationException) {
                throw cause
            } catch (cause: Exception) {
                onError(cause.message ?: "The reason was not reported")
            } finally {
                busy = false
            }
        }
    }
}
