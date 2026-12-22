package com.example.data.repository

/**
 * Satu pesan BROADCAST yang diterima biller dan siap ditampilkan sebagai kartu
 * mengambang in-app. [notificationId] adalah id baris `user_notifications` (bukan id
 * header broadcast), sehingga status baca dan dedup selalu mengacu ke baris milik user.
 */
data class BroadcastNotice(
    val notificationId: String,
    val broadcastId: String,
    val title: String,
    val message: String,
    val createdAt: String
)

/**
 * Menambahkan [notice] ke antrean overlay. Notifikasi yang sama tidak pernah tampil dua kali
 * (Realtime + polling bisa menerima event kembar), dan antrean dibatasi 5 kartu agar pesan
 * lama tidak menumpuk di layar.
 */
internal fun appendBroadcastNotice(
    current: List<BroadcastNotice>,
    notice: BroadcastNotice
): List<BroadcastNotice> {
    if (current.any { it.notificationId == notice.notificationId }) return current
    return (current + notice).takeLast(5)
}
