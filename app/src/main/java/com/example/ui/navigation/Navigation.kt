package com.example.ui.navigation

sealed class BmaxScreen(val route: String) {
    object Splash : BmaxScreen("splash")
    object Login : BmaxScreen("login")
    object Main : BmaxScreen("main")
    object FieldManagement : BmaxScreen("field_management")
    object CustomerDetail : BmaxScreen("customer_detail/{customerId}") {
        fun createRoute(customerId: String) = "customer_detail/$customerId"
    }
    object CategoryCustomers : BmaxScreen("category_customers/{category}") {
        fun createRoute(category: String) = "category_customers/$category"
    }
    object Payment : BmaxScreen("payment/{customerId}") {
        fun createRoute(customerId: String) = "payment/$customerId"
    }
    /** MONITORING MODE: invoice entry (no payment RPC). */
    object InvoiceEntry : BmaxScreen("invoice_entry/{customerId}") {
        fun createRoute(customerId: String) = "invoice_entry/$customerId"
    }
    object InvoiceHistory : BmaxScreen("invoice_history")
    object InvoicePreview : BmaxScreen("invoice_preview/{customerId}") {
        fun createRoute(customerId: String) = "invoice_preview/$customerId"
    }
    object Mapping : BmaxScreen("mapping")

    /** Modul PPOB: pembayaran listrik pascabayar + saldo biller (fitur flag di server). */
    object Ppob : BmaxScreen("ppob?idpel={idpel}") {
        const val ROUTE = "ppob?idpel={idpel}"
        fun createRoute(idpel: String = "") = "ppob?idpel=${android.net.Uri.encode(idpel.trim())}"
    }
    object FieldVisit : BmaxScreen("field_visit/{customerId}") {
        fun createRoute(customerId: String) = "field_visit/$customerId"
    }
    object Pdil : BmaxScreen("pdil/{customerId}") {
        fun createRoute(customerId: String) = "pdil/$customerId"
    }

    /** Menu PDIL tingkat scope: pilih RBM (SAAKKGA–SAAKKGE) lalu pelanggan. */
    object PdilMenu : BmaxScreen("pdil_menu")
    object Ranking : BmaxScreen("ranking")
    object Printer : BmaxScreen("printer")
    object Sync : BmaxScreen("sync") {
        /** Route composable: argumen opsional periode (yyyyMM) dari notifikasi gangguan backend. */
        const val ROUTE_WITH_PERIOD = "sync?period={period}"

        /** Route navigasi lengkap dengan periode eksplisit. */
        fun createRoute(period: String) = "sync?period=$period"
    }
    object BiometricAuth : BmaxScreen("biometric_auth")

    /** Inbox pesan resmi BROADCAST; argumen opsional = baris notifikasi yang dibuka. */
    object BroadcastInbox : BmaxScreen("broadcast_inbox?notificationId={notificationId}") {
        const val ROUTE = "broadcast_inbox?notificationId={notificationId}"
        fun createRoute(notificationId: String = "") = "broadcast_inbox?notificationId=$notificationId"
    }
    
    // ADMIN PANEL ROUTES
    object AdminDashboard : BmaxScreen("admin_dashboard")
    object BillerManagement : BmaxScreen("admin_biller_management")
    object UserManagement : BmaxScreen("admin_user_management")
    object DatabaseSync : BmaxScreen("admin_database_sync")
    object SyncPreview : BmaxScreen("admin_sync_preview")
    object CustomerManagement : BmaxScreen("admin_customer_management")
    object BillingManagement : BmaxScreen("admin_billing_management")
    object SystemConfiguration : BmaxScreen("admin_system_configuration")
}

enum class MainTab(val title: String, val route: String) {
    HOME("Dashboard", "tab_home"),
    CUSTOMER("Pelanggan", "tab_customer"),
    MONITORING("Monitoring", "tab_monitoring"),
    BILLING("Tagihan", "tab_billing"),
    SETTINGS("Lainnya", "tab_settings"),
}
