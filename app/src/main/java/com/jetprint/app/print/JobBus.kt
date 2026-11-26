package com.jetprint.app.print

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** 任务状态总线：Service 写，Compose 读。 */
object JobBus {

    private val _status = MutableStateFlow<JobStatus?>(null)
    val status: StateFlow<JobStatus?> = _status

    private val _history = MutableStateFlow<List<JobRecord>>(emptyList())
    val history: StateFlow<List<JobRecord>> = _history

    fun publish(status: JobStatus) {
        _status.value = status
    }

    fun clearStatus() {
        _status.value = null
    }

    fun refreshHistory() {
        _history.value = JobStore.load()
    }
}
