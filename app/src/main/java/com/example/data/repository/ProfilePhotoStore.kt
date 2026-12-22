package com.example.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/**
 * Penyimpanan foto profil petugas.
 *
 * Foto disimpan sebagai PNG di internal storage aplikasi (filesDir/profile_photo/) —
 * BUKAN di database Supabase, sehingga schema database tidak berubah sama sekali.
 * Foto bersifat per-perangkat (device-local) karena kebutuhannya hanya tampilan avatar.
 */
object ProfilePhotoStore {

    private const val FILE_NAME = "profile_photo.png"
    // Bitmap disimpan di memori (bitmap besar; lebih dari 1 foto tidak pernah disimpan).
    @Volatile
    private var cachedBitmap: Bitmap? = null

    private fun photoFile(context: Context): File =
        File(File(context.filesDir, "profile_photo").apply { mkdirs() }, FILE_NAME)

    /** Simpan bitmap dari galeri/kamera (downscale agar hemat memori), lalu versi bertambah. */
    fun save(context: Context, source: Bitmap): Int {
        val scaled = if (source.width > 512 || source.height > 512) {
            val scale = 512f / maxOf(source.width, source.height)
            Bitmap.createScaledBitmap(source, (source.width * scale).toInt().coerceAtLeast(1), (source.height * scale).toInt().coerceAtLeast(1), true)
        } else source
        photoFile(context).outputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        cachedBitmap = scaled
        bumpVersion(context)
        return currentVersion(context)
    }

    /** Muat foto tersimpan (dengan cache memori); null jika belum ada foto. */
    fun load(context: Context): Bitmap? {
        cachedBitmap?.let { return it }
        val file = photoFile(context)
        if (!file.exists()) return null
        return runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull().also { cachedBitmap = it }
    }

    /** Hapus foto profil (mis. saat logout atau user menghapus avatar). */
    fun clear(context: Context) {
        photoFile(context).delete()
        cachedBitmap = null
    }

    /**
     * Versi foto untuk recomposition Compose: bertambah tiap foto diganti/hapus, sehingga
     * semua layar yang menampilkan avatar ikut menyegarkan gambar tanpa mekanisme lain.
     */
    fun currentVersion(context: Context): Int =
        runCatching { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_VERSION, 0) }.getOrDefault(0)

    private fun bumpVersion(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_VERSION, prefs.getInt(KEY_VERSION, 0) + 1).apply()
    }

    private const val PREFS = "profile_photo_prefs"
    private const val KEY_VERSION = "version"
}
