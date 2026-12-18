package com.cec.bleremote

/* CamProvider.kt - one file the camera app may write: content://com.cec.bleremote.cam/camera.jpg -> cacheDir/camera.jpg
   (the camera's full-size photo for the SSTV upload, without AndroidX FileProvider and without a picture left in the gallery). */

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File

class CamProvider : ContentProvider() {
    companion object { const val AUTH = "com.cec.bleremote.cam" }
    private fun file() = File(context!!.cacheDir, "camera.jpg")
    override fun onCreate() = true
    override fun getType(uri: Uri) = "image/jpeg"
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (uri.lastPathSegment != "camera.jpg") throw java.io.FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(file(), ParcelFileDescriptor.parseMode(mode))
    }
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor {
        val c = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
        c.addRow(arrayOf<Any>("camera.jpg", file().length())); return c
    }
    override fun insert(uri: Uri, v: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}
