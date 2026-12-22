package com.example.data.repository

/** Phase 24: single authenticated, server-transactional reconciliation + verification. */
class Phase24AuthenticatedReconciliationExecutor(private val repository: BmaxRepository) {
    suspend fun execute(period: String): Result<AtomicBillingReconciliationResultDto> = runCatching {
        require(period.matches(Regex("\\d{6}"))) { "Periode harus YYYYMM" }
        val session = repository.currentUser.value
        require(session.isOnline) { "Session Supabase tidak aktif" }
        require(session.role == UserRole.ADMIN || session.role == UserRole.SUPERVISOR) {
            "Hanya Admin/Supervisor yang dapat menjalankan rekonsiliasi"
        }
        repository.executeAndVerifyBillingReconciliation(period).getOrThrow()
    }
}
