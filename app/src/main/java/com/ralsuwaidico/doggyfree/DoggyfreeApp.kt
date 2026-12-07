package com.ralsuwaidico.doggyfree

import android.app.Application
import java.io.File

class DoggyfreeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Keep the last crash on disk so the Device Lab can show and export it.
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { File(filesDir, "last_crash.txt").writeText("${System.currentTimeMillis()}\n${e.stackTraceToString()}") }
            prev?.uncaughtException(t, e)
        }
        Engine.get(this)
    }
}
