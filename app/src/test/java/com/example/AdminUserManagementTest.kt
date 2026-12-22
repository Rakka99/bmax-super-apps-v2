package com.example

import com.example.data.repository.AdminAuditLogDto
import com.example.util.admin.AdminAuditLog
import com.example.util.admin.AdminPasswordPolicy
import com.example.util.admin.AdminUserActionPolicy
import com.example.util.admin.AdminUserAudit
import com.example.util.admin.UserRoleEnum
import com.example.util.admin.toAuditEntry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kontrak MANAJEMEN USER & RESET PASSWORD panel Admin (§8, §15, §18).
 *
 * Yang diuji adalah kebijakan yang harus benar SEBELUM menyentuh backend: validasi password,
 * gerbang kewenangan (RBAC), dan isi audit log. Nilai pada file ini ADALAH DATA UJI — bukan
 * akun, password, atau data produksi. Tidak ada password nyata yang dipakai di sini.
 */
class AdminUserManagementTest {

    @After
    fun tearDown() {
        AdminAuditLog.clearForTest()
        AdminAuditLog.setSink(null)
    }

    // ---------------------------------------------------------------------------------
    // 1) VALIDASI PASSWORD — mencegah permintaan yang pasti ditolak backend (§8)
    // ---------------------------------------------------------------------------------
    @Test
    fun `password kuat dan sama dengan konfirmasi diterima`() {
        val v = AdminPasswordPolicy.validate("Rahasia123", "Rahasia123", "biller01")
        assertTrue(v.ok)
        assertEquals("", v.message)
    }

    @Test
    fun `password terlalu pendek ditolak dengan batas minimum`() {
        val v = AdminPasswordPolicy.validate("Ab12", "Ab12")
        assertFalse(v.ok)
        assertTrue(v.message.contains("${AdminPasswordPolicy.MIN_LENGTH}"))
    }

    @Test
    fun `konfirmasi berbeda ditolak`() {
        val v = AdminPasswordPolicy.validate("Rahasia123", "Rahasia124")
        assertFalse(v.ok)
        assertTrue(v.message.contains("Konfirmasi"))
    }

    @Test
    fun `password hanya angka atau hanya huruf ditolak`() {
        assertFalse(AdminPasswordPolicy.validate("12345678", "12345678").ok)
        assertFalse(AdminPasswordPolicy.validate("abcdefgh", "abcdefgh").ok)
    }

    @Test
    fun `password sama dengan username ditolak`() {
        val v = AdminPasswordPolicy.validate("Biller0123", "Biller0123", "biller0123")
        assertFalse(v.ok)
        assertTrue(v.message.contains("username"))
    }

    @Test
    fun `password kosong atau hanya spasi ditolak`() {
        assertFalse(AdminPasswordPolicy.validate("", "").ok)
        assertFalse(AdminPasswordPolicy.validate("        ", "        ").ok)
    }

    @Test
    fun `batas panjang yang diterima backend konsisten dengan validasi klien`() {
        val panjangBatas = "a1".repeat(AdminPasswordPolicy.MAX_LENGTH / 2)
        assertTrue(AdminPasswordPolicy.backendAcceptable(panjangBatas))
        val terlaluPanjang = "a1".repeat(AdminPasswordPolicy.MAX_LENGTH)
        assertFalse(AdminPasswordPolicy.backendAcceptable(terlaluPanjang))
        assertEquals(AdminPasswordPolicy.MAX_LENGTH, panjangBatas.length)
    }

    // ---------------------------------------------------------------------------------
    // 2) RBAC (§18) — Biller/Supervisor tidak boleh mengelola akun
    // ---------------------------------------------------------------------------------
    @Test
    fun `hanya admin dan super admin boleh mengelola akun`() {
        assertTrue(AdminUserActionPolicy.canManageUsers(UserRoleEnum.ADMIN))
        assertTrue(AdminUserActionPolicy.canManageUsers(UserRoleEnum.SUPER_ADMIN))
        assertFalse(AdminUserActionPolicy.canManageUsers(UserRoleEnum.SUPERVISOR))
        assertFalse(AdminUserActionPolicy.canManageUsers(UserRoleEnum.BILLER))
    }

    @Test
    fun `admin tidak boleh menyentuh akun super admin`() {
        assertFalse(AdminUserActionPolicy.mayTarget(UserRoleEnum.ADMIN, "SUPER_ADMIN"))
        assertFalse(AdminUserActionPolicy.mayTarget(UserRoleEnum.ADMIN, "super_admin"))
        assertTrue(AdminUserActionPolicy.mayTarget(UserRoleEnum.SUPER_ADMIN, "SUPER_ADMIN"))
        assertTrue(AdminUserActionPolicy.mayTarget(UserRoleEnum.ADMIN, "BILLER"))
        // Role target tidak diketahui: keputusan akhir di backend, klien tidak menghalangi palsu.
        assertTrue(AdminUserActionPolicy.mayTarget(UserRoleEnum.ADMIN, null))
    }

    @Test
    fun `admin tidak boleh menonaktifkan akunnya sendiri`() {
        assertFalse(AdminUserActionPolicy.mayChangeActive(UserRoleEnum.ADMIN, "me", "me"))
        assertTrue(AdminUserActionPolicy.mayChangeActive(UserRoleEnum.ADMIN, "me", "other"))
        assertFalse(AdminUserActionPolicy.mayChangeActive(UserRoleEnum.BILLER, "me", "other"))
        assertFalse(AdminUserActionPolicy.mayChangeActive(UserRoleEnum.ADMIN, "me", "  "))
    }

    @Test
    fun `guard aktivasi gabungan konsisten untuk panel dan layar lama`() {
        assertTrue(AdminUserActionPolicy.maySetActive(UserRoleEnum.ADMIN, "me", "biller-1", "BILLER"))
        assertFalse(AdminUserActionPolicy.maySetActive(UserRoleEnum.ADMIN, "me", "me", "BILLER"))
        assertFalse(AdminUserActionPolicy.maySetActive(UserRoleEnum.ADMIN, "me", "root-1", "SUPER_ADMIN"))
        assertFalse(AdminUserActionPolicy.maySetActive(UserRoleEnum.BILLER, "me", "biller-1", "BILLER"))
        assertFalse(AdminUserActionPolicy.maySetActive(UserRoleEnum.ADMIN, "me", "  ", "BILLER"))
    }

    @Test
    fun `reset password biller diizinkan tetapi akun sendiri dan super admin tidak`() {
        assertTrue(AdminUserActionPolicy.mayResetPassword(UserRoleEnum.ADMIN, "me", "biller-1", "BILLER"))
        assertFalse(AdminUserActionPolicy.mayResetPassword(UserRoleEnum.ADMIN, "me", "me", "BILLER"))
        assertFalse(AdminUserActionPolicy.mayResetPassword(UserRoleEnum.ADMIN, "me", "root-1", "SUPER_ADMIN"))
        assertFalse(AdminUserActionPolicy.mayResetPassword(UserRoleEnum.BILLER, "me", "biller-1", "BILLER"))
    }

    @Test
    fun `alasan penolakan informatif dan tidak membocorkan rahasia`() {
        val alasan = AdminUserActionPolicy.denialReason(UserRoleEnum.BILLER, "me", "biller-1", "BILLER")
        assertTrue(alasan.isNotBlank())
        assertTrue(alasan.contains("berwenang"))
        val alasanSendiri = AdminUserActionPolicy.denialReason(UserRoleEnum.ADMIN, "me", "me", "ADMIN")
        assertTrue(alasanSendiri.contains("sendiri"))
    }

    // ---------------------------------------------------------------------------------
    // 3) AUDIT (§15) — hasil aksi tercatat, nilai password TIDAK PERNAH tercatat
    // ---------------------------------------------------------------------------------
    @Test
    fun `reset password sukses tercatat tanpa nilai password`() {
        AdminAuditLog.clearForTest()
        AdminUserAudit.passwordReset("Admin Uji", UserRoleEnum.ADMIN, "biller01", success = true)

        val e = AdminAuditLog.snapshot().first()
        assertEquals("Reset password pengguna", e.activity)
        assertEquals("PENGGUNA", e.module)
        assertEquals("biller01", e.objectAffected)
        assertEquals("OK", e.status)
        assertEquals("ADMIN", e.role)
        assertTrue(e.toString().contains("password diperbarui"))
        // Tidak ada field yang memuat nilai password (deskripsi aman, bukan isi password).
        assertFalse(e.toString().contains("Rahasia123"))
    }

    @Test
    fun `reset password gagal tercatat dengan alasan aman`() {
        AdminAuditLog.clearForTest()
        AdminUserAudit.passwordReset(
            "Admin Uji", UserRoleEnum.ADMIN, "biller01",
            success = false, reason = "Reset password gagal di server."
        )

        val e = AdminAuditLog.snapshot().first()
        assertEquals("Reset password GAGAL", e.activity)
        assertEquals("FAILED", e.status)
        assertEquals("Reset password gagal di server.", e.previousValue)
    }

    @Test
    fun `aktivasi dan deaktivasi akun tercatat dengan status hasil`() {
        AdminAuditLog.clearForTest()
        AdminUserAudit.activeChange("Admin Uji", UserRoleEnum.ADMIN, "biller01", active = true, success = true)
        AdminUserAudit.activeChange("Admin Uji", UserRoleEnum.ADMIN, "biller02", active = false, success = true)
        AdminUserAudit.activeChange("Admin Uji", UserRoleEnum.ADMIN, "biller03", active = false, success = false, reason = "Gagal.")

        val entries = AdminAuditLog.snapshot()
        assertEquals(3, entries.size)
        assertEquals("Mengaktifkan akun pengguna", entries[2].activity)
        assertEquals("ACTIVE", entries[2].newValue)
        assertEquals("Menonaktifkan akun pengguna", entries[1].activity)
        assertEquals("INACTIVE", entries[1].newValue)
        assertEquals("Deaktivasi akun GAGAL", entries[0].activity)
        assertEquals("FAILED", entries[0].status)
    }

    @Test
    fun `label target audit memakai username lalu jatuh ke id profil`() {
        assertEquals("biller01", AdminUserAudit.targetLabel("biller01", "uuid-1"))
        assertEquals("uuid-1", AdminUserAudit.targetLabel("   ", "uuid-1"))
        assertEquals("uuid-1", AdminUserAudit.targetLabel(null, "uuid-1"))
    }

    @Test
    fun `sink audit menerima setiap entri yang dicatat`() {
        AdminAuditLog.clearForTest()
        val diterima = mutableListOf<AdminAuditLog.Entry>()
        AdminAuditLog.setSink { diterima.add(it) }

        AdminUserAudit.activeChange("Admin Uji", UserRoleEnum.ADMIN, "biller01", active = false, success = true)
        AdminAuditLog.recordGpsAccess("Admin Uji", "ADMIN", "biller01")

        assertEquals(2, diterima.size)
        assertNotNull(diterima.firstOrNull { it.activity == "Menonaktifkan akun pengguna" })
        assertNotNull(diterima.firstOrNull { it.module == "GPS" })

        AdminAuditLog.setSink(null)
        AdminUserAudit.activeChange("Admin Uji", UserRoleEnum.ADMIN, "biller02", active = true, success = true)
        assertEquals("sink yang dilepas tidak lagi menerima entri", 2, diterima.size)
    }

    // ---------------------------------------------------------------------------------
    // 4) RIWAYAT SERVER (§15) — pemetaan baris server ke entri UI
    // ---------------------------------------------------------------------------------
    @Test
    fun `baris audit server dipetakan ke entri ui`() {
        val entry = AdminAuditLogDto(
            id = "1",
            action = "RESET_PASSWORD",
            module = "PENGGUNA",
            actor_id = "uuid-admin",
            actor_name = "Admin Uji",
            actor_role = "ADMIN",
            entity = "biller01",
            entity_id = "uuid-biller",
            details = "success",
            result = "OK",
            created_at = "2026-10-10T05:30:00Z"
        ).toAuditEntry()

        assertEquals("Admin Uji", entry.actor)
        assertEquals("ADMIN", entry.role)
        assertEquals("RESET_PASSWORD", entry.activity)
        assertEquals("PENGGUNA", entry.module)
        assertEquals("biller01 uuid-biller", entry.objectAffected)
        assertEquals("OK", entry.status)
        assertEquals("success", entry.detail)
        assertTrue("waktu ISO harus terbaca", entry.timestampMs > 0L)
    }

    @Test
    fun `baris audit server tanpa nama dan waktu tetap tampil aman`() {
        val entry = AdminAuditLogDto(
            action = "SYNC_TRIGGER", created_at = null, actor_name = null, actor_id = ""
        ).toAuditEntry()

        assertEquals("-", entry.actor)
        assertEquals("SYNC_TRIGGER", entry.activity)
        assertEquals("-", entry.objectAffected)
        assertEquals("OK", entry.status)
        assertEquals(0L, entry.timestampMs)
    }
}
