package com.example.splendit

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.splendit.data.AndroidPhotoStore
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** FR-01-B: a picked photo is copied, scaled down, into the app's own storage. */
@RunWith(AndroidJUnit4::class)
class PhotoStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = AndroidPhotoStore(context, maxSide = 800)

    @Test
    fun aBigPhoto_isSavedAsASmallerJpeg_inTheAppsFiles() = runBlocking {
        val source = File(context.cacheDir, "picked.png")
        source.outputStream().use {
            Bitmap.createBitmap(3200, 1600, Bitmap.Config.ARGB_8888)
                .compress(Bitmap.CompressFormat.PNG, 100, it)
        }

        val path = store.save(Uri.fromFile(source).toString(), "ph1")

        assertNotNull(path)
        val saved = File(path!!)
        assertEquals(File(context.filesDir, "photos/ph1.jpg"), saved)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(saved.path, bounds)
        assertEquals("image/jpeg", bounds.outMimeType)
        assertTrue("scaled down: ${bounds.outWidth}", bounds.outWidth in 800..1600)
        assertEquals(bounds.outWidth / 2, bounds.outHeight)
        assertTrue(saved.delete() && source.delete())
    }

    @Test
    fun aSourceThatIsGone_givesNothing() = runBlocking {
        val missing = Uri.fromFile(File(context.cacheDir, "nothing-here.png")).toString()

        assertNull(store.save(missing, "ph2"))
    }
}
