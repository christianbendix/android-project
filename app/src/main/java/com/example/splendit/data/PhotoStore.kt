package com.example.splendit.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.IOException
import kotlin.math.max

/**
 * Keeps a copy of a picked photo in the app's own storage, so a profile photo waiting in the
 * outbox survives the app being killed and the picker's permission running out.
 */
fun interface PhotoStore {
    /** Copies [source] (a content or file URI) for record [id]; the copy's path, or null. */
    suspend fun save(source: String, id: String): String?
}

/** Scales the photo down to at most [maxSide] px and saves it as JPEG under `files/photos/`. */
class AndroidPhotoStore(private val context: Context, private val maxSide: Int = 800) :
    PhotoStore {
    override suspend fun save(source: String, id: String): String? = try {
        val uri = Uri.parse(source)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val bitmap = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(
                it,
                null,
                BitmapFactory.Options().apply {
                    inSampleSize =
                        sample
                }
            )
        } ?: return null
        val dir = File(context.filesDir, "photos").apply { mkdirs() }
        val file = File(dir, "$id.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        file.absolutePath
    } catch (e: IOException) {
        null
    } catch (e: SecurityException) {
        null
    }
}
