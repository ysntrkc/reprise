package com.reprise.app.update

import kotlin.time.Instant

class MemoryUpdateStore : UpdateStore {
    private var checkedAt: Instant? = null
    private var status: UpdateStatus = UpdateStatus.Unknown

    override suspend fun lastCheckedAt() = checkedAt

    override suspend fun status() = status

    override suspend fun record(
        checkedAt: Instant,
        status: UpdateStatus,
    ) {
        this.checkedAt = checkedAt
        this.status = status
    }

    fun clear() {
        checkedAt = null
        status = UpdateStatus.Unknown
    }
}
