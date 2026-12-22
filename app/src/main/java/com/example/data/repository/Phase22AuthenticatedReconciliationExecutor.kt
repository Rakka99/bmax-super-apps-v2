package com.example.data.repository

/**
 * Phase 22: explicit authenticated reconciliation execution.
 * This class deliberately does NOT schedule itself. A caller must invoke execute()
 * from an authenticated Supervisor/Admin operational flow.
 */
class Phase22AuthenticatedReconciliationExecutor(
    private val repository: BmaxRepository
) {
    data class Result(
        val period: String,
        val preview: BillingReconciliationPreviewDto,
        val applied: BillingReconciliationResultDto,
        val verification: BillingReconciliationVerificationDto,
        val integrity: IntegrityCheckDto
    )

    suspend fun execute(period: String): kotlin.Result<Result> {
        return runCatching {
            require(period.matches(Regex("\\d{6}"))) { "Periode harus YYYYMM" }

            val session = repository.currentUser.value
            require(session.isOnline) { "Session Supabase tidak aktif" }
            require(session.role == UserRole.ADMIN || session.role == UserRole.SUPERVISOR) {
                "Hanya Admin/Supervisor yang dapat menjalankan rekonsiliasi"
            }

            val preview = repository.previewBillingReconciliation(period).getOrThrow()
            require(preview.safe_to_apply || preview.orphan_total == 0L) {
                "Preview tidak aman: unmatched=${preview.unmatched}, ambiguous=${preview.ambiguous}, orphan=${preview.orphan_total}"
            }

            val applied = if (preview.orphan_total > 0L) {
                repository.applyBillingReconciliation(period).getOrThrow()
            } else {
                BillingReconciliationResultDto(
                    success = true,
                    period = period,
                    candidates = 0,
                    relinked = 0,
                    skipped = 0
                )
            }

            val verification = repository.verifyBillingReconciliation(period).getOrThrow()
            require(verification.zero_orphan) {
                "Verifikasi periode $period gagal: masih ada ${verification.orphan_billing} orphan billing"
            }

            val integrity = repository.runProductionIntegrityCheck().getOrThrow()
            require(integrity.duplicate_customer == 0L) { "Duplicate IDPEL terdeteksi" }
            require(integrity.orphan_payment == 0L) { "Orphan payment terdeteksi" }
            require(integrity.unassigned_active_task == 0L) { "Active task tanpa assignment terdeteksi" }
            require(integrity.orphan_billing == 0L) {
                "Masih ada ${integrity.orphan_billing} orphan billing setelah apply"
            }

            Result(period, preview, applied, verification, integrity)
        }
    }
}
