package com.shopkeeper.mobileshop.utils

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.util.UUID

object BluetoothPrinterManager {
    private val PRINTER_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val socketLock = Any()
    private var bluetoothSocket: BluetoothSocket? = null
    private var outputStream: OutputStream? = null

    fun hasBluetoothPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun closeQuietly() {
        runCatching { outputStream?.close() }
        runCatching { bluetoothSocket?.close() }
        outputStream = null
        bluetoothSocket = null
    }

    @SuppressLint("MissingPermission")
    fun getPairedPrinters(context: Context): List<BluetoothDevice> {
        if (!hasBluetoothPermission(context)) return emptyList()
        return try {
            val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                ?: return emptyList()
            val adapter = bluetoothManager.adapter ?: return emptyList()
            if (!adapter.isEnabled) return emptyList()
            val bonded = adapter.bondedDevices ?: return emptyList()
            bonded.filter {
                val name = it.name?.uppercase() ?: ""
                name.contains("PRINTER") || name.contains("POS") || name.contains("MTP") ||
                    name.contains("THERMAL") || name.contains("BT")
            }.ifEmpty { bonded.toList() }
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun connectAndPrint(context: Context, deviceAddress: String, textToPrint: String): Boolean =
        withContext(Dispatchers.IO) {
            if (!hasBluetoothPermission(context)) return@withContext false
            synchronized(socketLock) {
                try {
                    val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                        ?: return@withContext false
                    val adapter = bluetoothManager.adapter ?: return@withContext false
                    if (!adapter.isEnabled) return@withContext false
                    val device = adapter.getRemoteDevice(deviceAddress)

                    closeQuietly()

                    val socket = device.createRfcommSocketToServiceRecord(PRINTER_UUID)
                    bluetoothSocket = socket
                    socket.connect()
                    val out = socket.outputStream ?: run {
                        closeQuietly()
                        return@withContext false
                    }
                    outputStream = out

                    out.write(byteArrayOf(0x1B, 0x40))
                    out.write(textToPrint.toByteArray(Charsets.UTF_8))
                    out.write("\n\n\n".toByteArray(Charsets.UTF_8))
                    out.write(byteArrayOf(0x1D, 0x56, 0x42, 0x00))
                    out.flush()
                    Thread.sleep(500)
                    closeQuietly()
                    true
                } catch (e: Exception) {
                    e.printStackTrace()
                    closeQuietly()
                    false
                }
            }
        }

    @SuppressLint("MissingPermission")
    fun showPrinterSelectionDialog(context: Context, onPrinterSelected: (String) -> Unit) {
        if (!hasBluetoothPermission(context)) {
            Toast.makeText(context, "Bluetooth permission is required to select a printer. Please grant Nearby Devices permission in app settings.", Toast.LENGTH_LONG).show()
            return
        }
        val printers = getPairedPrinters(context)
        if (printers.isEmpty()) {
            Toast.makeText(context, "No paired Bluetooth printers found.", Toast.LENGTH_LONG).show()
            return
        }
        val printerNames = printers.map { "${it.name ?: "Printer"}\n${it.address}" }.toTypedArray()
        MaterialAlertDialogBuilder(context)
            .setTitle("Select Bluetooth Printer")
            .setItems(printerNames) { _, which ->
                val address = printers[which].address
                AppPreferences.setBluetoothPrinterAddress(context, address)
                onPrinterSelected(address)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
