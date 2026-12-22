package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.payment.InvoiceRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Kontrak pembersihan cache ekspor struk (InvoiceRenderer.cleanupOldReceiptExports*):
 * seluruh isi cache/invoices terhapus, jejak berprefiks INV_ atau STRUK_ di root cache
 * ikut terhapus, file cache lain (mis. lock database) tidak tersentuh, dan aman saat
 * direktori absen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReceiptCacheCleanupTest {

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `cleanup removes old export files and counts them`() {
        val ctx = context()
        val dir = File(ctx.cacheDir, "invoices").apply { mkdirs() }
        val png = File(dir, "STRUK_535110734900_SEP26.png").apply { writeText("x") }
        val pdf = File(dir, "STRUK_535110734900_SEP26.pdf").apply { writeText("x") }
        val legacyRoot = File(ctx.cacheDir, "INV_INV_PLN_202609_589714.pdf").apply { writeText("x") }

        val deleted = InvoiceRenderer.cleanupOldReceiptExportsNow(ctx)

        assertEquals(3, deleted)
        assertFalse(png.exists())
        assertFalse(pdf.exists())
        assertFalse(legacyRoot.exists())
    }

    @Test
    fun `cleanup keeps unrelated cache files`() {
        val ctx = context()
        val dbLock = File(ctx.cacheDir, "bmax_database.db.lck").apply { writeText("x") }
        val unrelatedDir = File(ctx.cacheDir, "data").apply { mkdirs() }
        val unrelatedFile = File(unrelatedDir, "keep.db").apply { writeText("x") }

        InvoiceRenderer.cleanupOldReceiptExportsNow(ctx)

        assertTrue(dbLock.exists())
        assertTrue(unrelatedFile.exists())
        dbLock.delete()
        unrelatedDir.deleteRecursively()
    }

    @Test
    fun `cleanup is safe when invoices directory missing`() {
        val ctx = context()
        File(ctx.cacheDir, "invoices").deleteRecursively()

        val deleted = InvoiceRenderer.cleanupOldReceiptExportsNow(ctx)

        assertEquals(0, deleted)
    }
}
