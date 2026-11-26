package com.jetprint.app.print

import com.jetprint.core.PrinterProfile

/** 一次打印任务的完整描述（可 JSON 化，用于跨进程传给 Service）。 */
data class JobSpec(
    val id: String,
    val uri: String,
    val fileName: String,
    val mime: String,
    val targetId: String,
    val targetName: String,
    val targetKind: String,
    val targetAddress: String,
    val targetDeviceName: String,
    val profileId: String,
    val settings: PrintSettings
) {
    fun profile(): PrinterProfile = PrinterProfile.byId(profileId)
}
