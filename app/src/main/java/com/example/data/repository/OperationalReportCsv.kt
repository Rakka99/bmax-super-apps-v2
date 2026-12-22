package com.example.data.repository

/** Builds a standards-friendly CSV export from the server-authoritative operational report. */
object OperationalReportCsv {
    fun build(report: OperationalReportDto): String = buildString {
        appendLine("field,value")
        row("period", report.period)
        row("role", report.role)
        row("biller_id", report.biller_id)
        row("total_bills", report.total_bills)
        row("paid_bills", report.paid_bills)
        row("unpaid_bills", report.unpaid_bills)
        row("total_amount", report.total_amount)
        row("paid_amount", report.paid_amount)
        row("unpaid_amount", report.unpaid_amount)
        row("collection_rate", report.collection_rate)
        row("visit_count", report.visit_count)
        row("pdil_count", report.pdil_count)
        row("pending_pdil_count", report.pending_pdil_count)
        row("reconciled_rows", report.reconciled_rows)
        row("orphan_billing", report.orphan_billing)
    }

    private fun StringBuilder.row(field: String, value: Any?) {
        append(field).append(',').append(escape(value?.toString().orEmpty())).append('\n')
    }

    private fun escape(value: String): String =
        if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' })
            "\"${value.replace("\"", "\"\"")}\""
        else value
}
