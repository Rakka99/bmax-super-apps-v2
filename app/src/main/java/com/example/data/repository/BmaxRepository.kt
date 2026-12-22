package com.example.data.repository

import android.content.Context
import android.location.Location
import com.example.BuildConfig
import com.example.data.local.AppDatabase
import com.example.data.local.dao.*
import com.example.data.local.entity.*
import com.example.data.network.BillDto
import com.example.data.network.CustomerDto
import com.example.data.network.DailyCollectionSummaryDto
import com.example.data.network.DdtnVerificationState
import com.example.data.network.OperationalCustomerDto
import com.example.data.network.SupabaseClient
import com.example.data.network.verificationState
import com.example.util.BackendAlertDecision
import com.example.util.BackendAlertNotifier
import com.example.util.BackendAlertPolicy
import com.example.util.BackendDiagnosticSummary
import com.example.util.BackgroundReliability
import com.example.util.BackendIssue
import com.example.util.BackendProbeResult
import com.example.util.GlobalSearchScope
import com.example.util.LunasStatusNotifier
import com.example.util.LunasTimeFormat
import com.example.util.StandMeterDisplay
import com.example.util.admin.AdminIntegrityAudit
import com.example.util.admin.AdminMonitoringSettings
import com.example.util.admin.AdminOpsCounts
import com.example.util.admin.AdminOpsHealth
import com.example.util.admin.AdminOpsRequest
import com.example.util.admin.AdminRunbookRequestResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import kotlin.math.roundToLong
import java.util.*

/** Jeda penggabungan event Realtime sebelum angka periode dihitung ulang dari database. */
private const val STATUS_RECONCILE_DEBOUNCE_MS = 1_500L

/** Saat offline, interval pengecekan ulang jaringan sebelum mencoba reconnect Realtime. */
private const val OFFLINE_RECONNECT_WAIT_MS = 10_000L

/**
 * Job listener Realtime yang sudah berjalan lebih lama dari ini TANPA pernah mencapai status
 * tersambung dianggap menggantung (subscribe macet tanpa exception) dan boleh di-restart paksa.
 */
private const val REALTIME_STALL_KICK_MS = 15_000L
/**
 * Usia maksimum kanal Realtime SEBELUM tersambung ulang dipaksa dari watchdog. Pelindung
 * kanal yang menggantung tanpa jejak (logcat kecil sering memutar/membuang baris lama):
 * bila selama jendela ini status tidak pernah mencapai "tersambung", kanal di-restart
 * tanpa menunggu kick on-demand. Kanal yang sehat (pernah tersambung) tidak diganggu —
 * pemulihannya tetap tugas watchdog status channel di dalam listener.
 */
private const val REALTIME_STALLED_FORCE_RESTART_MS = 90_000L
/** Jeda antar siklus watchdog keep-online (30 detik = hemat baterai & kuota). */
private const val KEEP_ONLINE_TICK_MS = 30_000L
/** Hasil LUNAS lebih baru dari ini (sejak event terbentuk) memicu notifikasi saat merge. */
// Jendela notifikasi harus lebih panjang dari interval polling service (60 dtk): baris PAID
// yang muncul tepat setelah satu siklus bisa baru terbaca pada siklus berikutnya. Tanpa jeda
// aman ini, polling berhasil menyegarkan feed tetapi notifikasi LUNAS tetap terlewat.
private const val PAID_EVENT_NOTIFY_WINDOW_MS = 5 * 60_000L
/**
 * Batas usia broadcast yang boleh memicu notifikasi dari sinkronisasi fallback. Mencegah
 * riwayat lama "muncul semua" saat aplikasi dipasang/ login pertama kali; pesan lama tetap
 * tersedia di inbox, hanya tidak mengganggu sebagai notifikasi.
 */
private const val BROADCAST_NOTIFY_MAX_AGE_MS = 24 * 60 * 60 * 1000L
/** Maksimal notifikasi broadcast dari satu siklus sinkronisasi (paling baru lebih dulu). */
private const val BROADCAST_NOTIFY_MAX_PER_SYNC = 3
/**
 * Jarak minimum antar diagnostik OTOMATIS yang dipicu watchdog saat dashboard offline.
 * Cukup jarang untuk hemat kuota, cukup cepat untuk menampilkan penyebab gangguan.
 */
private const val AUTO_DIAGNOSTICS_MIN_INTERVAL_MS = 60_000L

/**
 * Jumlah baris pelanggan per cursor. Satu query `SELECT *` untuk seluruh cache (±1.280 baris)
 * dapat melewati batas CursorWindow perangkat dan memunculkan NO_MEMORY berulang.
 */
private const val CUSTOMER_CURSOR_CHUNK = 400

/**
 * Jeda minimum antar percobaan pemulihan SESI otomatis saat konteks operasional belum sempat
 * diterapkan tetapi sesi Supabase sudah ada. Menjaga pemulihan tetap responsif tanpa menjadi
 * polling baru ke server.
 */
private const val SESSION_RECOVERY_INTERVAL_MS = 60_000L

/** Judul banner saat sinkronisasi dijeda atas pilihan pengguna (Mode Offline di Pengaturan). */
private const val OFFLINE_MODE_TITLE = "Mode Offline aktif"

/** Penyimpanan pilihan animasi grafik (satu berkas prefs dengan Mode Offline). */
private const val CHART_ANIMATION_PREFS = "bmax_settings"
private const val CHART_ANIMATION_KEY = "chart_animation_mode"

/**
 * Denyut nadi backend setiap menit: satu baris `billings` sesuai RLS sesi.
 * Cukup ringan untuk terus dijalankan, tetapi cukup sering agar indikator dashboard tidak
 * pernah tertinggal "offline" dan sinkronisasi tetap berjalan selama aplikasi terbuka.
 */
private const val KEEP_ONLINE_HEARTBEAT_INTERVAL_MS = 60_000L
/** KPI dashboard disegarkan otomatis setiap 5 menit oleh watchdog (bukan polling agresif). */
private const val KPI_KEEP_ALIVE_INTERVAL_MS = 5 * 60_000L

enum class UserRole(val displayName: String) {
    SUPERVISOR("Supervisor"), BILLER("Biller"), ADMIN("Admin")
}

/**
 * State machine notifikasi inquiry latar belakang ("Menunggu hasil inquiry LUNAS…" tidak
 * boleh menggantung). Transisi: WAITING → PROCESSING → PAID / UNPAID / ERROR / TIMEOUT,
 * lalu kembali ke WAITING pada siklus berikutnya.
 */
enum class InquiryRunPhase { WAITING, PROCESSING, PAID, UNPAID, ERROR, TIMEOUT }

/** Satu baris riwayat siklus inquiry yang sudah selesai (read-only, untuk panel diagnostik). */
data class InquiryCycleHistoryEntry(
    val completedAtMs: Long,
    val durationMs: Long,
    val eventCount: Long,
    val auditEventCount: Long,
    val phase: InquiryRunPhase
)

/**
 * Metrik READ-ONLY siklus inquiry untuk panel diagnostik. Dihitung dari selisih
 * penghitung Realtime sebelum/sesudah siklus; tidak menyentuh data pelanggan maupun tagihan.
 * [recentCycles] menyimpan siklus terbaru lebih dulu, dibatasi [INQUIRY_HISTORY_LIMIT].
 */
data class InquiryCycleDiagnostics(
    val lastDurationMs: Long = 0L,
    val lastEventCount: Long = 0L,
    val lastAuditEventCount: Long = 0L,
    val lastPhase: InquiryRunPhase = InquiryRunPhase.WAITING,
    val lastCompletedAtMs: Long = 0L,
    val recentCycles: List<InquiryCycleHistoryEntry> = emptyList()
)

/** Berapa lama bukti LUNAS tervalidasi melindungi status PAID dari pantulan UNPAID transien. */
private const val VALIDATED_PAID_WINDOW_MS = 24 * 60 * 60 * 1000L

/** Batas waktu satu siklus inquiry latar belakang (state machine menandainya TIMEOUT). */
private const val INQUIRY_CYCLE_TIMEOUT_MS = 120_000L

/** Jumlah siklus terakhir yang disimpan untuk riwayat panel diagnostik. */
private const val INQUIRY_HISTORY_LIMIT = 5

enum class AppThemeMode(val title: String, val subtitle: String, val description: String) {
    SYSTEM("Sistem Otomatis", "Ikuti sistem HP", "Menyesuaikan mode gelap terang perangkat"),
    LIGHT("Mode Terang", "Terang & Jelas", "Tema terang, cocok untuk siang hari"),
    DARK("Mode Gelap", "Nyaman di Mata", "Tema gelap, hemat baterai"),
    OUTDOOR("Mode Outdoor", "Jelas di Sinar Matahari", "Kontras tinggi untuk pemakaian luar ruangan")
}

/**
 * Mode animasi grafik inquiry (Pengaturan): mengatur durasi transisi "titik baru meluncur",
 * denyut titik terbaru, dan kilat batang Event Live. OFF mematikan seluruh animasi grafik —
 * untuk perangkat kentang / hemat baterai (nilai grafik tetap hidup, perubahan langsung
 * tergambar tanpa transisi). [durationMs] adalah durasi BASIS slide; denyut & kilat diskalakan
 * darinya di chart.
 */
enum class ChartAnimationMode(val title: String, val description: String, val durationMs: Long) {
    OFF("Mati", "Hemat baterai — grafik tanpa animasi", 0L),
    CEPAT("Cepat", "Animasi singkat, paling ringan", 250L),
    NORMAL("Normal", "Keseimbangan kehalusan & baterai", 420L),
    HALUS("Halus", "Paling lembut, sedikit lebih boros baterai", 700L)
}

data class UserSession(
    val id: String = "",
    val role: UserRole = UserRole.BILLER,
    val name: String = "",
    val unit: String = "",
    val isOnline: Boolean = false,
    val lastSync: String = "-",
    // Email akun (dari profil server). Ditampilkan untuk ADMIN/SUPERVISOR menggantikan
    // ID operasional pada kartu profil; tampilan BILLER tidak diubah.
    val email: String = ""
)

/**
 * State LENCANA MENGAMBANG status LUNAS di aplikasi (in-app overlay). Naik setiap kali
 * notifikasi LUNAS benar-benar dikirim (jalur realtime `billings` maupun jalur
 * `user_notifications`), dan ditampilkan overlay mengambang di atas konten Dashboard
 * sampai ditekan pengguna. Tidak menyentuh database / notifikasi Android — murni UI state.
 */
data class LunasFloatingBadge(
    val count: Int = 0,
    val lastTitle: String = "",
    val lastText: String = "",
    val updatedAtMs: Long = 0L
)

data class DashboardOperationalStats(
    val totalCustomers: Long = 0, val paidCustomers: Long = 0, val unpaidCustomers: Long = 0,
    val totalAmount: Long = 0, val paidAmount: Long = 0, val unpaidAmount: Long = 0, val collectionRate: Double = 0.0,
    // TUGAS AKTIF per kategori = hanya baris UNPAID kategori tersebut (aturan satu-satunya yang
    // dipakai UI dashboard). PAID = Lunas/histori, tidak pernah masuk tugas aktif.
    val preventifCount: Long = 0, val preventifAmount: Long = 0, val preventifPaid: Long = 0,
    val korektifCount: Long = 0, val korektifAmount: Long = 0, val korektifPaid: Long = 0,
    val irisanCount: Long = 0, val irisanAmount: Long = 0, val irisanPaid: Long = 0,
    val visitCount: Long = 0, val pdilCount: Long = 0, val pendingPdilCount: Long = 0,
    // Jumlah tagihan pada periode aktif menurut tabel produksi (dipakai untuk menyamakan label
    // jumlah tugas pada daftar drill-down dengan KPI periode).
    val periodBillingCount: Long = 0
)

/**
 * Pergeseran optimistis satu baris billing, hanya untuk nominal RPTAG. Nilai final tetap
 * dihitung ulang dari database oleh rekonsiliasi Realtime; fungsi ini menjaga target saldo
 * tetap bergerak pada detik event status masuk, tanpa menunggu respons KPI server.
 */
internal fun DashboardOperationalStats.withBillingStatusDelta(
    isPaid: Boolean,
    amount: Long
): DashboardOperationalStats {
    if (amount <= 0L) return this
    // Jangan pernah membuat total (paid + unpaid) membesar/mengecil karena event yang tiba
    // sebelum KPI pertama termuat atau karena nominal event lebih besar dari saldo lokal.
    val applied = if (isPaid) amount.coerceAtMost(unpaidAmount) else amount.coerceAtMost(paidAmount)
    if (applied <= 0L) return this
    return if (isPaid) {
        copy(
            paidAmount = paidAmount + applied,
            unpaidAmount = (unpaidAmount - applied).coerceAtLeast(0L)
        )
    } else {
        copy(
            paidAmount = (paidAmount - applied).coerceAtLeast(0L),
            unpaidAmount = unpaidAmount + applied
        )
    }
}

data class BillerRankingItem(
    val rank: Int,
    val name: String,
    val unitOrWilayah: String,
    val billerId: String,
    // Float (bukan Int): nilai ini selalu dirender dengan spesifikasi format float
    // ("%.1f Pts"). String.format("%.1f", <Int>) melempar IllegalFormatConversionException,
    // jadi tipe di sini harus mengikuti format UI-nya.
    val score: Float,
    val collectionRate: Float,
    val totalCollected: Long,
    val transactions: Int,
    val visitCount: Int
)

/** Satu halaman hasil pencarian/filter pelanggan dari database. */
data class CustomerPage(
    val items: List<CustomerEntity> = emptyList(),
    val total: Long = 0L
)

/** Satu halaman pelanggan yang difilter dari tabel `billings` (kategori/status periode aktif). */
data class CustomerFilterPage(
    val items: List<CustomerEntity> = emptyList(),
    val total: Long = 0L,
    val paid: Long = -1L,
    val unpaid: Long = -1L,
    /** Jumlah baris billing yang diterima (offset mentah, sebelum deduplikasi kartu). */
    val rawCount: Int = 0,
    /**
     * Periode baris yang benar-benar diterima. Berbeda dari periode aktif bila filter
     * IRISAN+LUNAS memakai fallback periode sebelumnya; dipakai header agar tidak menyesatkan.
     */
    val resolvedPeriod: String = ""
)

/**
 * Ringkasan LIVE layar Info Pelanggan. [billingTotal]/[paid] dihitung dari tabel `billings`
 * pada periode + scope yang SAMA dengan dashboard, sehingga angka Lunas/Belum tidak pernah
 * berbeda dengan KPI dashboard. [customerTotal] adalah jumlah pelanggan master; selisihnya
 * dengan [billingTotal] adalah pelanggan yang belum ditagih (bukan "Belum Lunas").
 */
data class CustomerListSummary(
    val customerTotal: Long = 0L,
    val billingTotal: Long = 0L,
    val paid: Long = 0L
) {
    val unpaid: Long get() = (billingTotal - paid).coerceAtLeast(0L)
    val unbilled: Long get() = (customerTotal - billingTotal).coerceAtLeast(0L)
}

/**
 * Baris Ranking Biller berbasis tagihan (RPC `app_get_biller_ranking`) untuk section 4.5
 * dashboard. Satu baris = satu biller: jumlah tagihan (billing), lunas, belum bayar,
 * payment rate, dan total rupiah yang sudah tertagih pada periode berjalan.
 */
data class BillerBillingRanking(
    val rank: Int = 0,
    val name: String = "",
    val username: String = "",
    /** ULP tempat peringkat dihitung (mis. "Sumedang Kota" / "Tanjung Sari"). */
    val ulpId: String = "",
    val ulpName: String = "",
    val billingCount: Long = 0,
    val paidCount: Long = 0,
    val unpaidCount: Long = 0,
    val paymentRatePct: Double = 0.0,
    val totalAmount: Long = 0,
    // Nominal per status dan periode baris ranking; dipakai sebagai pelengkap KPI periode aktif
    // bila daftar baris billing tidak dibaca penuh. Bernilai 0 bila RPC tidak menyediakannya.
    // BERBASIS RPTAG (SUM amount) — dasar saldo dashboard tanpa denda/admin.
    val paidAmount: Long = 0,
    val unpaidAmount: Long = 0,
    val period: String = ""
)

/**
 * Satu hasil inquiry status pembayaran yang berakhir LUNAS (PAID). Dipakai widget
 * "Aktivitas Terbaru" dan notifikasi push real time: memuat identitas pelanggan, nominal
 * RPTAG periode, serta label tanggal & jam yang sudah diformat untuk ditampilkan.
 */
data class PaidInquiryEvent(
    val customerId: String = "",
    /** ID pelanggan (12 digit) untuk ditampilkan; kosong bila belum bisa dipetakan. */
    val displayId: String = "",
    val customerName: String = "",
    /** Nominal RPTAG (SUM amount) — kontrak saldo dashboard, tanpa admin/denda. */
    val amount: Long = 0L,
    val dateLabel: String = "",
    val timeLabel: String = "",
    val timestampMs: Long = 0L,
    /**
     * Identitas billing bila tersedia. Dipakai untuk menggabungkan event `billings` dan
     * audit inquiry yang menerangkan pembayaran yang sama. Tidak wajib untuk event lama.
     */
    val billingId: String = "",
    /** Periode billing; kunci cadangan bila billing id tidak tersedia. */
    val period: String = "",
    /** True bila baris berasal dari event Realtime (bukan riwayat tersimpan). */
    val fromRealtime: Boolean = false
) {
    /**
     * Nama yang AMAN ditampilkan pada status LUNAS: nama asli pelanggan lebih dulu,
     * lalu IDPEL bila nama belum terpetakan. UUID `billings.customer_id` (isi [customerId])
     * TIDAK PERNAH dipakai sebagai nama — pengguna cukup melihat nama pelanggan.
     */
    val displayName: String
        get() = customerName.trim().ifBlank {
            displayId.trim().ifBlank { "Pelanggan" }
        }

    /**
     * Kunci feed LUNAS. Pelanggan + periode adalah identitas pembayaran yang stabil
     * lintas kanal (`billings`, audit inquiry, cache). Tanggal/jam TIDAK dipakai sebagai
     * kunci karena inquiry ulang dapat mengubah waktunya tanpa mengubah pembayaran.
     */
    val feedKey: String
        get() = paidFeedKey(customerId, billingId, period)
}

/**
 * Peringkat AKUN BILLER yang sedang login pada periode berjalan (RPC read-only
 * `app_get_my_biller_rank`, phase_61). Hanya memuat posisi & angka milik akun sendiri —
 * baris biller lain tidak pernah dikirim ke perangkat.
 */
data class MyBillerRank(
    val rank: Int = 0,
    val totalBillers: Int = 0,
    val billingCount: Long = 0,
    val paidCount: Long = 0,
    val unpaidCount: Long = 0,
    val paymentRatePct: Double = 0.0,
    /** Nominal RPTAG (SUM amount) — kontrak saldo dashboard. */
    val totalRptag: Long = 0,
    val paidRptag: Long = 0,
    val unpaidRptag: Long = 0
)

/** Ringkasan hasil pilot verifikasi DDTN (dipakai layar Sync). */
data class DdtnPilotSummary(
    val checked: Int = 0,
    val paid: Int = 0,
    val unpaid: Int = 0,
    val unverified: Int = 0
)

data class MapCacheInfo(
    val isCached: Boolean = false,
    val cachedAreaName: String = "",
    val cachedItemCount: Int = 0,
    val cacheSizeMb: Float = 0f,
    val cacheTimestamp: String = ""
)

/**
 * Task item for field management module
 */
data class AssignedFieldTask(
    val taskId: String,
    val customerId: String,
    val customerName: String,
    val address: String,
    val tariff: String,
    val power: String,
    val meterNumber: String,
    val billAmount: Long,
    val billPeriod: String,
    val category: String, // "Korektif (P2TL/Tunggakan)", "Preventif (Cater)", "Inspeksi PDIL"
    val status: String,   // "BELUM_DIKUNJUNGI", "DIKUNJUNGI", "SELESAI", "TIDAK_DITEMUI"
    val priority: String, // "TINGGI", "SEDANG", "NORMAL"
    val latitude: Double,
    val longitude: Double
)

/**
 * Kunci kanonik feed LUNAS. Pelanggan + periode selalu didahulukan karena identitas ini
 * sama untuk event `billings`, audit inquiry, dan cache. Billing id hanya menjadi cadangan
 * bila salah satu identitas tersebut belum tersedia.
 */
internal fun paidFeedKey(customerId: String, billingId: String?, period: String?): String {
    val cid = customerId.trim().lowercase(Locale.ROOT)
    val p = period?.trim().orEmpty()
    val bid = billingId?.trim().orEmpty()
    return when {
        cid.isNotBlank() && p.isNotBlank() -> "customer:$cid|$p"
        bid.isNotBlank() -> "billing:$bid"
        else -> "customer:$cid"
    }
}

class BmaxRepository(private val context: Context) {

    companion object {
        /**
         * SALDO AWAL RUPIAH — saldo operasional berjalan (BUKAN wallet/PPOB balance):
         *
         *     saldo berjalan = SUM(billings.total_amount WHERE status = 'UNPAID')
         *
         * Hanya UNPAID yang dihitung sebagai saldo berjalan (outstanding). Tagihan PAID adalah
         * Lunas/histori: ia tetap dihitung pada statistik Lunas dan collection rate, tetapi tidak
         * pernah menambah atau mengurangi saldo berjalan. Dihitung dari SNAPSHOT database (bukan
         * akumulasi event), sehingga event Realtime yang diterima berulang tidak pernah menghitung
         * ganda: nilai akhirnya selalu hasil pembacaan ulang tabel `billings` untuk biller +
         * periode yang sama, dan perubahan status UNPAID → PAID (atau sebaliknya) otomatis
         * memindahkan nominalnya masuk/keluar dari saldo pada snapshot berikutnya.
         *
         * Diekstrak sebagai fungsi murni supaya perilaku ini bisa diuji otomatis.
         */
        internal fun runningOperationalBalance(saldoAwal: Long, totalUnpaid: Long): Long =
            totalUnpaid.coerceAtLeast(0L)

        /**
         * CUT-OFF PREVENTIF: periode preventif berlaku sampai tanggal 20 pada bulan berjalan
         * (zona lokal Asia/Jakarta). Setelah tanggal 20, PREVENTIF UNPAID tidak lagi dihitung
         * sebagai tugas aktif (harus 0), tanpa menghapus histori PAID-nya. Diekstrak sebagai
         * fungsi murni supaya aturan cut-off bisa diuji otomatis tanpa jam sistem.
         */
        internal fun isPreventiveCutoffActive(dayOfMonth: Int): Boolean = dayOfMonth in 1..20

        /**
         * Cut-off menurut jam lokal perangkat (dipakai jalur produksi). Server tetap menjadi
         * sumber angka; helper ini hanya lapisan pertahanan UI bila baris UNPAID lama masih
         * tertampil sebelum refresh database berikutnya.
         */
        internal fun isPreventiveCutoffActiveToday(): Boolean =
            isPreventiveCutoffActive(
                java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Asia/Jakarta")).get(java.util.Calendar.DAY_OF_MONTH)
            )

        /**
         * Predikat scope daftar operasional: pelanggan milik biller yang sedang login DAN berada
         * pada periode aktif. Diekstrak sebagai fungsi murni supaya pengujian otomatis isolasi
         * antar-biller memakai logika produksi yang sama, bukan salinan aturannya.
         */
        internal fun isCustomerInScope(
            customer: CustomerEntity,
            user: UserSession,
            period: String
        ): Boolean {
            val sameBiller = if (user.role == UserRole.BILLER) {
                customer.billerId.trim().lowercase() == user.id.trim().lowercase()
            } else {
                true
            }
            // IRISAN (phase_63): billPeriod bisa berupa periode gabungan "202608,202609".
            // Pelanggan tersebut tetap berada di scope periode aktif bila periode aktif adalah
            // SALAH SATU anggota daftar — bukan hanya kecocokan persis.
            val samePeriod = period.isBlank() ||
                customer.billPeriod == period ||
                customer.billPeriod.split(',').map { it.trim() }.contains(period)
            // Pelanggan yang belum punya baris periode aktif tetapi masih membawa IRISAN
            // UNPAID dari periode tepat sebelumnya tetap tugas aktif biller. IRISAN yang
            // sudah LUNAS TIDAK dibawa ke periode aktif; pengguna melihatnya lewat chip
            // "Bulan Lalu" agar data periode berjalan tidak tercampur periode lama.
            val carriedIrisan = !samePeriod &&
                !customer.isPaid &&
                customer.category.trim().uppercase() == "IRISAN" &&
                customer.billPeriod.trim() == previousBillingPeriod(period)
            return sameBiller && (samePeriod || carriedIrisan)
        }

        /** Periode YYYYMM tepat sebelum [period]; null bila format tidak sah. */
        private fun previousBillingPeriod(period: String): String? {
            val clean = period.trim()
            if (!Regex("\\d{6}").matches(clean)) return null
            val year = clean.substring(0, 4).toIntOrNull() ?: return null
            val month = clean.substring(4, 6).toIntOrNull() ?: return null
            if (month !in 1..12) return null
            val previousYear = if (month == 1) year - 1 else year
            val previousMonth = if (month == 1) 12 else month - 1
            return previousYear.toString().padStart(4, '0') + previousMonth.toString().padStart(2, '0')
        }
    }

    private val db = AppDatabase.getInstance(context)
    private val customerDao = db.customerDao()
    private val paymentDao = db.paymentDao()
    private val fieldVisitDao = db.fieldVisitDao()
    private val pdilDao = db.pdilDao()
    private val syncDao = db.syncDao()
    private val notificationDao = db.notificationDao()
    private val supabaseRepo = SupabaseRepository()

    // ---------------------------------------------------------------------------------------
    // REALTIME TERPUSAT (lihat RealtimeManager): channel billings + user_notifications +
    // pitu_inquiry_audit, dedup event, state koneksi, dan network callback aktif.
    // ---------------------------------------------------------------------------------------
    internal val realtimeManager by lazy {
        com.example.data.realtime.RealtimeManager(context.applicationContext, supabaseRepo)
    }

    /** Cuplikan debug realtime untuk panel developer (DEBUG build). */
    val realtimeDebug: kotlinx.coroutines.flow.StateFlow<com.example.data.realtime.RealtimeManager.DebugSnapshot>
        get() = realtimeManager.debug

    /** Jumlah event UNPAID yang DITOLAK karena bertentangan dengan bukti LUNAS tervalidasi. */
    private val _realtimeConflicts = MutableStateFlow(0L)
    val realtimeConflicts: StateFlow<Long> = _realtimeConflicts

    /** Audit inquiry PLN terbaru (maks 10) — murni tampilan; tidak pernah menulis status tagihan. */
    private val _inquiryAuditFeed = MutableStateFlow<List<SupabaseRepository.InquiryAuditRecord>>(emptyList())
    val inquiryAuditFeed: StateFlow<List<SupabaseRepository.InquiryAuditRecord>> = _inquiryAuditFeed

    /** Fase inquiry latar belakang untuk notifikasi foreground (state machine). */
    private val _inquiryRunPhase = MutableStateFlow(InquiryRunPhase.WAITING)
    val inquiryRunPhase: StateFlow<InquiryRunPhase> = _inquiryRunPhase

    /** Metrik siklus terakhir untuk panel diagnostik inquiry (read-only). */
    private val _inquiryCycleDiagnostics = MutableStateFlow(InquiryCycleDiagnostics())
    val inquiryCycleDiagnostics: StateFlow<InquiryCycleDiagnostics> = _inquiryCycleDiagnostics

    /** idpel|period -> waktu bukti LUNAS tervalidasi (audit PAID / pembayaran sukses). */
    private val validatedPaidAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Jendela & sumber waktu untuk pengujian deterministik kebijakan prioritas PAID. */
    internal var paidValidationWindowMsForTest = VALIDATED_PAID_WINDOW_MS
    internal var nowMsForTest: (() -> Long)? = null

    private fun nowMs(): Long = nowMsForTest?.invoke() ?: System.currentTimeMillis()

    /**
     * Menandai LUNAS sebagai TERVALIDASI (bukti kuat). Hanya dipanggil dari bukti di luar
     * event `billings` biasa: audit inquiry provider (`validation_status = PAID`), sehingga
     * pantulan UNPAID transien tidak pernah menimpa LUNAS yang sudah tervalidasi.
     */
    internal fun markPaidValidated(customerId: String, period: String?, source: String) {
        val id = customerId.trim()
        if (id.isBlank()) return
        validatedPaidAt[id + "|" + period.orEmpty().trim()] = nowMs()
        android.util.Log.i("BMAX-REALTIME", "REALTIME_EVENT bukti LUNAS tervalidasi idpel=$id sumber=$source")
    }

    /** Benar bila idpel punya bukti LUNAS tervalidasi yang masih dalam jendela perlindungan. */
    internal fun isRecentlyValidatedPaid(customerId: String, period: String?): Boolean {
        val now = nowMs()
        val id = customerId.trim()
        return (listOf(id + "|" + period.orEmpty().trim(), id + "|"))
            .any { key -> validatedPaidAt[key]?.let { now - it < paidValidationWindowMsForTest } == true }
    }

    private val _currentUser = MutableStateFlow(UserSession())
    val currentUser: StateFlow<UserSession> = _currentUser

    private val _appTheme = MutableStateFlow(AppThemeMode.SYSTEM)
    val appTheme: StateFlow<AppThemeMode> = _appTheme
    val themeMode: StateFlow<AppThemeMode> = _appTheme

    fun setThemeMode(mode: AppThemeMode) {
        _appTheme.value = mode
    }

    /** Mode animasi grafik dari Pengaturan (persisten per pemasangan). */
    private val _chartAnimationMode = MutableStateFlow(ChartAnimationMode.NORMAL)
    val chartAnimationMode: StateFlow<ChartAnimationMode> = _chartAnimationMode

    fun setChartAnimationMode(mode: ChartAnimationMode) {
        _chartAnimationMode.value = mode
        runCatching {
            context.getSharedPreferences(CHART_ANIMATION_PREFS, Context.MODE_PRIVATE)
                .edit().putString(CHART_ANIMATION_KEY, mode.name).apply()
        }
        android.util.Log.i("BMAX-SETTINGS", "mode animasi grafik=${mode.name}")
    }

    /**
     * Durasi basis animasi grafik (ms) sesuai mode Pengaturan; 0 berarti animasi MATI.
     * Dipakai chart untuk menskalakan seluruh durasi transisi/denyut/kilat.
     */
    fun chartAnimationDurationMs(): Long = _chartAnimationMode.value.durationMs

    fun triggerSync() {
        SyncWorker.enqueue(context)
    }

    /** ADMIN PANEL: daftar user/biller dari server (read-only, mengikuti RLS sesi). */
    suspend fun fetchAdminBillersForAdmin(
        search: String = "", limit: Int = 50, offset: Int = 0, fallbackLocal: Boolean = false
    ): Result<List<AdminBillerDto>> = supabaseRepo.fetchAdminBillers(search, limit, offset, fallbackLocal)

    private val _mapCacheInfo = MutableStateFlow(MapCacheInfo())
    val mapCacheInfo: StateFlow<MapCacheInfo> = _mapCacheInfo

    init {
        DataSyncManager.initialize(this)

        CoroutineScope(Dispatchers.IO).launch {
            // Pulihkan pilihan Mode Offline pengguna (Pengaturan) sejak aplikasi dibuka.
            offlineModeEnabled = runCatching {
                context.getSharedPreferences("bmax_settings", Context.MODE_PRIVATE)
                    .getBoolean("offline_mode", false)
            }.getOrDefault(false)
            // Pulihkan pilihan animasi grafik (Pengaturan → Animasi Grafik).
            runCatching {
                val saved = context.getSharedPreferences(CHART_ANIMATION_PREFS, Context.MODE_PRIVATE)
                    .getString(CHART_ANIMATION_KEY, null)
                val mode = saved?.let { name ->
                    ChartAnimationMode.values().firstOrNull { it.name == name }
                } ?: ChartAnimationMode.NORMAL
                _chartAnimationMode.value = mode
            }
            try {
                supabaseRepo.restoreSession()

                if (supabaseRepo.currentUser() != null) {
                    hydrateAuthenticatedContext()
                    DataSyncManager.startPolling()
                    // Muat KPI periode + ranking begitu sesi siap, tanpa menunggu pull-to-refresh
                    // (siklus polling pertama baru berjalan setelah interval pertama).
                    // Tanpa ini dashboard sempat menampilkan 0 sampai polling pertama selesai.
                    CoroutineScope(Dispatchers.IO).launch { refreshDataFromBackend() }
                }
                SyncWorker.enqueue(context)
            } catch (_: Exception) {
                // Never authorize or create a fake session from local/demo data.
            }
            // Watchdog koneksi dinyalakan SELALU (bukan hanya saat sesi berhasil), supaya
            // pemulihan jaringan bisa mendeteksi sesi yang belum sempat diterapkan — akar kasus
            // "dashboard mendadak Offline lalu tidak kembali Online".
            startKeepOnlineWatchdog()
            // Pemanasan online saat cold start: siklus pertama watchdog baru terjadi setelah 30
            // detik, sementara pengguna menuntut app LANGSUNG online begitu dibuka. Ping +
            // pemulihan sesi SEKALI di sini membuat indikator online, kanal Realtime, dan KPI
            // siap dalam ±1 detik (bila ping gagal, sesi ikut dipulihkan di sini — bukan
            // menunggu siklus watchdog).
            if (supabaseRepo.currentUser() != null) {
                runCatching { ensureOnlineSession() }
            }
        }
    }

    private suspend fun hydrateAuthenticatedContext(): Result<Unit> {
        val ctx = supabaseRepo.fetchCurrentUserContext().getOrElse {
            _currentUser.value = UserSession()
            return Result.failure(it)
        }
        val role = OperationalRoleMapper.map(ctx.role) ?: run {
            _currentUser.value = UserSession()
            return Result.failure(IllegalStateException("Profil pengguna belum dikonfigurasi dengan role operasional yang valid."))
        }
        if (!ctx.active) {
            _currentUser.value = UserSession()
            return Result.failure(IllegalStateException("Akun Supabase tidak aktif."))
        }
        val applied = applySessionContext(ctx, role)
        // Sesi siap -> nyalakan listener status tagihan (sekali per sesi; aman dipanggil berulang).
        if (applied.isSuccess) startRealtimeBillingStatus()
        return applied
    }

    /**
     * Pergantian identitas operasional di tengah sesi: seluruh cache & state milik user
     * sebelumnya dibersihkan, lalu sesi baru diterapkan. Dipisahkan dari pengambilan profil
     * (jaringan) tanpa mengubah perilaku, agar pengujian otomatis isolasi antar-biller dapat
     * menjalankan pergantian akun yang sama persis dengan jalur produksi.
     */
    internal suspend fun applySessionContext(ctx: CurrentUserContextDto, role: UserRole): Result<Unit> {
        val isBiller = role == UserRole.BILLER
        val billerId = ctx.biller_id

        if (isBiller && ctx.username.isNullOrBlank()) {
            _currentUser.value = UserSession()
            return Result.failure(IllegalStateException("Username biller tidak tersedia. Username wajib digunakan sebagai identitas operasional."))
        }

        val oldUserId = _currentUser.value.id
        val newUserId = if (isBiller) ctx.username.orEmpty() else ctx.biller_id.orEmpty().ifBlank { ctx.user_id }
        
        if (oldUserId.isNotBlank() && oldUserId != newUserId) {
            customerDao.deleteByBillerId(oldUserId)
            // Ganti akun = seluruh state operasional akun sebelumnya tidak boleh tersisa, supaya
            // biller berikutnya tidak pernah melihat RBM/tagihan/pelanggan milik biller sebelumnya.
            // Sweep cache lama juga dihentikan agar tidak menyisipkan baris biller lama setelah pindah.
            _customerSweepGeneration.incrementAndGet()
            customerBackgroundSweep?.cancel()
            customerBackgroundSweep = null
            _invoicePage.value = emptyList()
            _invoiceTotal.value = 0
            _invoiceSummary.value = InvoiceSummary()
            _invoiceError.value = false
            _operationalCustomerTotal.value = 0
            _operationalCustomerError.value = false
            _rbmBreakdown.value = emptyMap()
            _scopeRbmCodes.value = emptyList()
            _rbmCustomerTotals.value = emptyMap()
            _activeBillingPeriod.value = ""
            // Ringkasan pelunasan harian milik akun sebelumnya tidak boleh terbawa.
            dailyCollectionRefreshJob?.cancel()
            dailyCollectionRefreshJob = null
            _dailyCollectionSummary.value = DailyCollectionSummary()
            _dailyCollectionLoading.value = false
            _dailyCollectionError.value = false
            dailyCollectionFetchedAtMs = 0L
            // Perbandingan periode milik akun sebelumnya tidak boleh tampil pada akun berikutnya.
            _periodComparisonSummary.value = null
            _customerComparisons.value = emptyMap()
            comparisonMapPeriod = ""
            _periodComparisonError.value = false
            periodComparisonFetchedAtMs = 0L
            _selectedCustomerView.value = null
            // Feed hasil inquiry milik akun sebelumnya tidak boleh terbawa ke biller berikutnya.
            _recentPaidInquiries.value = emptyList()
            // Lencana mengambang LUNAS juga tidak dibawa ke akun berikutnya.
            clearLunasFloatingBadge()
            // Overlay broadcast akun sebelumnya tidak boleh tampil untuk akun berikutnya.
            clearBroadcastNotices()
            // Banner ganglion & hasil diagnostik milik akun sebelumnya juga tidak dibawa.
            _backendIssue.value = null
            _backendDiagnostics.value = emptyList()
            lastAutoDiagnosticsAtMs = 0L
            // Listener Realtime milik akun sebelumnya harus dilepas; identitas baru akan
            // membuat subscription-nya sendiri setelah sesi diterapkan.
            stopRealtimeBillingStatus()
            // Stempel waktu sweep milik biller sebelumnya; tanpa reset, sweep biller baru bisa
            // tertahan hingga lima menit oleh throttle sweep biller lama.
            lastCustomerSweepCompletedAt = 0L
        }

        // Channel notifikasi status LUNAS, gangguan backend, & broadcast disiapkan sekali
        // per sesi (API 26+).
        LunasStatusNotifier.ensureChannel(context)
        BackendAlertNotifier.ensureChannel(context)
        com.example.util.BroadcastNotifier.ensureChannel(context)
        _currentUser.value = UserSession(
            id = newUserId,
            role = role,
            name = if (isBiller) ctx.full_name.orEmpty().ifBlank { ctx.username.orEmpty() } else ctx.full_name.orEmpty().ifBlank { ctx.email.orEmpty() },
            unit = ctx.ulp_id.orEmpty(),
            isOnline = supabaseRepo.currentUser() != null,
            lastSync = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date()),
            email = ctx.email.orEmpty()
        )
        // Detail profil tambahan (nama ULP/wilayah dari master + jumlah pelanggan scoped)
        // dimuat di latar belakang agar tidak menahan penetapan sesi.
        repositoryScope.launch {
            loadOfficerProfileDetail(
                ulpId = ctx.ulp_id.orEmpty(),
                billerId = billerId,
                isBiller = isBiller,
                billerRegionId = ctx.region_id.orEmpty()
            )
        }
        return Result.success(Unit)
    }

    /**
     * Detail petugas untuk dialog Profil Saya: nama ULP & wilayah dari tabel master
     * (`ulps`/`regions` — bukan UUID) dan jumlah pelanggan milik scope petugas.
     * Data tambahan read-only; kegagalan jaringan hanya membuat detail tampil "-".
     */
    private val _officerUlpName = MutableStateFlow("")
    val officerUlpName: StateFlow<String> = _officerUlpName
    private val _officerRegionName = MutableStateFlow("")
    val officerRegionName: StateFlow<String> = _officerRegionName
    private val _officerCustomerCount = MutableStateFlow(-1L) // -1 = belum termuat
    val officerCustomerCount: StateFlow<Long> = _officerCustomerCount

    private suspend fun loadOfficerProfileDetail(
        ulpId: String,
        billerId: String?,
        isBiller: Boolean,
        billerRegionId: String = ""
    ) {
        android.util.Log.d("BMAX-PROFILE", "muat detail petugas: ulpIdAda=${ulpId.isNotBlank()} isBiller=$isBiller")
        if (ulpId.isNotBlank()) {
            supabaseRepo.fetchUlpAndRegionName(ulpId, billerRegionId)
                .onSuccess { (ulpName, regionName) ->
                    android.util.Log.d("BMAX-PROFILE", "ulp ok: ulpLen=${ulpName.length} regionLen=${regionName.length}")
                    if (ulpName.isNotBlank()) _officerUlpName.value = ulpName
                    if (regionName.isNotBlank()) _officerRegionName.value = regionName
                }
                .onFailure { android.util.Log.w("BMAX-PROFILE", "ulp gagal: ${it.javaClass.simpleName}") }
        } else if (billerRegionId.isNotBlank()) {
            // Petugas tanpa ULP tetap dapat menampilkan wilayah dari profilnya.
            supabaseRepo.fetchUlpAndRegionName("", billerRegionId)
                .onSuccess { (_, regionName) ->
                    if (regionName.isNotBlank()) _officerRegionName.value = regionName
                }
        }
        // Scope count mengikuti role: BILLER → biller_id, SUPERVISOR → ulp_id,
        // ADMIN → seluruh pelanggan yang dapat dilihat (RLS tetap membatasi).
        val (countBiller, countUlp) = when {
            isBiller -> billerId to null
            _currentUser.value.role == UserRole.SUPERVISOR -> null to ulpId
            else -> null to null
        }
        supabaseRepo.fetchScopedCustomerCount(billerId = countBiller, ulpId = countUlp)
            .onSuccess {
                android.util.Log.d("BMAX-PROFILE", "count pelanggan ok: $it")
                _officerCustomerCount.value = it
            }
            .onFailure { android.util.Log.w("BMAX-PROFILE", "count pelanggan gagal: ${it.javaClass.simpleName}") }
    }

    suspend fun clearCustomersByBillerId(billerId: String) {
        if (billerId.isNotBlank()) {
            customerDao.deleteByBillerId(billerId)
        }
    }

    /**
     * Observer pelanggan memakai daftar ID yang ringan, lalu memuat baris lengkap per 400 ID.
     * Dengan begitu setiap cursor tetap kecil meski sweep meng-upsert ribuan baris dan Flow
     * diinvalidasi berulang kali. Urutan nama dan isi entity tetap sama seperti query lama.
     */
    val allCustomers: Flow<List<CustomerEntity>> = customerDao.getCustomerIdsFlow()
        .map { ids -> loadCustomersByIds(ids) }
        // Muat ribuan baris (25+ query Room + sort) TIDAK boleh di main thread. Tanpa ini,
        // setiap sweep cache memblokir UI dan ketikan bisa berujung ANR.
        .flowOn(Dispatchers.IO)

    private suspend fun loadCustomersByIds(ids: List<String>): List<CustomerEntity> {
        if (ids.isEmpty()) return emptyList()
        val loaded = ArrayList<CustomerEntity>(ids.size)
        for (chunk in ids.chunked(CUSTOMER_CURSOR_CHUNK)) {
            loaded += customerDao.getCustomersByIds(chunk)
        }
        loaded.sortBy { it.name }
        return loaded
    }

    private suspend fun loadAllCustomersPaged(): List<CustomerEntity> =
        loadCustomersByIds(customerDao.getCustomerIds())

    val allPayments: Flow<List<PaymentEntity>> = paymentDao.getAllPayments()
    val allVisits: Flow<List<FieldVisitEntity>> = fieldVisitDao.getAllVisits()
    val allPdil: Flow<List<PdilEntity>> = pdilDao.getAllPdil()
    val pendingSyncCount: Flow<Int> = syncDao.getPendingCountFlow()

    /** ADMIN PANEL: antrean sinkronisasi penuh (status SUCCESS/FAILED/PENDING) untuk monitoring. */
    val allSyncItems: Flow<List<SyncQueueEntity>> = syncDao.getAllSyncItems()
    val notifications: Flow<List<NotificationEntity>> = notificationDao.getAll()
    val unreadNotifications: Flow<List<NotificationEntity>> = notificationDao.getUnread()
    val unreadNotificationCount: Flow<Int> = notificationDao.getUnreadCount()
    /** Inbox khusus pesan BROADCAST (bukan notifikasi operasional lain). */
    val broadcastInbox: Flow<List<NotificationEntity>> = notificationDao.getBroadcasts()
    /** Jumlah broadcast belum dibaca untuk lencana lonceng dashboard. */
    val unreadBroadcastCount: Flow<Int> = notificationDao.getUnreadBroadcastCount()

    private val _dashboardStats = MutableStateFlow(DashboardOperationalStats())
    val dashboardStats: StateFlow<DashboardOperationalStats> = _dashboardStats

    /**
     * Pelunasan HARI INI lintas periode (termasuk periode lama & IRISAN 2/3/4 bulan).
     * Snapshot dari RPC `app_daily_collection_summary`; diperbarui saat refresh dashboard
     * dan setelah event Realtime billing (debounce) karena event periode lama tidak masuk
     * jalur rekonsiliasi periode aktif.
     */
    private val _dailyCollectionSummary = MutableStateFlow(DailyCollectionSummary())
    val dailyCollectionSummary: StateFlow<DailyCollectionSummary> = _dailyCollectionSummary
    private val _dailyCollectionLoading = MutableStateFlow(false)
    val dailyCollectionLoading: StateFlow<Boolean> = _dailyCollectionLoading
    private val _dailyCollectionError = MutableStateFlow(false)
    val dailyCollectionError: StateFlow<Boolean> = _dailyCollectionError
    @Volatile private var dailyCollectionFetchedAtMs = 0L
    private var dailyCollectionRefreshJob: Job? = null

    private val _activeBillingPeriod = MutableStateFlow("")
    val activeBillingPeriod: StateFlow<String> = _activeBillingPeriod

    /**
     * Pelanggan di cache lokal yang benar-benar milik user operasional yang sedang login DAN berada
     * pada periode billing aktif. Cache Room bisa memuat pelanggan biller lain atau periode lain
     * (hasil sesi/tarikan sebelumnya), jadi daftar operasional harus di-scope di sini agar tidak ada
     * data milik biller lain yang tampil atau ikut dicetak.
     *
     * CATATAN: ini hanya menyaring CACHE LOKAL untuk keperluan tampilan; sumber angka KPI dashboard
     * tetap tabel produksi Supabase (lihat refreshDataFromBackend).
     */
    val scopedCustomers: Flow<List<CustomerEntity>> =
        combine(allCustomers, _currentUser, _activeBillingPeriod) { customers, user, period ->
            customers.filter { customer -> isCustomerInScope(customer, user, period) }
        }.flowOn(Dispatchers.Default)

    /**
     * TOTAL pelanggan milik scope user menurut DATABASE (`public.customers`), bukan jumlah baris
     * yang sudah masuk cache/halaman pertama. Nilai ini yang ditampilkan sebagai "total pelanggan"
     * sehingga total tetap utuh walaupun cache baru memuat sebagian.
     */
    private val _operationalCustomerTotal = MutableStateFlow(0L)
    val operationalCustomerTotal: StateFlow<Long> = _operationalCustomerTotal

    /**
     * Snapshot pelanggan yang diketuk dari daftar periode non-aktif (mis. "Bulan Lalu").
     * Detail pelanggan memakai snapshot ini agar status/kategori/periode yang tampil sama
     * dengan kartu yang diketuk, tanpa menimpa cache Room periode aktif.
     */
    private val _selectedCustomerView = MutableStateFlow<CustomerEntity?>(null)
    val selectedCustomerView: StateFlow<CustomerEntity?> = _selectedCustomerView

    fun selectCustomerView(customer: CustomerEntity?) {
        _selectedCustomerView.value = customer
    }

    fun clearSelectedCustomerView() {
        _selectedCustomerView.value = null
    }

    /** Benar bila pembacaan daftar pelanggan dari database gagal (dibedakan dari hasil kosong). */
    private val _operationalCustomerError = MutableStateFlow(false)
    val operationalCustomerError: StateFlow<Boolean> = _operationalCustomerError

    /**
     * Rincian kategori per RBM untuk periode aktif, dihitung dari baris `billings` (bukan dari
     * cache lokal). Dipakai dashboard supaya IRISAN/PREVENTIF setiap RBM benar-benar berasal dari
     * data database periode berjalan.
     */
    private val _rbmBreakdown = MutableStateFlow<Map<String, SupabaseRepository.RbmCategoryCounts>>(emptyMap())
    val rbmBreakdown: StateFlow<Map<String, SupabaseRepository.RbmCategoryCounts>> = _rbmBreakdown

    /** Daftar RBM milik pelanggan scope user, dibaca dari `customers.rbm_code` (exact match). */
    private val _scopeRbmCodes = MutableStateFlow<List<String>>(emptyList())
    val scopeRbmCodes: StateFlow<List<String>> = _scopeRbmCodes

    /**
     * Total pelanggan per RBM (kode RBM -> jumlah) dari DATABASE, bukan dari cache halaman
     * pertama. Dipakai batas input "Langkah PDIL" agar mengikuti jumlah pelanggan RBM,
     * bukan berhenti di 99. Nilai di-cache selama sesi dan dibersihkan saat ganti akun.
     */
    private val _rbmCustomerTotals = MutableStateFlow<Map<String, Long>>(emptyMap())
    val rbmCustomerTotals: StateFlow<Map<String, Long>> = _rbmCustomerTotals

    /** Head-count pelanggan satu RBM pada scope user; 0 bila RBM kosong/gagal dibaca. */
    suspend fun customerCountForRbm(rbmCode: String): Long {
        val code = rbmCode.trim()
        if (code.isBlank()) return 0L
        _rbmCustomerTotals.value[code]?.let { return it }
        val billerId = scopedBillerId()
        val ulpId = if (billerId == null) scopedUlpId() else null
        val count = supabaseRepo
            .fetchScopedCustomerCount(billerId = billerId, ulpId = ulpId, rbmCode = code)
            .getOrNull()
            ?: return 0L
        _rbmCustomerTotals.value = _rbmCustomerTotals.value + (code to count)
        return count
    }

    /**
     * Halaman tagihan periode aktif untuk layar Cetak Invoice. Daftar diambil dari `billings`
     * dengan filter scope + RBM + kategori yang dijalankan di database, dan [invoiceTotal] adalah
     * TOTAL baris database (bukan ukuran halaman), sehingga jumlah tagihan tidak berhenti di 100.
     */
    private val _invoicePage = MutableStateFlow<List<CustomerEntity>>(emptyList())
    val invoicePage: StateFlow<List<CustomerEntity>> = _invoicePage
    private val _invoiceTotal = MutableStateFlow(0L)
    val invoiceTotal: StateFlow<Long> = _invoiceTotal
    private val _invoiceLoading = MutableStateFlow(false)
    val invoiceLoading: StateFlow<Boolean> = _invoiceLoading
    private val _invoiceError = MutableStateFlow(false)
    val invoiceError: StateFlow<Boolean> = _invoiceError

    /** Ringkasan status periode aktif; dihitung SERVER-SIDE untuk seluruh filter (bukan per halaman). */
    data class InvoiceSummary(
        val total: Long = 0,
        val unpaid: Long = 0,
        val paid: Long = 0,
        val unpaidAmount: Long = 0,
        val paidAmount: Long = 0
    )
    private val _invoiceSummary = MutableStateFlow(InvoiceSummary())
    val invoiceSummary: StateFlow<InvoiceSummary> = _invoiceSummary

    // ---------------------------------------------------------------------------------------
    // PERBANDINGAN TAGIHAN DUA PERIODE (bulan lalu vs bulan berjalan)
    // ---------------------------------------------------------------------------------------
    // Sumber: RPC `app_billing_period_comparison` (phase_111, read-only, scope eksplisit
    // role/biller/ULP di dalam fungsi — lihat migration phase_111).
    // Rangkuman dipakai dashboard; daftar per pelanggan dipakai layar Perbandingan dan
    // blok perbandingan di detail pelanggan. Tidak ada angka yang dihitung dari cache.
    // ---------------------------------------------------------------------------------------

    data class BillingComparisonItem(
        val customerId: String,
        val idpel: String,
        val name: String,
        val rbm: String?,
        val billerId: String?,
        val previousAmount: Long?,
        val previousStatus: String?,
        val previousCategory: String?,
        val currentAmount: Long?,
        val currentStatus: String?,
        val currentCategory: String?,
        val deltaAmount: Long?,
        val deltaPercent: Double?,
        val changeType: String
    ) {
        val isUp: Boolean get() = changeType == "UP"
        val isDown: Boolean get() = changeType == "DOWN"
        val isUnavailable: Boolean get() = changeType == "UNAVAILABLE"
    }

    data class BillingComparisonSummary(
        val period: String = "",
        val previousPeriod: String = "",
        val comparedCustomers: Long = 0,
        val matchedCustomers: Long = 0,
        val previousCustomers: Long = 0,
        val currentCustomers: Long = 0,
        val previousTotal: Long = 0,
        val currentTotal: Long = 0,
        val deltaAmount: Long = 0,
        val deltaPercent: Double? = null,
        val upCustomers: Long = 0,
        val downCustomers: Long = 0,
        val sameCustomers: Long = 0,
        val unavailableCustomers: Long = 0,
        val newCustomers: Long = 0,
        val missingCustomers: Long = 0,
        val upAmount: Long = 0,
        val downAmount: Long = 0
    )

    private val _periodComparisonSummary = MutableStateFlow<BillingComparisonSummary?>(null)
    val periodComparisonSummary: StateFlow<BillingComparisonSummary?> = _periodComparisonSummary
    private val _periodComparisonLoading = MutableStateFlow(false)
    val periodComparisonLoading: StateFlow<Boolean> = _periodComparisonLoading
    private val _periodComparisonError = MutableStateFlow(false)
    val periodComparisonError: StateFlow<Boolean> = _periodComparisonError
    @Volatile private var periodComparisonFetchedAtMs = 0L

    private val _customerComparisons = MutableStateFlow<Map<String, BillingComparisonItem>>(emptyMap())
    val customerComparisons: StateFlow<Map<String, BillingComparisonItem>> = _customerComparisons
    @Volatile private var comparisonMapPeriod = ""


    // ---------------------------------------------------------------------------------------
    // REALTIME STATUS TAGIHAN (`public.billings.status` = PAID / UNPAID)
    // ---------------------------------------------------------------------------------------
    // Listener tunggal per sesi. Setiap event dipakai untuk (1) menambal baris yang sedang tampil
    // supaya status berubah seketika tanpa refresh manual, dan (2) menjadwalkan SATU rekonsiliasi
    // angka periode dari database. Tidak ada polling baru, tabel/kolom baru, ataupun penulisan
    // ke database dari jalur ini; cakupan baris tetap mengikuti RLS sesi yang aktif.
    // ---------------------------------------------------------------------------------------

    private var realtimeStatusJob: Job? = null
    /**
     * Supabase auth user yang dipakai kanal Realtime saat ini. Job yang aktif tetapi dibuat
     * untuk user lain (atau saat auth belum tersedia) tidak boleh dipertahankan: kanal
     * `user_notifications` akan tetap kosong karena filter `user_id` memakai user lama/null.
     */
    private var realtimeAuthUserId: String? = null

    /** Saat job listener Realtime terakhir kali di-start; untuk deteksi menggantung. */
    @Volatile
    private var realtimeStatusStartedAtMs = 0L
    private var statusReconcileJob: Job? = null

    /** Benar bila listener Realtime status tagihan sedang tersambung. */
    private val _realtimeStatusConnected = MutableStateFlow(false)
    val realtimeStatusConnected: StateFlow<Boolean> = _realtimeStatusConnected

    /**
     * Jumlah event status tagihan yang benar-benar diterapkan ke state/cache sejak sesi mulai.
     * Event di luar PAID/UNPAID, periode lain, dan perubahan tanpa efek tidak dihitung.
     */
    private val _realtimeStatusAppliedCount = MutableStateFlow(0L)
    val realtimeStatusAppliedCount: StateFlow<Long> = _realtimeStatusAppliedCount

    /**
     * Jumlah event audit inquiry yang masuk lewat Realtime sejak sesi mulai.
     * Event ini datang saat engine memproses pelanggan (inquiry berjalan) — indikator
     * "Event Live" dashboard harus bergerak padanya, bukan hanya event status tagihan.
     */
    private val _realtimeInquiryAuditAppliedCount = MutableStateFlow(0L)
    val realtimeInquiryAuditAppliedCount: StateFlow<Long> = _realtimeInquiryAuditAppliedCount

    // ---------------------------------------------------------------------------------------
    // LANGKAH PELANGGAN (fitur "edit langkah" dari menu PDIL)
    // ---------------------------------------------------------------------------------------
    // Peta langkah per pelanggan (kunci = serverId = customers.id UUID, 1..N mengikuti total
    // pelanggan RBM). Ditetapkan biller/admin lewat kartu LANGKAH di PdilScreen dan dipakai
    // sebagai acuan filter di halaman Info Pelanggan & Tagihan sehingga tampilan mengikuti
    // langkah yang dipilih user.
    // Data kecil: seluruh baris dibaca sekali + diperbarui lokal saat diset.
    // ---------------------------------------------------------------------------------------

    private val _customerSteps = MutableStateFlow<Map<String, Int>>(emptyMap())
    val customerSteps: StateFlow<Map<String, Int>> = _customerSteps
    private var customerStepsLoaded = false

    /** Ambil (deteksi) seluruh langkah dari database; kegagalan tidak mengganggu UI. */
    suspend fun refreshCustomerSteps() {
        if (customerStepsLoaded) return
        val steps = runCatching { supabaseRepo.fetchCustomerSteps() }.getOrNull()?.getOrNull() ?: return
        _customerSteps.value = steps
        customerStepsLoaded = true
    }

    /** Paksa baca ulang langkah dari database (setelah penyimpanan perangkat lain). */
    suspend fun reloadCustomerSteps() {
        customerStepsLoaded = false
        refreshCustomerSteps()
    }

    /** Simpan langkah satu pelanggan (1..N, mengikuti total pelanggan RBM). Butuh serverId UUID. */
    suspend fun setCustomerStep(customer: CustomerEntity, langkah: Int): Result<Int> {
        val serverId = customer.serverId?.trim()?.takeIf { it.isNotBlank() }
            ?: return Result.failure(IllegalStateException("Pelanggan ini belum punya ID server; tarik-ulang data dulu."))
        return try {
            supabaseRepo.setCustomerStep(serverId, langkah).onSuccess { savedLangkah ->
                _customerSteps.value = _customerSteps.value + (serverId to savedLangkah)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Langkah terpasang utk pelanggan (null = belum ditetapkan). */
    fun langkahOf(customer: CustomerEntity): Int? {
        val key = customer.serverId?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return _customerSteps.value[key]
    }

    /** Jam terakhir event status tagihan diterima lewat Realtime ("-" = belum ada). */
    private val _lastRealtimeStatusUpdate = MutableStateFlow("-")
    val lastRealtimeStatusUpdate: StateFlow<String> = _lastRealtimeStatusUpdate

    /**
     * Hasil inquiry status pembayaran terbaru yang berakhir LUNAS (maks 6 baris) — sumber
     * widget "Aktivitas Terbaru" pada dashboard sekaligus pemicu notifikasi push real time.
     * Murni state tampilan: tidak ada tabel/kolom baru dan tidak ada penulisan ke database.
     */
    private val _recentPaidInquiries = MutableStateFlow<List<PaidInquiryEvent>>(emptyList())
    val recentPaidInquiries: StateFlow<List<PaidInquiryEvent>> = _recentPaidInquiries

    // LENCANA MENGAMBANG LUNAS (in-app overlay): diisi tiap notifikasi LUNAS terkirim,
    // dikosongkan saat pengguna menekan lencana atau saat ganti akun. Tanpa efek DB.
    private val _lunasFloatingBadge = MutableStateFlow(LunasFloatingBadge())
    val lunasFloatingBadge: StateFlow<LunasFloatingBadge> = _lunasFloatingBadge.asStateFlow()

    /** Mencatat satu event LUNAS untuk lencana mengambang (panggil setelah notifikasi terkirim). */
    fun markLunasFloatingEvent(title: String, text: String) {
        val current = _lunasFloatingBadge.value
        _lunasFloatingBadge.value = LunasFloatingBadge(
            count = current.count + 1,
            lastTitle = title,
            lastText = text,
            updatedAtMs = System.currentTimeMillis()
        )
    }

    /** Mengosongkan lencana mengambang (ditekan pengguna / ganti akun). */
    fun clearLunasFloatingBadge() {
        _lunasFloatingBadge.value = LunasFloatingBadge()
    }

    // ANTREAN OVERLAY BROADCAST (in-app): pesan dari backoffice yang belum ditutup pengguna.
    // Murni state tampilan; baris aslinya tetap tersimpan di Room + server (maks 5 kartu).
    private val _broadcastNotices = MutableStateFlow<List<BroadcastNotice>>(emptyList())
    val broadcastNotices: StateFlow<List<BroadcastNotice>> = _broadcastNotices.asStateFlow()

    /** id notifikasi broadcast yang sudah diproses proses ini (cegah Realtime + polling ganda). */
    private val dispatchedBroadcastIds =
        java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** Menutup satu kartu overlay; pesan tetap ada di inbox dan belum tentu sudah dibaca. */
    fun dismissBroadcastNotice(notificationId: String) {
        _broadcastNotices.value =
            _broadcastNotices.value.filterNot { it.notificationId == notificationId }
    }

    /** Membersihkan seluruh antrean overlay (ganti akun / logout). */
    fun clearBroadcastNotices() {
        _broadcastNotices.value = emptyList()
        dispatchedBroadcastIds.clear()
    }

    /** Filter daftar invoice terakhir; agar rekonsiliasi menghitung ringkasan yang sama dengan layar. */
    private data class InvoiceFilterSnapshot(
        val rbmCode: String?,
        val category: String?,
        val customerIds: List<String>?,
        val status: String? = null,
        val query: String = "",
        /** Periode yang sedang dilihat layar (null = periode aktif). */
        val period: String? = null
    )

    @Volatile
    private var invoiceFilterSnapshot: InvoiceFilterSnapshot? = null

    /**
     * Nomor urut permintaan daftar invoice. Respons lama yang datang setelah pengguna
     * mengganti filter/halaman tidak boleh menimpa hasil yang lebih baru.
     */
    private val invoiceLoadGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    /** Benar bila reconnect Realtime ditunda karena tidak ada jaringan (anti busy-loop). */
    @Volatile
    private var realtimePausedForOffline = false

    /**
     * Watchdog keep-online: sesi Supabase disegarkan sebelum 1 jam token berakhir dan
     * dashboard KPI disinkronkan ulang setiap beberapa menit — mencegah dashboard mendadak
     * "offline / data hilang" saat aplikasi dibiarkan terbuka berjam-jam.
     */
    private var keepOnlineJob: Job? = null
    private var watchdogRunning = false
    private val _connectionOnline = MutableStateFlow(true)
    /** Status jaringan perangkat terakhir (deteksi aktif, bukan asumsi). */
    val connectionOnline: StateFlow<Boolean> = _connectionOnline
    private val _backendOnline = MutableStateFlow(true)
    /** Benar bila komunikasi terakhir ke backend berhasil (REST/Realtime). */
    val backendOnline: StateFlow<Boolean> = _backendOnline
    @Volatile
    private var offlineModeEnabled = false
    @Volatile
    private var lastBackendOnline = false

    fun setOfflineMode(enabled: Boolean) {
        offlineModeEnabled = enabled
        android.util.Log.i("BMAX-OFFLINE", "mode offline pengaturan=$enabled")
    }

    /** Benar bila pengguna mengaktifkan Mode Offline di Pengaturan (blank spot sinyal). */
    fun isOfflineModeEnabled(): Boolean = offlineModeEnabled

    /** Tandai offline sekali saja selama status masih sama. */
    private fun setRealtimeOffline() {
        if (!realtimePausedForOffline) {
            realtimePausedForOffline = true
            android.util.Log.w("BMAX-REALTIME", "jaringan tidak tersedia; reconnect ditunda")
        }
    }

    /**
     * Watchdog keep-online: satu loop ringan yang (1) menandai status jaringan perangkat,
     * (2) menyegarkan sesi Supabase sebelum JWT 1 jam kedaluwarsa, dan (3) menengok KPI
     * dashboard berkala supaya angka tidak "membeku" lalu terasa offline. Semua pekerjaan
     * dilewati saat pengguna mengaktifkan Mode Offline (blank spot) — data tampil dari cache.
     */
    private fun startKeepOnlineWatchdog() {
        if (keepOnlineJob?.isActive == true) return
        keepOnlineJob = repositoryScope.launch {
            var lastSessionRefresh = 0L
            var lastStatsSync = 0L
            var lastHeartbeat = 0L
            var lastNetworkSeen = true
            while (isActive) {
                kotlinx.coroutines.delay(30_000L)
                if (offlineModeEnabled) {
                    // Pengguna sengaja memilih Mode Offline (blank spot): data dibaca dari cache.
                    // Dashboard tetap menjelaskan keadaannya (bukan sekadar "Offline" tanpa sebab).
                    _connectionOnline.value = false
                    if (_backendIssue.value?.title != OFFLINE_MODE_TITLE) {
                        _backendIssue.value = BackendIssue(
                            title = OFFLINE_MODE_TITLE,
                            detail = "Sinkronisasi dijeda oleh pengaturan Mode Offline. Matikan " +
                                "Mode Offline di halaman Profil untuk kembali online.",
                            offline = true,
                            checkedAtMillis = System.currentTimeMillis()
                        )
                    }
                    continue
                }
                // Mode Offline dimatikan lagi: banner khusus mode itu tidak boleh tertinggal.
                if (_backendIssue.value?.title == OFFLINE_MODE_TITLE) _backendIssue.value = null
                val online = isNetworkOnline()
                _connectionOnline.value = online
                if (!online) {
                    if (lastNetworkSeen) {
                        lastNetworkSeen = false
                        android.util.Log.w("BMAX-OFFLINE", "jaringan hilang; kembali ke cache")
                    }
                    // Banner dashboard: penyebabnya jaringan perangkat (bukan jalur data server).
                    _backendIssue.value = BackendDiagnosticSummary.issueFrom(
                        results = _backendDiagnostics.value,
                        offline = true,
                        checkedAtMillis = System.currentTimeMillis()
                    )
                    continue
                }
                if (!lastNetworkSeen) {
                    lastNetworkSeen = true
                    // Jaringan kembali: gangguan jaringan dibersihkan sebelum pengecekan backend,
                    // supaya banner tidak tertinggal saat koneksi sudah pulih.
                    if (_backendIssue.value?.offline == true) _backendIssue.value = null
                    android.util.Log.i("BMAX-OFFLINE", "jaringan kembali; sinkron ulang")
                }
                val now = System.currentTimeMillis()
                // Sesi Google/OIDC berumur 1 jam: segarkan di menit ke-45 agar tidak pernah
                // kedaluwarsa di tengah pemakaian (akar utama dashboard mendadak offline).
                if (now - lastSessionRefresh >= 45 * 60_000L) {
                    lastSessionRefresh = now
                    if (supabaseRepo.currentUser() != null) {
                        val refreshed = supabaseRepo.refreshAuthSession()
                        android.util.Log.i("BMAX-SESSION", "watchdog refresh sesi ok=$refreshed")
                        // JWT baru: kanal yang join dengan token lama harus re-join supaya
                        // event status tagihan (LUNAS) tetap mengalir setelah token rotasi.
                        if (refreshed) rejoinRealtimeIfTokenRotated()
                    }
                }
                // PEMULIHAN SESI OTOMATIS: bila sesi Supabase ada tetapi konteks operasional
                // belum sempat diterapkan (kasus nyata: aplikasi dibuka/di-restart saat jaringan
                // mati), dashboard sebelumnya tetap "Offline" selamanya walau jaringan sudah
                // kembali — karena watchdog hanya dinyalakan setelah sesi berhasil. Sekarang
                // watchdog selalu berjalan dan mencoba memulihkan sesi begitu jaringan ada.
                if (_currentUser.value.id.isBlank() && supabaseRepo.currentUser() != null &&
                    now - lastSessionRecoveryAtMs >= SESSION_RECOVERY_INTERVAL_MS && !sessionRecoveryRunning
                ) {
                    lastSessionRecoveryAtMs = now
                    sessionRecoveryRunning = true
                    try {
                        supabaseRepo.refreshAuthSession()
                        val restored = hydrateAuthenticatedContext().isSuccess
                        android.util.Log.i("BMAX-SESSION", "pemulihan sesi otomatis ok=$restored")
                        // Sesi pulih: gangguan dianggap selesai (indikator & banner dibersihkan).
                        if (restored) _backendIssue.value = null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        android.util.Log.w("BMAX-SESSION", "pemulihan sesi gagal (${e.javaClass.simpleName})")
                    } finally {
                        sessionRecoveryRunning = false
                    }
                }
                // Ping ringan (role-aman) setiap menit: mengukur status backend dari komunikasi
                // nyata yang boleh dilakukan semua role, lalu menyegarkan sesi sekali bila
                // permintaan pertama gagal. Inilah yang menjaga indikator dashboard tetap
                // "online" dan sinkronisasi tidak berhenti tanpa alasan.
                // Realtime-first: bila kanal status tagihan menggantung diam (job aktif tapi
                // tidak pernah SUBSCRIBED cukup lama), restart di sini — tidak perlu menunggu
                // pengguna membuka layar tertentu. Kanal sehat dilewati (no-op).
                // Selain itu, sesi yang ada tanpa listener aktif (mis. proses dibangunkan
                // foreground service tanpa melalui jalur login UI) disalakan ulang di sini;
                // startRealtimeBillingStatus idempoten sehingga aman dipanggil tiap siklus.
                if (!offlineModeEnabled && _currentUser.value.id.isNotBlank() &&
                    realtimeStatusJob?.isActive != true
                ) {
                    android.util.Log.i("BMAX-REALTIME", "watchdog: listener tidak aktif; menyalakan ulang")
                    startRealtimeBillingStatus()
                }
                forceRestartStalledRealtime()
                // Re-join kanal bila sesi/JWT diperbarui SETELAH kanal join (refresh bisa
                // datang dari jalur mana pun: service, worker, pemulihan ping) — pembanding
                // timestamp murah, hanya bertindak bila token memang lebih baru dari kanal.
                rejoinRealtimeIfTokenRotated()
                if (now - lastHeartbeat >= KEEP_ONLINE_HEARTBEAT_INTERVAL_MS) {
                    lastHeartbeat = now
                    if (!watchdogRunning) {
                        watchdogRunning = true
                        try {
                            val ok = supabaseRepo.pingBackend()
                            lastBackendOnline = ok
                            _backendOnline.value = ok
                            if (ok) {
                                // Komunikasi nyata berhasil: banner & notifikasi gangguan dibersihkan.
                                _backendIssue.value = null
                                maybeResolveBackendAlert()
                            } else {
                                // Backend tidak menjawab: tampilkan penyebab ringkas sekarang, lalu
                                // jalankan diagnostik read-only otomatis untuk memastikan jalur mana
                                // yang gagal (dibatasi frekuensinya oleh maybeRunAutoDiagnostics).
                                val issue = BackendIssue(
                                    title = "Backend tidak merespons",
                                    detail = "Ping backend gagal • memeriksa jalur data…",
                                    checkedAtMillis = System.currentTimeMillis()
                                )
                                _backendIssue.value = issue
                                maybeNotifyBackendAlert(issue, activeBillingPeriodHint())
                                maybeRunAutoDiagnostics()
                            }
                            if (ok) {
                                // Sesi terbukti hidup: penanda online sesi ikut dipulihkan supaya
                                // dashboard tidak lagi menampilkan "Offline" setelah sekian menit.
                                if (!_currentUser.value.isOnline) {
                                    _currentUser.value = _currentUser.value.copy(isOnline = true)
                                }
                                // KPI periode tetap disegarkan berkala (bukan tiap siklus ping).
                                if (now - lastStatsSync >= KPI_KEEP_ALIVE_INTERVAL_MS &&
                                    _currentUser.value.id.isNotBlank()
                                ) {
                                    lastStatsSync = now
                                    reconcilePeriodAggregates()
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            lastBackendOnline = false
                            android.util.Log.w("BMAX-OFFLINE", "watchdog sync gagal (${e.javaClass.simpleName})")
                        } finally {
                            watchdogRunning = false
                        }
                    }
                }
            }
        }
    }

    /** Jaringan aktif (wifi/cellular/ethernet) menurut sistem. */
    private fun isNetworkOnline(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * Menyalakan listener Realtime status tagihan (INSERT/UPDATE pada `public.billings`).
     * Aman dipanggil berulang: job tunggal mencegah subscription ganda/duplikat pada recomposition.
     */
    fun startRealtimeBillingStatus() {
        val desiredAuthUid = supabaseRepo.currentUser()?.id?.takeIf { it.isNotBlank() }
        val activeJob = realtimeStatusJob
        if (activeJob?.isActive == true) {
            if (realtimeAuthUserId == desiredAuthUid) return
            // Login/logout berganti user (atau job lama dibuat sebelum auth tersedia):
            // restart agar kanal user_notifications memakai filter user yang benar.
            android.util.Log.i(
                "BMAX-REALTIME",
                "auth user berubah; restart listener realtime"
            )
            activeJob.cancel()
            realtimeStatusJob = null
        }
        if (!SupabaseClient.isConfigured) return
        realtimeAuthUserId = desiredAuthUid
        startKeepOnlineWatchdog()
        realtimeManager.start()
        // Dicatat untuk deteksi menggantung (kickRealtimeIfStalled): subscribe yang macet tidak
        // menghasilkan exception apa pun, satu-satunya jejak adalah waktu sejak start.
        realtimeStatusStartedAtMs = System.currentTimeMillis()
        realtimeStatusJob = repositoryScope.launch {
            var attempt = 0
            while (isActive) {
                // Bila job ini sendiri sempat menggantung tanpa status, siarkan restart dulu
                // (no-op untuk job yang sehat karena usia start masih di bawah ambang).
                // Saat perangkat benar-benar offline, tunggu sampai online lagi — jangan
                // mencoba subscribe berkali-kali (busy-loop) tanpa peluang berhasil.
                if (!isNetworkOnline()) {
                    setRealtimeOffline()
                    realtimeManager.markOffline()
                    _realtimeStatusConnected.value = false
                    // Tunggu sinyal dari network callback (jaringan kembali) atau batas waktu
                    // pemeriksaan ulang — tidak ada busy-loop subscribe saat offline.
                    realtimeManager.awaitReconnectSignal(OFFLINE_RECONNECT_WAIT_MS)
                    continue
                }
                if (realtimePausedForOffline) {
                    // Kembali online setelah offline: selaraskan sekali dari database sebelum
                    // event baru mengalir, agar tidak ada status yang hilang selama putus.
                    // Flag direset SEKARANG (bukan setelah subscribe) supaya jeda reconnect
                    // tidak menyembunyikan perubahan yang terjadi selama offline.
                    realtimePausedForOffline = false
                    android.util.Log.i("BMAX-REALTIME", "jaringan kembali; sinkronisasi ulang status")
                    scheduleBillingStatusReconciliation()
                }
                try {
                    val authUid = supabaseRepo.currentUser()?.id
                    realtimeManager.onNetworkAvailable = {
                        // Jaringan kembali: pulihkan sesi/JWT lalu selaraskan data yang terlewat
                        // selama offline (delta) — baru setelah itu event realtime mengalir.
                        repositoryScope.launch {
                            runCatching { ensureOnlineSession() }
                            scheduleBillingStatusReconciliation()
                        }
                    }
                    realtimeManager.markReconnectAttempt()
                    realtimeManager.observeChannels(
                        authUserId = authUid,
                        onBillingUpdate = { update -> applyBillingStatusUpdate(update) },
                        onNotificationInsert = { dto -> handleRealtimeNotification(dto) },
                        onInquiryAudit = { rec -> applyInquiryAuditEvent(rec) },
                        onPrimaryConnected = {
                            attempt = 0
                            // Waktu join kanal billing yang SEBENARNYA (bukan waktu job start):
                            // dipakai sebagai pembanding rotasi JWT. Re-join parsial pasca-rotasi
                            // juga memperbarui nilai ini → refresh yang sama tidak berulang.
                            realtimeStatusStartedAtMs = System.currentTimeMillis()
                            _realtimeStatusConnected.value = true
                            android.util.Log.i("BMAX-REALTIME", "REALTIME_SUBSCRIBED listener status tagihan tersambung")
                        }
                    )
                    // Kembali tanpa dibatalkan berarti channel ditutup; sambung ulang di bawah.
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Jaringan putus/hak akses: aplikasi tetap menampilkan status terakhir yang ada.
                    // Nama exception dicatat (bukan message-nya) supaya tidak ada token di log.
                    realtimeManager.markChannelLost(e)
                    android.util.Log.w("BMAX-REALTIME", "REALTIME_ERROR listener terputus (${e.javaClass.simpleName}); menyambung ulang")
                }
                _realtimeStatusConnected.value = false
                if (!isActive) break
                attempt++
                // Backoff eksponensial terbatas: 1s, 2s, 4s, 8s, … maksimum 30 detik.
                delay(realtimeBackoffMs(attempt))
            }
        }
    }

    // =================================================================================
    // LANGGANAN REALTIME SEMPIT PANEL MONITORING (§6)
    // ---------------------------------------------------------------------------------
    // Panel Monitoring membuka SATU langganan tersaring PERIODE (filter `period = <aktif>`
    // dikirim ke SERVER) hanya selama halaman Monitoring terbuka, lalu melepasnya. Ini bukan
    // langganan lebar kedua: kanal sesi (`billings` tanpa filter) tetap satu-satunya jalur
    // notifikasi/penulisan status, sedangkan kanal ini hanya memberi tahu panel bahwa angka
    // periode yang sedang ditampilkan berubah.
    //
    // Yang dilaporkan ke UI adalah FAKTA langganan (state, kanal, filter, jumlah event yang
    // benar-benar diterapkan, waktu event terakhir, jumlah percobaan ulang, kelas error) —
    // bukan label "LIVE" dekoratif. Bila jaringan/periode belum siap, statusnya menyatakan
    // hal itu, bukan mengaku tersambung.
    // =================================================================================

    /** Fakta langganan sempit Monitoring; dibaca UI tanpa diolah lagi. */
    data class MonitoringWatchFact(
        val state: String = "IDLE",
        val period: String = "",
        val channel: String = "",
        val filter: String = "",
        val subscribed: Boolean = false,
        val networkUp: Boolean = true,
        val appliedEvents: Long = 0L,
        val lastEventAtMs: Long = 0L,
        val lastEventSummary: String = "-",
        val reconnectCount: Int = 0,
        val lastError: String? = null
    )

    private val _monitoringWatch = MutableStateFlow(MonitoringWatchFact())

    /** Fakta langganan sempit Monitoring (state + jumlah event + error, apa adanya). */
    val monitoringWatch: StateFlow<MonitoringWatchFact> = _monitoringWatch

    private var monitoringWatchJob: Job? = null
    private var monitoringWatchPeriod: String = ""
    private var monitoringWatchEvents: Long = 0L

    /**
     * Membuka langganan sempit untuk [period] (format kolom `billings.period`, mis. 202608).
     * Aman dipanggil berulang: periode yang sama dan job yang masih hidup tidak menghasilkan
     * langganan tambahan. Periode kosong TIDAK membuka kanal tanpa filter.
     */
    fun startMonitoringWatch(period: String) {
        val target = period.trim()
        if (target.isBlank()) {
            _monitoringWatch.value = MonitoringWatchFact(
                state = "IDLE",
                lastError = "periode aktif belum diketahui; langganan sempit tidak dibuka"
            )
            return
        }
        if (monitoringWatchJob?.isActive == true && monitoringWatchPeriod == target) return
        stopMonitoringWatch()
        monitoringWatchPeriod = target
        monitoringWatchEvents = 0L
        _monitoringWatch.value = MonitoringWatchFact(
            state = "CONNECTING",
            period = target,
            channel = monitoringWatchChannelName(target),
            filter = "period=$target"
        )
        monitoringWatchJob = repositoryScope.launch {
            var attempt = 0
            while (isActive) {
                if (!isNetworkOnline()) {
                    _monitoringWatch.value = _monitoringWatch.value.copy(
                        state = "OFFLINE", subscribed = false, networkUp = false
                    )
                    // Tunggu sinyal jaringan (atau batas waktu); tidak ada busy-loop subscribe.
                    realtimeManager.awaitReconnectSignal(OFFLINE_RECONNECT_WAIT_MS)
                    continue
                }
                realtimeManager.markReconnectAttempt()
                try {
                    supabaseRepo.observeMonitoringPeriodBillings(
                        period = target,
                        onConnected = {
                            attempt = 0
                            _monitoringWatch.value = _monitoringWatch.value.copy(
                                state = "CONNECTED", subscribed = true, networkUp = true, lastError = null,
                                appliedEvents = monitoringWatchEvents
                            )
                            android.util.Log.i(
                                "BMAX-MONITORING",
                                "langganan sempit SUBSCRIBED filter=period=$target"
                            )
                        },
                        onUpdate = { update ->
                            // Satu-satunya penulisan state: hitungan event nyata + waktu + ringkasan.
                            monitoringWatchEvents += 1L
                            _monitoringWatch.value = _monitoringWatch.value.copy(
                                appliedEvents = monitoringWatchEvents,
                                lastEventAtMs = System.currentTimeMillis(),
                                lastEventSummary = summarizeMonitoringEvent(update)
                            )
                        }
                    )
                    // kembali tanpa dibatalkan = kanal ditutup; sambung ulang di bawah.
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val online = isNetworkOnline()
                    _monitoringWatch.value = _monitoringWatch.value.copy(
                        state = if (online) "ERROR" else "OFFLINE",
                        subscribed = false,
                        networkUp = online,
                        // Hanya NAMA kelas error (pesan HTTP bisa memuat token).
                        lastError = e.javaClass.simpleName
                    )
                }
                if (!isActive) break
                attempt++
                _monitoringWatch.value = _monitoringWatch.value.copy(
                    state = "RECONNECTING", subscribed = false, reconnectCount = attempt
                )
                delay(realtimeBackoffMs(attempt))
            }
        }
    }

    /** Menutup langganan sempit (dipanggil saat halaman Monitoring ditinggalkan). */
    fun stopMonitoringWatch() {
        monitoringWatchJob?.cancel()
        monitoringWatchJob = null
        monitoringWatchPeriod = ""
        monitoringWatchEvents = 0L
        _monitoringWatch.value = MonitoringWatchFact(state = "IDLE")
    }

    /** Nama kanal sempit harus sama dengan topik yang dipakai SupabaseRepository. */
    private fun monitoringWatchChannelName(period: String): String {
        val slug = period.trim().lowercase()
            .map { ch -> if (ch.isLetterOrDigit()) ch else '-' }
            .joinToString("")
            .trim('-')
            .ifBlank { "tanpa-periode" }
        return "bmax-monitoring-period-$slug"
    }

    /** Ringkasan event untuk UI: hanya kolom non-sensitif dari payload Realtime. */
    private fun summarizeMonitoringEvent(update: SupabaseRepository.BillingStatusUpdate): String =
        listOfNotNull(
            "billings id=${update.billingId ?: update.customerId ?: "-"}",
            update.status?.let { "status=$it" },
            update.period?.let { "periode=$it" },
            update.category?.takeIf { it.isNotBlank() }?.let { "kategori=$it" }
        ).joinToString(" • ")

    /**
     * Periode billing aktif dari DATABASE (max `billings.period`) — dipakai panel Monitoring
     * sebagai filter langganan sempit dan KPI periode. Tidak ada tebakan periode di klien.
     */
    suspend fun fetchActiveBillingPeriod(): Result<String> = supabaseRepo.fetchActiveBillingPeriod()

    /**
     * KPI periode dari tabel produksi untuk tab Status Tagihan — scope role SAMA dengan
     * dashboard (ADMIN global, SUPERVISOR wilayah, BILLER dirinya), tanpa menghitung ulang
     * nominal di klien.
     */
    suspend fun getMonitoringPeriodKpi(period: String): Result<SupabaseRepository.ScopedPeriodKpi> {
        val target = period.trim()
        if (target.isBlank()) {
            return Result.failure(IllegalArgumentException("Periode kosong; KPI periode Monitoring dilewati"))
        }
        return supabaseRepo.fetchScopedPeriodKpi(target, scopedBillerId(), scopedUlpId())
    }

    /** Backoff reconnect Realtime: 1s → 2s → 4s → 8s → … maksimum 30 detik. */
    private fun realtimeBackoffMs(attempt: Int): Long =
        (1_000L shl (attempt - 1).coerceIn(0, 5)).coerceAtMost(30_000L)

    /**
     * Bangunkan job listener Realtime yang menggantung: "job aktif tetapi tidak pernah
     * tersambung" bisa terjadi bila subscribe macet tanpa exception (socket setengah mati,
     * sesi belum siap) sehingga loop reconnect tampak hidup tapi diam selamanya — tanpa log,
     * tanpa peluang pulih. Melewati ambang waktu tanpa pernah SUBSCRIBED: job dibatalkan
     * lalu disambung ulang segera. Return true bila job di-restart.
     */
    fun kickRealtimeIfStalled(stallThresholdMs: Long = REALTIME_STALL_KICK_MS): Boolean {
        val job = realtimeStatusJob ?: return false
        if (!job.isActive) return false
        if (_realtimeStatusConnected.value) return false
        val startedAt = realtimeStatusStartedAtMs
        if (startedAt <= 0L) return false
        val stalledFor = System.currentTimeMillis() - startedAt
        if (stalledFor < stallThresholdMs) return false
        android.util.Log.w(
            "BMAX-REALTIME",
            "listener realtime menggantung ${stalledFor}ms tanpa SUBSCRIBED; di-restart"
        )
        return restartRealtimeListener(job)
    }

    /**
     * Paksa restart kanal Realtime dari watchdog: dipakai bila kanal diduga menggantung
     * diam (tidak pernah SUBSCRIBED padahal jaringan/sehat) tanpa menunggu kick on-demand
     * yang bergantung pada interaksi pengguna. Aman untuk kanal sehat: hanya job yang
     * masih aktif dan belum pernah tersambung yang dibatalkan.
     */
    private fun forceRestartStalledRealtime(): Boolean {
        val job = realtimeStatusJob ?: return false
        if (!job.isActive) return false
        if (_realtimeStatusConnected.value) return false
        val startedAt = realtimeStatusStartedAtMs
        if (startedAt <= 0L) return false
        val stalledFor = System.currentTimeMillis() - startedAt
        if (stalledFor < REALTIME_STALLED_FORCE_RESTART_MS) return false
        android.util.Log.w(
            "BMAX-REALTIME",
            "watchdog: kanal realtime menggantung ${stalledFor}ms tanpa SUBSCRIBED; restart paksa"
        )
        return restartRealtimeListener(job)
    }

    /** Pembatalan + penyalan ulang listener; dipakai kick on-demand dan watchdog. */
    private fun restartRealtimeListener(staleJob: Job): Boolean {
        realtimeStatusStartedAtMs = 0L
        staleJob.cancel()
        realtimeStatusJob = null
        startRealtimeBillingStatus()
        return true
    }

    /**
     * Re-join kanal Realtime bila sesi/JWT diperbarui SETELAH kanal join.
     *
     * Kanal yang join dengan token lama tetap tampak "tersambung" (heartbeat websocket tetap
     * hidup) tetapi server bisa berhenti mengirim event setelah token kedaluwarsa — inilah
     * penyebab notifikasi LUNAS diam padahal indikator Realtime hijau. Re-join memakai JWT
     * segar; aman berulang karena hanya bertindak bila token lebih baru dari usia kanal.
     *
     * CHURN DIPANGKAS: yang di-re-join adalah KANAL BILLING SAJA (satu-satunya yang terdampak
     * rotasi token di jalur status tagihan). Kanal `user_notifications` & `pitu_inquiry_audit`
     * TIDAK diputus — dulu restart penuh membatalkan job sehingga ketiga kanal putus lalu
     * di-subscribe ulang (~1,5 detik tanpa event).
     */
    internal fun rejoinRealtimeIfTokenRotated() {
        val job = realtimeStatusJob ?: return
        if (!job.isActive) return
        val joinedAt = realtimeStatusStartedAtMs
        if (joinedAt <= 0L) return
        val refreshedAt = supabaseRepo.lastSessionRefreshAtMs
        if (refreshedAt <= joinedAt) return
        if (!_realtimeStatusConnected.value) return // loop reconnect sedang jalan; join berikutnya otomatis pakai JWT segar
        val signaled = realtimeManager.requestUserFacingChannelsRejoin("JWT diperbarui setelah kanal join")
        // Usia kanal billing di-reset SEKARANG (sebelum re-join benar-benar selesai) supaya
        // refresh yang sama tidak memicu sinyal berulang; join yang gagal tetap ditangani
        // jalur exception normal (seluruh kanal dipulihkan dengan backoff).
        realtimeStatusStartedAtMs = System.currentTimeMillis()
        android.util.Log.i(
            "BMAX-REALTIME",
            if (signaled) "JWT diperbarui setelah kanal join; re-join HANYA kanal billing (notifikasi & audit tetap)"
            else "JWT diperbarui setelah kanal join; kanal billing belum berjalan — join berikutnya memakai JWT segar"
        )
    }

    // Hook pengujian re-join pasca rotasi JWT (lihat RealtimeTokenRotateRejoinTest).
    internal fun realtimeStartedAtForTest(): Long = realtimeStatusStartedAtMs
    internal fun realtimeListenerJobForTest(): Job? = realtimeStatusJob
    internal fun simulateSessionRefreshForTest(atMs: Long) {
        supabaseRepo.lastSessionRefreshAtMs = atMs
    }

    /**
     * Suntik job realtime palsu untuk pengujian deterministik: job asli yang berjalan di
     * lingkungan Robolectric bisa menimpa state koneksi secara asinkron (loop offline),
     * sehingga test menyuntik job aktif + usia kanal tanpa loop pengganggu.
     */
    internal fun injectRealtimeJobForTest(job: Job, startedAtMs: Long) {
        realtimeStatusJob = job
        realtimeStatusStartedAtMs = startedAtMs
    }

    // Hook pengujian untuk kebijakan anti-macet (lihat RealtimeStallKickTest).
    fun realtimeListenerJobActiveForTest(): Boolean = realtimeStatusJob?.isActive == true
    fun simulateRealtimeConnectedForTest() {
        _realtimeStatusConnected.value = true
    }

    /** Mematikan listener Realtime (logout/ganti akun) sekaligus rekonsiliasi yang masih tertunda. */
    fun stopRealtimeBillingStatus() {
        statusReconcileJob?.cancel()
        statusReconcileJob = null
        keepOnlineJob?.cancel()
        keepOnlineJob = null
        watchdogRunning = false
        realtimeStatusJob?.cancel()
        realtimeStatusJob = null
        realtimeAuthUserId = null
        // Semua channel Realtime (billings + notifikasi + audit inquiry) ditutup dari SATU
        // tempat; tidak ada event dari akun sebelumnya yang boleh tersisa setelah logout.
        // Socket juga diputus: login berikutnya membuat koneksi baru dengan JWT baru,
        // sehingga kanal user_notifications tidak mewarisi otorisasi sesi lama.
        realtimeManager.stop()
        supabaseRepo.disconnectRealtime()
        _realtimeStatusConnected.value = false
        _lastRealtimeStatusUpdate.value = "-"
        _realtimeStatusAppliedCount.value = 0
        _recentPaidInquiries.value = emptyList()
        _inquiryAuditFeed.value = emptyList()
        _inquiryRunPhase.value = InquiryRunPhase.WAITING
        _inquiryCycleDiagnostics.value = InquiryCycleDiagnostics()
        validatedPaidAt.clear()
        invoiceFilterSnapshot = null
        invoiceLoadGeneration.incrementAndGet()
    }

    /**
     * Mencatat satu hasil inquiry LUNAS ke feed dashboard dan mengirim notifikasi sistem.
     * Hanya dipanggil untuk baris yang terbukti berada di scope sesi (ditemukan pada halaman
     * invoice atau cache Room), sehingga pelanggan biller lain tidak pernah bocor.
     *
     * Satu pembayaran diidentifikasi oleh pelanggan + periode (bukan tanggal/jam), sehingga
     * event `billings` dan audit inquiry untuk pembayaran yang sama tidak menghasilkan dua
     * baris. Nominal 0 tidak pernah menimpa nominal positif yang sudah diketahui.
     */
    /**
     * Menggabungkan hasil inquiry LUNAS ke feed yang sudah ada. Event dengan pelanggan +
     * periode yang sama di-merge; nominal positif dipertahankan, dan hanya event baru dalam
     * [PAID_EVENT_NOTIFY_WINDOW_MS] terakhir yang memicu notifikasi push. Ini jalur cadangan
     * bila Realtime sempat putus: polling tetap menemukan pembayaran baru tanpa notifikasi
     * duplikat untuk hasil lama.
     */
    // internal agar logika merge/notifikasi dapat diuji langsung (lihat RealtimePaidFeedTest).
    internal suspend fun mergePaidInquiryEvents(events: List<PaidInquiryEvent>) {
        if (events.isEmpty()) return
        val notifyCutoff = System.currentTimeMillis() - PAID_EVENT_NOTIFY_WINDOW_MS
        events.sortedByDescending { it.timestampMs }.forEach { e ->
            recordPaidInquiry(
                customerId = e.customerId,
                customerName = e.customerName,
                amount = e.amount,
                displayId = e.displayId,
                timestampMs = e.timestampMs,
                billingId = e.billingId,
                period = e.period,
                sendNotification = e.timestampMs >= notifyCutoff,
                fromRealtime = e.fromRealtime
            )
        }
    }

    /**
     * Menyelesaikan identitas pelanggan untuk feed LUNAS: (NAMA asli, IDPEL) dari sumber
     * yang sudah ada — cache Room → baris halaman invoice → tabel `customers` di server.
     * Keduanya kosong bila benar-benar tidak ditemukan; UUID `billings.customer_id` tidak
     * pernah dijadikan nama sehingga status LUNAS selalu menampilkan nama pelanggan.
     */
    private suspend fun resolvePaidCustomerIdentity(customerId: String): Pair<String, String> {
        val key = customerId.trim()
        if (key.isBlank()) return "" to ""
        val cached = runCatching { customerDao.getCustomerById(key) }.getOrNull()
        val cachedName = cached?.name?.trim().orEmpty()
        if (cachedName.isNotEmpty()) return cachedName to (cached?.id?.trim().orEmpty())
        val pageRow = _invoicePage.value.firstOrNull { it.serverId == key || it.id == key }
        val pageName = pageRow?.name?.trim().orEmpty()
        if (pageName.isNotEmpty()) return pageName to (pageRow?.id?.trim().orEmpty())
        // Tanpa sesi backend tidak ada yang bisa ditanya (dan tidak ada jaringan yang dipanggil).
        if (supabaseRepo.currentUser() == null) return "" to ""
        val row = runCatching { supabaseRepo.fetchCustomersByIds(listOf(key)) }.getOrNull()?.get(key)
        val name = row?.nama?.trim().orEmpty()
        val idpel = row?.id_pelanggan?.trim().orEmpty()
        if (name.isBlank()) return "" to idpel
        return name to idpel
    }

    private suspend fun recordPaidInquiry(
        customerId: String,
        customerName: String,
        amount: Long,
        displayId: String = "",
        rawTimestamp: String? = null,
        timestampMs: Long? = null,
        sendNotification: Boolean = true,
        billingId: String? = null,
        period: String = "",
        fromRealtime: Boolean = true
    ): Boolean {
        val id = customerId.trim()
        if (id.isBlank()) return false
        val millis = rawTimestamp?.let { LunasTimeFormat.parseMillis(it) }
            ?: timestampMs
            ?: System.currentTimeMillis()
        val effectivePeriod = period.trim().ifBlank {
            _activeBillingPeriod.value.trim().ifBlank { currentBillingPeriod() }
        }
        // Nama pelanggan WAJIB nama asli — bukan UUID billings. Bila belum ada nama
        // (cache belum hangat / pelanggan tidak ada di halaman), petakan dulu ke
        // cache → halaman → server sebelum event dibuat.
        var name = customerName.trim()
        var idpel = displayId.trim()
        if (name.isEmpty() || name == id) {
            val identity = resolvePaidCustomerIdentity(id)
            if (identity.first.isNotEmpty()) name = identity.first
            if (idpel.isEmpty() && identity.second.isNotEmpty()) idpel = identity.second
        }
        val key = paidFeedKey(id, billingId, effectivePeriod)
        val current = _recentPaidInquiries.value
        val existing = current.firstOrNull { it.feedKey == key }
        if (existing != null) {
            // Satu pembayaran = satu baris. Jangan biarkan nominal 0 dari audit menimpa
            // nominal positif yang sudah diperoleh dari billing/cache.
            val merged = existing.copy(
                displayId = existing.displayId.ifBlank { idpel },
                customerName = existing.customerName.ifBlank { name },
                amount = maxOf(existing.amount, amount.coerceAtLeast(0L)),
                billingId = existing.billingId.ifBlank { billingId.orEmpty() },
                period = existing.period.ifBlank { effectivePeriod },
                fromRealtime = existing.fromRealtime || fromRealtime
            )
            if (merged != existing) {
                _recentPaidInquiries.value = current.map { if (it.feedKey == key) merged else it }
            }
            return false
        }
        val event = PaidInquiryEvent(
            customerId = id,
            displayId = idpel,
            customerName = name,
            amount = amount.coerceAtLeast(0L),
            dateLabel = LunasTimeFormat.dateLabel(null, millis),
            timeLabel = LunasTimeFormat.timeLabel(null, millis),
            timestampMs = millis,
            billingId = billingId.orEmpty(),
            period = effectivePeriod,
            fromRealtime = fromRealtime
        )
        _recentPaidInquiries.value = (listOf(event) + current)
            .distinctBy { it.feedKey }
            .sortedByDescending { it.timestampMs }
            .take(6)

        // Notifikasi push real time (izin diperiksa di dalam helper; tanpa izin cukup dilewati).
        // Jalur seed/polling hanya menotifikasi hasil yang benar-benar baru (see mergePaidInquiryEvents).
        if (sendNotification) {
            // Hasil LUNAS BARU (bukan seed riwayat lama): fase notifikasi langsung PAID
            // sehingga tulisan "Menunggu hasil inquiry LUNAS…" tidak pernah menggantung.
            _inquiryRunPhase.value = InquiryRunPhase.PAID
            val notified = LunasStatusNotifier.notifyPaid(
                context = context,
                customerId = event.displayId.ifBlank { id },
                customerName = event.customerName,
                amountLabel = if (event.amount > 0L) {
                    "Rp %,d".format(event.amount).replace(',', '.')
                } else {
                    "Nominal belum tersedia"
                },
                timeLabel = "${event.dateLabel} • ${event.timeLabel}",
                period = event.period,
                billingId = billingId
            )
            // Lencana mengambang in-app: tampil bila notifikasi Android benar-benar terkirim.
            if (notified) {
                markLunasFloatingEvent(
                    title = "Tagihan Lunas",
                    text = buildString {
                        append(event.displayId.ifBlank { event.customerName.ifBlank { id } })
                        if (event.period.isNotBlank()) append(" • periode ").append(event.period)
                        if (event.amount > 0L) {
                            append(" • Rp %,d".format(event.amount).replace(',', '.'))
                        }
                    }
                )
            }
        }
        return true
    }

    /**
     * Menyegarkan feed hasil inquiry LUNAS dari riwayat pembayaran cache perangkat DAN baris
     * `billings` PAID terbaru di server. Pembacaan server tetap dilakukan setiap siklus agar
     * feed tidak berhenti tersinkronisasi saat kanal Realtime diam; seluruh jalur read-only
     * dan tidak mengubah data tagihan.
     */
    suspend fun refreshPaidInquiryFeed() {
        // 1) Riwayat pembayaran yang sudah ada di cache perangkat (paling akurat: waktu transaksi).
        val local = seedPaidInquiryFromLocalPayments()
        if (local.isNotEmpty()) {
            // Hasil lokal digabungkan — BUKAN menimpa feed. Menimpa seperti versi lama menghapus
            // hasil Realtime yang sudah tampil dan menekan notifikasi LUNAS yang belum terkirim.
            mergePaidInquiryEvents(local)
        }
        // 2) SELALU baca baris PAID terbaru dari server. Dulu langkah ini hanya dijalankan saat
        //    cache lokal kosong; akibatnya feed yang sudah berisi riwayat lama berhenti
        //    tersinkronisasi ketika kanal Realtime diam/tidak mengirim event. Pembacaan tetap
        //    read-only dan mengikuti RLS sesi.
        seedPaidInquiryFromServer()
    }

    /**
     * Inquiry latar belakang untuk [com.example.service.InquiryForegroundService]: menjalankan
     * inquiry ringan READ-ONLY dengan memakai jalur pemetaan yang sudah ada (cache pembayaran
     * lokal → baris LUNAS server). Feed `_recentPaidInquiries` + notifikasi LUNAS otomatis
     * menyala lewat jalur realtime yang sama. Dipanggil periodik oleh service; tidak menulis
     * database dan tidak mengubah formula apa pun.
     */
    suspend fun runBackgroundInquiry() {
        refreshPaidInquiryFeed()
    }

    /**
     * Siklus inquiry latar belakang DENGAN state machine notifikasi (#6). Notifikasi
     * "Menunggu hasil inquiry LUNAS…" tidak pernah menggantung: setiap siklus berpindah
     * PROCESSING → PAID / WAITING / UNPAID / ERROR / TIMEOUT, dan hasil PAID langsung
     * memperbarui notifikasi foreground (lihat InquiryForegroundService).
     */
    suspend fun runBackgroundInquiryWithState() {
        runInquiryCycle(INQUIRY_CYCLE_TIMEOUT_MS) { refreshPaidInquiryFeed() }
    }

    /**
     * Inti siklus inquiry. [operation] dan [timeoutMs] dapat diganti oleh pengujian agar
     * skenario offline/timeout tidak perlu menunggu 120 detik atau menyentuh jaringan.
     * Perilaku produksi tetap lewat [runBackgroundInquiryWithState] dengan timeout normal.
     */
    internal suspend fun runInquiryCycle(
        timeoutMs: Long,
        operation: suspend () -> Unit
    ) {
        val startedAt = System.currentTimeMillis()
        _inquiryRunPhase.value = InquiryRunPhase.PROCESSING
        val beforeTopMs = _recentPaidInquiries.value.firstOrNull()?.timestampMs ?: 0L
        // Penghitung diambil sebelum siklus supaya panel menampilkan aktivitas SELAMA siklus,
        // bukan total sepanjang sesi. Hanya metrik; tidak memengaruhi jalur inquiry.
        val eventsBefore = realtimeDebug.value.appliedEvents
        val auditEventsBefore = _realtimeInquiryAuditAppliedCount.value
        try {
            withTimeout(timeoutMs) { operation() }
            val top = _recentPaidInquiries.value.firstOrNull()
            val phase =
                if (top != null && top.timestampMs > beforeTopMs) InquiryRunPhase.PAID
                else InquiryRunPhase.WAITING
            _inquiryRunPhase.value = phase
            android.util.Log.i(
                "BMAX-INQUIRY",
                "cycle phase=${phase.name} elapsedMs=${System.currentTimeMillis() - startedAt} " +
                    "feed=${_recentPaidInquiries.value.size}"
            )
        } catch (e: TimeoutCancellationException) {
            _inquiryRunPhase.value = InquiryRunPhase.TIMEOUT
            android.util.Log.w(
                "BMAX-INQUIRY",
                "cycle timeout elapsedMs=${System.currentTimeMillis() - startedAt}"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Gangguan jaringan/backend: status tagihan TIDAK berubah; hanya fase notifikasi.
            _inquiryRunPhase.value = InquiryRunPhase.ERROR
            android.util.Log.w(
                "BMAX-INQUIRY",
                "cycle gagal ${e.javaClass.simpleName} elapsedMs=${System.currentTimeMillis() - startedAt}"
            )
        } finally {
            // Jangan menulis metrik bila siklus dibatalkan (mis. logout). Reset logout yang
            // sudah berjalan tidak boleh ditimpa angka dari akun/sesi sebelumnya.
            if (kotlinx.coroutines.currentCoroutineContext().isActive) {
                val finishedAt = System.currentTimeMillis()
                val entry = InquiryCycleHistoryEntry(
                    completedAtMs = finishedAt,
                    durationMs = (finishedAt - startedAt).coerceAtLeast(0L),
                    eventCount = (realtimeDebug.value.appliedEvents - eventsBefore).coerceAtLeast(0L),
                    auditEventCount =
                        (_realtimeInquiryAuditAppliedCount.value - auditEventsBefore).coerceAtLeast(0L),
                    phase = _inquiryRunPhase.value
                )
                _inquiryCycleDiagnostics.value = InquiryCycleDiagnostics(
                    lastDurationMs = entry.durationMs,
                    lastEventCount = entry.eventCount,
                    lastAuditEventCount = entry.auditEventCount,
                    lastPhase = entry.phase,
                    lastCompletedAtMs = entry.completedAtMs,
                    recentCycles = (listOf(entry) + _inquiryCycleDiagnostics.value.recentCycles)
                        .take(INQUIRY_HISTORY_LIMIT)
                )
            }
        }
    }

    /**
     * Satu notifikasi backend baru (`user_notifications` INSERT lewat Realtime):
     * disimpan ke Room (dedup PRIMARY KEY), dan untuk `BILLING_PAID` langsung ditampilkan
     * sebagai Android notification dengan id DETERMINISTIK (entity_id + type) sehingga
     * event kembar tidak pernah menghasilkan notifikasi ganda. Tidak mengubah data tagihan.
     */
    internal suspend fun handleRealtimeNotification(dto: NotificationDto) {
        if (dto.id.isBlank()) return
        runCatching { notificationDao.insertAll(listOf(dto.toEntity())) }
        when {
            dto.type.equals("BROADCAST", ignoreCase = true) -> dispatchBroadcast(dto)
            dto.type.equals("BILLING_PAID", ignoreCase = true) -> {
                val delivered = runCatching {
                    LunasStatusNotifier.notifyBackendEvent(
                        context = context,
                        entityId = dto.entity_id ?: dto.id,
                        type = dto.type,
                        idpel = dto.entity_id.orEmpty(),
                        serverTitle = dto.title,
                        serverMessage = dto.message
                    )
                }.getOrDefault(false)
                realtimeManager.logNotification(
                    "BILLING_PAID entity=${dto.entity_id ?: "-"} terkirim=$delivered"
                )
                // Lencana mengambang in-app: tampil bila notifikasi Android benar-benar terkirim
                // (dedup lintas-jalur tidak menaikkan lencana dua kali).
                if (delivered) {
                    markLunasFloatingEvent(
                        title = dto.title.ifBlank { "Tagihan Lunas" },
                        text = dto.message.ifBlank {
                            "IDPEL ${dto.entity_id.orEmpty()} telah LUNAS."
                        }
                    )
                }
            }
        }
    }

    /**
     * Satu pesan BROADCAST: aplikasi TERBUKA  tampilkan kartu mengambang in-app; aplikasi
     * di latar belakang  terbitkan notifikasi Android (heads-up) dengan deep link inbox.
     * Dedup per id baris `user_notifications` supaya jalur Realtime dan polling tidak
     * menghasilkan dua tampilan untuk pesan yang sama.
     */
    private suspend fun dispatchBroadcast(dto: NotificationDto) {
        val notificationId = dto.id.trim()
        if (notificationId.isBlank()) return
        if (!dispatchedBroadcastIds.add(notificationId)) return

        val notice = BroadcastNotice(
            notificationId = notificationId,
            broadcastId = dto.entity_id.orEmpty(),
            title = dto.title.trim().ifBlank { "Broadcast" },
            message = dto.message.trim().ifBlank { "Pesan baru dari backoffice." },
            createdAt = dto.created_at
        )

        if (BackgroundReliability.isAppInForeground()) {
            _broadcastNotices.value = appendBroadcastNotice(_broadcastNotices.value, notice)
            realtimeManager.logNotification(
                "BROADCAST id=$notificationId overlay=antre(${_broadcastNotices.value.size})"
            )
        } else {
            val delivered = runCatching {
                com.example.util.BroadcastNotifier.notifyBroadcast(
                    context = context,
                    notificationId = notice.notificationId,
                    broadcastId = notice.broadcastId,
                    title = notice.title,
                    message = notice.message
                )
            }.getOrDefault(false)
            realtimeManager.logNotification(
                "BROADCAST id=$notificationId notifikasi=$delivered"
            )
        }
    }

    /**
     * Audit inquiry PLN (`pitu_inquiry_audit` INSERT/UPDATE). READ-ONLY TOTAL:
     * hanya menambah feed tampilan + menandai bukti LUNAS tervalidasi. Status tagihan
     * (PAID/UNPAID) TIDAK PERNAH diubah dari jalur ini — pemetaan tampilan mengikuti
     * [SupabaseRepository.InquiryDisplayState] (VALID/PAID/PAID_NO_AMOUNT/ERROR/REJECTED/UNPAID).
     */
    internal suspend fun applyInquiryAuditEvent(rec: SupabaseRepository.InquiryAuditRecord) {
        val key = rec.id ?: (rec.idpel.orEmpty() + "|" + rec.period.orEmpty())
        val current = _inquiryAuditFeed.value
        _inquiryAuditFeed.value = if (current.any { (it.id ?: (it.idpel + "|" + it.period)) == key }) {
            current.map { if ((it.id ?: (it.idpel + "|" + it.period)) == key) rec else it }
        } else {
            (listOf(rec) + current).take(10)
        }
        // Event live dashboard: setiap event audit (INSERT/UPDATE) apapun hasilnya dihitung,
        // sehingga "Event Live" bergerak selama inquiry berjalan — bukan hanya saat LUNAS.
        _realtimeInquiryAuditAppliedCount.value += 1
        val idpel = rec.idpel?.trim().orEmpty()
        if (!idpel.isBlank() && rec.isValidatedPaid) {
            markPaidValidated(idpel, rec.period, "audit_inquiry")
            // Audit inquiry PAID juga menjadi sumber kartu "Aktivitas Terbaru". Ini penting
            // bila kanal `billings` tidak/belum mengirim event untuk pembayaran tersebut:
            // kartu tidak lagi kosong padahal server sudah punya hasil LUNAS tervalidasi.
            recordPaidInquiryFromAudit(idpel, rec)
        }
        // Hasil belum lunas hanya menyetel fase tampilan bila tidak ada fase lebih kuat;
        // TIDAK menyentuh status tagihan. ERROR/REJECTED juga tidak mengubah apa pun.
        if (rec.display == SupabaseRepository.InquiryDisplayState.UNPAID &&
            _inquiryRunPhase.value !in listOf(InquiryRunPhase.PAID, InquiryRunPhase.PROCESSING)
        ) {
            _inquiryRunPhase.value = InquiryRunPhase.UNPAID
        }
    }

    /**
     * Menerjemahkan satu audit inquiry PAID menjadi baris kartu "Aktivitas Terbaru".
     * Hanya pelanggan yang terbukti ada di cache/halaman scope sesi atau dapat dibaca
     * kembali melalui query ber-RLS yang dipakai; audit tanpa pelanggan yang dapat
     * dipastikan tidak pernah ditampilkan. Tidak ada penulisan ke `billings`/`customers`.
     * Notifikasi tidak dikirim dari sini agar tidak terjadi notifikasi ganda dengan kanal
     * `billings`; audit hanya melengkapi tampilan feed.
     */
    private suspend fun recordPaidInquiryFromAudit(
        idpel: String,
        rec: SupabaseRepository.InquiryAuditRecord
    ) {
        // Hanya tampilkan hasil untuk periode yang sedang dilihat dashboard.
        val activePeriod = _activeBillingPeriod.value.trim()
        val auditPeriod = rec.period?.trim().orEmpty()
        if (activePeriod.isNotBlank() && auditPeriod.isNotBlank() && auditPeriod != activePeriod) return

        val cached = runCatching { customerDao.getCustomerById(idpel) }.getOrNull()
        val pageRow = _invoicePage.value.firstOrNull { it.id == idpel || it.serverId == idpel }
        var customerId: String
        var customerName = ""
        var displayId = idpel
        when {
            cached != null -> {
                customerId = cached.serverId?.trim().orEmpty().ifBlank { cached.id.trim() }
                customerName = cached.name.trim()
                displayId = cached.id.trim().ifBlank { idpel }
            }
            pageRow != null -> {
                customerId = pageRow.serverId?.trim().orEmpty().ifBlank { pageRow.id.trim() }
                customerName = pageRow.name.trim()
                displayId = pageRow.id.trim().ifBlank { idpel }
            }
            else -> {
                // Cache/halaman belum memuat pelanggan (mis. sesi baru). Query ini mengikuti
                // RLS sesi, jadi hanya pelanggan yang boleh dilihat akun ini yang kembali.
                if (supabaseRepo.currentUser() == null) return
                val row = runCatching { supabaseRepo.fetchCustomersByIds(listOf(idpel)) }
                    .getOrNull()?.get(idpel) ?: return
                customerId = row.id?.trim().orEmpty()
                customerName = row.nama?.trim().orEmpty()
                displayId = row.id_pelanggan?.trim().orEmpty().ifBlank { idpel }
            }
        }
        if (customerId.isBlank()) return

        val feedPeriod = auditPeriod.ifBlank {
            activePeriod.ifBlank { currentBillingPeriod() }
        }
        var amount = rec.providerAmount?.roundToLong()?.coerceAtLeast(0L) ?: 0L
        fun matchesFeedPeriod(value: String?): Boolean =
            value.orEmpty().split(',').any { it.trim() == feedPeriod }
        if (amount <= 0L && cached != null && matchesFeedPeriod(cached.billPeriod)) {
            amount = cached.billAmount.coerceAtLeast(0L)
        }
        if (amount <= 0L && pageRow != null && matchesFeedPeriod(pageRow.billPeriod)) {
            amount = pageRow.billAmount.coerceAtLeast(0L)
        }
        if (amount <= 0L && feedPeriod.isNotBlank() && supabaseRepo.currentUser() != null) {
            // Audit PAID sering tidak membawa nominal provider. Jangan tampilkan Rp 0
            // bila billing periode ini sudah menyimpan RPTAG yang sah.
            amount = supabaseRepo.fetchBillingAmountForCustomer(feedPeriod, customerId) ?: 0L
        }

        recordPaidInquiry(
            customerId = customerId,
            customerName = customerName,
            amount = amount,
            displayId = displayId,
            rawTimestamp = rec.lastQueriedAt,
            period = feedPeriod,
            sendNotification = false
        )
    }

    /**
     * Pulihkan sesi Supabase GLOBAL (dipakai juga oleh foreground service inquiry supaya
     * inquiry tetap berjalan bila service menyala tanpa UI, mis. START_STICKY setelah
     * proses dibunuh OS). Sesi disimpan oleh Auth plugin — memanggil ini memastikan
     * inisialisasi + pembacaan sesi tersimpan sebelum kanal realtime dibuka.
     */
    suspend fun restoreSupabaseSession(): Result<Unit> = supabaseRepo.restoreSession()

    /**
     * Pastikan jalur ke backend benar-benar ONLINE SEKARANG — bukan sekadar "ada sesi tersimpan".
     *
     * Dipanggil (1) saat aplikasi dibuka (warm-up cold start) dan (2) tiap siklus foreground
     * service inquiry, supaya app langsung online begitu dibuka dan TETAP online selama berada
     * di latar belakang. Urutan pemulihannya:
     *  1. Ping ringan (role-aman, satu baris `billings`) — bila berhasil, jalur data sehat;
     *     indikator dashboard langsung online dan banner gangguan dibersihkan.
     *  2. Bila ping gagal: pulihkan sesi tersimpan (auth belum diinisialisasi/JWT kedaluwarsa),
     *     hidrasi ulang konteks operasional bila belum ada, segarkan JWT sekali, subscribe ulang
     *     kanal Realtime, lalu ping sekali lagi.
     *
     * Semua langkah read-only: tidak menulis tabel/kolom apa pun.
     */
    suspend fun ensureOnlineSession(): Boolean {
        if (!isNetworkOnline()) {
            android.util.Log.i("BMAX-SESSION", "ensureOnline: jaringan perangkat tidak tersedia")
            return false
        }
        var ok = runCatching { supabaseRepo.pingBackend() }.getOrDefault(false)
        if (!ok) {
            // Ping gagal: sesi mungkin kosong (auth belum pulih) atau JWT kedaluwarsa.
            runCatching { restoreSupabaseSession() }
            if (_currentUser.value.id.isBlank() && supabaseRepo.currentUser() != null) {
                runCatching { hydrateAuthenticatedContext() }
            }
            runCatching { supabaseRepo.refreshAuthSession() }
            startRealtimeBillingStatus()
            ok = runCatching { supabaseRepo.pingBackend() }.getOrDefault(false)
            android.util.Log.i("BMAX-SESSION", "ensureOnline pemulihan ok=$ok")
        } else {
            // Jalur sehat: tetap pastikan kanal Realtime & konteks operasional siap.
            startRealtimeBillingStatus()
            if (_currentUser.value.id.isBlank() && supabaseRepo.currentUser() != null) {
                runCatching { hydrateAuthenticatedContext() }
            }
        }
        if (ok) {
            lastBackendOnline = true
            _backendOnline.value = true
            // JWT baru hasil pemulihan: kanal yang join dengan token lama di-re-join agar
            // event LUNAS tidak berhenti diam-diam (indikator "Tersambung" bisa tetap hijau
            // padahal server sudah berhenti mengirim event untuk token kedaluwarsa).
            rejoinRealtimeIfTokenRotated()
            // Indikator dashboard langsung membaik tanpa menunggu siklus watchdog berikutnya.
            if (_backendIssue.value?.offline == true) _backendIssue.value = null
            runCatching { maybeResolveBackendAlert() }
            if (!_currentUser.value.isOnline) {
                _currentUser.value = _currentUser.value.copy(isOnline = true)
            }
        } else {
            lastBackendOnline = false
            _backendOnline.value = false
        }
        return ok
    }

    /**
     * Pemulihan sesi ringan untuk foreground service (lokasi biller) yang mungkin
     * dibangunkan OS tanpa UI. Tidak memulai polling/realtime baru bila sesi sudah
     * lengkap; hanya memulihkan auth tersimpan + konteks operasional bila kosong.
     */
    suspend fun ensureBackgroundSession(): Result<Unit> {
        if (_currentUser.value.id.isNotBlank()) return Result.success(Unit)
        val restored = supabaseRepo.restoreSession()
        if (restored.isFailure || supabaseRepo.currentUser() == null) {
            return Result.failure(restored.exceptionOrNull()
                ?: IllegalStateException("Sesi Supabase tidak tersedia."))
        }
        return hydrateAuthenticatedContext()
    }

    private suspend fun seedPaidInquiryFromLocalPayments(): List<PaidInquiryEvent> {
        val userId = _currentUser.value.id.trim()
        val payments = runCatching { allPayments.first() }.getOrDefault(emptyList())
        return payments.asSequence()
            .filter { p -> userId.isBlank() || p.billerId.trim().equals(userId, ignoreCase = true) }
            .filter { p -> p.status.trim().equals("SUCCESS", ignoreCase = true) }
            .mapNotNull { p ->
                val millis = LunasTimeFormat.parseMillis(p.paymentDate) ?: return@mapNotNull null
                PaidInquiryEvent(
                    customerId = p.customerId.trim(),
                    displayId = p.customerId.trim(),
                    customerName = p.customerName.trim(),
                    amount = p.billAmount.coerceAtLeast(0L),
                    dateLabel = LunasTimeFormat.dateLabel(null, millis),
                    timeLabel = LunasTimeFormat.timeLabel(null, millis),
                    timestampMs = millis,
                    period = p.billPeriod.trim(),
                    fromRealtime = false
                )
            }
            .filter { it.customerId.isNotBlank() }
            .sortedByDescending { it.timestampMs }
            .take(6)
            .toList()
    }

    /**
     * Mengisi feed dari baris `billings` periode aktif yang sudah LUNAS (urut perubahan terakhir).
     * Nama pelanggan diambil dari cache Room; nominal memakai kolom RPTAG `amount` sehingga
     * kontrak saldo dashboard tetap utuh. Bila permintaan gagal (mis. offline), feed dibiarkan
     * kosong dan widget menampilkan keadaan apa adanya — tanpa angka karangan.
     */
    private suspend fun seedPaidInquiryFromServer() {
        if (supabaseRepo.currentUser() == null) return
        val period = _activeBillingPeriod.value.trim().ifBlank { currentBillingPeriod() }
        val rows = supabaseRepo.fetchRecentBillingRows(period, limit = 40).getOrNull() ?: return
        // Hanya ambil pelanggan yang benar-benar direferensikan 40 baris tadi. Sebelumnya
        // seluruh cache (1.280+ baris) dibaca setiap siklus inquiry hanya untuk memetakan nama.
        val referencedCustomerIds = rows
            .mapNotNull { it.customer_id?.trim()?.takeIf { id -> id.isNotBlank() } }
            .distinct()
        val byAnyId = if (referencedCustomerIds.isEmpty()) {
            emptyMap()
        } else {
            runCatching { customerDao.getCustomersByIdsOrServerIds(referencedCustomerIds) }
                .getOrDefault(emptyList())
                .flatMap { c ->
                    listOfNotNull(
                        c.id.takeIf { it.isNotBlank() },
                        c.serverId?.takeIf { it.isNotBlank() }
                    ).map { it to c }
                }
                .toMap()
        }
        val events = rows.asSequence()
            .filter { row -> row.status?.trim()?.equals("PAID", ignoreCase = true) == true }
            .mapNotNull { row ->
                val customerId = row.customer_id?.trim().orEmpty()
                if (customerId.isBlank()) return@mapNotNull null
                val millis = LunasTimeFormat.parseMillis(row.updated_at) ?: return@mapNotNull null
                val cached = byAnyId[customerId]
                PaidInquiryEvent(
                    customerId = customerId,
                    displayId = cached?.id.orEmpty(),
                    customerName = cached?.name.orEmpty(),
                    amount = row.amount,
                    dateLabel = LunasTimeFormat.dateLabel(null, millis),
                    timeLabel = LunasTimeFormat.timeLabel(null, millis),
                    timestampMs = millis,
                    billingId = row.id.orEmpty(),
                    period = row.period.orEmpty().ifBlank { period },
                    fromRealtime = false
                )
            }
            .sortedByDescending { it.timestampMs }
            .take(6)
            .toList()
        // Baris tanpa nama (cache Room belum hangat — umum pada sesi BILLER baru) dipetakan
        // SEKALI ke tabel `customers` supaya status LUNAS menampilkan NAMA PELANGGAN,
        // bukan UUID `billings.customer_id`.
        val unresolved = events.filter { it.customerName.isBlank() }.map { it.customerId }
        val identities = if (unresolved.isEmpty() || supabaseRepo.currentUser() == null) {
            emptyMap()
        } else {
            runCatching { supabaseRepo.fetchCustomersByIds(unresolved) }.getOrDefault(emptyMap())
        }
        val resolved = events.map { e ->
            val row = identities[e.customerId]
            val name = row?.nama?.trim().orEmpty()
            if (name.isEmpty()) {
                // Nama tetap kosong (bukan UUID): displayName memakai IDPEL bila ada.
                e.copy(displayId = e.displayId.ifBlank { row?.id_pelanggan?.trim().orEmpty() })
            } else {
                e.copy(customerName = name, displayId = e.displayId.ifBlank { row?.id_pelanggan?.trim().orEmpty() })
            }
        }
        // Digabungkan (bukan menimpa): hasil server lebih baru dari isi feed tetap masuk dan
        // memicu notifikasi bila segar; hasil yang sudah terlihat tidak dikirim ulang.
        mergePaidInquiryEvents(resolved)
    }

    /**
     * Menerapkan satu perubahan `billings.status` ke state yang sedang tampil. Baris yang cocok
     * diperbarui langsung di memori dan di cache Room supaya UI berubah tanpa refresh manual,
     * lalu satu rekonsiliasi angka periode dijadwalkan.
     */
    internal suspend fun applyBillingStatusUpdate(update: SupabaseRepository.BillingStatusUpdate) {
        val status = update.status?.trim()?.uppercase().orEmpty()
        if (status != "PAID" && status != "UNPAID") return

        // Pelunasan hari ini mencakup SEMUA periode; event periode lama tetap harus
        // menyegarkan ringkasan meskipun rekonsiliasi periode aktif di bawah diabaikan.
        // Sebelum periode aktif diketahui (mis. sesi belum termuat), refresh dashboard
        // berikutnya yang akan mengisi ringkasan.
        if (_activeBillingPeriod.value.isNotBlank()) {
            scheduleDailyCollectionRefresh()
        }

        // Setiap event kanonik adalah bukti channel hidup - dipakai indikator Realtime di UI.
        _lastRealtimeStatusUpdate.value =
            SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())

        // Perubahan periode lain bukan milik layar/periode aktif: jangan dicampur.
        val activePeriod = _activeBillingPeriod.value.trim()
        val updatePeriod = update.period?.trim().orEmpty()
        if (activePeriod.isNotBlank() && updatePeriod.isNotBlank() && updatePeriod != activePeriod) return

        val isPaid = status == "PAID"
        val customerId = update.customerId?.trim().orEmpty()

        // PRIORITAS STATUS (#5): LUNAS yang sudah TERVALIDASI tidak boleh ditimpa UNPAID
        // transien. Event UNPAID ditolak (status lokal dipertahankan) dan konflik dicatat;
        // kanal `pitu_inquiry_audit` juga tidak pernah menulis status tagihan, sehingga
        // error provider/timeout/HTTP 4xx/5xx tidak bisa membalikkan LUNAS.
        if (!isPaid && customerId.isNotEmpty() && isRecentlyValidatedPaid(customerId, update.period)) {
            _realtimeConflicts.value += 1
            android.util.Log.w(
                "BMAX-REALTIME",
                "REALTIME_ERROR konflik status: UNPAID diabaikan untuk $customerId " +
                    "(bukti LUNAS tervalidasi dalam ${paidValidationWindowMsForTest}ms); " +
                    "totalKonflik=${_realtimeConflicts.value}"
            )
            return
        }
        var pageRowsChanged = 0
        var cacheRowsChanged = 0
        var statusChangedLocally = false
        if (customerId.isNotEmpty()) {
            // Baca status SEBELUM update. Nilai balik UPDATE menghitung baris yang cocok, bukan
            // bukti status benar-benar berubah; tanpa pembanding ini event PAID berulang untuk
            // baris yang sudah lunas bisa mengurangi saldo dua kali.
            val cachedBefore = runCatching { customerDao.getCustomerById(customerId) }.getOrNull()
            val page = _invoicePage.value
            if (page.isNotEmpty()) {
                var changed = false
                val patched = page.map { row ->
                    val matches = row.serverId == customerId || row.id == customerId
                    if (matches && row.isPaid != isPaid) {
                        changed = true
                        row.copy(isPaid = isPaid)
                    } else row
                }
                if (changed) {
                    _invoicePage.value = patched
                    pageRowsChanged = 1
                }
            }
            // Cache lokal ikut diselaraskan agar daftar/kartu pelanggan juga berubah realtime.
            cacheRowsChanged = runCatching { customerDao.updatePaidStatusByCustomer(customerId, isPaid) }
                .getOrDefault(0)
            statusChangedLocally = pageRowsChanged > 0 ||
                (cachedBefore != null && cachedBefore.isPaid != isPaid)
        }
        val applied = pageRowsChanged > 0 || cacheRowsChanged > 0 || update.billingId.isNullOrBlank()
        if (applied) _realtimeStatusAppliedCount.value += 1

        // Optimistis: setelah status lokal benar-benar berubah, geser nominal KPI dengan
        // nominal RPTAG dari event. Target saldo (dan kartu performa) bergerak seketika tanpa
        // menunggu respons KPI server; rekonsiliasi 1,5 detik kemudian tetap menjadi sumber final.
        val statusAmount = update.amount?.takeIf { it > 0.0 }?.toLong() ?: 0L
        if (statusChangedLocally && statusAmount > 0L) {
            _dashboardStats.value = _dashboardStats.value.withBillingStatusDelta(isPaid, statusAmount)
        }

        // Hasil inquiry LUNAS: catat untuk widget "Aktivitas Terbaru" + kirim notifikasi push.
        // Syaratnya baris benar-benar milik scope sesi (pernah terlihat di halaman/cache) agar
        // notifikasi tidak pernah menyentuh pelanggan biller lain. Jalur ini TIDAK mengubah
        // data tagihan: hanya membaca status yang sudah berubah di server.
        if (isPaid) _inquiryRunPhase.value = InquiryRunPhase.PAID
        if (isPaid && customerId.isNotEmpty() && (pageRowsChanged > 0 || cacheRowsChanged > 0)) {
            val customer = runCatching { customerDao.getCustomerById(customerId) }.getOrNull()
            val pageRow = _invoicePage.value.firstOrNull { it.id == customerId || it.serverId == customerId }
            val amount = update.amount?.takeIf { it > 0.0 }?.toLong()
                ?: customer?.billAmount?.takeIf { it > 0L }
                ?: pageRow?.billAmount?.takeIf { it > 0L }
                ?: 0L
            recordPaidInquiry(
                customerId = customerId,
                customerName = customer?.name.orEmpty().ifBlank { pageRow?.name.orEmpty() },
                amount = amount,
                displayId = customer?.id.orEmpty().ifBlank { pageRow?.id.orEmpty() },
                // Id billing + periode adalah kunci feed yang sama dengan audit inquiry.
                billingId = update.billingId,
                period = updatePeriod
            )
        }

        // Jejak audit satu baris per event: waktu, status, identitas baris, dan berapa baris
        // state/cache yang benar-benar berubah. Tanpa token/kredensial di log.
        android.util.Log.i(
            "BMAX-RT-EVENT",
            "status=$status billingId=${update.billingId ?: "-"} customer=${customerId.ifBlank { "-" }} " +
                "period=${updatePeriod.ifBlank { "-" }} pageChanged=$pageRowsChanged " +
                "cacheChanged=$cacheRowsChanged applied=$applied totalApplied=${_realtimeStatusAppliedCount.value}"
        )
        scheduleBillingStatusReconciliation()
    }

    private fun scheduleBillingStatusReconciliation() {
        statusReconcileJob?.cancel()
        statusReconcileJob = repositoryScope.launch {
            // Beberapa perubahan beruntun (mis. inquiry batch) digabung menjadi satu perhitungan.
            delay(STATUS_RECONCILE_DEBOUNCE_MS)
            reconcilePeriodAggregates()
        }
    }

    /**
     * Debounce ringkasan pelunasan harian. Event Realtime bisa datang beruntun
     * (batch inquiry), sehingga satu query agregat per jendela jauh lebih murah
     * daripada satu query per baris.
     */
    private fun scheduleDailyCollectionRefresh() {
        dailyCollectionRefreshJob?.cancel()
        dailyCollectionRefreshJob = repositoryScope.launch {
            delay(STATUS_RECONCILE_DEBOUNCE_MS)
            loadDailyCollectionSummary(force = true)
        }
    }

    /**
     * Menghitung ulang angka periode yang bergantung pada status (KPI dashboard + ringkasan
     * invoice) langsung dari DATABASE, lalu memberi tahu layar agar memuat ulang data yang tampil.
     */
    private suspend fun reconcilePeriodAggregates() {
        if (_currentUser.value.id.isBlank()) return
        val period = _activeBillingPeriod.value.takeIf { it.isNotBlank() } ?: currentBillingPeriod()
        val billerId = scopedBillerId()
        val ulpId = if (billerId == null) scopedUlpId() else null
        supabaseRepo.fetchScopedPeriodKpi(period, billerId, ulpId).onSuccess { kpi ->
            // Jalur baris pada scope besar tidak membawa nominal; tanpa pengayaan yang sama dengan
            // refresh manual, setiap event Realtime akan menimpa total/paid/unpaid kembali ke 0.
            val enriched = enrichPeriodKpiAmounts(kpi, period, forceRefresh = false)
            _dashboardStats.value = _dashboardStats.value.withPeriodKpi(enriched)
            if (kpi.rbmBreakdown.isNotEmpty()) _rbmBreakdown.value = kpi.rbmBreakdown
        }
        val snapshot = invoiceFilterSnapshot
        if (snapshot != null && (_invoiceSummary.value.total > 0 || _invoicePage.value.isNotEmpty())) {
            supabaseRepo.fetchScopedBillingSummary(
                period = snapshot.period?.takeIf { it.isNotBlank() } ?: period,
                billerId = billerId,
                ulpId = ulpId,
                rbmCode = snapshot.rbmCode,
                category = snapshot.category,
                customerIds = snapshot.customerIds,
                query = snapshot.query
            ).onSuccess { summary ->
                _invoiceSummary.value = InvoiceSummary(
                    total = summary.total,
                    unpaid = summary.unpaid,
                    paid = summary.paid,
                    unpaidAmount = summary.unpaidAmount,
                    paidAmount = summary.paidAmount
                ).narrowedByStatus(snapshot.status)
            }
        }
        // Target saldo SUPERVISOR/ADMIN dihitung per petugas dari baris ranking. Setelah status
        // tagihan berubah (mis. LUNAS), baris itu harus dimuat ulang agar progres ikut bergerak;
        // untuk BILLER target memakai KPI scope di atas sehingga sudah live tanpa panggilan ini.
        if (_currentUser.value.role != UserRole.BILLER) {
            fetchBillerRanking()
        }
        // Tandai perbandingan periode kedaluwarsa; kartu dashboard akan membaca ulang saat
        // dibuka/di-refresh tanpa memindai dua periode pada SETIAP event Realtime.
        periodComparisonFetchedAtMs = 0L
        DataSyncManager.notifyBillingStatusChanged()
    }

    private val _lastRefreshTimestamp = MutableStateFlow("-")
    val lastRefreshTimestamp: StateFlow<String> = _lastRefreshTimestamp

    // Ranking Biller berbasis tagihan (section 4.5 dashboard). Sumbernya RPC
    // app_get_biller_ranking untuk periode berjalan (yyyyMM, dihitung saat runtime).
    private val _billerBillingRankings = MutableStateFlow<List<BillerBillingRanking>>(emptyList())
    val billerBillingRankings: StateFlow<List<BillerBillingRanking>> = _billerBillingRankings
    private val _billerBillingRankingLoading = MutableStateFlow(true)
    val billerBillingRankingLoading: StateFlow<Boolean> = _billerBillingRankingLoading
    private val _billerBillingRankingError = MutableStateFlow(false)
    val billerBillingRankingError: StateFlow<Boolean> = _billerBillingRankingError
    private val _billerBillingRankingPeriod = MutableStateFlow(currentBillingPeriod())
    val billerBillingRankingPeriod: StateFlow<String> = _billerBillingRankingPeriod

    /**
     * Peringkat akun login (biller) pada periode berjalan. Null = server belum menyediakan
     * angka peringkat (mis. fungsi phase_61 belum dijalankan) — UI lalu memakai tampilan
     * cadangan dan TIDAK menampilkan nomor peringkat yang bisa menyesatkan.
     */
    private val _myBillerRank = MutableStateFlow<MyBillerRank?>(null)
    val myBillerRank: StateFlow<MyBillerRank?> = _myBillerRank

    /**
     * Hasil pemeriksaan backend terakhir (panel diagnostik halaman Sync). Kosong = belum
     * dijalankan. Nilainya hanya ringkasan aman; pesan mentah server tidak pernah disimpan.
     */
    private val _backendDiagnostics = MutableStateFlow<List<BackendProbeResult>>(emptyList())
    val backendDiagnostics: StateFlow<List<BackendProbeResult>> = _backendDiagnostics

    /**
     * True selama pemeriksaan diagnostik berjalan. Selain mencegah dua pemeriksaan berjalan
     * bersamaan (pembukaan layar + tombol PERIKSA ULANG), nilai ini dipakai panel diagnostik
     * untuk menonaktifkan tombol dan menampilkan status "memeriksa" di layar.
     */
    private val _diagnosticsRunning = MutableStateFlow(false)
    val diagnosticsRunning: StateFlow<Boolean> = _diagnosticsRunning.asStateFlow()

    /**
     * Gangguan backend yang layak ditampilkan sebagai banner di dashboard (null = normal).
     * Diisi otomatis oleh watchdog saat dashboard terdeteksi offline, memakai hasil diagnostik
     * read-only yang sama dengan panel halaman Sync.
     */
    private val _backendIssue = MutableStateFlow<BackendIssue?>(null)
    val backendIssue: StateFlow<BackendIssue?> = _backendIssue

    /** Membatasi frekuensi diagnostik otomatis agar tidak menjadi polling baru. */
    @Volatile
    private var lastAutoDiagnosticsAtMs = 0L

    /** Membatasi percobaan pemulihan sesi otomatis (satu per menit) + penjaga tumpang tindih. */
    @Volatile
    private var lastSessionRecoveryAtMs = 0L
    @Volatile
    private var sessionRecoveryRunning = false

    /** Hasil satu probe sebelum diberi stempel waktu & durasi. */
    private data class ProbeOutcome(val ok: Boolean, val detail: String)

    /**
     * Memeriksa seluruh jalur data penting (read-only) dan mencatat waktu cek terakhirnya.
     *
     * Tujuannya: kegagalan hak akses di sisi server (mis. GRANT/baca view ranking hilang,
     * atau fungsi peringkat belum ada) langsung terlihat di halaman Sync — tanpa perlu
     * membuka log perangkat. Tidak ada DDL/penulisan data: setiap probe hanya MEMBACA baris
     * yang memang diizinkan RLS sesi aktif, dan hanya menyimpan ringkasan (jumlah baris/status).
     */
    suspend fun runBackendDiagnostics(periodOverride: String = "") {
        if (_diagnosticsRunning.value) return
        _diagnosticsRunning.value = true
        try {
            // Periode eksplisit (mis. dari ketukan notifikasi gangguan) menang; kosong berarti
            // pakai periode aktif internal, dan bila itu pun kosong pakai periode berjalan.
            val period = periodOverride.trim().ifBlank {
                _activeBillingPeriod.value.trim().ifBlank { currentBillingPeriod() }
            }
            android.util.Log.i(
                "BMAX-DIAG",
                "diagnostik periode=$period${if (periodOverride.isNotBlank()) " (dari notifikasi)" else ""}"
            )
            val billerId = scopedBillerId()
            val ulpId = if (billerId == null) scopedUlpId() else null
            // Sesi SDK bisa kosong SESAAT (mis. layanan foreground berjalan setelah proses
            // dipulihkan OS) walau konteks operasional masih terisi. Sebelum menyimpulkan ada
            // gangguan, sesi dicoba dipulihkan dari penyimpanan — tanpa langkah ini seluruh probe
            // langsung gagal "Sesi belum aktif" dan backend yang sehat dilaporkan mati.
            var hasSession = supabaseRepo.currentUser() != null
            if (!hasSession) {
                runCatching { supabaseRepo.restoreSession() }
                hasSession = supabaseRepo.currentUser() != null
                android.util.Log.i("BMAX-DIAG", "sesi dipulihkan sebelum diagnostik ok=$hasSession")
            }
            val role = _currentUser.value.role
            val results = mutableListOf<BackendProbeResult>()

            // 1) KPI periode (dipakai seluruh kartu dashboard). Label menyebut periode eksplisit
            //    bila pemeriksaan diminta untuk periode tertentu (mis. dari notifikasi), supaya
            //    angka "0 baris" tidak disalahartikan sebagai periode berjalan yang kosong.
            results += probe(
                "kpi_periode",
                if (periodOverride.isNotBlank()) "KPI periode $period" else "KPI periode aktif"
            ) {
                if (!hasSession) return@probe ProbeOutcome(false, BackendDiagnosticSummary.SESSION_MISSING_DETAIL)
                val result = supabaseRepo.fetchScopedPeriodKpi(period, billerId, ulpId)
                val kpi = result.getOrNull()
                ProbeOutcome(
                    ok = result.isSuccess,
                    detail = if (kpi == null) "Tidak ada respons" else
                        "${kpi.billingCount} baris • ${kpi.paidCount} lunas • ${kpi.unpaidCount} belum"
                )
            }

            // 2) Ranking biller (RPC app_get_biller_ranking — sumber leaderboard).
            results += probe("ranking_biller", "Ranking biller (RPC)", critical = false) {
                if (!hasSession) return@probe ProbeOutcome(false, BackendDiagnosticSummary.SESSION_MISSING_DETAIL)
                val result = supabaseRepo.fetchOperationalRankings(scope = "WILAYAH", period = period)
                val rows = result.getOrNull().orEmpty()
                ProbeOutcome(
                    ok = result.isSuccess,
                    detail = if (result.isSuccess) "${rows.size} biller pada periode $period"
                    else "Gagal di server — cek GRANT view/fungsi ranking"
                )
            }

            // 3) Peringkat akun sendiri (RPC app_get_my_biller_rank; hanya untuk biller).
            results += probe("peringkat_saya", "Peringkat saya", critical = false) {
                if (!hasSession) return@probe ProbeOutcome(false, BackendDiagnosticSummary.SESSION_MISSING_DETAIL)
                if (role != UserRole.BILLER) return@probe ProbeOutcome(true, "Tidak dipakai untuk role ini")
                val result = supabaseRepo.fetchMyBillerRank(period)
                if (result.isFailure) {
                    ProbeOutcome(false, "Fungsi peringkat belum tersedia di server")
                } else {
                    val row = result.getOrNull()
                    ProbeOutcome(
                        ok = true,
                        detail = if (row == null) "Belum ada baris untuk periode $period"
                        else "Peringkat ${row.rank} dari ${row.total_billers} biller"
                    )
                }
            }

            // 4) Riwayat status terbaru (sumber widget Aktivitas Terbaru).
            results += probe("riwayat_status", "Riwayat status terbaru") {
                if (!hasSession) return@probe ProbeOutcome(false, BackendDiagnosticSummary.SESSION_MISSING_DETAIL)
                val result = supabaseRepo.fetchRecentBillingRows(period, limit = 5)
                val rows = result.getOrNull().orEmpty()
                ProbeOutcome(
                    ok = result.isSuccess,
                    detail = if (result.isSuccess) "${rows.size} baris terbaca" else "Tidak dapat dibaca"
                )
            }

            // 5) Ping backend (dipakai watchdog keep-online).
            val pingOk = probe(BackendDiagnosticSummary.PING_KEY, "Ping backend") {
                if (!hasSession) return@probe ProbeOutcome(false, BackendDiagnosticSummary.SESSION_MISSING_DETAIL)
                if (supabaseRepo.pingBackend()) ProbeOutcome(true, "Terhubung")
                else ProbeOutcome(false, "Tidak ada respons dari server")
            }
            results += pingOk
            // Bukti komunikasi nyata: status online dashboard ikut diselaraskan.
            if (hasSession) {
                _backendOnline.value = pingOk.ok
                // Ping REST sehat tetapi kanal Realtime tidak pernah tersambung: indikasi job
                // subscribe menggantung (socket mati senyap tanpa exception). Bangunkan sekarang
                // supaya baris "Kanal Realtime status tagihan" pulih pada pemeriksaan berikut.
                if (pingOk.ok && !_realtimeStatusConnected.value) {
                    kickRealtimeIfStalled()
                }
                if (pingOk.ok && !_currentUser.value.isOnline) {
                    _currentUser.value = _currentUser.value.copy(isOnline = true)
                }
            }

            _backendDiagnostics.value = results
            // Banner dashboard disusun dari hasil yang sama: hanya jalur WAJIB (atau ping backend
            // yang gagal) yang memunculkan banner, jalur opsional cukup tampil di panel Sync.
            val issue = BackendDiagnosticSummary.issueFrom(
                results = results,
                offline = !isNetworkOnline(),
                checkedAtMillis = System.currentTimeMillis()
            )
            _backendIssue.value = issue
            maybeNotifyBackendAlert(issue, period)
            android.util.Log.i(
                "BMAX-DIAG",
                "diagnostik selesai: " + results.joinToString(", ") { "${it.key}=${if (it.ok) "ok" else "gagal"}" } +
                    " issue=${_backendIssue.value?.title ?: "-"}"
            )
        } finally {
            _diagnosticsRunning.value = false
        }
    }

    /** Menjalankan satu probe sambil mengukur durasi; exception hanya dicatat jenisnya. */
    private suspend fun probe(
        key: String,
        label: String,
        critical: Boolean = true,
        block: suspend () -> ProbeOutcome
    ): BackendProbeResult {
        val started = System.currentTimeMillis()
        val outcome = try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ProbeOutcome(false, "Gagal: ${e.javaClass.simpleName}")
        }
        val finished = System.currentTimeMillis()
        return BackendProbeResult(
            key = key,
            label = label,
            detail = outcome.detail,
            ok = outcome.ok,
            checkedAtMillis = finished,
            durationMs = finished - started,
            critical = critical
        )
    }

    /**
     * Notifikasi lokal gangguan backend: keputusan oleh BackendAlertPolicy (hanya transisi,
     * anti-spam), penerbitannya oleh BackendAlertNotifier. Aman dipanggil dari watchdog &
     * diagnostik; kegagalan izin tidak pernah mengganggu jalur data.
     */
    /** Periode aktif untuk dilampirkan ke notifikasi; fallback periode berjalan (yyyyMM). */
    private fun activeBillingPeriodHint(): String {
        val active = _activeBillingPeriod.value.trim()
        return active.ifBlank { currentBillingPeriod() }
    }

    private fun maybeNotifyBackendAlert(issue: BackendIssue?, period: String) {
        // Kegagalan di latar belakang tanpa pengecualian baterai / saat perangkat tertidur tidak
        // serta-merta dijadikan notifikasi "backend terputus" (lihat BackgroundReliability).
        val decision = BackendAlertPolicy.decide(
            alert = issue,
            suppressNotify = BackgroundReliability.shouldSuppressOutageAlert(context)
        )
        when (decision) {
            is BackendAlertDecision.Notify -> {
                val sent = BackendAlertNotifier.notifyFailure(
                    context,
                    decision.title,
                    issue?.fieldsFailed.orEmpty(),
                    decision.body,
                    period
                )
                android.util.Log.i(
                    "BMAX-DIAG",
                    "notifikasi gangguan backend terkirim=$sent title=${decision.title} " +
                        "kegagalan_berurutan=${BackendAlertPolicy.failureStreak()} periode=$period"
                )
            }
            is BackendAlertDecision.Resolve -> {
                BackendAlertNotifier.clear(context)
                android.util.Log.i("BMAX-DIAG", "notifikasi gangguan backend dicabut (pulih)")
            }
            BackendAlertDecision.Silent -> Unit
        }
    }

    /** Pulih tanpa hasil diagnostik baru (mis. ping backend ok): cabut notifikasi bila ada. */
    private fun maybeResolveBackendAlert() {
        if (BackendAlertPolicy.decide(null) is BackendAlertDecision.Resolve) {
            BackendAlertNotifier.clear(context)
            android.util.Log.i("BMAX-DIAG", "notifikasi gangguan backend dicabut (pulih)")
        }
    }

    /**
     * Diagnostik otomatis saat watchdog menemukan backend tidak merespons. Dibatasi satu kali
     * per [AUTO_DIAGNOSTICS_MIN_INTERVAL_MS] supaya tidak menjadi polling baru, dan hasilnya
     * dipakai menyusun banner penyebab di dashboard.
     */
    private fun maybeRunAutoDiagnostics() {
        if (_diagnosticsRunning.value) return
        // Perangkat tertidur / aplikasi di latar belakang tanpa pengecualian baterai: jangan
        // membangunkan radio untuk diagnostik — hasilnya pun tidak bisa disimpulkan sebagai
        // gangguan backend. Diagnosis tetap tersedia manual dari halaman Sinkronisasi Data.
        if (BackgroundReliability.shouldSuppressOutageAlert(context)) return
        val now = System.currentTimeMillis()
        if (now - lastAutoDiagnosticsAtMs < AUTO_DIAGNOSTICS_MIN_INTERVAL_MS) return
        lastAutoDiagnosticsAtMs = now
        repositoryScope.launch {
            android.util.Log.i("BMAX-DIAG", "diagnostik otomatis dipicu (dashboard offline)")
            runBackendDiagnostics()
        }
    }

    /**
     * Flow of assigned field tasks derived from customers and visit status
     */
    val assignedTasks: Flow<List<AssignedFieldTask>> = scopedCustomers.map { customers ->
        customers.map { customer ->
            val category = when (customer.category.uppercase(Locale.getDefault())) {
                "KOREKTIF" -> "Korektif (P2TL/Tunggakan)"
                "IRISAN" -> "Irisan"
                "PREVENTIF" -> "Preventif (Cater)"
                else -> "Preventif (Cater)"
            }
            val priority = when {
                customer.penaltyAmount > 0 -> "TINGGI"
                customer.billAmount > 300000L -> "SEDANG"
                else -> "NORMAL"
            }
            val status = if (customer.isPaid) "SELESAI" else "BELUM_DIKUNJUNGI"
            AssignedFieldTask(
                taskId = "TSK-${customer.id.takeLast(6)}",
                customerId = customer.id,
                customerName = customer.name,
                address = customer.address,
                tariff = customer.tariff,
                power = customer.power,
                meterNumber = customer.meterNumber,
                // Nominal tagihan tugas lapangan = TOTAL TAGIHAN customer-facing (rptag+admin+denda).
                billAmount = customer.totalTagihan,
                billPeriod = customer.billPeriod,
                category = category,
                status = status,
                priority = priority,
                latitude = customer.latitude ?: 0.0,
                longitude = customer.longitude ?: 0.0
            )
        }
    }

    /**
     * Pencarian pelanggan di server dengan medan multi-filter (ID pelanggan, nama, alamat, kode
     * RBM, tarif/daya, gardu, tiang — lihat [com.example.util.CustomerSearchFilter]).
     *
     * [scoped] = true membatasi hasil ke biller/ULP yang login; `false` (pencarian global) melepas
     * scope sehingga pelanggan SEMUA biller bisa ditemukan — inilah jalur yang dipakai kotak
     * pencarian di menu Info Pelanggan, dan RLS sesi tetap berlaku di server.
     *
     * Halaman pertama saja (master data bisa 145k+ baris) dan hasilnya ikut di-cache agar layar
     * detail tetap bisa dibuka tanpa jaringan.
     */
    suspend fun searchCustomers(
        query: String,
        category: String? = null,
        limit: Int = 50,
        offset: Int = 0,
        rbmCode: String? = null,
        scoped: Boolean = true
    ): Result<List<CustomerEntity>> =
        searchCustomersPage(query, limit, offset, rbmCode, scoped).map { page ->
            // Filter kategori tetap dipertahankan untuk pemanggil lama; halaman baru tidak
            // memotong hasil lebih dulu agar offset server tetap konsisten.
            page.items.filter { category.isNullOrBlank() || it.category.equals(category, ignoreCase = true) }
        }

    /**
     * Satu halaman pencarian pelanggan dari server + TOTAL hasil query.
     *
     * Offset selalu dikirim ke database dan [CustomerPage.total] berasal dari `count=exact`.
     * Pemanggil dapat mengambil halaman berikutnya sampai seluruh hasil habis — tidak ada lagi
     * batas 500 baris yang membuat filter kategori/status berhenti di tengah jalan.
     */
    suspend fun searchCustomersPage(
        query: String,
        limit: Int = 200,
        offset: Int = 0,
        rbmCode: String? = null,
        scoped: Boolean = true
    ): Result<CustomerPage> {
        val currentPeriod = activeBillingPeriod.value.takeIf { it.isNotBlank() } ?: currentBillingPeriod()
        // Pencarian GLOBAL (scoped=false) dijalankan lewat RPC SECURITY DEFINER
        // `search_global_customers` (phase_68): SELECT langsung ke `customers` dibatasi ke biller
        // yang login, jadi hanya fungsi database ini yang bisa menemukan pelanggan biller lain.
        // PENCARIAN GLOBAL DINONAKTIFKAN (GlobalSearchScope.GLOBAL_SEARCH_ENABLED = false) karena
        // membebani database — permintaan apapun kini dipaksa ter-scope ke biller yang login.
        val effectivelyScoped = scoped || !GlobalSearchScope.GLOBAL_SEARCH_ENABLED
        if (!effectivelyScoped) {
            val rpcRows = supabaseRepo.searchGlobalCustomers(query, limit, offset).getOrNull()
            val rpcEntities = GlobalSearchScope.choose(rpcRows?.map { it.toLocalEntity() }, emptyList())
            if (rpcEntities.isNotEmpty()) {
                // JANGAN menimpa baris cache yang sudah ada. RPC global tidak membawa `no_meter`
                // dan `bill_period` bisa kosong/lama; REPLACE pernah menghapus nomor meter dan
                // membuat pelanggan keluar dari scope periode. Baris lama ditampilkan apa adanya,
                // hanya pelanggan yang belum ada di cache yang disimpan agar detail bisa dibuka.
                val existing = customerDao.getCustomersByIds(rpcEntities.map { it.id })
                    .associateBy { it.id }
                val display = rpcEntities.map { entity ->
                    existing[entity.id] ?: entity.copy(
                        billPeriod = entity.billPeriod.ifBlank { currentPeriod }
                    )
                }
                val missing = display.filter { it.id !in existing }
                if (missing.isNotEmpty()) customerDao.insertAll(missing)
                return Result.success(CustomerPage(display, display.size.toLong()))
            }
        }
        // Jalur cadangan: select langsung (otomatis ter-scope oleh database).
        val effectiveBiller = if (effectivelyScoped) scopedBillerId() else null
        val effectiveUlp = if (effectivelyScoped) scopedUlpId() else null
        return supabaseRepo.fetchScopedCustomerPage(
            period = currentPeriod,
            billerId = effectiveBiller,
            ulpId = effectiveUlp,
            rbmCode = rbmCode,
            query = query,
            limit = limit,
            offset = offset
        ).map { page ->
            var entities = page.items
                .map { it.toLocalEntity() }
            if (entities.isNotEmpty()) {
                // Preservasi foto rumah: insert pakai REPLACE sehingga baris lama bisa hilang
                // jalur fotonya; tautkan kembali sebelum menyimpan.
                val photoByCustomer = runCatching { customerDao.getCustomersWithHousePhoto() }
                    .getOrDefault(emptyList())
                    .associate { it.id to it.housePhotoPath }
                if (photoByCustomer.isNotEmpty()) {
                    entities = entities.map { e ->
                        val kept = photoByCustomer[e.id]
                        if (kept != null && e.housePhotoPath == null) e.copy(housePhotoPath = kept) else e
                    }
                }
                customerDao.insertAll(entities)
            }
            CustomerPage(entities, page.total)
        }
    }

    /**
     * Ringkasan live Info Pelanggan untuk periode + scope user aktif. Dua hitungan server
     * dijalankan paralel: jumlah pelanggan master dan jumlah tagihan (total/PAID). Angka
     * UNPAID dihitung dari selisihnya, sama seperti [SupabaseRepository.fetchScopedBillingCounts]
     * dan KPI dashboard — bukan dari cache Room yang bisa memuat pelanggan tanpa tagihan.
     */
    suspend fun loadCustomerListSummary(): Result<CustomerListSummary> {
        val period = _activeBillingPeriod.value.takeIf { it.isNotBlank() } ?: currentBillingPeriod()
        val billerId = scopedBillerId()
        val ulpId = if (billerId == null) scopedUlpId() else null
        return try {
            coroutineScope {
                val customerTotal = async { supabaseRepo.fetchScopedCustomerCount(billerId, ulpId) }
                val billingCounts = async { supabaseRepo.fetchScopedBillingCounts(period, billerId, ulpId) }
                val customerResult = customerTotal.await()
                val billingResult = billingCounts.await()
                val customer = customerResult.getOrNull()
                val billing = billingResult.getOrNull()
                if (customer != null && billing != null) {
                    Result.success(
                        CustomerListSummary(
                            customerTotal = customer,
                            billingTotal = billing.total,
                            paid = billing.paid
                        )
                    )
                } else {
                    Result.failure(
                        customerResult.exceptionOrNull()
                            ?: billingResult.exceptionOrNull()
                            ?: IllegalStateException("Ringkasan pelanggan tidak tersedia")
                    )
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Halaman pelanggan untuk filter kategori/status pelunasan. Sumbernya tabel `billings`, bukan
     * cache pelanggan, sehingga filter dan TOTAL dijalankan di server dan tidak berhenti pada
     * halaman pertama 500 baris.
     *
     * @param period periode eksplisit (mis. bulan sebelumnya dari chip periode). Null = periode
     *               aktif. Baris periode non-aktif TIDAK ditulis ke cache Room supaya cache
     *               periode aktif tidak tertimpa data bulan lain.
     */
    suspend fun loadCustomerFilterPage(
        category: String? = null,
        paymentStatus: String? = null,
        limit: Int = 200,
        offset: Int = 0,
        query: String = "",
        customerIds: List<String>? = null,
        period: String? = null
    ): Result<CustomerFilterPage> {
        val activePeriod = _activeBillingPeriod.value.takeIf { it.isNotBlank() } ?: currentBillingPeriod()
        val targetPeriod = period?.trim()?.takeIf { it.isNotBlank() } ?: activePeriod
        val billerId = scopedBillerId()
        val ulpId = if (billerId == null) scopedUlpId() else null
        val status = when (paymentStatus?.trim()) {
            "Lunas" -> "PAID"
            "Belum Lunas" -> "UNPAID"
            else -> null
        }
        val categoryFilter = category?.takeUnless { it == "Semua" }
        // Langkah PDIL aktif tetapi belum ada pelanggan berlangkah: hasil yang benar adalah
        // kosong. Jangan mengirim `in.()` kosong ke PostgREST.
        if (customerIds != null && customerIds.isEmpty()) {
            return Result.success(CustomerFilterPage())
        }
        // Count Lunas/Belum Lunas hanya diperlukan saat status TIDAK dikunci. Untuk
        // "Lunas"/"Belum Lunas", page.total sudah merupakan count status tersebut;
        // dua query count tambahan hanya membebani database tanpa dipakai.
        // Saat status tidak dikunci, count dijalankan PARALEL dengan halaman billing agar
        // tidak menunggu satu round-trip tambahan setelah daftar selesai dimuat.
        val countsNeeded = offset == 0 && status == null
        val (initialResult, counts) = coroutineScope {
            val pageDeferred = async {
                supabaseRepo.fetchScopedBillingPage(
                    period = targetPeriod,
                    billerId = billerId,
                    ulpId = ulpId,
                    category = categoryFilter,
                    status = status,
                    customerIds = customerIds,
                    limit = limit,
                    offset = offset,
                    query = query
                )
            }
            val countsDeferred = if (countsNeeded) async {
                supabaseRepo.fetchScopedBillingCounts(
                    period = targetPeriod,
                    billerId = billerId,
                    ulpId = ulpId,
                    category = categoryFilter,
                    query = query,
                    customerIds = customerIds
                ).getOrNull()
            } else null
            pageDeferred.await() to countsDeferred?.await()
        }
        if (initialResult.isFailure) {
            return Result.failure(initialResult.exceptionOrNull() ?: IllegalStateException("Gagal memuat pelanggan"))
        }
        val page = initialResult.getOrThrow()
        // Filter kategori/status mengikuti baris `billings` periode yang sedang dipilih
        // apa adanya (kategori IRISAN = kolom category baris periode itu; LUNAS = PAID).
        // Tidak ada fallback/carry antar periode agar hasil selalu sama dengan database.
        val entities = page.items.map { it.toLocalEntity() }
        // Cache Room TIDAK boleh ditimpa baris periode lain: daftar operasional periode
        // aktif bergantung pada baris periode aktif yang sudah tersimpan.
        if (entities.isNotEmpty() && targetPeriod == activePeriod) {
            customerDao.insertAll(entities)
        }
        val paid = when (status) {
            "PAID" -> page.total
            "UNPAID" -> 0L
            else -> counts?.paid ?: -1L
        }
        val unpaid = when (status) {
            "PAID" -> 0L
            "UNPAID" -> page.total
            else -> if (counts != null) (page.total - counts.paid).coerceAtLeast(0L) else -1L
        }
        return Result.success(
            CustomerFilterPage(
                items = entities,
                total = page.total,
                paid = paid,
                unpaid = unpaid,
                rawCount = page.rawCount,
                resolvedPeriod = entities.firstOrNull()?.billPeriod
                    ?.split(',')?.lastOrNull()?.trim().orEmpty()
            )
        )
    }

    private fun DailyCollectionSummaryDto.toDomain(activePeriod: String) =
        DailyCollectionSummary(
            activePeriod = activePeriod,
            paidAmount = paidAmount.toRupiahLong(),
            paidCount = paidCount.coerceAtLeast(0L),
            paidCustomers = paidCustomers.coerceAtLeast(0L),
            currentPeriodAmount = currentPeriodAmount.toRupiahLong(),
            currentPeriodCount = currentPeriodCount.coerceAtLeast(0L),
            oldPeriodAmount = oldPeriodAmount.toRupiahLong(),
            oldPeriodCount = oldPeriodCount.coerceAtLeast(0L),
            twoMonthAmount = twoMonthAmount.toRupiahLong(),
            twoMonthCount = twoMonthCount.coerceAtLeast(0L),
            threeMonthAmount = threeMonthAmount.toRupiahLong(),
            threeMonthCount = threeMonthCount.coerceAtLeast(0L),
            fourMonthAmount = fourMonthAmount.toRupiahLong(),
            fourMonthCount = fourMonthCount.coerceAtLeast(0L),
            irisanAmount = irisanAmount.toRupiahLong(),
            irisanCount = irisanCount.coerceAtLeast(0L)
        )

    private fun Double.toRupiahLong(): Long =
        if (isFinite()) coerceAtLeast(0.0).roundToLong() else 0L

    /**
     * Memuat ringkasan pelunasan hari ini lintas periode. TTL 30 detik mencegah
     * panggilan berulang saat dashboard dibuka/refresh beruntun; `force=true`
     * dipakai pull-to-refresh dan setelah event Realtime billing.
     */
    suspend fun loadDailyCollectionSummary(
        force: Boolean = false
    ): Result<DailyCollectionSummary> {
        val period = _activeBillingPeriod.value.takeIf { it.isNotBlank() }
            ?: currentBillingPeriod()
        val cached = _dailyCollectionSummary.value
        if (!force && cached.activePeriod == period &&
            System.currentTimeMillis() - dailyCollectionFetchedAtMs < 30_000L
        ) {
            return Result.success(cached)
        }

        _dailyCollectionLoading.value = true
        _dailyCollectionError.value = false
        val result = try {
            supabaseRepo.fetchDailyCollectionSummary(period)
        } finally {
            _dailyCollectionLoading.value = false
        }
        return result.mapCatching { dto ->
            val summary = dto.toDomain(period)
            _dailyCollectionSummary.value = summary
            dailyCollectionFetchedAtMs = System.currentTimeMillis()
            summary
        }.onFailure {
            _dailyCollectionError.value = true
        }
    }

    /**
     * Rangkuman perbandingan tagihan periode aktif vs periode tepat sebelumnya.
     * Dipakai kartu dashboard; TTL 5 menit supaya refresh berkala tidak memindai dua
     * periode setiap kali. `force=true` dipakai pull-to-refresh/manual.
     */
    suspend fun loadPeriodComparisonSummary(force: Boolean = false): Result<BillingComparisonSummary> {
        val period = _activeBillingPeriod.value.takeIf { it.isNotBlank() }
            ?: currentBillingPeriod()
        val previous = com.example.util.BillingPeriod.previous(period)
            ?: return Result.failure(IllegalArgumentException("Periode $period tidak valid"))
        val cached = _periodComparisonSummary.value
        if (!force && cached != null && cached.period == period &&
            System.currentTimeMillis() - periodComparisonFetchedAtMs < 300_000L
        ) {
            return Result.success(cached)
        }
        _periodComparisonLoading.value = true
        _periodComparisonError.value = false
        val result = supabaseRepo.fetchBillingPeriodComparison(
            period = period,
            previous = previous,
            query = "",
            limit = 1,
            offset = 0
        )
        _periodComparisonLoading.value = false
        return result.mapCatching { dto ->
            val summary = dto.toSummary(period, previous)
            _periodComparisonSummary.value = summary
            periodComparisonFetchedAtMs = System.currentTimeMillis()
            summary
        }.onFailure { _periodComparisonError.value = true }
    }

    /**
     * Perbandingan SATU pelanggan untuk blok detail. Memakai cache hasil halaman bila ada;
     * bila belum, RPC dipanggil dengan kata kunci IDPEL sehingga hanya satu baris dibaca.
     */
    suspend fun loadCustomerComparison(customer: CustomerEntity): BillingComparisonItem? {
        val period = _activeBillingPeriod.value.takeIf { it.isNotBlank() } ?: currentBillingPeriod()
        if (comparisonMapPeriod != period) {
            _customerComparisons.value = emptyMap()
            comparisonMapPeriod = period
        }
        _customerComparisons.value[customer.id]?.let { return it }
        val result = supabaseRepo.fetchBillingPeriodComparison(
            period = period,
            previous = null,
            query = customer.id,
            limit = 5,
            offset = 0
        ).getOrNull() ?: return null
        val item = result.items.firstOrNull { it.id_pelanggan.trim() == customer.id }?.toComparisonItem()
            ?: result.items.firstOrNull()?.toComparisonItem()
            ?: return null
        _customerComparisons.value = _customerComparisons.value +
            (item.idpel to item) + (item.customerId to item)
        return item
    }

    /**
     * Memuat indikator NAIK/TURUN untuk kartu pelanggan pada halaman yang sedang tampil.
     * Hanya IDPEL yang terlihat yang dikirim (maks. 500 per panggilan), sehingga tidak
     * menarik seluruh perbandingan. Peta dibersihkan saat periode berubah agar indikator
     * tidak mencampur periode lama.
     */
    suspend fun loadComparisonForCustomers(
        customers: List<CustomerEntity>,
        period: String? = null
    ): Result<Int> {
        val targetPeriod = period?.trim()?.takeIf { it.isNotBlank() }
            ?: _activeBillingPeriod.value.takeIf { it.isNotBlank() }
            ?: currentBillingPeriod()
        val previous = com.example.util.BillingPeriod.previous(targetPeriod)
            ?: return Result.success(0)
        if (comparisonMapPeriod != targetPeriod) {
            _customerComparisons.value = emptyMap()
            comparisonMapPeriod = targetPeriod
        }
        val idpels = customers.map { it.id.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(500)
        if (idpels.isEmpty()) return Result.success(0)
        var loaded = 0
        for (chunk in idpels.chunked(200)) {
            val rows = supabaseRepo.fetchBillingComparisonLookup(
                period = targetPeriod,
                previous = previous,
                idpels = chunk
            ).getOrElse { return Result.failure(it) }
            val mapped = rows.map { it.toComparisonItem() }
            _customerComparisons.value = _customerComparisons.value +
                mapped.flatMap { item ->
                    listOfNotNull(
                        item.idpel.takeIf { it.isNotBlank() }?.let { it to item },
                        item.customerId.takeIf { it.isNotBlank() }?.let { it to item }
                    )
                }
            loaded += mapped.size
        }
        return Result.success(loaded)
    }

    private fun BillingPeriodComparisonDto.toSummary(
        fallbackPeriod: String,
        fallbackPrevious: String
    ): BillingComparisonSummary = BillingComparisonSummary(
        period = period.ifBlank { fallbackPeriod },
        previousPeriod = previous_period.ifBlank { fallbackPrevious },
        comparedCustomers = summary.compared_customers,
        matchedCustomers = summary.matched_customers,
        previousCustomers = summary.previous_customers,
        currentCustomers = summary.current_customers,
        previousTotal = summary.previous_total.toLong(),
        currentTotal = summary.current_total.toLong(),
        deltaAmount = summary.delta_amount.toLong(),
        deltaPercent = summary.delta_pct,
        upCustomers = summary.up_customers,
        downCustomers = summary.down_customers,
        sameCustomers = summary.same_customers,
        unavailableCustomers = summary.unavailable_customers,
        newCustomers = summary.new_customers,
        missingCustomers = summary.missing_customers,
        upAmount = summary.up_amount.toLong(),
        downAmount = summary.down_amount.toLong()
    )

    private fun BillingPeriodComparisonItemDto.toComparisonItem() =
        BillingComparisonItem(
            customerId = customer_id,
            idpel = id_pelanggan.trim(),
            name = nama,
            rbm = rbm_code?.takeIf { it.isNotBlank() },
            billerId = biller_id?.takeIf { it.isNotBlank() },
            previousAmount = prev_amount?.toLong(),
            previousStatus = prev_status,
            previousCategory = prev_category,
            currentAmount = cur_amount?.toLong(),
            currentStatus = cur_status,
            currentCategory = cur_category,
            deltaAmount = delta_amount?.toLong(),
            deltaPercent = delta_pct,
            changeType = change_type.ifBlank { if (matched) "SAME" else "UNAVAILABLE" }
        )


    /** Pulls only one page into Room; callers can continue with the next offset. */
    suspend fun syncCustomerPage(limit: Int = 200, offset: Int = 0, billerId: String? = null, period: String? = null): Result<Int> {
        val effectiveBiller = billerId ?: scopedBillerId()
        val effectivePeriod = period?.takeIf { it.isNotBlank() }
            ?: activeBillingPeriod.value.takeIf { it.isNotBlank() }
            ?: currentBillingPeriod()
        return supabaseRepo.fetchScopedCustomerPage(
            period = effectivePeriod,
            billerId = effectiveBiller,
            ulpId = if (effectiveBiller == null) scopedUlpId() else null,
            limit = limit,
            offset = offset
        ).map { page ->
            if (page.items.isNotEmpty()) customerDao.insertAll(page.items.map { it.toLocalEntity() })
            _operationalCustomerTotal.value = page.total
            page.items.size
        }
    }

    suspend fun warmCustomerCache(maxPages: Int = 50, pageSize: Int = 100, clearOld: Boolean = false): Result<Int> {
        val currentBiller = scopedBillerId()
        if (clearOld && currentBiller != null) {
            customerDao.deleteByBillerId(currentBiller)
        }
        // Jalur cepat: halaman pertama sinkron, sisanya sweep di latar belakang (lihat
        // loadOperationalCustomers). clearOld hanya menghapus cache biller yang sedang login,
        // sehingga halaman pertama yang baru masuk tidak mungkin terhapus oleh sweep lama.
        return loadOperationalCustomers(maxPages = maxPages, pageSize = pageSize).map { it.toInt() }
    }

    /**
     * Scope korutin untuk pekerjaan latar belakang repository (sweep cache), dipisah dari scope
     * pemanggil agar refresh tidak menunggu seluruh daftar selesai ditarik.
     */
    private val repositoryScope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    /** Generasi sweep cache pelanggan; dinaikkan setiap sweep baru supaya sweep lama berhenti. */
    private val _customerSweepGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    @Volatile
    private var customerBackgroundSweep: kotlinx.coroutines.Job? = null

    /** Sweep penuh tidak perlu diulang lebih cepat dari ini (master pelanggan jarang berubah). */
    private val customerSweepThrottleMs = 5 * 60_000L

    @Volatile
    private var lastCustomerSweepCompletedAt: Long = 0L

    /**
     * Memuat daftar pelanggan operasional langsung dari database (scope biller/ULP + periode aktif)
     * lalu menyimpannya ke cache lokal agar seluruh layar yang membaca cache tetap konsisten.
     *
     * Strategi agar daftar tampil segera: HANYA halaman pertama yang diambil secara sinkron — pemanggil
     * dibebaskan begitu 100 baris pertama masuk cache. Halaman-halaman berikutnya ditarik satu loop
     * latar belakang ([repositoryScope]) sehingga UI tidak menunggu seluruh daftar terisi bertahap.
     * TOTAL pelanggan TETAP dari `count=exact` database pada halaman pertama, bukan jumlah baris yang
     * sudah terbaca.
     */
    suspend fun loadOperationalCustomers(
        maxPages: Int = 60,
        pageSize: Int = 100,
        forceBackgroundSweep: Boolean = false
    ): Result<Long> {
        // Mode Offline (Pengaturan, blank spot sinyal): jangan memukul jaringan; seluruh layar
        // pelanggan/tagihan tetap berfungsi dari cache Room yang sudah di-scope per biller.
        if (offlineModeEnabled) {
            android.util.Log.i("BMAX-OFFLINE", "mode offline aktif; pelanggan dibaca dari cache")
            return Result.success(_operationalCustomerTotal.value)
        }
        val period = _activeBillingPeriod.value.takeIf { it.isNotBlank() } ?: currentBillingPeriod()
        val billerId = scopedBillerId()
        val ulpId = if (billerId == null) scopedUlpId() else null
        _operationalCustomerError.value = false
        try {
            // 1) Halaman pertama: sinkron, supaya daftar langsung terisi di layar.
            val firstPage = supabaseRepo.fetchScopedCustomerPage(
                period = period,
                billerId = billerId,
                ulpId = ulpId,
                limit = pageSize,
                offset = 0
            ).getOrElse { _operationalCustomerError.value = true; return Result.failure(it) }
            if (firstPage.items.isNotEmpty()) customerDao.insertAll(firstPage.items.map { it.toLocalEntity() })
            if (firstPage.total > 0) _operationalCustomerTotal.value = firstPage.total
            if (firstPage.items.size < pageSize) {
                // Semua baris muat dalam satu halaman; tidak ada sweep yang diperlukan.
                lastCustomerSweepCompletedAt = System.currentTimeMillis()
                return Result.success(firstPage.total)
            }

            // 2) Sisa halaman: satu loop latar belakang. Sweep di-skip bila masih berjalan atau
            //    baru saja selesai (polling 30 detik tidak boleh menarik seluruh daftar tiap kali);
            //    pemanggil manual bisa memaksa sweep penuh lewat [forceBackgroundSweep].
            val sweepRunning = customerBackgroundSweep?.isActive == true
            val sweepFresh = System.currentTimeMillis() - lastCustomerSweepCompletedAt < customerSweepThrottleMs
            if (sweepRunning || (sweepFresh && !forceBackgroundSweep)) {
                return Result.success(firstPage.total)
            }
            val generation = _customerSweepGeneration.incrementAndGet()
            customerBackgroundSweep?.cancel()
            customerBackgroundSweep = repositoryScope.launch {
                var offset = firstPage.items.size
                var pageCount = 1
                while (pageCount < maxPages && generation == _customerSweepGeneration.get()) {
                    val page = supabaseRepo.fetchScopedCustomerPage(
                        period = period,
                        billerId = billerId,
                        ulpId = ulpId,
                        limit = pageSize,
                        offset = offset
                    ).getOrElse { _operationalCustomerError.value = true; return@launch }
                    if (page.items.isNotEmpty()) customerDao.insertAll(page.items.map { it.toLocalEntity() })
                    if (page.total > 0) _operationalCustomerTotal.value = page.total
                    offset += page.items.size
                    pageCount++
                    if (page.items.size < pageSize) break
                }
                if (generation == _customerSweepGeneration.get()) {
                    lastCustomerSweepCompletedAt = System.currentTimeMillis()
                }
            }
            return Result.success(firstPage.total)
        } catch (e: Exception) {
            _operationalCustomerError.value = true
            return Result.failure(e)
        }
    }

    /**
     * Memuat satu halaman tagihan periode aktif untuk layar Cetak Invoice. Filter RBM dan kategori
     * dikirim ke database (bukan disaring di UI) sehingga angka yang tampil selalu konsisten dengan
     * [invoiceTotal] yang juga berasal dari database.
     *
     * @param query pencarian teks; bila diisi, daftar dibatasi ke pelanggan yang cocok lebih dulu
     *              karena tabel `billings` tidak menyimpan nama pelanggan.
     */
    suspend fun loadInvoicePage(
        rbmCode: String? = null,
        category: String? = null,
        status: String? = null,
        query: String = "",
        limit: Int = 100,
        offset: Int = 0,
        tarifFilter: String? = null,
        garduFilter: String? = null,
        tiangFilter: String? = null,
        customerIds: List<String>? = null,
        period: String? = null
    ): Result<Long> {
        val activePeriod = _activeBillingPeriod.value.takeIf { it.isNotBlank() } ?: currentBillingPeriod()
        val targetPeriod = period?.trim()?.takeIf { it.isNotBlank() } ?: activePeriod
        val viewingActivePeriod = targetPeriod == activePeriod
        val billerId = scopedBillerId()
        val ulpId = if (billerId == null) scopedUlpId() else null
        val requestGeneration = invoiceLoadGeneration.incrementAndGet()
        fun stillCurrent(): Boolean = requestGeneration == invoiceLoadGeneration.get()

        // Anti cold-start "0 Inv":
        // 1) Sesi belum siap (id kosong untuk BILLER) -> jangan query & jangan tunjukkan 0;
        //    tunggu profile terpasang lalu muat otomatis sekali.
        // 2) Sementara server dimuat, isi layar dulu dari cache Room (cache-first) —
        //    server tetap sumber kebenaran dan akan menimpa seed.
        if (_invoicePage.value.isEmpty() && _invoiceTotal.value == 0L && billerId == null && ulpId == null) {
            _invoiceLoading.value = false
            _invoiceError.value = false
            repositoryScope.launch { onSessionReadyLoadInvoicePage(rbmCode, category, status, query, limit, offset) }
            return Result.success(0L)
        }
        // PENCARIAN: RPC global hanya dipakai saat TIDAK ada filter billing. RPC itu mengembalikan
        // maksimal 200 baris; UI menandai batas tersebut. Saat kategori/status/langkah aktif,
        // scope biller/ULP dipertahankan dan query diterapkan langsung pada JOIN
        // billings→customers — sumber angka yang sama dengan Info Pelanggan.
        val searchActive = query.isNotBlank()
        val useGlobalScope = searchActive &&
            GlobalSearchScope.GLOBAL_SEARCH_ENABLED &&
            rbmCode == null &&
            category == null &&
            status == null &&
            customerIds == null
        val scopeBiller = if (useGlobalScope) null else billerId
        val scopeUlp = if (useGlobalScope) null else ulpId
        // Cache-first hanya untuk periode aktif; cache Room menyimpan baris periode aktif.
        if (viewingActivePeriod) seedInvoicePageFromCache(rbmCode, category, status, limit, offset)
        _invoiceLoading.value = true
        _invoiceError.value = false
        return try {
            // Filter LANGKAH (payer steps): daftar customer UUID dilewatkan pemanggil langsung,
            // mencakup SEMUA halaman periodenya (filter di database, bukan 100 baris halaman).
            // Bila langkah tidak punya pelanggan (daftar kosong) → halaman kosong di server.
            // FIX 2026-10-28 (tuntutan user): filter Langkah PDIL TIDAK BOLEH menimpa pencarian.
            // Sebelumnya `customerIds ?: when {...}` membuat ID langkah MENGAGALKAN pencarian —
            // bila user mengetik kode RBM sambil filter langkah aktif, branch pencarian tidak
            // pernah dijalankan (searchedIds langsung = customerIds) sehingga SEMUA RBM tetap
            // tampil. Kini pencarian SELALU dijalankan bila ada kata kunci; iriman dengan
            // langkah diterapkan lewat billingCustomerIds di bawah.
            val searchedIds: List<String>? = if (useGlobalScope) {
                // Jalur GLOBAL (hanya saat flag diaktifkan): hasil RPC lintas-biller DIPAKAI
                // LANGSUNG sebagai halaman — tanpa perantara fetchScopedBillingPage yang
                // ter-blokir RLS lintas-biller untuk biller biasa (itulah sebabnya hasil
                // global untuk SAKOTAG/SAKOTAB/data master dulu hilang).
                // Bila RPC belum dipasang / kosong: jatuh ke pencarian ID ter-scope.
                val rpcRows = supabaseRepo.searchGlobalCustomers(
                    query,
                    limit = GlobalSearchScope.GLOBAL_SEARCH_ROW_LIMIT
                ).getOrNull()
                val globalIds = rpcRows
                    ?.mapNotNull { row -> row.server_id.trim().takeIf { it.isNotBlank() } }
                    .orEmpty()
                // Offset > 0 tetap memakai hasil RPC yang sama lalu diiris di bawah;
                // sebelumnya offset > 0 jatuh ke fetchScopedBillingPage dan halaman kedua
                // bisa berisi baris yang salah karena scope biller sudah dilepas.
                if (globalIds.isNotEmpty()) {
                    var pageEntities = rpcRows.orEmpty().map { it.toLocalEntity() }
                    // Preservasi foto rumah dari cache Room sebelum insert (REPLACE).
                    runCatching { customerDao.getCustomersWithHousePhoto() }
                        .getOrDefault(emptyList())
                        .associate { it.id to it.housePhotoPath }
                        .takeIf { it.isNotEmpty() }
                        ?.let { photoByCustomer ->
                            pageEntities = pageEntities.map { e ->
                                val kept = photoByCustomer[e.id]
                                if (kept != null && e.housePhotoPath == null) e.copy(housePhotoPath = kept) else e
                            }
                        }
                    customerDao.insertAll(pageEntities)
                    // useGlobalScope menjamin rbmCode/category/status/customerIds null,
                    // jadi tidak ada filter billing yang perlu diulang di sini.
                    // Filter teknis (tarif/gardu/tiang) tetap PRESENTATION LAYER.
                    val displayEntities = pageEntities.filter { e ->
                        (tarifFilter == null || "${e.tariff.ifEmpty { "-" }} / ${e.power.ifEmpty { "-" }}" == tarifFilter) &&
                        (garduFilter == null || e.gardu?.trim().equals(garduFilter, ignoreCase = true)) &&
                        (tiangFilter == null || e.tiang?.trim().equals(tiangFilter, ignoreCase = true))
                    }
                    if (!stillCurrent()) return Result.success(0L)
                    invoiceFilterSnapshot = InvoiceFilterSnapshot(rbmCode = null, category = null, customerIds = globalIds, status = null, query = query)
                    // Ringkasan dihitung dari baris RPC (basisnya sama dengan jalur database:
                    // nominal invoice customer-facing, RPTAG+ADMIN+DENDA).
                    val paidRows = pageEntities.filter { it.isPaid }
                    val unpaidRows = pageEntities.filter { !it.isPaid }
                    // RPC selalu diminta 200 baris (batas global), tetapi UI tetap
                    // memaginasi 100 baris per halaman. Iris di sini supaya halaman 2
                    // berisi sisa hasil yang sama, bukan query scoped yang salah.
                    _invoicePage.value = displayEntities.drop(offset).take(limit)
                    _invoiceTotal.value = pageEntities.size.toLong()
                    _invoiceSummary.value = InvoiceSummary(
                        total = pageEntities.size.toLong(),
                        unpaid = unpaidRows.size.toLong(),
                        paid = paidRows.size.toLong(),
                        unpaidAmount = unpaidRows.sumOf { it.totalTagihan },
                        paidAmount = paidRows.sumOf { it.totalTagihan }
                    )
                    _invoiceLoading.value = false
                    return Result.success(pageEntities.size.toLong())
                }
                // RPC kosong/belum terpasang: fallback pencarian ID ter-scope. Pakai
                // billerId/ulpId asli, bukan scopeBiller yang sengaja null untuk global.
                supabaseRepo.searchScopedCustomerIds(billerId, ulpId, query).getOrElse { error ->
                    if (!stillCurrent()) return Result.success(0L)
                    _invoiceError.value = true
                    _invoiceLoading.value = false
                    return Result.failure(error)
                }
            } else {
                // Ter-scope: query diterapkan langsung pada JOIN billings→customers di
                // fetchScopedBillingPage. Jangan ambil daftar ID lebih dulu: batas 500 ID
                // memotong RBM besar dan membuat count tidak sama dengan Info Pelanggan.
                null
            }
            // Pencarian global dan filter langkah saling eksklusif: useGlobalScope mensyaratkan
            // customerIds == null, sedangkan jalur scoped tidak mengisi searchedIds. Jadi cukup
            // pilih salah satu; tidak perlu irisan yang selalu no-op.
            val billingCustomerIds = searchedIds ?: customerIds
            if (billingCustomerIds != null && billingCustomerIds.isEmpty()) {
                // Daftar ID kosong SAH (langkah tanpa pelanggan atau fallback pencarian
                // tanpa ID). Halaman tetap kosong — bukan kegagalan jaringan.
                if (!stillCurrent()) return Result.success(0L)
                invoiceFilterSnapshot = InvoiceFilterSnapshot(
                    rbmCode = rbmCode,
                    category = category,
                    customerIds = billingCustomerIds,
                    status = status,
                    query = query,
                    period = targetPeriod.takeUnless { it == activePeriod }
                )
                _invoicePage.value = emptyList()
                _invoiceTotal.value = 0
                _invoiceSummary.value = InvoiceSummary()
                _invoiceLoading.value = false
                return Result.success(0L)
            }
            // Halaman dan ringkasan independen untuk filter yang sama -> jalankan paralel.
            // Sebelumnya ringkasan (2 count + scan baris nominal) menunggu halaman selesai
            // sehingga filter Lunas/Belum Lunas terasa 2x lipat lebih lama.
            val (pageResult, summaryResult) = coroutineScope {
                val pageDeferred = async {
                    supabaseRepo.fetchScopedBillingPage(
                        period = targetPeriod,
                        billerId = scopeBiller,
                        ulpId = scopeUlp,
                        rbmCode = rbmCode,
                        category = category,
                        status = status,
                        customerIds = billingCustomerIds,
                        query = query,
                        limit = limit,
                        offset = offset
                    )
                }
                val summaryDeferred = async {
                    supabaseRepo.fetchScopedBillingSummary(
                        period = targetPeriod,
                        billerId = scopeBiller,
                        ulpId = scopeUlp,
                        rbmCode = rbmCode,
                        category = category,
                        customerIds = billingCustomerIds,
                        query = query
                    )
                }
                pageDeferred.await() to summaryDeferred.await()
            }
            val page = pageResult.getOrElse { error ->
                if (!stillCurrent()) return Result.success(0L)
                _invoiceError.value = true
                _invoiceLoading.value = false
                return Result.failure(error)
            }
            if (!stillCurrent()) return Result.success(page.total)
            var entities = page.items.map { it.toLocalEntity() }
            // Filter teknis (tarif/gardu/tiang) = PRESENTATION LAYER di atas hasil query existing:
            // query DB tidak diubah, penyaringan dilakukan pada halaman yang sudah terbaca.
            val displayEntities = entities.filter { e ->
                (tarifFilter == null || "${e.tariff.ifEmpty { "-" }} / ${e.power.ifEmpty { "-" }}" == tarifFilter) &&
                (garduFilter == null || e.gardu?.trim().equals(garduFilter, ignoreCase = true)) &&
                (tiangFilter == null || e.tiang?.trim().equals(tiangFilter, ignoreCase = true))
            }
            // Cache Room hanya diisi baris periode aktif. Menyimpan baris bulan lain dengan
            // primary key yang sama akan menimpa data periode aktif dan membuat daftar
            // operasional tampak "Belum Ditagih".
            if (entities.isNotEmpty() && viewingActivePeriod) {
                // Preservasi foto rumah: insert pakai REPLACE sehingga baris lama bisa hilang
                // jalur fotonya; tautkan kembali sebelum menyimpan.
                val photoByCustomer = runCatching { customerDao.getCustomersWithHousePhoto() }
                    .getOrDefault(emptyList())
                    .associate { it.id to it.housePhotoPath }
                if (photoByCustomer.isNotEmpty()) {
                    entities = entities.map { e ->
                        val kept = photoByCustomer[e.id]
                        if (kept != null && e.housePhotoPath == null) e.copy(housePhotoPath = kept) else e
                    }
                }
                customerDao.insertAll(entities)
            }
            // Simpan filter yang sedang dipakai: rekonsiliasi status memakai filter yang sama
            // supaya ringkasan tetap cocok dengan daftar yang tampil.
            invoiceFilterSnapshot = InvoiceFilterSnapshot(
                rbmCode = rbmCode,
                category = category,
                customerIds = billingCustomerIds,
                status = status,
                query = query,
                period = targetPeriod.takeUnless { it == activePeriod }
            )
            // Tampilkan baris hasil filter teknis; cache Room tetap menyimpan semuanya.
            _invoicePage.value = displayEntities
            _invoiceTotal.value = page.total
            // Summary Belum Lunas/Lunas/Total Rp dibaca dari DATABASE untuk SELURUH filter
            // (bukan dihitung dari 100 baris halaman aktif) sehingga konsisten dengan header
            // "N Inv" dan tidak berubah-ubah saat pindah halaman.
            val summary = summaryResult.getOrNull()
            if (!stillCurrent()) return Result.success(page.total)
            _invoiceSummary.value = if (summary != null) {
                BmaxRepository.InvoiceSummary(
                    total = summary.total,
                    unpaid = summary.unpaid,
                    paid = summary.paid,
                    unpaidAmount = summary.unpaidAmount,
                    paidAmount = summary.paidAmount
                ).narrowedByStatus(status, page.total)
            } else {
                // Jangan menampilkan 0 semata-mata karena ringkasan gagal dibaca. Halaman
                // sudah berasal dari database; angka yang tidak bisa dipastikan dihitung
                // dari baris halaman ini, bukan dikarang nol.
                val paidRows = displayEntities.filter { it.isPaid }
                val unpaidRows = displayEntities.filter { !it.isPaid }
                when {
                    status.equals("PAID", ignoreCase = true) -> InvoiceSummary(
                        total = page.total, paid = page.total,
                        paidAmount = paidRows.sumOf { it.totalTagihan }
                    )
                    status.equals("UNPAID", ignoreCase = true) -> InvoiceSummary(
                        total = page.total, unpaid = page.total,
                        unpaidAmount = unpaidRows.sumOf { it.totalTagihan }
                    )
                    else -> InvoiceSummary(
                        total = page.total,
                        paid = paidRows.size.toLong(),
                        unpaid = unpaidRows.size.toLong(),
                        paidAmount = paidRows.sumOf { it.totalTagihan },
                        unpaidAmount = unpaidRows.sumOf { it.totalTagihan }
                    )
                }
            }
            _invoiceLoading.value = false
            Result.success(page.total)
        } catch (e: Exception) {
            if (requestGeneration != invoiceLoadGeneration.get()) return Result.success(0L)
            _invoiceError.value = true
            _invoiceLoading.value = false
            Result.failure(e)
        }
    }

    /** Kunci auto-reload cold-start agar hanya sekali per kombinasi filter. */
    @Volatile
    private var pendingInvoiceAutoLoadKey: String? = null

    /**
     * Status ketersediaan pencarian pelanggan GLOBAL (semua biller) menurut pemanggilan terakhir
     * ke RPC `search_global_customers`: true = ada, false = belum dipasang di database,
     * null = belum pernah dicoba. Dipakai UI supaya cakupan pencarian tidak pernah diklaim
     * lebih luas daripada yang benar-benar dikembalikan server.
     */
    val globalCustomerSearchAvailable: kotlinx.coroutines.flow.StateFlow<Boolean?> =
        supabaseRepo.globalSearchRpcAvailable

    /**
     * [Cold-start] Muat ulang halaman invoice otomatis begitu sesi/profile terpasang.
     * Dipicu saat LaunchedEffect layar menembak sebelum sesi siap, agar layar tidak
     * berhenti di "0 Inv"; dedup dengan kunci kombinasi filter.
     */
    private suspend fun onSessionReadyLoadInvoicePage(
        rbmCode: String?, category: String?, status: String?, query: String, limit: Int, offset: Int
    ) {
        val billerId = scopedBillerId()
        val ulpId = if (billerId == null) scopedUlpId() else null
        if (billerId == null && ulpId == null) return
        val key = listOfNotNull(billerId, ulpId, rbmCode, category, status, query.takeIf { it.isNotBlank() }, "$limit/$offset")
            .joinToString("|")
        if (pendingInvoiceAutoLoadKey == key) return
        pendingInvoiceAutoLoadKey = key
        loadInvoicePage(rbmCode, category, status, query, limit, offset)
    }

    /**
     * [Cache-first] Seed cepat halaman pertama dari Room: pelanggan dalam scope + periode
     * aktif yang sudah berstatus bayar, sesuai filter aktif. Pagination dan angka tetap
     * berasal dari server (server > cache); seed hanya mencegah layar menganggur di 0.
     */
    /**
     * Ringkasan yang mengikuti filter status (header "N Inv" = jumlah baris yang tampil):
     * filter "Lunas"/"Belum Lunas" mengunci sisi yang tampil sehingga ringkasan TIDAK PERNAH
     * berlawanan dengan daftar di bawahnya (fix 2026-10-27). Status null = ringkasan penuh.
     */
    private fun InvoiceSummary.narrowedByStatus(
        status: String?,
        visibleTotal: Long? = null
    ): InvoiceSummary = when {
        status == null -> this
        status.equals("PAID", ignoreCase = true) -> {
            val totalPaid = visibleTotal ?: paid
            InvoiceSummary(
                total = totalPaid, unpaid = 0, paid = totalPaid,
                unpaidAmount = 0, paidAmount = paidAmount
            )
        }
        else -> {
            val totalUnpaid = visibleTotal ?: unpaid
            InvoiceSummary(
                total = totalUnpaid, unpaid = totalUnpaid, paid = 0,
                unpaidAmount = unpaidAmount, paidAmount = 0
            )
        }
    }

    private suspend fun seedInvoicePageFromCache(rbmCode: String?, category: String?, status: String?, limit: Int, offset: Int) {
        if (offset != 0 || _invoicePage.value.isNotEmpty()) return
        val billerId = scopedBillerId() ?: return
        val user = _currentUser.value
        val period = _activeBillingPeriod.value.takeIf { it.isNotBlank() } ?: currentBillingPeriod()
        val cached = loadAllCustomersPaged().asSequence()
            .filter { isCustomerInScope(it, user, period) }
            .filter { rbmCode == null || it.rbm?.trim().equals(rbmCode, ignoreCase = true) }
            .filter { category == null || it.category.equals(category, ignoreCase = true) }
            .filter { status == null || it.isPaid == (status == "PAID") }
            .sortedBy { it.name }
            .take(limit)
            .toList()
        if (cached.isNotEmpty()) {
            _invoicePage.value = cached
            _invoiceTotal.value = _operationalCustomerTotal.value.takeIf { it > 0 } ?: cached.size.toLong()
        }
    }

    /** Mengambil daftar RBM milik pelanggan scope user dari database (exact, tanpa prefix). */
    suspend fun refreshScopeRbmCodes(): Result<List<String>> {
        val billerId = scopedBillerId()
        val ulpId = if (billerId == null) scopedUlpId() else null
        return supabaseRepo.fetchScopeRbmCodes(billerId, ulpId).onSuccess { codes ->
            if (codes.isNotEmpty()) _scopeRbmCodes.value = codes
        }
    }

    /**
     * Prefill navigasi PDIL: pastikan cache pelanggan terisi, lalu kembalikan id
     * pelanggan pertama. Null jika cache tetap kosong (mis. gagal sync).
     */
    suspend fun ensureFirstCustomerCached(): String? {
        customerDao.getFirstCustomer()?.let { return it.id }
        warmCustomerCache(maxPages = 1, pageSize = 100)
        return customerDao.getFirstCustomer()?.id
    }

    private fun OperationalCustomerDto.toLocalEntity() = CustomerEntity(
        id = id_pelanggan,
        serverId = server_id,
        name = nama,
        address = alamat,
        meterNumber = no_meter.orEmpty(),
        tariff = tarif,
        power = daya?.let { "$it VA" } ?: "",
        customerGroup = "",
        type = "Pasca Bayar",
        status = status,
        billerId = biller_id.orEmpty(),
        billerName = biller_name.orEmpty(),
        category = (category ?: "PREVENTIF").replaceFirstChar { it.uppercase() },
        billAmount = bill_amount,
        // null = kolom DENDA tidak tersedia (status nominal), BUKAN nol yang sah.
        penaltyAmount = penalty_amount ?: 0L,
        penaltyKnown = penalty_amount != null,
        invoiceTotal = invoice_total,
        adminBankAmount = admin_bank_amount,
        billPeriod = bill_period.orEmpty(),
        // Jumlah bulan IRISAN dari server; fallback 2 untuk baris IRISAN lama.
        periodMonths = period_months
            ?: if (category?.equals("IRISAN", ignoreCase = true) == true) 2 else 1,
        dueDate = due_date?.toString().orEmpty(),
        isPaid = is_paid,
        hasBilling = has_billing,
        latitude = latitude ?: 0.0,
        longitude = longitude ?: 0.0,
        phone = no_hp.orEmpty(),
        gardu = gardu,
        tiang = tiang,
        rbm = rbm_code,
        housePhotoPath = house_photo_path,
        // Stand Meter: informasi meter (bukan komponen tagihan). Nilai provider apa adanya.
        standMeter = stand_meter
    )

    /**
     * Stand Meter siap tampil untuk SATU pelanggan.
     *
     * Prioritas §11: nilai tersimpan (`billings.stand_meter`, sudah ada di cache) → resolusi
     * server untuk audit VALID dengan IDPEL + periode sama → "Belum tersedia". Hasil resolusi
     * server DITULIS ke cache supaya layar detail, preview, dan cetak selalu identik.
     * Kegagalan apa pun (offline, RPC belum ada, RLS) tidak pernah mengganggu tampilan.
     */
    suspend fun resolveStandMeterForCustomer(customer: CustomerEntity): String {
        if (StandMeterDisplay.isAvailable(customer.standMeter)) {
            return StandMeterDisplay.value(customer.standMeter)
        }
        // Periode target = 6 digit terakhir dari `billPeriod` (IRISAN bisa "202608,202609",
        // dan yang dicari selalu periode BERJALAN). Bentuk lain = tidak bisa dipastikan -> berhenti.
        val digits = customer.billPeriod.filter { it.isDigit() }
        val period = if (digits.length >= 6) digits.takeLast(6) else null
        if (period == null) return StandMeterDisplay.NOT_AVAILABLE
        val resolved = runCatching {
            supabaseRepo.resolveStandMeter(idpel = customer.id, period = period)
        }.getOrNull()
        if (StandMeterDisplay.isAvailable(resolved)) {
            runCatching { customerDao.updateStandMeter(customer.id, resolved?.trim()) }
            return StandMeterDisplay.value(resolved)
        }
        return StandMeterDisplay.NOT_AVAILABLE
    }

    fun getCustomerById(id: String): Flow<CustomerEntity?> {
        return customerDao.getCustomerByIdFlow(id)
    }

    fun fetchElectricityBills(): Flow<Result<List<BillDto>>> = flow {
        var emitted = false
        supabaseRepo.fetchElectricityBills().collect { result ->
            emitted = true
            emit(result)
        }
        if (!emitted && BuildConfig.DEBUG) {
            emit(Result.success(emptyList()))
        }
    }.flowOn(Dispatchers.IO)

    suspend fun getBillingMonitoringSummary(
        startDate: String,
        endDate: String,
        prevStartDate: String?,
        prevEndDate: String?
    ): Result<com.example.data.network.BillingMonitoringSummaryDto> =
        supabaseRepo.fetchBillingMonitoringSummary(startDate, endDate, prevStartDate, prevEndDate)

    suspend fun getBillingDailyTrend(
        startDate: String,
        endDate: String
    ): Result<List<com.example.data.network.BillingDailyTrendDto>> =
        supabaseRepo.fetchBillingDailyTrend(startDate, endDate)

    /**
     * Fallback agregat server-side untuk Monitoring (ERROR != ZERO): RPC existing
     * get_operational_dashboard_stats yang sudah dipakai Dashboard, dengan scope role dan
     * periode aktif yang sama. Tidak ada query baru, tidak ada duplikasi repository.
     */
    suspend fun getOperationalDashboardStats(): Result<DashboardStats> =
        supabaseRepo.fetchOperationalDashboardStats()

    // Removed subscribeToBillingMonitoringChanges - now using polling

    suspend fun updateFieldTaskStatus(taskId: String, status: String, latitude: Double? = null, longitude: Double? = null, accuracyM: Double? = null, notes: String? = null): Result<Unit> {
        if (!isAuthenticated()) return Result.failure(IllegalStateException("Sesi login tidak aktif."))
        val result = supabaseRepo.updateFieldTaskStatus(taskId, status, latitude, longitude, accuracyM, notes)
        if (result.isSuccess) {
            CoroutineScope(Dispatchers.IO).launch { DataSyncManager.refreshTasks() }
        }
        return result
    }

    suspend fun fetchFieldOperationsSummary(period: String? = null): Result<Map<String, Any?>> {
        return supabaseRepo.fetchFieldOperationsSummary(currentUser.value.id.takeIf { it.isNotBlank() }, period).map { json ->
            json.mapValues { it.value.toString().trim('\"') }
        }
    }

    suspend fun recordVisit(customer: CustomerEntity, status: String, latitude: Double, longitude: Double, notes: String) {
        val defaultLat = -6.8584
        val defaultLon = 107.9242
        val targetCoordinatesAreReal = !(kotlin.math.abs((customer.latitude ?: 0.0) - defaultLat) < 0.000001 && kotlin.math.abs((customer.longitude ?: 0.0) - defaultLon) < 0.000001)
        if (targetCoordinatesAreReal) {
            val distance = FloatArray(1)
            Location.distanceBetween(latitude, longitude, customer.latitude ?: 0.0, customer.longitude ?: 0.0, distance)
            if (distance[0] > 250f) {
                throw IllegalStateException("Lokasi perangkat berada ${distance[0].toInt()} m dari titik pelanggan. Maksimum geofence 250 m.")
            }
        }
        val visitId = UUID.randomUUID().toString()
        val visit = FieldVisitEntity(
            visitId = visitId, customerId = customer.id, customerName = customer.name, address = customer.address,
            billerId = currentUser.value.id, billerName = currentUser.value.name,
            timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()),
            status = status, latitude = latitude, longitude = longitude, notes = notes
        )
        fieldVisitDao.insert(visit)
        syncDao.insert(SyncQueueEntity(entityType = "VISIT", entityId = visitId, action = "INSERT", payload = buildJsonObject {
            put("customerId", visit.customerId); put("serverCustomerId", customer.serverId ?: throw IllegalStateException("ID pelanggan server belum tersinkron.")); put("customerName", visit.customerName); put("address", visit.address)
            put("billerId", visit.billerId); put("billerName", visit.billerName); put("timestamp", visit.timestamp)
            put("status", visit.status); put("notes", visit.notes); put("latitude", visit.latitude); put("longitude", visit.longitude)
        }.toString()))
        SyncWorker.enqueue(context)
    }

    suspend fun saveObservationNote(customerId: String, latitude: Double, longitude: Double, note: String) {
        val customer = customerDao.getCustomerById(customerId) ?: return
        recordVisit(customer, "OBSERVASI", latitude, longitude, note)
    }

    suspend fun cacheCurrentMapArea(areaName: String, customerCount: Int, latitude: Double = 0.0, longitude: Double = 0.0) {
        _mapCacheInfo.value = MapCacheInfo(true, "Current Area", 100, 1.5f, "Just now")
    }

    fun clearMapCache() {
        _mapCacheInfo.value = MapCacheInfo()
    }

    /**
     * Simpan jalur foto rumah pelanggan di cache lokal (menu Perbarui Foto Rumah).
     * Jalur mengarah ke penyimpanan internal aplikasi; null menghapus referensi. Tidak ada
     * perubahan backend — foto terkait pengajuan PDIL melalui jalur existing.
     */
    suspend fun updateHousePhotoPath(customerId: String, path: String?) {
        customerDao.updateHousePhotoPath(customerId, path)
    }

    suspend fun submitPdil(
        customer: CustomerEntity,
        newAddress: String,
        newMeterNumber: String,
        newTariff: String,
        newPower: String,
        notes: String,
        latitude: Double? = null,
        longitude: Double? = null
    ) {
        val pdilId = UUID.randomUUID().toString()
        val updatedAt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        // Koordinat baru (hasil Perbarui GPS) dipakai bila tersedia; fallback ke yang tersimpan.
        val lat = latitude ?: customer.latitude
        val lng = longitude ?: customer.longitude
        val pdil = PdilEntity(pdilId, customer.id, customer.name, newAddress, newMeterNumber, newTariff, newPower, currentUser.value.id, currentUser.value.name, "SUBMITTED", updatedAt, notes, lat, lng)
        pdilDao.insert(pdil)
        syncDao.insert(SyncQueueEntity(entityType = "PDIL", entityId = pdilId, action = "INSERT", payload = buildJsonObject {
            put("customerId", pdil.customerId); put("serverCustomerId", customer.serverId ?: throw IllegalStateException("ID pelanggan server belum tersinkron.")); put("customerName", pdil.customerName); put("address", pdil.address)
            put("meterNumber", pdil.meterNumber); put("tariff", pdil.tariff); put("power", pdil.power)
            put("billerId", pdil.billerId); put("billerName", pdil.billerName); put("updatedAt", pdil.updatedAt)
            put("notes", pdil.notes); put("latitude", pdil.latitude); put("longitude", pdil.longitude)
        }.toString()))
        SyncWorker.enqueue(context)
        CoroutineScope(Dispatchers.IO).launch { DataSyncManager.refreshPdil() }
    }

    /**
     * Mencatat pembayaran ke RPC `create_billing_payment`. Nominal yang dikirim ke server
     * adalah tagihan + denda yang dikonfirmasi operator (biaya admin tetap dihitung
     * server), sedangkan dokumen lokal dicatat sesuai nilai yang tampil di form
     * (TOTAL TAGIHAN = tagihan + denda + admin).
     */
    suspend fun processPayment(
        customer: CustomerEntity,
        paymentMethod: String,
        billPeriod: String,
        editedBillAmount: Long = customer.billAmount,
        editedPenaltyAmount: Long = customer.penaltyAmount,
        editedAdminAmount: Long = 0L
    ): PaymentEntity {
        if (!isAuthenticated()) {
            throw IllegalStateException("Sesi login tidak aktif. Silakan login kembali.")
        }

        val total = editedBillAmount + editedPenaltyAmount
        if (total <= 0L) throw IllegalArgumentException("Nominal tagihan tidak valid.")

        val result = supabaseRepo.createBillingPayment(
            customerId = customer.serverId ?: throw IllegalStateException("ID pelanggan server belum tersinkron."),
            billPeriod = billPeriod,
            amount = total,
            paymentMethod = paymentMethod
        ).getOrElse { throw it }

        val payment = PaymentEntity(
            transactionId = result.transaction_ref,
            customerId = customer.id,
            customerName = customer.name,
            address = customer.address,
            billPeriod = billPeriod,
            periodMonths = customer.periodMonths,
            billAmount = editedBillAmount,
            penaltyAmount = editedPenaltyAmount,
            // admin_bank hanya metadata sumber — tidak pernah masuk total canonical.
            adminFee = editedAdminAmount,
            totalAmount = editedBillAmount + editedPenaltyAmount,
            paymentMethod = paymentMethod,
            paymentDate = result.paid_at ?: SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date()),
            billerId = customer.billerId,
            billerName = customer.billerName,
            status = result.status,
            // Stand Meter dokumen = nilai pelanggan apa adanya (identik dengan preview/struk).
            standMeter = customer.standMeter
        )
        paymentDao.insert(payment)
        CoroutineScope(Dispatchers.IO).launch { 
            DataSyncManager.refreshBillings()
            DataSyncManager.refreshPayments() 
        }
        return payment
    }

    /**
     * MONITORING MODE: menyiapkan dokumen invoice secara lokal — tidak memanggil RPC
     * pembayaran apa pun dan tidak membuat transaksi. Baris invoice disimpan dengan nomor
     * invoice yang sama seperti yang dipakai layar Riwayat/Preview
     * ("INV/PLN/<periode>/<6 digit akhir id>") agar biaya admin yang diisi operator
     * terbaca kembali oleh dokumen.
     *
     * Nilai balik membawa id pelanggan di `transactionId` karena layar InvoiceEntry
     * menyerahkannya ke route `invoice_preview/{customerId}` yang mencari pelanggan
     * (lihat InvoicePreviewScreen), sementara baris yang tersimpan tetap memakai nomor
     * invoice sebagai identitasnya.
     */
    suspend fun createInvoiceFromCustomer(
        customer: CustomerEntity,
        billAmount: Long,
        penaltyAmount: Long,
        adminAmount: Long
    ): PaymentEntity {
        val period = customer.billPeriod.replace(" ", "").replace("/", "")
        val invoiceNumber = "INV/PLN/$period/${customer.id.takeLast(6)}"

        val invoice = PaymentEntity(
            transactionId = invoiceNumber,
            customerId = customer.id,
            customerName = customer.name,
            address = customer.address,
            billPeriod = period,
            periodMonths = customer.periodMonths,
            billAmount = billAmount,
            penaltyAmount = penaltyAmount,
            // admin_bank hanya metadata dokumen — total canonical = RPTAG + denda.
            adminFee = adminAmount,
            totalAmount = billAmount + penaltyAmount,
            // Dokumen persiapan cetak, bukan pembayaran: tidak ada metode bayar nyata.
            paymentMethod = "MONITORING",
            paymentDate = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.getDefault()).format(Date()),
            billerId = customer.billerId,
            billerName = customer.billerName,
            status = if (customer.isPaid) "LUNAS" else "BELUM DIBAYAR",
            // Stand Meter ikut dokumen invoice (informasi meter; tidak menyentuh nominal).
            standMeter = customer.standMeter
        )
        paymentDao.insert(invoice)
        return invoice.copy(transactionId = customer.id)
    }

    suspend fun runProductionMasterPipeline(period: String): Result<BillingMergeResult> {
        val customerResult = supabaseRepo.refreshMasterCustomers()
        if (customerResult.isFailure) return Result.failure(customerResult.exceptionOrNull() ?: IllegalStateException("Gagal memperbarui pelanggan."))
        val billingResult = supabaseRepo.mergeBillingMaster(period)
        if (billingResult.isFailure) return Result.failure(billingResult.exceptionOrNull() ?: IllegalStateException("Gagal memperbarui tagihan."))
        refreshDataFromBackend()
        return billingResult
    }

    suspend fun refreshDataFromBackend() {
        val refreshStartedAt = System.currentTimeMillis()
        var isSuccess = false
        var rpcStats: DashboardOperationalStats? = null
        supabaseRepo.fetchOperationalDashboardStats().onSuccess { s ->
            rpcStats = DashboardOperationalStats(
                s.total_customers, s.paid_customers, s.unpaid_customers, s.total_amount, s.paid_amount, s.unpaid_amount, s.collection_rate,
                s.preventif_count, s.preventif_amount, s.preventif_paid, s.korektif_count, s.korektif_amount, s.korektif_paid,
                s.irisan_count, s.irisan_amount, s.irisan_paid, s.visit_count, s.pdil_count, s.pending_pdil_count
            )
            isSuccess = true
        }
        // ---------------------------------------------------------------------------------
        // KPI diprioritaskan: periode + KPI dibaca sebelum unduhan daftar pelanggan. Dulu satu
        // halaman pelanggan (plus dua RPC ranking) berada di depan KPI, sehingga dashboard bisa
        // tampil 0 selama puluhan detik/menit saat jaringan lambat. Daftar pelanggan tetap
        // ditarik setelah KPI; kontrak Total = Sudah + Belum tidak berubah.
        // ---------------------------------------------------------------------------------
        val currentBiller = scopedBillerId() ?: ""
        val dbPeriod = supabaseRepo.fetchActiveBillingPeriod().getOrNull()
        // Cache penuh hanya dibaca bila periode server dan periode sesi tidak tersedia (offline).
        val period = dbPeriod
            ?: _activeBillingPeriod.value.takeIf { it.isNotBlank() }
            ?: run {
                customerDao.getBillPeriodsForBiller(currentBiller)
                    .maxOfOrNull { it.takeIf { p -> p.isNotBlank() } ?: "" }
                    ?.takeIf { it.isNotBlank() }
            }
            ?: currentBillingPeriod()
        _activeBillingPeriod.value = period
        _billerBillingRankingPeriod.value = period

        // Pelunasan hari ini lintas periode (termasuk periode lama/IRISAN) dimuat langsung
        // setelah periode aktif diketahui; kegagalan tidak menahan KPI/perbandingan.
        loadDailyCollectionSummary(force = true)

        // Ranking periode ini dimuat lebih dulu supaya nominal periode bisa melengkapi KPI bila
        // daftar baris billing tidak dibaca penuh (scope besar).
        if (!offlineModeEnabled) fetchBillerRanking()

        // ---------------------------------------------------------------------------------
        // KPI per-periode dihitung dari tabel produksi (customers + billings) dengan scope user
        // yang sedang login, sehingga angka tidak lagi dipengaruhi cache lokal Room maupun
        // kategori periode sebelumnya. visitCount/pdilCount tetap dari RPC operasional.
        // ---------------------------------------------------------------------------------
        supabaseRepo.fetchScopedPeriodKpi(period, scopedBillerId(), scopedUlpId())
            .onSuccess { kpi ->
                // Bila pembacaan baris dibatasi (scope besar, mis. ADMIN 145 ribu+ tagihan >
                // batas pemindaian), nominal periode diisi dari agregat server-side tren harian
                // (scope role yang sama); RPC ranking menjadi cadangan kedua. Tanpa ini KPI
                // total/paid/unpaid jatuh ke 0 seolah database kosong.
                val periodKpi = enrichPeriodKpiAmounts(kpi, period, forceRefresh = true)
                
                // Fallback for visitCount and pdilCount if RPC failed
                val finalVisitCount = rpcStats?.visitCount ?: fieldVisitDao.getAllVisitsList().count { 
                    currentBiller.isBlank() || it.billerId.equals(currentBiller, ignoreCase = true) 
                }.toLong()
                val finalPdilCount = rpcStats?.pdilCount ?: pdilDao.getAllPdilList().count { 
                    currentBiller.isBlank() || it.billerId.equals(currentBiller, ignoreCase = true) 
                }.toLong()
                val finalPendingPdilCount = rpcStats?.pendingPdilCount ?: pdilDao.getAllPdilList().count { 
                    (currentBiller.isBlank() || it.billerId.equals(currentBiller, ignoreCase = true)) && it.status == "PENDING"
                }.toLong()

                val baseStats = (rpcStats ?: _dashboardStats.value).copy(
                    visitCount = finalVisitCount,
                    pdilCount = finalPdilCount,
                    pendingPdilCount = finalPendingPdilCount
                )
                
                _dashboardStats.value = baseStats.withPeriodKpi(periodKpi)
                // Rincian kategori per RBM berasal dari baris billing periode aktif yang sama,
                // sehingga kartu RBM tidak perlu menebak dari cache.
                if (kpi.rbmBreakdown.isNotEmpty()) _rbmBreakdown.value = kpi.rbmBreakdown
                android.util.Log.i(
                    "BMAX-KPI",
                    "period=$period scopeBiller=${scopedBillerId()} rpcTotal=${rpcStats?.totalCustomers} " +
                        "customers=${kpi.customerCount} billing=${kpi.billingCount} paid=${kpi.paidCount} unpaid=${kpi.unpaidCount} " +
                        "preventif=${kpi.preventiveCount} korektif=${kpi.correctiveCount} irisan=${kpi.intersectionCount} total=${kpi.totalAmount} " +
                        "visit=$finalVisitCount pdil=$finalPdilCount elapsedMs=${System.currentTimeMillis() - refreshStartedAt}"
                )
            }
            .onFailure {
                // Sengaja TIDAK mencetak pesan exception: pesan error HTTP dari klien bisa memuat
                // header Authorization (Bearer token). Cukup catat bahwa pengambilan gagal.
                android.util.Log.w("BMAX-KPI", "scoped KPI periode $period gagal dibaca; KPI periode tetap memakai nilai terakhir.")
            }

        // Perbandingan periode dimuat di latar belakang: ringkasan dashboard tidak menahan
        // refresh data utama dan tetap memakai cache 5 menit bila baru saja dihitung.
        repositoryScope.launch { loadPeriodComparisonSummary(force = false) }
        // Daftar RBM nyata milik scope user + daftar pelanggan operasional (total dari database).
        // Keduanya tidak menahan selesainya refresh: halaman pertama cukup untuk layar, sisanya
        // ditarik sweep latar belakang.
        repositoryScope.launch { refreshScopeRbmCodes() }
        loadOperationalCustomers(maxPages = 60, pageSize = 100)
        // Feed hasil inquiry LUNAS untuk dashboard & pemicu notifikasi (idempoten, dari cache).
        refreshPaidInquiryFeed()

        if (isSuccess) {
            _lastRefreshTimestamp.value = java.text.SimpleDateFormat("dd MMM yyyy HH:mm", java.util.Locale("id", "ID")).format(java.util.Date())
            _backendOnline.value = true
        } else if (!offlineModeEnabled) {
            _backendOnline.value = false
        }
    }

    suspend fun fetchRbmKpi(rbmCode: String): DashboardOperationalStats? {
        val period = _activeBillingPeriod.value.ifBlank { currentBillingPeriod() }
        val kpi = supabaseRepo.fetchScopedPeriodKpi(period, scopedBillerId(), scopedUlpId(), rbmCode).getOrNull() ?: return null
        return DashboardOperationalStats(
            totalCustomers = kpi.customerCount,
            paidCustomers = kpi.paidCount,
            unpaidCustomers = kpi.unpaidCount,
            totalAmount = kpi.totalAmount,
            paidAmount = kpi.paidAmount,
            unpaidAmount = kpi.unpaidAmount,
            collectionRate = if (kpi.totalAmount > 0) (kpi.paidAmount.toDouble() / kpi.totalAmount.toDouble()) * 100.0 else 0.0,
            preventifCount = kpi.preventiveCount,
            preventifAmount = kpi.preventiveAmount,
            preventifPaid = kpi.preventivePaidAmount,
            korektifCount = kpi.correctiveCount,
            korektifAmount = kpi.correctiveAmount,
            korektifPaid = kpi.correctivePaidAmount,
            irisanCount = kpi.intersectionCount,
            irisanAmount = kpi.intersectionAmount,
            irisanPaid = kpi.intersectionPaidCount,
            periodBillingCount = kpi.billingCount
        )
    }

    /**
     * Scope billing sesuai aturan produksi: BILLER memakai `billings.biller_id` = biller_id profil,
     * SUPERVISOR memakai `billings.ulp_id`, ADMIN tanpa filter. Tidak memakai auth.uid() sebagai
     * biller_id karena kolom tersebut berisi username biller, bukan UUID profil.
     */
    private fun scopedBillerId(): String? {
        val user = _currentUser.value
        return if (user.role == UserRole.BILLER) user.id.takeIf { it.isNotBlank() } else null
    }

    private fun scopedUlpId(): String? {
        val user = _currentUser.value
        return if (user.role == UserRole.SUPERVISOR) user.unit.takeIf { it.isNotBlank() } else null
    }

    /**
     * Nominal periode cadangan dari RPC ranking (sumber produksi yang sudah ter-scope periode +
     * user): untuk biller dipakai baris miliknya sendiri, untuk supervisor/admin dijumlahkan
     * seluruh baris. Nilai 0 berarti RPC tidak menyediakan nominal tersebut, bukan berarti
     * tagihannya nol.
     */
    private fun billerRankingAmounts(): PeriodAmounts {
        val rows = _billerBillingRankings.value
            .filter { it.period == _activeBillingPeriod.value || it.period.isBlank() }
        val user = _currentUser.value
        val scoped = if (user.role == UserRole.BILLER && user.id.isNotBlank()) {
            rows.filter { it.username.equals(user.id, ignoreCase = true) }
        } else {
            rows
        }
        // Kontrak SALDO: nilai ranking kini berbasis RPTAG (toBillingRanking memetakan
        // kolom *_rptag ke total/paid/unpaidAmount). Bila server belum menyediakan kolom
        // rptag, nilainya 0 = biarkan jalur lain mengisi — saldo tidak boleh membawa denda.
        return PeriodAmounts(
            totalAmount = scoped.sumOf { it.totalAmount },
            paidAmount = scoped.sumOf { it.paidAmount },
            unpaidAmount = scoped.sumOf { it.unpaidAmount }
        )
    }

    private data class PeriodAmounts(val totalAmount: Long = 0, val paidAmount: Long = 0, val unpaidAmount: Long = 0)

    /**
     * Cache nominal tren harian per periode (TTL singkat). reconcilePeriodAggregates berjalan pada
     * setiap perubahan status Realtime; tanpa cache, tiap event menembak RPC agregat baru.
     */
    private var trendAmountsCache: Pair<String, PeriodAmounts>? = null
    private var trendAmountsFetchedAtMs: Long = 0L

    /**
     * Melengkapi nominal KPI per-periode dari sumber server bila jalur baris tidak menghasilkan
     * nominal (scope besar). forceRefresh=true dipakai refresh manual; reconcile Realtime memakai
     * cache supaya tidak membebani server pada tiap perubahan status.
     */
    private suspend fun enrichPeriodKpiAmounts(
        kpi: SupabaseRepository.ScopedPeriodKpi,
        period: String,
        forceRefresh: Boolean
    ): SupabaseRepository.ScopedPeriodKpi {
        if (kpi.totalAmount != 0L) return kpi
        // Guard lintas-role: RPC tren agregat bersifat global (SECURITY DEFINER, tanpa
        // filter role) — hanya boleh dipakai scope BESAR (ADMIN, billerId kosong).
        // BILLER/SUPERVISOR yang scan-nya 0 tetap 0, tidak boleh menyentuh data ULP lain.
        if (!scopedBillerId().isNullOrBlank() || !scopedUlpId().isNullOrBlank()) return kpi
        val amounts = scopedTrendAmounts(period, forceRefresh).takeIf { it.totalAmount > 0 }
            ?: billerRankingAmounts().takeIf { it.totalAmount > 0 }
            ?: return kpi
        android.util.Log.i("BMAX-KPI", "nominal periode $period diisi dari ${if (forceRefresh) "tren(rf)" else "tren"}")
        return kpi.withPeriodAmounts(amounts)
    }

    /** Melengkapi nominal KPI per-periode dari sumber server tanpa mengubah hitungan kategorinya. */
    private fun SupabaseRepository.ScopedPeriodKpi.withPeriodAmounts(amounts: PeriodAmounts) = copy(
        totalAmount = amounts.totalAmount,
        paidAmount = amounts.paidAmount,
        unpaidAmount = amounts.unpaidAmount
    )

    /**
     * Nominal periode dari agregat tren harian server-side (`get_billing_daily_trend`, scope role
     * yang sama dan berbasis COALESCE(synced_at, created_at)). Digunakan sebagai sumber nominal
     * utama pada scope besar: membaca agregat, bukan baris, sehingga aman untuk 145 ribu+ tagihan
     * dan tidak tersandung timeout pada pemanggilan pertama (satu retry singkat).
     * Catatan: baris yang tersinkron lewat batas bulan akan muncul pada sinkron berikutnya.
     */
    private suspend fun scopedTrendAmounts(period: String, forceRefresh: Boolean = false): PeriodAmounts {
        val cached = trendAmountsCache
        val fresh = System.currentTimeMillis() - trendAmountsFetchedAtMs < 60_000L
        if (!forceRefresh && cached != null && cached.first == period && fresh) return cached.second
        if (period.length != 6) return PeriodAmounts()
        val year = period.substring(0, 4).toIntOrNull() ?: return PeriodAmounts()
        val month = period.substring(4, 6).toIntOrNull() ?: return PeriodAmounts()
        val zone = java.time.ZoneId.of("Asia/Jakarta")
        val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")
        val start = java.time.LocalDate.of(year, month, 1).atStartOfDay(zone).format(fmt)
        val end = java.time.YearMonth.of(year, month).atEndOfMonth()
            .atTime(23, 59, 59).atZone(zone).format(fmt)
        val trend = supabaseRepo.fetchBillingDailyTrend(start, end).getOrNull() ?: run {
            kotlinx.coroutines.delay(700)
            supabaseRepo.fetchBillingDailyTrend(start, end).getOrNull()
        } ?: return PeriodAmounts()
        // Kontrak SALDO: nominal KPI = RPTAG (kolom amount) — BUKAN total_amount
        // (yang memuat denda). Kolom *_rptag WAJIB: bila server belum menjalankan
        // phase_60 (kolom rptag belum ada di return type RPC), sumber tren ini
        // dianggap tidak tersedia — saldo TIDAK PERNAH dihitung dari total_amount.
        // Pengambilan lanjut otomatis ke agregat ranking yang dihitung dari kolom amount.
        val haveRptagColumns = trend.isNotEmpty() &&
            trend.all { it.totalRptag != null && it.paidRptag != null && it.unpaidRptag != null }
        if (!haveRptagColumns) return PeriodAmounts()
        val amounts = PeriodAmounts(
            totalAmount = (trend.sumOf { it.totalRptag!! }).toLong(),
            paidAmount = (trend.sumOf { it.paidRptag!! }).toLong(),
            unpaidAmount = (trend.sumOf { it.unpaidRptag!! }).toLong()
        )
        if (amounts.totalAmount > 0) {
            trendAmountsCache = period to amounts
            trendAmountsFetchedAtMs = System.currentTimeMillis()
        }
        return amounts
    }

    /**
     * Menimpa seluruh KPI yang bergantung periode dengan nilai periode aktif dari Supabase.
     * Kolom operasional (kunjungan/PDIL) tidak berasal dari billing sehingga dibiarkan apa adanya.
     */
    private fun DashboardOperationalStats.withPeriodKpi(kpi: SupabaseRepository.ScopedPeriodKpi) = copy(
        periodBillingCount = kpi.billingCount,
        totalCustomers = kpi.customerCount,
        paidCustomers = kpi.paidCount,
        unpaidCustomers = kpi.unpaidCount,
        totalAmount = kpi.totalAmount,
        paidAmount = kpi.paidAmount,
        unpaidAmount = kpi.unpaidAmount,
        collectionRate = if (kpi.totalAmount > 0) (kpi.paidAmount.toDouble() / kpi.totalAmount.toDouble()) * 100.0 else 0.0,
        // Tugas aktif per kategori = UNPAID-nya saja (aturan yang sama di seluruh jalur:
        // jalur presisi baris, jalur count server, maupun RPC). PAID hanya histori.
        preventifCount = kpi.preventiveCount,
        preventifAmount = kpi.preventiveAmount,
        preventifPaid = kpi.preventivePaidCount,
        korektifCount = kpi.correctiveCount,
        korektifAmount = kpi.correctiveAmount,
        korektifPaid = kpi.correctivePaidCount,
        irisanCount = kpi.intersectionCount,
        irisanAmount = kpi.intersectionAmount,
        irisanPaid = kpi.intersectionPaidCount
    )

    // =========================================================================
    // GRAFIK MINI DASHBOARD — tren 6 bulan + donut collection rate.
    // Sumber: agregat server get_billing_daily_trend per bulan (scope RLS sesi,
    // kolom *_rptag = SUM(amount) sesuai kontrak saldo — tanpa denda/admin).
    // Anti-overlap + cache 5 menit: aman dipanggil tiap refresh tanpa request
    // bertumpuk, ringan (membaca agregat, bukan baris).
    // =========================================================================
    data class DashboardMonthPoint(
        val period: String,
        val totalRptag: Long = 0,
        val paidRptag: Long = 0,
        val unpaidRptag: Long = 0
    )

    private val _dashboardMonthlyTrend = MutableStateFlow<List<DashboardMonthPoint>>(emptyList())
    val dashboardMonthlyTrend: kotlinx.coroutines.flow.StateFlow<List<DashboardMonthPoint>> = _dashboardMonthlyTrend

    @Volatile private var monthlyChartCache: List<DashboardMonthPoint>? = null
    @Volatile private var monthlyChartFetchedAtMs = 0L
    private var monthlyChartJob: kotlinx.coroutines.Job? = null

    /**
     * RPTAG satu periode dari baris billings yang DIBOLEHKAN RLS untuk sesi aktif
     * (dipagination — sama seperti fallback ranking). Dipakai BILLER/SUPERVISOR untuk
     * Grafik Mini agar tidak pernah menyentuh agregat global (RPC tren = SECURITY DEFINER).
     */
    private suspend fun monthlyTrendRowsForPeriod(period: String): PeriodAmounts {
        val raw = ArrayList<com.example.data.repository.SupabaseRepository.ScopeBillingRowDto>()
        val pageSize = 1000
        val maxPages = 40
        for (page in 0 until maxPages) {
            val from = page.toLong() * pageSize
            val chunk = supabaseRepo.fetchScopedBillingRows("amount,status", "period", period, from, pageSize)
            raw.addAll(chunk)
            if (chunk.size < pageSize) break
        }
        if (raw.isEmpty()) return PeriodAmounts()
        val paid = raw.filter { it.status.equals("PAID", true) }
        return PeriodAmounts(
            totalAmount = raw.sumOf { it.amount },
            paidAmount = paid.sumOf { it.amount },
            unpaidAmount = raw.sumOf { it.amount } - paid.sumOf { it.amount }
        )
    }


    /** Muat tren 6 bulan terakhir (periode berjalan + 5 sebelumnya) untuk Grafik Mini. */
    fun refreshDashboardMonthlyTrend() {
        if (supabaseRepo.currentUser() == null) return
        monthlyChartCache?.let { cached ->
            if (System.currentTimeMillis() - monthlyChartFetchedAtMs < 300_000L) {
                _dashboardMonthlyTrend.value = cached
                return
            }
        }
        if (monthlyChartJob?.isActive == true) return
        monthlyChartJob = repositoryScope.launch {
            val cur = currentBillingPeriod()
            if (cur.length != 6) return@launch
            val year = cur.substring(0, 4).toIntOrNull() ?: return@launch
            val month = cur.substring(4, 6).toIntOrNull() ?: return@launch
            val zone = java.time.ZoneId.of("Asia/Jakarta")
            val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")
            val points = ArrayList<DashboardMonthPoint>()
            for (back in 5 downTo 0) {
                val ym = java.time.YearMonth.of(year, month).minusMonths(back.toLong())
                val start = ym.atDay(1).atStartOfDay(zone).format(fmt)
                val end = ym.atEndOfMonth().atTime(23, 59, 59).atZone(zone).format(fmt)
                val ymPeriod = java.lang.String.format(java.util.Locale.US, "%04d%02d", ym.year, ym.monthValue)
                // ADMIN (scope kosong): agregat RPC ringan. BILLER/SUPERVISOR: baris
                // terscope RLS — agregat global tidak boleh dipakai role sempit.
                val isAdminScope = scopedBillerId().isNullOrBlank() && scopedUlpId().isNullOrBlank()
                val amounts: PeriodAmounts? = if (isAdminScope) {
                    val trend = supabaseRepo.fetchBillingDailyTrend(start, end).getOrNull()
                        ?: run { kotlinx.coroutines.delay(500); supabaseRepo.fetchBillingDailyTrend(start, end).getOrNull() }
                    val okCols = trend != null && trend.isNotEmpty() &&
                        trend.all { it.totalRptag != null && it.paidRptag != null && it.unpaidRptag != null }
                    if (!okCols) null else PeriodAmounts(
                        totalAmount = (trend!!.sumOf { it.totalRptag!! }).toLong(),
                        paidAmount = (trend.sumOf { it.paidRptag!! }).toLong(),
                        unpaidAmount = (trend.sumOf { it.unpaidRptag!! }).toLong()
                    )
                } else {
                    runCatching { monthlyTrendRowsForPeriod(ymPeriod) }.getOrNull()
                }
                val p = DashboardMonthPoint(
                    period = ymPeriod,
                    totalRptag = amounts?.totalAmount ?: 0L,
                    paidRptag = amounts?.paidAmount ?: 0L,
                    unpaidRptag = amounts?.unpaidAmount ?: 0L
                )
                points.add(p)
            }
            monthlyChartCache = points
            monthlyChartFetchedAtMs = System.currentTimeMillis()
            _dashboardMonthlyTrend.value = points
        }
    }

    /**
     * Memuat Ranking Biller berbasis tagihan dari RPC `app_get_biller_ranking` untuk
     * periode berjalan (yyyyMM). Tidak butuh argumen karena tombol Refresh dashboard
     * memanggilnya tanpa parameter.
     *
     * Skeleton hanya ditampilkan saat daftar masih kosong supaya refresh berkala tidak
     * membuat section berkedip; error state tetap diset jika RPC gagal.
     */
    suspend fun fetchBillerRanking() {
        if (supabaseRepo.currentUser() == null) {
            // Tanpa sesi aktif RPC pasti ditolak: tampilkan empty state, bukan error palsu.
            _billerBillingRankingLoading.value = false
            _billerBillingRankingError.value = false
            return
        }

        val period = _billerBillingRankingPeriod.value.ifBlank { currentBillingPeriod() }
        // Nilai inilah yang benar-benar dikirim sebagai p_period ke RPC.
        _billerBillingRankingPeriod.value = period
        if (_billerBillingRankings.value.isEmpty()) _billerBillingRankingLoading.value = true

        // Scope tidak dipakai RPC (hanya p_period); nilainya dipertahankan untuk API lama.
        supabaseRepo.fetchOperationalRankings(scope = "WILAYAH", period = period)
            .onSuccess { list ->
                _billerBillingRankings.value = list.map { it.toBillingRanking() }
                _billerBillingRankingError.value = false
            }
            .onFailure {
                // RPC ranking bisa gagal karena masalah GRANT view di server (bukan kesalahan
                // data). Cadangan: agregasi baris billings yang diizinkan RLS sesi aktif, jadi
                // peringkat tetap tampil dengan angka REAL masing-masing biller.
                val fallback = supabaseRepo.fetchBillerRankingFallback(period)
                if (fallback.isSuccess) {
                    val list = fallback.getOrDefault(emptyList())
                    if (list.isNotEmpty()) {
                        _billerBillingRankings.value = list.map { it.toBillingRanking() }
                        _billerBillingRankingError.value = false
                        android.util.Log.i("BMAX-RANKING", "RPC gagal; cadangan agregat ${list.size} biller")
                    } else {
                        _billerBillingRankingError.value = true
                    }
                } else {
                    _billerBillingRankingError.value = true
                }
            }
        _billerBillingRankingLoading.value = false

        // Peringkat AKUN SENDIRI untuk biller (read-only, tanpa mengekspos baris biller lain).
        // Bila fungsi server belum tersedia, nilai tetap null dan UI memakai tampilan cadangan.
        if (_currentUser.value.role == UserRole.BILLER) {
            supabaseRepo.fetchMyBillerRank(period)
                .onSuccess { dto ->
                    _myBillerRank.value = dto?.let { row ->
                        MyBillerRank(
                            rank = row.rank.toInt(),
                            totalBillers = row.total_billers.toInt(),
                            billingCount = row.billing_count,
                            paidCount = row.paid_count,
                            unpaidCount = row.unpaid_count,
                            paymentRatePct = row.payment_rate_pct.toDoubleOrNull() ?: 0.0,
                            totalRptag = row.total_rptag.toDoubleOrNull()?.toLong() ?: 0L,
                            paidRptag = row.paid_rptag.toDoubleOrNull()?.toLong() ?: 0L,
                            unpaidRptag = row.unpaid_rptag.toDoubleOrNull()?.toLong() ?: 0L
                        )
                    }
                }
                .onFailure { _myBillerRank.value = null }
        }
    }

    private fun com.example.data.repository.BillerRankingDto.toBillingRanking() = BillerBillingRanking(
        rank = rank.toInt(),
        name = name,
        username = username,
        ulpId = ulp_id,
        ulpName = ulp_name,
        billingCount = billing_count,
        paidCount = paid_count,
        unpaidCount = unpaid_count,
        paymentRatePct = payment_rate_pct.toDoubleOrNull() ?: 0.0,
        // Nominal saldo berbasis RPTAG (SUM amount) — bukan total_amount (memuat denda).
        totalAmount = total_rptag.toDoubleOrNull()?.toLong() ?: 0L,
        paidAmount = paid_rptag.toDoubleOrNull()?.toLong() ?: 0L,
        unpaidAmount = unpaid_rptag.toDoubleOrNull()?.toLong() ?: 0L,
        period = period
    )

    suspend fun verifyBillingReconciliation(period: String): Result<BillingReconciliationVerificationDto> =
        supabaseRepo.verifyBillingReconciliation(period)

    suspend fun runProductionIntegrityCheck(): Result<IntegrityCheckDto> = supabaseRepo.runOperationalIntegrityCheck()

    suspend fun fetchProductionHealth(): Result<ProductionHealthDto> = supabaseRepo.fetchProductionHealth()

    suspend fun fetchBillerAccountReadiness(): Result<List<BillerAccountReadinessDto>> =
        supabaseRepo.fetchBillerAccountReadiness()

    suspend fun fetchBillerLoginVerificationSummary(): Result<BillerLoginVerificationSummaryDto> =
        supabaseRepo.fetchBillerLoginVerificationSummary()

    /**
     * Pilot verifikasi DDTN: mengirim daftar id pelanggan ke Edge Function
     * `ddtn-pln-sync`. Backend tetap memvalidasi kepemilikan pelanggan, status akun, dan
     * periode billing; aplikasi hanya merangkum hasilnya untuk layar Sync.
     */
    suspend fun runDdtnPilot(customerNos: List<String>): Result<DdtnPilotSummary> =
        supabaseRepo.checkDdtnPlnStatus(customerNos).map { response ->
            val meta = response.meta
            DdtnPilotSummary(
                checked = meta?.total ?: response.data.size,
                paid = meta?.lunas
                    ?: response.data.count { it.verificationState() == DdtnVerificationState.LUNAS },
                unpaid = meta?.belumLunas
                    ?: response.data.count { it.verificationState() == DdtnVerificationState.BELUM_LUNAS },
                unverified = meta?.belumTerverifikasi
                    ?: response.data.count { it.verificationState() == DdtnVerificationState.BELUM_TERVERIFIKASI }
            )
        }

    suspend fun adminSyncCustomers(customersJson: String): Result<AdminSyncResult> =
        supabaseRepo.adminSyncCustomers(customersJson)

    suspend fun adminSyncBillings(billingsJson: String): Result<AdminSyncResult> =
        supabaseRepo.adminSyncBillings(billingsJson)

    suspend fun adminRefreshMasterCustomers(): Result<AdminSyncResult> =
        supabaseRepo.adminRefreshMasterCustomers()

    suspend fun fetchAdminBillers(search: String = "", limit: Int = 50, offset: Int = 0, fallbackLocal: Boolean = false): Result<List<AdminBillerDto>> =
        supabaseRepo.fetchAdminBillers(search, limit, offset, fallbackLocal)

    suspend fun fetchAdminUsers(search: String = "", limit: Int = 50, offset: Int = 0, fallbackLocal: Boolean = false): Result<List<AdminUserDto>> =
        supabaseRepo.fetchAdminUsers(search, limit, offset, fallbackLocal)

    /** POSISI LIVE BILLER (Monitoring GPS) — dibaca server, bukan kunjungan lapangan. */
    suspend fun fetchAdminLiveBillerLocations(): Result<List<LiveBillerLocationDto>> =
        supabaseRepo.fetchAdminLiveBillerLocations()

    /** Heartbeat posisi dari aplikasi Biller (best-effort, hanya role BILLER). */
    suspend fun publishBillerLiveLocation(lat: Double, lng: Double, accuracyM: Double?): Result<Unit> =
        supabaseRepo.publishBillerLiveLocation(lat, lng, accuracyM)

    /** Heartbeat posisi lengkap dengan detail perangkat (phase_92). */
    suspend fun publishBillerLiveLocationV2(
        lat: Double,
        lng: Double,
        accuracyM: Double? = null,
        provider: String? = null,
        isMocked: Boolean? = null,
        batteryPct: Int? = null,
        isCharging: Boolean? = null,
        speedMps: Double? = null,
        headingDeg: Double? = null,
        appVersion: String? = null,
        backgroundGranted: Boolean? = null,
        recordedAt: String? = null
    ): Result<Unit> = supabaseRepo.publishBillerLiveLocationV2(
        latitude = lat,
        longitude = lng,
        accuracyM = accuracyM,
        provider = provider,
        isMocked = isMocked,
        batteryPct = batteryPct,
        isCharging = isCharging,
        speedMps = speedMps,
        headingDeg = headingDeg,
        appVersion = appVersion,
        backgroundGranted = backgroundGranted,
        recordedAt = recordedAt
    )

    /**
     * Catat invoice yang BERHASIL dicetak ke outbox (phase_93). Ditulis ke `sync_queue`
     * lebih dulu supaya tetap tercatat saat offline; `SyncWorker` mengirimnya lewat RPC
     * `log_invoice_print`. `client_event_id` membuat pengiriman ulang idempoten.
     */
    suspend fun recordInvoicePrint(
        transactionId: String,
        customerId: String,
        customerName: String?,
        period: String?,
        category: String?,
        amount: Long,
        adminBank: Long,
        penalty: Long,
        totalAmount: Long,
        paymentMethod: String?,
        paymentStatus: String?,
        standMeter: String?,
        tarifDaya: String?,
        meterNo: String?,
        paperWidth: Int? = null
    ): Result<Unit> = runCatching {
        // Riwayat cetak hanya untuk Biller. RPC server juga menolak role lain;
        // guard ini mencegah antrean outbox ADMIN/SUPERVISOR berakhir DEAD.
        if (_currentUser.value.role != UserRole.BILLER) return@runCatching
        if (transactionId.isBlank() || customerId.isBlank()) return@runCatching
        val eventId = UUID.randomUUID().toString()
        val payload = buildJsonObject {
            put("client_event_id", eventId)
            put("transaction_id", transactionId)
            put("customer_id", customerId)
            put("customer_name", customerName)
            put("period", period)
            put("category", category)
            put("amount", amount)
            put("admin_bank", adminBank)
            put("penalty", penalty)
            put("total_amount", totalAmount)
            put("payment_method", paymentMethod)
            put("payment_status", paymentStatus)
            put("stand_meter", standMeter)
            put("tarif_daya", tarifDaya)
            put("meter_no", meterNo)
            put("paper_width", paperWidth)
            put("app_version", BuildConfig.VERSION_NAME)
            put("printed_at", java.time.Instant.now().toString())
        }
        syncDao.insert(
            SyncQueueEntity(
                entityType = "INVOICE_PRINT",
                entityId = eventId,
                action = "INSERT",
                payload = payload.toString()
            )
        )
        SyncWorker.enqueue(context)
    }

    /** Nama master wilayah (regions + ulps) untuk label wilayah pada menu Tagihan/GPS. */
    suspend fun fetchWilayahMasterNames(): Result<WilayahMasterNames> =
        supabaseRepo.fetchWilayahMasterNames()

    /** TAGIHAN PER WILAYAH (menu Tagihan Role Admin) — agregat dari server. */
    suspend fun fetchAdminTagihanPerWilayah(period: String? = null): Result<List<WilayahTagihanDto>> =
        supabaseRepo.fetchAdminTagihanPerWilayah(period)

    /** Rincian per biller dalam satu wilayah. */
    suspend fun fetchAdminTagihanBillerPerWilayah(
        wilayah: String,
        period: String? = null
    ): Result<List<WilayahBillerTagihanDto>> =
        supabaseRepo.fetchAdminTagihanBillerPerWilayah(wilayah, period)

    suspend fun fetchAdminCustomers(
        search: String = "",
        limit: Int = 50,
        offset: Int = 0,
        period: String? = null,
        payStatus: String? = null,
        category: String? = null
    ): Result<List<AdminCustomerDto>> =
        supabaseRepo.fetchAdminCustomers(search, limit, offset, period, payStatus, category)

    suspend fun fetchAdminBillings(search: String = "", period: String = "", limit: Int = 50, offset: Int = 0): Result<List<AdminBillingDto>> =
        supabaseRepo.fetchAdminBillings(search, period, limit, offset)

    suspend fun fetchAdminSystemConfiguration(): Result<List<AdminSystemConfigDto>> = supabaseRepo.fetchAdminSystemConfiguration()

    suspend fun setAdminUserActive(userId: String, active: Boolean): Result<Boolean> =
        supabaseRepo.setAdminUserActive(userId, active)

    suspend fun resetBillerPassword(targetUserId: String, newPassword: String): Result<Boolean> =
        supabaseRepo.resetBillerPassword(targetUserId, newPassword)

    /** Persistensi audit aksi admin ke server (§15) — best-effort, kegagalan diabaikan pemanggil. */
    suspend fun logAdminAudit(
        action: String,
        module: String,
        entity: String = "",
        entityId: String = "",
        details: String = "",
        result: String = "OK"
    ): Result<Boolean> = supabaseRepo.logAdminAudit(action, module, entity, entityId, details, result)

    /** Riwayat audit log dari server (§15) — read-only, mengikuti permission Admin/Supervisor. */
    suspend fun fetchAdminAuditLogs(search: String = "", limit: Int = 100, offset: Int = 0): Result<List<AdminAuditLogDto>> =
        supabaseRepo.fetchAdminAuditLogs(search, limit, offset)

    // ---------------------------------------------------------------------------------
    // PUSAT OPERASIONAL — membaca snapshot collector + RPC read-only dari database.
    // Tidak ada kredensial VPS di aplikasi; tindakan perbaikan hanya berupa permintaan
    // runbook yang dieksekusi collector dengan whitelist.
    // ---------------------------------------------------------------------------------

    suspend fun fetchAdminSystemHealth(limit: Int = 48): Result<AdminOpsHealth> =
        supabaseRepo.fetchAdminSystemHealth(limit)

    suspend fun fetchAdminOperationalCounts(period: String = ""): Result<AdminOpsCounts> =
        supabaseRepo.fetchAdminOperationalCounts(period)

    /** Agregat `sync_jobs` server untuk panel Sinkronisasi (bukan antrean Room perangkat). */
    suspend fun fetchAdminSyncJobAggregate(): Result<SupabaseRepository.SyncJobAggregate> =
        supabaseRepo.fetchAdminSyncJobAggregate()

    suspend fun runAdminIntegrityAudit(): Result<AdminIntegrityAudit> =
        supabaseRepo.runAdminIntegrityAudit()

    suspend fun fetchAdminOpsRequests(limit: Int = 30): Result<List<AdminOpsRequest>> =
        supabaseRepo.fetchAdminOpsRequests(limit)

    suspend fun requestAdminRunbook(
        runbook: String,
        confirmed: Boolean = false,
        target: String? = null
    ): Result<AdminRunbookRequestResult> =
        supabaseRepo.requestAdminRunbook(runbook, confirmed, target)

    suspend fun cancelAdminRunbook(id: String): Result<Boolean> =
        supabaseRepo.cancelAdminRunbook(id)

    suspend fun fetchAdminMonitoringSettings(): Result<AdminMonitoringSettings> =
        supabaseRepo.fetchAdminMonitoringSettings()

    suspend fun updateAdminMonitoringSettings(
        cpuWarnPct: Int,
        ramWarnPct: Int,
        diskWarnPct: Int,
        diskFreeMinPct: Int,
        retentionDays: Int,
        pollingSeconds: Int
    ): Result<AdminMonitoringSettings> =
        supabaseRepo.updateAdminMonitoringSettings(
            cpuWarnPct, ramWarnPct, diskWarnPct,
            diskFreeMinPct, retentionDays, pollingSeconds
        )


    suspend fun executeAuthenticatedBillingReconciliation(period: String): Result<Phase22AuthenticatedReconciliationExecutor.Result> =
        Phase22AuthenticatedReconciliationExecutor(this).execute(period)

    suspend fun executeAndVerifyBillingReconciliation(period: String): Result<AtomicBillingReconciliationResultDto> =
        supabaseRepo.executeAndVerifyBillingReconciliation(period)

    suspend fun executePhase24AuthenticatedReconciliation(period: String): Result<AtomicBillingReconciliationResultDto> =
        Phase24AuthenticatedReconciliationExecutor(this).execute(period)

    suspend fun previewBillingReconciliation(period: String? = null): Result<BillingReconciliationPreviewDto> =
        supabaseRepo.previewBillingReconciliation(period)

    suspend fun applyBillingReconciliation(period: String): Result<BillingReconciliationResultDto> =
        supabaseRepo.applyBillingReconciliation(period)

    suspend fun runScheduledBillingReconciliation(period: String? = null): Result<ScheduledBillingReconciliationDto> =
        supabaseRepo.runScheduledBillingReconciliation(period)

    suspend fun fetchOperationalReport(period: String): Result<OperationalReportDto> =
        supabaseRepo.fetchOperationalReport(period)

    suspend fun runBillingPipeline(
        period: String,
        source: String,
        filename: String? = null,
        rows: kotlinx.serialization.json.JsonArray,
        category: String = "PREVENTIF",
        dueDate: String? = null,
        billerId: String? = null
    ): Result<BillingPipelineResultDto> =
        supabaseRepo.runBillingPipeline(period, source, filename, rows, category, dueDate, billerId)


    suspend fun getCustomerChangeHistory(customerId: String, limit: Int = 50): Result<List<CustomerChangeHistoryDto>> =
        supabaseRepo.fetchCustomerChangeHistory(customerId, limit)

    suspend fun refreshNotificationsFromBackend(): Result<Int> {
        val result = supabaseRepo.fetchNotifications(100)
        if (result.isSuccess) {
            val notifications = result.getOrThrow()
            // Id broadcast yang SUDAH ada di Room tidak boleh memicu notifikasi lagi; ini yang
            // membuat fallback polling aman dijalankan berulang tanpa membanjiri riwayat.
            val knownBroadcastIds = runCatching {
                notificationDao.getBroadcastIds().toSet()
            }.getOrDefault(emptySet())

            notificationDao.insertAll(notifications.map { it.toEntity() })

            notifications
                .asSequence()
                .filter { it.type.equals("BROADCAST", ignoreCase = true) }
                .filter { it.id !in knownBroadcastIds }
                .filter { broadcastIsRecent(it.created_at) }
                .take(BROADCAST_NOTIFY_MAX_PER_SYNC)
                .forEach { dispatchBroadcast(it) }

            return Result.success(notifications.size)
        }
        return Result.failure(result.exceptionOrNull() ?: IllegalStateException("Notification sync gagal"))
    }

    /** Broadcast hanya dipicu sebagai notifikasi bila baru (bukan riwayat lama saat login). */
    private fun broadcastIsRecent(createdAt: String): Boolean {
        val millis = LunasTimeFormat.parseMillis(createdAt) ?: return false
        val age = System.currentTimeMillis() - millis
        return age in 0..BROADCAST_NOTIFY_MAX_AGE_MS
    }

    suspend fun markNotificationRead(notificationId: String): Result<Unit> {
        val result = supabaseRepo.markNotificationRead(notificationId)
        if (result.isSuccess) notificationDao.markRead(notificationId, java.time.Instant.now().toString())
        return result
    }

    private fun NotificationDto.toEntity() = NotificationEntity(
        id = id, userId = user_id, type = type, title = title, message = message,
        entityType = entity_type, entityId = entity_id, readAt = read_at, createdAt = created_at
    )

    // Realtime subscriptions removed in favor of DataSyncManager polling

    suspend fun loginWithEmail(email: String, password: String): Result<Unit> {
        val mappedEmail = if (email.contains("@")) email else "$email@${BuildConfig.BMAX_AUTH_DOMAIN}"
        val authResult = supabaseRepo.loginWithEmail(mappedEmail, password)
        if (authResult.isFailure) return authResult
        val hydrateResult = hydrateAuthenticatedContext()
        if (hydrateResult.isSuccess) {
            DataSyncManager.startPolling()
            // Dashboard yang baru dibuka langsung punya data ranking billing.
            CoroutineScope(Dispatchers.IO).launch { fetchBillerRanking() }
        }
        return hydrateResult
    }

    suspend fun isAuthenticated(): Boolean {
        val restored = supabaseRepo.restoreSession()
        if (restored.isFailure || supabaseRepo.currentUser() == null) {
            _currentUser.value = UserSession()
            return false
        }
        return hydrateAuthenticatedContext().isSuccess
    }

    /**
     * Fast path splash/biometrik: hanya memeriksa sesi lokal yang tersimpan — tanpa
     * hydrate profil dan tanpa panggilan jaringan baru.
     */
    suspend fun hasActiveSession(): Boolean {
        if (supabaseRepo.restoreSession().isFailure) return false
        return supabaseRepo.currentUser() != null
    }

    suspend fun logout(): Result<Unit> {
        val oldUserId = _currentUser.value.id
        if (oldUserId.isNotBlank()) {
            customerDao.deleteByBillerId(oldUserId)
        }
        val result = supabaseRepo.signOut()
        if (result.isSuccess) {
            notificationDao.clearAll()
            clearBroadcastNotices()
            _currentUser.value = UserSession()
            dailyCollectionRefreshJob?.cancel()
            dailyCollectionRefreshJob = null
            _dailyCollectionSummary.value = DailyCollectionSummary()
            _dailyCollectionLoading.value = false
            _dailyCollectionError.value = false
            dailyCollectionFetchedAtMs = 0L
            // Service lokasi tidak boleh berjalan tanpa sesi Biller aktif.
            runCatching { com.example.service.BillerLocationService.stop(context) }
            // Detail profil petugas sebelumnya tidak boleh tersisa untuk login berikutnya.
            _officerUlpName.value = ""
            _officerRegionName.value = ""
            _officerCustomerCount.value = -1L
            stopRealtimeBillingStatus()
            DataSyncManager.stopPolling()
        }
        return result
    }
}
