package com.jetprint.app.data

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.jetprint.app.print.PrintSettings
import com.jetprint.app.print.PrinterTarget

/** 极简设置存储：默认设置、上次使用的打印目标、手工添加的网络打印机。 */
object Prefs {

    private const val NAME = "jetprint"
    private const val KEY_SETTINGS = "settings"
    private const val KEY_LAST_TARGET = "last_target"
    private const val KEY_NETWORK_TARGETS = "network_targets"

    private lateinit var sp: SharedPreferences
    private val gson = Gson()

    fun init(context: Context) {
        sp = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
    }

    var settings: PrintSettings
        get() = PrintSettings.fromJson(sp.getString(KEY_SETTINGS, null))
        set(value) {
            sp.edit().putString(KEY_SETTINGS, PrintSettings.toJson(value)).apply()
        }

    var lastTarget: PrinterTarget?
        get() = sp.getString(KEY_LAST_TARGET, null)?.let {
            runCatching { gson.fromJson(it, PrinterTarget::class.java) }.getOrNull()
        }
        set(value) {
            sp.edit().putString(KEY_LAST_TARGET, value?.let { gson.toJson(it) }).apply()
        }

    var networkTargets: List<PrinterTarget>
        get() = sp.getString(KEY_NETWORK_TARGETS, null)?.let {
            runCatching {
                gson.fromJson(it, Array<PrinterTarget>::class.java).toList()
            }.getOrNull()
        } ?: emptyList()
        set(value) {
            sp.edit().putString(KEY_NETWORK_TARGETS, gson.toJson(value.toTypedArray())).apply()
        }

    fun addNetworkTarget(target: PrinterTarget) {
        val list = networkTargets.filterNot { it.id == target.id } + target
        networkTargets = list
    }

    fun removeNetworkTarget(id: String) {
        networkTargets = networkTargets.filterNot { it.id == id }
    }
}
