package com.example.util

import java.util.Locale

/**
 * Identitas ULP untuk judul dokumen dan profil petugas.
 *
 * Sumber utama adalah kode ULP pada username (mis. `53517.wildan`). Bila username bukan
 * kode ULP (mis. akun supervisor), nama master `ulps` dipakai sebagai cadangan. Dua ULP
 * operasional memiliki nama tampilan yang disepakati agar judul struk selalu konsisten:
 * 53511 = SUMEDANG KOTA, 53517 = TANJUNGSARI.
 */
object UlpIdentity {

    const val DEFAULT_DISPLAY_NAME = "SUMEDANG KOTA"

    private val byCode = mapOf(
        "53511" to DEFAULT_DISPLAY_NAME,
        "53517" to "TANJUNGSARI"
    )

    /** Kunci nama master yang sudah dinormalisasi (huruf/angka saja). */
    private val byCompactName = mapOf(
        "SUMEDANGKOTA" to DEFAULT_DISPLAY_NAME,
        "TANJUNGSARI" to "TANJUNGSARI"
    )

    private val codePattern = Regex("(?:^|[^0-9])(535\\d{2})(?![0-9])")
    private val uuidPattern = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F-]{27,}$")

    /** Kode ULP lima digit bila username/identitas memuatnya; null bila tidak ada. */
    fun code(username: String): String? {
        return codePattern.find(username.trim())?.groupValues?.getOrNull(1)
    }

    /**
     * Nama ULP untuk judul dokumen/profil. Kode pada username menang atas nama master,
     * sehingga `53517.*` tetap tampil TANJUNGSARI walau master menuliskannya "Tanjung Sari".
     */
    fun displayName(userId: String, masterUlpName: String = ""): String =
        displayNameOrNull(userId, masterUlpName) ?: DEFAULT_DISPLAY_NAME

    /**
     * Nama ULP bila benar-benar dapat dipastikan dari kode username atau master.
     * Null dipakai pemanggil yang tidak boleh menebak nama default (mis. scope panel).
     */
    fun displayNameOrNull(userId: String, masterUlpName: String = ""): String? {
        byCode[code(userId)]?.let { return it }
        return normalizeMasterName(masterUlpName).ifBlank { null }
    }

    /** Wilayah tampil; nilai kosong tidak ditebak. */
    fun regionDisplay(regionName: String): String = regionName.trim().ifBlank { "-" }

    private fun normalizeMasterName(raw: String): String {
        val normalized = raw.trim()
            .uppercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
        if (normalized.isBlank() || uuidPattern.matches(normalized)) return ""
        val withoutPrefix = normalized.removePrefix("ULP ").trim()
        val compact = withoutPrefix.replace(Regex("[^A-Z0-9]"), "")
        byCompactName[compact]?.let { return it }
        return withoutPrefix
    }
}
