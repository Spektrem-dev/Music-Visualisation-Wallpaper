package com.example.spectrum

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/** Saves a recording as a text file the person can find and send: Downloads/Prysm/ (or the app's own folder on old Android). */
object ReactionExport {
    class Saved(val where: String, val uri: Uri?)

    fun save(context: Context, name: String, text: String): Saved? {
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "text/csv")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Prysm")
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
                val out = context.contentResolver.openOutputStream(uri) ?: return null
                out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                Saved("Downloads/Prysm/$name", uri)
            } else {
                val dir = context.getExternalFilesDir(null) ?: context.filesDir
                val f = File(dir, name)
                f.writeText(text)
                Saved(f.absolutePath, null)
            }
        } catch (e: Exception) {
            RoyalLog.error("saving the recording failed", e)
            null
        }
    }
}
