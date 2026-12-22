package com.example.util.admin

import com.example.data.repository.AdminAuditLogDto
import java.util.Locale

/**
 * KEBIJAKAN AKSI MANAJEMEN USER DI PANEL ADMIN (§8, §18, §15).
 *
 * Prinsip yang dipegang modul ini:
 *  - Validasi password dilakukan SEBELUM memanggil backend; backend (Edge Function
 *    `admin-password-reset` + RPC Security Definer) tetap memvalidasi ulang. Klien TIDAK
 *    pernah menjadi satu-satunya pengaman.
 *  - Nilai password TIDAK PERNAH dikembalikan, ditampilkan, dicatat ke log, atau masuk
 *    audit log. Karena itu fungsi di sini hanya bekerja dengan panjang/validitas dan
 *    identitas objek — bukan isi password.
 *  - Admin tidak boleh mengubah akun berkewenangan lebih tinggi (SUPER_ADMIN) dan tidak
 *    boleh menonaktifkan/mengubah akunnya sendiri lewat panel (§18).
 */
object AdminPasswordPolicy {

    /** Batas minimal sama dengan kontrak backend (`admin-password-reset` menolak < 8). */
    const val MIN_LENGTH = 8

    /** Batas atas wajar untuk mencegah payload raksasa; bukan aturan keamanan password. */
    const val MAX_LENGTH = 72

    /** Hasil validasi formulir reset password. `message` aman ditampilkan ke UI. */
    data class Verdict(val ok: Boolean, val message: String = "") {
        companion object {
            val OK = Verdict(true)
        }
    }

    /**
     * Validasi formulir reset password. [username] opsional: bila diisi, password yang
     * sama dengan username ditolak (pola lemah yang paling sering dipakai).
     */
    fun validate(newPassword: String, confirmation: String, username: String? = null): Verdict {
        if (newPassword.isEmpty()) return Verdict(false, "Password baru wajib diisi.")
        if (newPassword.length < MIN_LENGTH) {
            return Verdict(false, "Password minimal $MIN_LENGTH karakter.")
        }
        if (newPassword.length > MAX_LENGTH) {
            return Verdict(false, "Password maksimal $MAX_LENGTH karakter.")
        }
        if (newPassword.all { it.isWhitespace() }) return Verdict(false, "Password tidak boleh hanya spasi.")
        if (!newPassword.any { it.isLetter() } || !newPassword.any { it.isDigit() }) {
            return Verdict(false, "Password harus memuat huruf dan angka.")
        }
        if (newPassword != confirmation) return Verdict(false, "Konfirmasi password tidak sama.")
        val user = username?.trim().orEmpty()
        if (user.isNotEmpty() && newPassword.equals(user, ignoreCase = true)) {
            return Verdict(false, "Password tidak boleh sama dengan username.")
        }
        return Verdict.OK
    }

    /** Apakah password lolos syarat panjang backend. Dipakai sebagai jaring pengaman terakhir. */
    fun backendAcceptable(newPassword: String): Boolean = newPassword.length in MIN_LENGTH..MAX_LENGTH
}

/**
 * Gerbang kewenangan aksi manajemen user (RBAC §18/§34). Dicek di klien untuk UX DAN di
 * backend (`admin_set_profile_active`, Edge Function reset password) sebagai pengaman nyata.
 */
object AdminUserActionPolicy {

    private const val SUPER_ADMIN = "SUPER_ADMIN"

    /** Hanya SUPER_ADMIN/ADMIN yang boleh mengelola akun; Biller/Supervisor tidak (§8, §18). */
    fun canManageUsers(actor: UserRoleEnum): Boolean = AdminPermissions.canManageUsers(actor)

    /**
     * Larangan eskalasi kewenangan: ADMIN tidak boleh menyentuh akun SUPER_ADMIN. Bila role
     * target tidak diketahui ("") aksi tetap diizinkan — backend tetap memutuskan akhirnya.
     */
    fun mayTarget(actor: UserRoleEnum, targetRole: String?): Boolean {
        val target = targetRole.orEmpty().trim().uppercase(Locale.ROOT)
        if (target == SUPER_ADMIN && actor != UserRoleEnum.SUPER_ADMIN) return false
        return true
    }

    /** Admin tidak boleh mengaktifkan/menonaktifkan akunnya sendiri dari panel. */
    fun mayChangeActive(actor: UserRoleEnum, actorProfileId: String, targetProfileId: String): Boolean {
        if (!canManageUsers(actor)) return false
        return targetProfileId.isNotBlank() && targetProfileId != actorProfileId
    }

    /**
     * Guard gabungan untuk aksi aktivasi/nonaktivasi. Dipakai panel admin DAN layar
     * manajemen lama supaya aturan self-target/SUPER_ADMIN tidak menyimpang.
     */
    fun maySetActive(
        actor: UserRoleEnum,
        actorProfileId: String,
        targetProfileId: String,
        targetRole: String?
    ): Boolean = mayChangeActive(actor, actorProfileId, targetProfileId) && mayTarget(actor, targetRole)

    /** Reset password Biller/Supervisor oleh Admin berizin; akun sendiri dikecualikan. */
    fun mayResetPassword(
        actor: UserRoleEnum,
        actorProfileId: String,
        targetProfileId: String,
        targetRole: String?
    ): Boolean {
        if (!canManageUsers(actor)) return false
        if (!mayTarget(actor, targetRole)) return false
        return targetProfileId.isNotBlank() && targetProfileId != actorProfileId
    }

    /** Alasan penolakan yang aman ditampilkan (tanpa detail teknis backend). */
    fun denialReason(
        actor: UserRoleEnum,
        actorProfileId: String,
        targetProfileId: String,
        targetRole: String?
    ): String = when {
        !canManageUsers(actor) -> "Role Anda tidak berwenang mengelola akun pengguna."
        !mayTarget(actor, targetRole) -> "Akun SUPER_ADMIN hanya dapat dikelola oleh SUPER_ADMIN."
        targetProfileId.isBlank() -> "Identitas akun target tidak valid."
        targetProfileId == actorProfileId -> "Gunakan menu Profil untuk mengubah akun Anda sendiri."
        else -> "Aksi tidak diizinkan."
    }
}

/**
 * Pencatatan audit aksi manajemen user (§15). Yang dicatat HANYA identitas objek, jenis
 * aksi, dan hasil — tidak pernah password, token, atau nilai sensitif.
 */
object AdminUserAudit {

    /** Label objek audit: username bila ada, jika tidak id profil (tidak pernah password). */
    fun targetLabel(username: String?, profileId: String): String =
        username?.trim()?.takeIf { it.isNotEmpty() } ?: profileId

    fun passwordReset(
        actor: String,
        role: UserRoleEnum,
        targetLabel: String,
        success: Boolean,
        reason: String = ""
    ) {
        AdminAuditLog.record(
            actor = actor,
            role = role.name,
            activity = if (success) "Reset password pengguna" else "Reset password GAGAL",
            module = "PENGGUNA",
            objectAffected = targetLabel,
            status = if (success) "OK" else "FAILED",
            newValue = if (success) "password diperbarui (nilai tidak dicatat)" else null,
            previousValue = reason.takeIf { !success && it.isNotBlank() }
        )
    }

    fun activeChange(
        actor: String,
        role: UserRoleEnum,
        targetLabel: String,
        active: Boolean,
        success: Boolean,
        reason: String = ""
    ) {
        AdminAuditLog.record(
            actor = actor,
            role = role.name,
            activity = if (success) {
                if (active) "Mengaktifkan akun pengguna" else "Menonaktifkan akun pengguna"
            } else {
                if (active) "Aktivasi akun GAGAL" else "Deaktivasi akun GAGAL"
            },
            module = "PENGGUNA",
            objectAffected = targetLabel,
            status = if (success) "OK" else "FAILED",
            newValue = if (success) if (active) "ACTIVE" else "INACTIVE" else null,
            previousValue = reason.takeIf { !success && it.isNotBlank() }
        )
    }
}

/**
 * Pemetaan baris audit dari server (RPC `admin_list_audit_logs`) ke entri UI. Hasil
 * pemetaan hanya dipakai untuk tampilan; kegagalan parse waktu tidak mematikan baris.
 */
fun AdminAuditLogDto.toAuditEntry(): AdminAuditLog.Entry = AdminAuditLog.Entry(
    timestampMs = com.example.util.LunasTimeFormat.parseMillis(created_at.orEmpty()) ?: 0L,
    actor = actor_name?.takeIf { it.isNotBlank() } ?: actor_id.orEmpty().ifBlank { "-" },
    role = actor_role.orEmpty().ifBlank { "-" },
    activity = action.ifBlank { "AKTIVITAS" },
    module = module.ifBlank { "-" },
    objectAffected = listOfNotNull(entity?.takeIf { it.isNotBlank() }, entity_id?.takeIf { it.isNotBlank() })
        .joinToString(" ").ifBlank { "-" },
    previousValue = null,
    newValue = null,
    status = result.orEmpty().ifBlank { "OK" },
    detail = details?.takeIf { it.isNotBlank() }
)
