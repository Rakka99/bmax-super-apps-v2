package com.example.util.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.repository.BmaxRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * ViewModel Pusat Operasional Admin.
 *
 * Prinsip:
 *  - Data diambil dari collector VPS / RPC read-only; tidak ada polling global.
 *  - Halaman yang terlihat boleh memicu refresh berkala; saat halaman ditinggalkan efek
 *    Compose dibatalkan sehingga tidak ada polling yatim.
 *  - Kegagalan TIDAK menghapus data lama: UI menampilkan data terakhir + waktu ambil +
 *    pesan error, bukan angka nol palsu.
 */
class AdminOpsViewModel(private val repository: BmaxRepository) : ViewModel() {

    data class HealthState(
        val loading: Boolean = false,
        val data: AdminOpsHealth? = null,
        val error: String? = null,
        val loadedAtMs: Long = 0L
    )

    data class CountsState(
        val loading: Boolean = false,
        val data: AdminOpsCounts? = null,
        val error: String? = null,
        val loadedAtMs: Long = 0L
    )

    data class IntegrityState(
        val loading: Boolean = false,
        val data: AdminIntegrityAudit? = null,
        val error: String? = null,
        val loadedAtMs: Long = 0L
    )

    data class RequestsState(
        val loading: Boolean = false,
        val items: List<AdminOpsRequest> = emptyList(),
        val error: String? = null,
        val loadedAtMs: Long = 0L
    )

    data class SettingsState(
        val loading: Boolean = false,
        val data: AdminMonitoringSettings? = null,
        val error: String? = null
    )

    data class ActionState(
        val busy: Boolean = false,
        val message: String? = null,
        val error: String? = null
    )

    private val _health = MutableStateFlow(HealthState())
    val health: StateFlow<HealthState> = _health

    private val _counts = MutableStateFlow(CountsState())
    val counts: StateFlow<CountsState> = _counts

    private val _integrity = MutableStateFlow(IntegrityState())
    val integrity: StateFlow<IntegrityState> = _integrity

    private val _requests = MutableStateFlow(RequestsState())
    val requests: StateFlow<RequestsState> = _requests

    private val _settings = MutableStateFlow(SettingsState())
    val settings: StateFlow<SettingsState> = _settings

    private val _action = MutableStateFlow(ActionState())
    val action: StateFlow<ActionState> = _action

    private var healthJob: Job? = null
    private var started = false
    private var integrityStarted = false

    /** Muat semua data inti sekali saat panel operasional pertama kali dibuka. */
    fun ensureLoaded() {
        if (started) return
        started = true
        refreshAll()
    }

    fun refreshAll() {
        refreshHealth()
        refreshCounts()
        refreshRequests()
        refreshSettings()
    }

    fun refreshHealth(showLoading: Boolean = true) {
        if (healthJob?.isActive == true) return
        healthJob = viewModelScope.launch {
            if (showLoading) _health.value = _health.value.copy(loading = true, error = null)
            val result = runCatching { repository.fetchAdminSystemHealth() }
                .getOrElse { Result.failure(it) }
            val value = result.getOrNull()
            _health.value = if (value != null) {
                HealthState(
                    loading = false,
                    data = value,
                    error = null,
                    loadedAtMs = System.currentTimeMillis()
                )
            } else {
                _health.value.copy(
                    loading = false,
                    error = friendly(result.exceptionOrNull(), "Snapshot kesehatan belum dapat diambil.")
                )
            }
        }
    }

    fun refreshCounts(showLoading: Boolean = false) {
        viewModelScope.launch {
            if (showLoading) _counts.value = _counts.value.copy(loading = true, error = null)
            val result = runCatching { repository.fetchAdminOperationalCounts() }
                .getOrElse { Result.failure(it) }
            val value = result.getOrNull()
            _counts.value = if (value != null) {
                CountsState(
                    loading = false,
                    data = value,
                    error = null,
                    loadedAtMs = System.currentTimeMillis()
                )
            } else {
                _counts.value.copy(
                    loading = false,
                    error = friendly(result.exceptionOrNull(), "Angka operasional belum dapat diambil.")
                )
            }
        }
    }

    /** Audit hanya dijalankan sekali saat halaman Audit Data pertama kali dibuka. */
    fun ensureIntegrityLoaded() {
        if (integrityStarted) return
        integrityStarted = true
        runIntegrityAudit()
    }

    fun runIntegrityAudit() {
        if (_integrity.value.loading) return
        viewModelScope.launch {
            _integrity.value = _integrity.value.copy(loading = true, error = null)
            val result = runCatching { repository.runAdminIntegrityAudit() }
                .getOrElse { Result.failure(it) }
            val value = result.getOrNull()
            _integrity.value = if (value != null) {
                IntegrityState(
                    loading = false,
                    data = value,
                    error = null,
                    loadedAtMs = System.currentTimeMillis()
                )
            } else {
                _integrity.value.copy(
                    loading = false,
                    error = friendly(result.exceptionOrNull(), "Audit integritas gagal dijalankan.")
                )
            }
            refreshRequests()
        }
    }

    fun refreshRequests(showLoading: Boolean = false) {
        viewModelScope.launch {
            if (showLoading) _requests.value = _requests.value.copy(loading = true, error = null)
            val result = runCatching { repository.fetchAdminOpsRequests() }
                .getOrElse { Result.failure(it) }
            val value = result.getOrNull()
            _requests.value = if (value != null) {
                RequestsState(
                    loading = false,
                    items = value,
                    error = null,
                    loadedAtMs = System.currentTimeMillis()
                )
            } else {
                _requests.value.copy(
                    loading = false,
                    error = friendly(result.exceptionOrNull(), "Riwayat tindakan belum dapat diambil.")
                )
            }
        }
    }

    fun refreshSettings() {
        viewModelScope.launch {
            _settings.value = _settings.value.copy(loading = true, error = null)
            val result = runCatching { repository.fetchAdminMonitoringSettings() }
                .getOrElse { Result.failure(it) }
            val value = result.getOrNull()
            _settings.value = if (value != null) {
                SettingsState(loading = false, data = value, error = null)
            } else {
                _settings.value.copy(
                    loading = false,
                    error = friendly(result.exceptionOrNull(), "Konfigurasi monitoring belum dapat diambil.")
                )
            }
        }
    }

    /**
     * Meminta collector menjalankan runbook. L2 wajib memakai [confirmed] = true; dialog
     * konfirmasi ada di UI. Server juga menolak permintaan ganda dalam 5 menit.
     */
    fun requestRunbook(runbook: String, confirmed: Boolean = false) {
        if (_action.value.busy) return
        viewModelScope.launch {
            _action.value = ActionState(busy = true)
            val result = runCatching { repository.requestAdminRunbook(runbook, confirmed) }
                .getOrElse { Result.failure(it) }
            val value = result.getOrNull()
            _action.value = if (value != null) {
                ActionState(
                    busy = false,
                    message = "Permintaan ${value.runbook} (${value.riskLevel}) diterima. " +
                        "Collector VPS akan menjalankannya dan hasil verifikasi muncul di riwayat."
                )
            } else {
                ActionState(
                    busy = false,
                    error = friendly(result.exceptionOrNull(), "Permintaan perbaikan gagal.")
                )
            }
            refreshRequests(showLoading = true)
            if (value != null) {
                // Collector VPS memproses antrean setiap ~60 detik. Tanpa penyegaran susulan,
                // riwayat tertinggal di PENDING sampai halaman dibuka ulang. Dua kali pantau
                // (satu siklus + satu cadangan) cukup dan tetap berhenti sendiri saat VM mati.
                viewModelScope.launch {
                    delay(75_000L)
                    refreshRequests()
                    delay(65_000L)
                    refreshRequests()
                }
            }
        }
    }

    fun cancelRunbook(id: String) {
        if (id.isBlank() || _action.value.busy) return
        viewModelScope.launch {
            _action.value = ActionState(busy = true)
            val result = runCatching { repository.cancelAdminRunbook(id) }
                .getOrElse { Result.failure(it) }
            val ok = result.getOrNull() == true
            _action.value = if (ok) {
                ActionState(busy = false, message = "Permintaan dibatalkan.")
            } else {
                ActionState(
                    busy = false,
                    error = friendly(result.exceptionOrNull(), "Permintaan tidak dapat dibatalkan (mungkin sudah dieksekusi).")
                )
            }
            refreshRequests(showLoading = true)
        }
    }

    fun saveSettings(
        cpuWarnPct: Int,
        ramWarnPct: Int,
        diskWarnPct: Int,
        diskFreeMinPct: Int,
        retentionDays: Int,
        pollingSeconds: Int
    ) {
        if (_action.value.busy) return
        viewModelScope.launch {
            _action.value = ActionState(busy = true)
            val result = runCatching {
                repository.updateAdminMonitoringSettings(
                    cpuWarnPct, ramWarnPct, diskWarnPct,
                    diskFreeMinPct, retentionDays, pollingSeconds
                )
            }.getOrElse { Result.failure(it) }
            val value = result.getOrNull()
            _action.value = if (value != null) {
                _settings.value = SettingsState(loading = false, data = value, error = null)
                ActionState(busy = false, message = "Ambang monitoring disimpan dan dicatat di Audit Log.")
            } else {
                ActionState(
                    busy = false,
                    error = friendly(result.exceptionOrNull(), "Konfigurasi gagal disimpan.")
                )
            }
        }
    }

    fun clearAction() {
        _action.value = ActionState()
    }

    private fun friendly(error: Throwable?, fallback: String): String {
        val message = error?.message?.trim().orEmpty()
        if (message.isBlank()) return fallback
        // Pesan teknis panjang tidak ditampilkan mentah ke layar Admin.
        return when {
            message.contains("FORBIDDEN_GLOBAL_OPERATION", true) -> "Operasi ini hanya untuk Admin global."
            message.contains("NO_ULP_SCOPE", true) -> "Akun belum memiliki scope ULP."
            message.contains("FORBIDDEN", true) -> "Akun ini tidak memiliki izin Admin untuk tindakan tersebut."
            message.contains("CONFIRMATION_REQUIRED", true) -> "Tindakan ini memerlukan konfirmasi Admin."
            message.contains("RUNBOOK_ALREADY_QUEUED", true) -> "Permintaan yang sama masih diproses."
            message.contains("RUNBOOK_NOT_ALLOWED", true) -> "Runbook tidak diizinkan oleh kebijakan server."
            message.contains("AUTH_REQUIRED", true) -> "Sesi berakhir. Silakan login ulang."
            message.contains("timeout", true) -> "Server tidak merespons tepat waktu. Data lama tetap ditampilkan."
            else -> fallback
        }
    }
}
