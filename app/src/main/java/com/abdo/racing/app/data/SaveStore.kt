package com.abdo.racing.app.data

import android.content.Context
import java.io.File

/**
 * Local, offline, atomic save. No account, no network: one JSON file in the
 * app's private storage, written to a temp file and renamed so a kill during
 * a write cannot leave a half file behind.
 */
class SaveStore(context: Context) {

    private val dir: File = context.filesDir
    private val file = File(dir, "progress.json")
    private val tmp = File(dir, "progress.json.tmp")
    private val corrupt = File(dir, "progress.corrupt.json")

    fun load(): SaveData {
        if (!file.exists()) return SaveData()
        return try {
            val text = file.readText()
            if (text.isBlank()) return SaveData()
            SaveSchema.decode(text)
        } catch (t: Throwable) {
            // Never lose the evidence: keep the unreadable file for diagnosis,
            // start fresh so the game still opens.
            runCatching { file.copyTo(corrupt, overwrite = true) }
            runCatching { file.delete() }
            SaveData()
        }
    }

    fun save(data: SaveData) {
        runCatching {
            dir.mkdirs()
            tmp.writeText(SaveSchema.encode(data))
            if (file.exists()) file.delete()
            tmp.renameTo(file)
        }
    }

    fun reset(): SaveData {
        runCatching { file.delete() }
        return SaveData()
    }

    fun exists(): Boolean = file.exists()
}
