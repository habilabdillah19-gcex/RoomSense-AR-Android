package com.roomsense.ar

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException

/** Private storage; written from a single IO coroutine. Never contains recorded audio. */
class SessionStore(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "roomsense_sessions_v1.json"))

    fun load(): List<ScanSession> {
        return try {
            file.openRead().bufferedReader(Charsets.UTF_8).use { ExportCodec.readSessions(it.readText()) }
        } catch (e: FileNotFoundException) {
            if (file.baseFile.exists()) throw e
            emptyList()
        }
    }

    fun save(sessions: List<ScanSession>) {
        val stream = file.startWrite()
        try {
            stream.write(ExportCodec.sessionsJson(sessions).toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }
}
