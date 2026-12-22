package com.example.ui.screens.printer

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.Charset
import java.util.UUID

object BluetoothPrinterManager {
    private const val PREFS = "bmax_printer_prefs"
    private const val KEY_PAPER_WIDTH = "paper_width"
    private const val KEY_LAST_ADDRESS = "last_printer_address"
    private const val KEY_LAST_NAME = "last_printer_name"

    private val sppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private var socket: BluetoothSocket? = null
    private var deviceAddress: String? = null
    private var deviceName: String? = null

    fun isConnected(): Boolean = socket?.isConnected == true
    fun connectedName(): String? = deviceName

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getPaperWidth(context: Context): Int = prefs(context).getInt(KEY_PAPER_WIDTH, 58)

    fun setPaperWidth(context: Context, width: Int) {
        prefs(context).edit().putInt(KEY_PAPER_WIDTH, width).apply()
    }

    /** Adapter Bluetooth aktif? dipakai layar cetak untuk memutuskan perlu dialog aktifkan Bluetooth. */
    fun isBluetoothEnabled(context: Context): Boolean = try {
        adapter(context)?.isEnabled == true
    } catch (_: Exception) {
        false
    }

    /** Printer terakhir yang dipilih biller (disimpan saat memilih, dipakai untuk auto-reconnect). */
    fun savedPrinterName(context: Context): String? =
        prefs(context).getString(KEY_LAST_NAME, null)?.takeIf { it.isNotBlank() }

    fun savedPrinterAddress(context: Context): String? =
        prefs(context).getString(KEY_LAST_ADDRESS, null)?.takeIf { it.isNotBlank() }

    private fun adapter(context: Context): BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager)?.adapter
            ?: BluetoothAdapter.getDefaultAdapter()

    private fun rememberPrinter(context: Context, address: String, name: String?) {
        prefs(context).edit()
            .putString(KEY_LAST_ADDRESS, address)
            .putString(KEY_LAST_NAME, name ?: address)
            .apply()
    }

    private fun forgetPrinter(context: Context) {
        prefs(context).edit().remove(KEY_LAST_ADDRESS).remove(KEY_LAST_NAME).apply()
    }

    /**
     * Koneksi yang dibutuhkan tombol CETAK: kalau sudah tersambung langsung OK; kalau belum,
     * sambungkan lagi ke printer terakhir yang dipilih. Gagal = layar cetak perlu menampilkan
     * pemilih printer (bukan langsung mencetak ke printer yang salah).
     */
    suspend fun ensureConnected(context: Context): Result<Unit> {
        if (isConnected()) return Result.success(Unit)
        if (!isBluetoothEnabled(context)) {
            return Result.failure(IllegalStateException("Bluetooth belum aktif."))
        }
        deviceAddress?.let { address ->
            adapter(context)?.getRemoteDevice(address)?.let { return connect(context, it) }
        }
        val saved = savedPrinterAddress(context)
            ?: return Result.failure(IllegalStateException("Printer belum dipilih."))
        val device = try {
            adapter(context)?.getRemoteDevice(saved)
        } catch (_: Exception) {
            null
        } ?: return Result.failure(IllegalStateException("Printer terakhir tidak ditemukan."))
        return connect(context, device)
    }

    @SuppressLint("MissingPermission")
    fun pairedDevices(context: Context): List<BluetoothDevice> {
        return try {
            adapter(context)?.bondedDevices?.sortedBy { it.name ?: it.address }?.toList().orEmpty()
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    /** Sambungkan [device] sekaligus menyimpannya sebagai printer aktif cetak berikutnya. */
    suspend fun connect(context: Context, device: BluetoothDevice): Result<Unit> {
        val result = connect(device)
        if (result.isSuccess) rememberPrinter(context, device.address, deviceName)
        return result
    }

    @SuppressLint("MissingPermission")
    suspend fun connect(device: BluetoothDevice): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            socket?.close()
            val created = device.createRfcommSocketToServiceRecord(sppUuid)
            created.connect()
            socket = created
            deviceAddress = device.address
            deviceName = device.name ?: device.address
            Result.success(Unit)
        } catch (e: SecurityException) {
            Result.failure(IllegalStateException("Izin Bluetooth tidak tersedia."))
        } catch (e: IOException) {
            socket = null
            deviceAddress = null
            deviceName = null
            Result.failure(e)
        }
    }

    suspend fun disconnect() = withContext(Dispatchers.IO) {
        try { socket?.close() } catch (_: IOException) { }
        socket = null
        deviceAddress = null
        deviceName = null
    }

    /** Putuskan koneksi DAN lupakan printer aktif sehingga cetak berikutnya memilih printer ulang. */
    suspend fun disconnect(context: Context) {
        disconnect()
        withContext(Dispatchers.IO) { forgetPrinter(context) }
    }

    private val printMutex = Mutex()

    /** Susun seluruh perintah ESC/POS dalam satu buffer (bukan tulis per baris). */
    private fun buildTextPayload(text: String): ByteArray {
        val payload = ByteArrayOutputStream(text.length + 64)
        payload.write(byteArrayOf(0x1B, 0x40)) // ESC @ init
        // Seluruh baris dicetak dengan ukuran huruf NORMAL (tidak ada GS ! double-height):
        // ADMIN BANK dan TOTAL BAYAR seragam dengan baris lain di struk.
        text.lines().forEach { rawLine ->
            payload.write(rawLine.toByteArray(Charset.forName("UTF-8")))
            payload.write(0x0A)
        }
        payload.write("\n\n".toByteArray(Charset.forName("UTF-8")))
        payload.write(byteArrayOf(0x1D, 0x56, 0x00)) // cut
        return payload.toByteArray()
    }

    /** Tulis satu payload utuh lalu flush; IOException diteruskan ke pemanggil. */
    private fun writeTextPayload(target: BluetoothSocket, payload: ByteArray) {
        val output = target.outputStream
        output.write(payload)
        output.flush()
    }

    /**
     * Sambungkan ulang ke printer terakhir yang dipakai. Diperlukan karena banyak printer
     * thermal menutup sesi Bluetooth setelah perintah cut: `socket.isConnected` masih true,
     * tetapi tulis berikutnya gagal "Broken pipe".
     */
    @SuppressLint("MissingPermission")
    private suspend fun reconnectLastPrinter(context: Context): Result<Unit> {
        val address = deviceAddress?.takeIf { it.isNotBlank() }
            ?: savedPrinterAddress(context)
            ?: return Result.failure(IllegalStateException("Printer belum dipilih."))
        val device = try {
            adapter(context)?.getRemoteDevice(address)
        } catch (_: Exception) {
            null
        } ?: return Result.failure(IllegalStateException("Printer terakhir tidak ditemukan."))
        return connect(context, device)
    }

    /**
     * Cetak teks dengan reconnect + retry satu kali. Ini yang membuat cetak struk kedua (dan
     * seterusnya) tetap berhasil meskipun printer sudah menutup sesi setelah cetakan pertama.
     */
    suspend fun printText(context: Context, text: String): Result<Unit> = withContext(Dispatchers.IO) {
        printMutex.withLock {
            val payload = buildTextPayload(text)
            var current = socket
            if (current == null || !current.isConnected) {
                reconnectLastPrinter(context)
                current = socket
            }
            if (current == null || !current.isConnected) {
                return@withLock Result.failure(IllegalStateException("Printer belum terhubung."))
            }
            try {
                writeTextPayload(current, payload)
                Result.success(Unit)
            } catch (e: SecurityException) {
                Result.failure(IllegalStateException("Izin Bluetooth tidak tersedia."))
            } catch (e: IOException) {
                // Sesi lama sudah ditutup printer. Tutup sisa socket, beri jeda singkat agar
                // stack Bluetooth melepas link, lalu sambung ulang dan ulangi SEKALI.
                try { current.close() } catch (_: IOException) { }
                socket = null
                delay(250)
                val retry = reconnectLastPrinter(context)
                val fresh = socket
                if (retry.isFailure || fresh == null || !fresh.isConnected) {
                    Result.failure(
                        IllegalStateException(
                            "Printer terputus: ${e.message ?: "koneksi gagal"}. Sambungkan ulang lalu cetak lagi."
                        )
                    )
                } else {
                    try {
                        writeTextPayload(fresh, payload)
                        Result.success(Unit)
                    } catch (e2: IOException) {
                        try { fresh.close() } catch (_: IOException) { }
                        socket = null
                        Result.failure(
                            IllegalStateException(
                                "Printer terputus saat mencetak: ${e2.message ?: "koneksi gagal"}. Sambungkan ulang lalu cetak lagi."
                            )
                        )
                    } catch (e2: SecurityException) {
                        Result.failure(IllegalStateException("Izin Bluetooth tidak tersedia."))
                    }
                }
            }
        }
    }

    suspend fun printReceipt(
        context: Context,
        customerId: String,
        customerName: String,
        period: String,
        billAmount: Long,
        penalty: Long,
        total: Long,
        method: String,
        transactionId: String,
        date: String
    ): Result<Unit> {
        val body = buildString {
            appendLine("BMAX SUPER APPS")
            appendLine("Bukti Pembayaran")
            appendLine("--------------------------------")
            appendLine("ID Pelanggan : $customerId")
            appendLine("Nama         : $customerName")
            appendLine("Bulan/Tahun  : $period")
            appendLine("Tagihan      : Rp ${formatRupiah(billAmount)}")
            appendLine("Denda        : Rp ${formatRupiah(penalty)}")
            appendLine("Total Bayar  : Rp ${formatRupiah(total)}")
            appendLine("Metode       : $method")
            appendLine("Transaksi    : $transactionId")
            appendLine("Tanggal      : $date")
            appendLine("--------------------------------")
            appendLine("Terima kasih")
        }
        return printText(context, body)
    }

    @SuppressLint("MissingPermission")
    suspend fun printBitmap(context: Context, bitmap: android.graphics.Bitmap): Result<Unit> = withContext(Dispatchers.IO) {
        var current = socket
        if (current == null || !current.isConnected) {
            val lastAddress = deviceAddress
            if (lastAddress != null) {
                try {
                    val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager)?.adapter
                        ?: BluetoothAdapter.getDefaultAdapter()
                    val device = adapter?.getRemoteDevice(lastAddress)
                    if (device != null) {
                        connect(device).getOrThrow()
                        current = socket
                    }
                } catch (e: Exception) {
                    // Ignored
                }
            }
            if (current == null || !current.isConnected) {
                return@withContext Result.failure(IllegalStateException("Printer belum terhubung."))
            }
        }
        if (bitmap.isRecycled) {
            return@withContext Result.failure(IllegalArgumentException("Data invoice sudah tidak tersedia."))
        }

        try {
            val width = bitmap.width
            val height = bitmap.height
            if (width <= 0 || height <= 0) {
                return@withContext Result.failure(IllegalArgumentException("Ukuran invoice tidak valid."))
            }

            val widthBytes = (width + 7) / 8
            require(widthBytes <= 0xFFFF && height <= 0xFFFF) {
                "Ukuran invoice terlalu besar untuk printer thermal."
            }

            // Build the whole ESC/POS frame in memory first. Sending one compact
            // payload is dramatically faster than thousands of single-byte writes.
            val payload = ByteArrayOutputStream(12 + (widthBytes * height))
            payload.write(byteArrayOf(
                0x1D, 0x76, 0x30, 0x00,
                (widthBytes and 0xFF).toByte(), ((widthBytes ushr 8) and 0xFF).toByte(),
                (height and 0xFF).toByte(), ((height ushr 8) and 0xFF).toByte()
            ))

            val pixels = IntArray(width)
            for (y in 0 until height) {
                bitmap.getPixels(pixels, 0, width, 0, y, width, 1)
                for (xByte in 0 until widthBytes) {
                    var b = 0
                    val base = xByte * 8
                    for (bit in 0..7) {
                        val x = base + bit
                        if (x < width) {
                            val color = pixels[x]
                            val r = android.graphics.Color.red(color)
                            val g = android.graphics.Color.green(color)
                            val bl = android.graphics.Color.blue(color)
                            val luminance = (r * 299 + g * 587 + bl * 114) / 1000
                            if (luminance < 128) {
                                b = b or (1 shl (7 - bit))
                            }
                        }
                    }
                    payload.write(b)
                }
            }

            payload.write(byteArrayOf(0x0A, 0x0A, 0x0A, 0x0A))
            current.outputStream.write(payload.toByteArray())
            current.outputStream.flush()
            Result.success(Unit)
        } catch (e: SecurityException) {
            Result.failure(IllegalStateException("Izin Bluetooth tidak tersedia."))
        } catch (e: IOException) {
            // Clear stale connection state so the next attempt can reconnect cleanly, but keep address.
            try { current.close() } catch (_: IOException) { }
            socket = null
            Result.failure(IllegalStateException("Printer terputus saat mencetak: ${e.message ?: "koneksi gagal"}"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun formatRupiah(value: Long): String = java.text.NumberFormat.getNumberInstance(java.util.Locale("id", "ID")).format(value)
}
