package com.reprise.app.recovery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn

internal class RecoveryViewModel(
    repository: RecoveryRepository,
) : ViewModel() {
    val state =
        repository.recovery.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(replayExpirationMillis = 0),
            null,
        )
}
