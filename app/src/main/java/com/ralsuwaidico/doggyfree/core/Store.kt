package com.ralsuwaidico.doggyfree.core

import android.content.Context
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** Small atomic JSON file store for settings, dashboards, device slots, garage. */
class JsonStore(ctx: Context) {
    private val dir = File(ctx.filesDir, "store").apply { mkdirs() }
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

    fun <T> load(name: String, ser: KSerializer<T>, default: () -> T): T {
        val f = File(dir, "$name.json")
        if (!f.exists()) return default()
        return runCatching { json.decodeFromString(ser, f.readText()) }.getOrElse {
            // keep a copy of an unreadable file for recovery instead of silently losing it
            f.copyTo(File(dir, "$name.corrupt-${System.currentTimeMillis()}.json"), overwrite = true)
            default()
        }
    }

    fun <T> save(name: String, ser: KSerializer<T>, value: T) {
        val tmp = File(dir, "$name.json.tmp")
        tmp.writeText(json.encodeToString(ser, value))
        tmp.renameTo(File(dir, "$name.json"))
    }

    fun allFiles(): List<File> = dir.listFiles()?.filter { it.name.endsWith(".json") && !it.name.contains("corrupt") } ?: emptyList()
    fun restore(name: String, text: String) { File(dir, name).writeText(text) }
}
