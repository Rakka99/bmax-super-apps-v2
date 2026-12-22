// ============================================================================================
// EDGE FUNCTION: admin-password-reset (reset password BILLER oleh ADMIN)
// --------------------------------------------------------------------------------------------
// Kontrak & pengaman (hasil audit 2026-10-13, §6–§10 master prompt):
//   1. Identitas pemanggil dari JWT (bukan dari body): auth.getUser(token).
//   2. Kewenangan pemanggil dibaca dari DATABASE (`profiles.role/active`), bukan dari klien.
//      BILLER/SUPERVISOR tidak pernah bisa memanggil endpoint administratif ini.
//   3. Target divalidasi berlapis: ada di `profiles`, BILLER, bukan akun pemanggil sendiri,
//      punya mapping resmi (`biller_id` terisi), DAN punya Auth user yang benar-benar cocok
//      (`auth.admin.getUserById` = relasi `profiles.id` ↔ `auth.users.id`).
//   4. Eksekusi memakai provider resmi (`auth.admin.updateUserById`) dengan SERVICE ROLE yang
//      hanya hidup di environment server. Sukses hanya diakui setelah provider mengonfirmasi.
//   5. Audit trail: ADMIN_PASSWORD_RESET_REQUESTED → COMPLETED/FAILED (kolom & format mengikuti
//      kontrak `audit_logs`/`admin_list_audit_logs` di phase_67: details JSON {module,result,note}).
//      Tidak pernah mencatat password/token. Kegagalan audit TIDAK disembunyikan: dilaporkan
//      lewat `audit_logged` + `warning` pada respons.
//   6. Kebijakan sesi dilaporkan APA ADANYA. SDK @supabase/supabase-js 2.7.1 hanya menyediakan
//      `auth.admin.signOut(jwt)` (butuh JWT milik user target, yang tidak dimiliki admin), jadi
//      pencabutan sesi TIDAK dicoba dan TIDAK diklaim: `session_revocation = "NOT_ATTEMPTED"`.
//      Password berubah ⇒ refresh token lama tidak terpakai lagi; access token yang sudah
//      diterbitkan tetap sah sampai kedaluwarsa (dokumentasi Supabase: signout/sessions).
// ============================================================================================
import { createClient } from 'https://esm.sh/@supabase/supabase-js@2.7.1'

const corsHeaders = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Headers': 'authorization, x-client-info, apikey, content-type',
}

/** Kode error terstruktur (aman ditampilkan; tanpa detail internal). */
type ErrorCode =
  | 'SESSION_INVALID'
  | 'FORBIDDEN'
  | 'CONTENT_TYPE'
  | 'INVALID_TARGET'
  | 'INVALID_PASSWORD'
  | 'TARGET_NOT_FOUND'
  | 'TARGET_NOT_BILLER'
  | 'TARGET_MAPPING_INVALID'
  | 'SELF_RESET_FORBIDDEN'
  | 'PROVIDER_REJECTED'
  | 'SERVER_ERROR'

const MIN_PASSWORD_LENGTH = 8
const MAX_PASSWORD_LENGTH = 72

const json = (status: number, body: Record<string, unknown>) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, 'Content-Type': 'application/json' },
  })

Deno.serve(async (req) => {
  if (req.method === 'OPTIONS') {
    return new Response('ok', { headers: corsHeaders })
  }

  // Correlation id untuk audit + dukungan (tidak memuat data sensitif).
  const requestId = crypto.randomUUID()
  const method = 'ADMIN_SET_PASSWORD_VIA_PROVIDER'

  try {
    // ---------------------------------------------------------------------------------------
    // 1) Identitas pemanggil dari JWT
    // ---------------------------------------------------------------------------------------
    const authHeader = req.headers.get('Authorization') ?? ''
    const token = authHeader.replace('Bearer ', '').trim()
    if (!token) {
      return json(401, {
        success: false,
        code: 'SESSION_INVALID',
        message: 'Session Admin tidak valid.',
        request_id: requestId,
      })
    }

    const callerClient = createClient(
      Deno.env.get('SUPABASE_URL') ?? '',
      Deno.env.get('SUPABASE_ANON_KEY') ?? '',
      { global: { headers: { Authorization: authHeader } } },
    )

    const { data: callerAuth, error: userError } = await callerClient.auth.getUser(token)
    const caller = callerAuth?.user
    if (userError || !caller) {
      return json(401, {
        success: false,
        code: 'SESSION_INVALID',
        message: 'Session Admin tidak valid. Silakan login ulang.',
        request_id: requestId,
      })
    }

    // ---------------------------------------------------------------------------------------
    // 2) Kewenangan pemanggil dari database
    // ---------------------------------------------------------------------------------------
    const { data: callerProfile, error: profileError } = await callerClient
      .from('profiles')
      .select('role, active')
      .eq('id', caller.id)
      .single()

    const callerRole = String(callerProfile?.role ?? '').trim().toUpperCase()
    if (
      profileError ||
      !callerProfile ||
      (callerRole !== 'ADMIN' && callerRole !== 'SUPER_ADMIN') ||
      callerProfile.active !== true
    ) {
      return json(403, {
        success: false,
        code: 'FORBIDDEN',
        message: 'Anda tidak memiliki izin untuk mereset password.',
        request_id: requestId,
      })
    }

    // ---------------------------------------------------------------------------------------
    // 3) Kontrak request
    // ---------------------------------------------------------------------------------------
    const contentType = (req.headers.get('content-type') ?? '').toLowerCase()
    if (!contentType.includes('application/json')) {
      return json(415, {
        success: false,
        code: 'CONTENT_TYPE',
        message: 'Request harus menggunakan Content-Type application/json.',
        request_id: requestId,
      })
    }

    const body = await req.json().catch(() => null as Record<string, unknown> | null)
    const targetUserId = String(body?.target_user_id ?? body?.targetUserId ?? '').trim()
    const newPassword = String(body?.new_password ?? body?.newPassword ?? '')

    if (!targetUserId) {
      return json(400, {
        success: false,
        code: 'INVALID_TARGET',
        message: 'User ID target tidak valid.',
        request_id: requestId,
      })
    }

    if (newPassword.length < MIN_PASSWORD_LENGTH || newPassword.length > MAX_PASSWORD_LENGTH) {
      return json(422, {
        success: false,
        code: 'INVALID_PASSWORD',
        message: `Password harus ${MIN_PASSWORD_LENGTH}–${MAX_PASSWORD_LENGTH} karakter.`,
        request_id: requestId,
      })
    }

    // ---------------------------------------------------------------------------------------
    // 4) Klien ber-service-role (HANYA di server)
    // ---------------------------------------------------------------------------------------
    const supabaseAdmin = createClient(
      Deno.env.get('SUPABASE_URL') ?? '',
      Deno.env.get('SUPABASE_SERVICE_ROLE_KEY') ?? '',
    )

    const audit = async (
      action: string,
      entityId: string,
      result: 'OK' | 'FAILED' | 'REQUESTED',
      note: string,
    ): Promise<boolean> => {
      // Format details mengikuti kontrak `admin_list_audit_logs` (module/result/note).
      const { error } = await supabaseAdmin.from('audit_logs').insert({
        action,
        user_id: caller.id,
        entity: 'PROFILE',
        entity_id: entityId,
        details: JSON.stringify({
          module: 'PENGGUNA',
          result,
          note: note.slice(0, 500),
          request_id: requestId,
          method,
        }),
      })
      if (error) {
        console.error('Audit Log Error:', action, error.message)
        return false
      }
      return true
    }

    // ---------------------------------------------------------------------------------------
    // 5) Validasi target berlapis
    // ---------------------------------------------------------------------------------------
    const { data: targetProfile, error: targetProfileError } = await supabaseAdmin
      .from('profiles')
      .select('id, role, active, biller_id, full_name')
      .eq('id', targetUserId)
      .single()

    if (targetProfileError || !targetProfile) {
      await audit('ADMIN_PASSWORD_RESET_FAILED', targetUserId, 'FAILED', 'TARGET_NOT_FOUND')
      return json(404, {
        success: false,
        code: 'TARGET_NOT_FOUND',
        message: 'Akun target tidak ditemukan.',
        request_id: requestId,
      })
    }

    const targetRole = String(targetProfile.role ?? '').trim().toUpperCase()
    const targetLabel =
      String(targetProfile.biller_id ?? '').trim() ||
      String(targetProfile.full_name ?? '').trim() ||
      targetUserId

    if (targetUserId === caller.id) {
      await audit(
        'ADMIN_PASSWORD_RESET_FAILED',
        targetUserId,
        'FAILED',
        'SELF_RESET_FORBIDDEN',
      )
      return json(403, {
        success: false,
        code: 'SELF_RESET_FORBIDDEN',
        message: 'Gunakan menu Profil untuk mengubah password akun Anda sendiri.',
        request_id: requestId,
      })
    }

    if (targetRole !== 'BILLER') {
      await audit(
        'ADMIN_PASSWORD_RESET_FAILED',
        targetUserId,
        'FAILED',
        `TARGET_NOT_BILLER:${targetRole || 'UNKNOWN'}`,
      )
      return json(409, {
        success: false,
        code: 'TARGET_NOT_BILLER',
        message: 'Endpoint ini hanya untuk akun BILLER.',
        request_id: requestId,
      })
    }

    const billerMapping = String(targetProfile.biller_id ?? '').trim()
    if (!billerMapping) {
      await audit(
        'ADMIN_PASSWORD_RESET_FAILED',
        targetUserId,
        'FAILED',
        'TARGET_MAPPING_INVALID:BILLER_ID_EMPTY',
      )
      return json(409, {
        success: false,
        code: 'TARGET_MAPPING_INVALID',
        message: 'Mapping akun Biller tidak lengkap; reset dibatalkan untuk mencegah salah akun.',
        request_id: requestId,
      })
    }

    // Relasi resmi: `profiles.id` harus punya Auth user yang benar-benar ada.
    const { data: authUser, error: authUserError } = await supabaseAdmin.auth.admin.getUserById(
      targetUserId,
    )
    if (authUserError || !authUser?.user?.id || authUser.user.id !== targetUserId) {
      await audit(
        'ADMIN_PASSWORD_RESET_FAILED',
        targetUserId,
        'FAILED',
        'TARGET_MAPPING_INVALID:AUTH_USER_MISSING',
      )
      return json(409, {
        success: false,
        code: 'TARGET_MAPPING_INVALID',
        message: 'Akun autentikasi tidak cocok dengan mapping aplikasi; reset dibatalkan.',
        request_id: requestId,
      })
    }

    // Password baru tidak boleh sama dengan identitas yang mudah ditebak.
    const identities = [
      billerMapping,
      String(targetProfile.full_name ?? '').trim(),
      String(authUser.user.email ?? '').trim(),
    ]
      .filter((v) => v.length > 0)
      .map((v) => v.toLowerCase())
    if (identities.includes(newPassword.toLowerCase())) {
      await audit(
        'ADMIN_PASSWORD_RESET_FAILED',
        targetUserId,
        'FAILED',
        'INVALID_PASSWORD:SAMA_DENGAN_IDENTITAS',
      )
      return json(422, {
        success: false,
        code: 'INVALID_PASSWORD',
        message: 'Password tidak boleh sama dengan username, nama, atau email akun.',
        request_id: requestId,
      })
    }

    // ---------------------------------------------------------------------------------------
    // 6) Audit REQUESTED (dilaporkan bila gagal — tidak pernah disembunyikan)
    // ---------------------------------------------------------------------------------------
    const requestedLogged = await audit(
      'ADMIN_PASSWORD_RESET_REQUESTED',
      targetUserId,
      'REQUESTED',
      `target=${targetLabel}`,
    )

    // ---------------------------------------------------------------------------------------
    // 7) Eksekusi lewat provider resmi + verifikasi hasil
    // ---------------------------------------------------------------------------------------
    const { data: updated, error: updateError } = await supabaseAdmin.auth.admin.updateUserById(
      targetUserId,
      { password: newPassword },
    )

    if (updateError) {
      console.error('Auth Admin Error:', updateError.message)
      const failedLogged = await audit(
        'ADMIN_PASSWORD_RESET_FAILED',
        targetUserId,
        'FAILED',
        'PROVIDER_REJECTED',
      )
      return json(500, {
        success: false,
        code: 'PROVIDER_REJECTED',
        message: 'Provider autentikasi menolak operasi reset password.',
        request_id: requestId,
        audit_logged: requestedLogged && failedLogged,
      })
    }

    const confirmed = updated?.user?.id === targetUserId
    if (!confirmed) {
      const failedLogged = await audit(
        'ADMIN_PASSWORD_RESET_FAILED',
        targetUserId,
        'FAILED',
        'PROVIDER_NO_CONFIRMATION',
      )
      return json(502, {
        success: false,
        code: 'PROVIDER_REJECTED',
        message: 'Provider tidak mengonfirmasi perubahan password; status belum diketahui.',
        request_id: requestId,
        audit_logged: requestedLogged && failedLogged,
      })
    }

    // ---------------------------------------------------------------------------------------
    // 8) Audit COMPLETED + laporan status apa adanya
    // ---------------------------------------------------------------------------------------
    const completedLogged = await audit(
      'ADMIN_PASSWORD_RESET_COMPLETED',
      targetUserId,
      'OK',
      `target=${targetLabel}; session_revocation=NOT_ATTEMPTED (SDK 2.7.1 tidak menyediakan revoke per user-id; access token lama sah sampai kedaluwarsa)`,
    )

    const warnings: string[] = []
    if (!requestedLogged || !completedLogged) {
      warnings.push(
        'Perubahan password BERHASIL, tetapi pencatatan audit gagal disimpan. Laporkan ke admin sistem.',
      )
    }
    warnings.push(
      'Sesi lama tidak dicabut otomatis oleh sistem; minta Biller login ulang, dan token lama tidak dapat dipakai lagi setelah kedaluwarsa.',
    )

    return json(200, {
      success: true,
      code: 'OK',
      message: 'Password berhasil direset.',
      request_id: requestId,
      // Kompatibilitas klien lama (PasswordResetResponse).
      user_id: targetUserId,
      target_user_id: targetUserId,
      target_label: targetLabel,
      method,
      password_changed: true,
      audit_logged: requestedLogged && completedLogged,
      session_revocation: 'NOT_ATTEMPTED',
      warning: warnings.join(' '),
    })
  } catch (error) {
    console.error('Edge Function Error:', error instanceof Error ? error.message : String(error))
    return json(500, {
      success: false,
      code: 'SERVER_ERROR',
      message: 'Reset password gagal di server.',
      request_id: requestId,
    })
  }
})
