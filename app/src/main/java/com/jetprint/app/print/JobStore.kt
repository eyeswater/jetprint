package com.jetprint.app.print

import android.content.Context
import com.google.gson.Gson
import java.io.File

/** 任务历史：一个 JSON 文件，最多保留 100 条，够用且不需要引入数据库。 */
object JobStore {

    private const val MAX_RECORDS = 100
    private val gson = Gson()
    private lateinit var file: File

    fun init(context: Context) {
        file = File(context.filesDir, "jobs.json")
    }

    fun load(): List<JobRecord> {
        if (!file.exists()) return emptyList()
        return runCatching {
            gson.fromJson(file.readText(), Array<JobRecord>::class.java).toList()
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun add(record: JobRecord) {
        val list = (listOf(record) + load()).take(MAX_RECORDS)
        runCatching { file.writeText(gson.toJson(list.toTypedArray())) }
    }

    @Synchronized
    fun update(record: JobRecord) {
        val list = load().toMutableList()
        val index = list.indexOfFirst { it.id == record.id }
        if (index >= 0) {
            list[index] = record
        } else {
            list.add(0, record)
        }
        runCatching { file.writeText(gson.toJson(list.take(MAX_RECORDS).toTypedArray())) }
    }

    @Synchronized
    fun clear() {
        runCatching { file.writeText("[]") }
    }
}
