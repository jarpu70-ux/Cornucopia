package com.muse.niimbot

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Finds and connects to a paired NIIMBOT printer over SPP, with the fallback behavior
 * [BluetoothAdapter.getBondedDevices] alone doesn't give you: that call reflects pairing,
 * not reachability, so a paired-but-powered-off printer still shows up in it. This tries
 * the last successfully-connected device first, then falls through every other paired
 * NIIMBOT-looking device in turn, skipping ones that fail to connect instead of giving up
 * on the first candidate.
 *
 * Public since 1.1 -- part of the headless API. Used internally by `NiimbotPrintSession`
 * (in niimbot-print-sdk) and available directly here if you need finer control over
 * device selection than that wrapper gives you.
 */
class NiimbotPrinterConnector(
    private val context: Context,
    private val store: LastDeviceStore = SharedPreferencesLastDeviceStore(context),
) {

    /**
     * Pluggable persistence for the last-connected device's address. Swap this for your
     * own store (a database, a sync-backed preference, etc.) if `SharedPreferences`
     * doesn't fit; [SharedPreferencesLastDeviceStore] covers the common case.
     */
    interface LastDeviceStore {
        var lastDeviceAddress: String?
    }

    /** Default [LastDeviceStore]: one `SharedPreferences` file, private to this app. */
    class SharedPreferencesLastDeviceStore(context: Context) : LastDeviceStore {
        private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        override var lastDeviceAddress: String?
            get() = prefs.getString(KEY_ADDRESS, null)
            set(value) {
                prefs.edit().putString(KEY_ADDRESS, value).apply()
            }

        private companion object {
            const val PREFS_NAME = "niimbot_connector"
            const val KEY_ADDRESS = "last_device_address"
        }
    }

    /** The device this connector last successfully connected to, if any. */
    val lastDeviceAddress: String? get() = store.lastDeviceAddress

    /**
     * Bonded devices that look like a NIIMBOT printer (name contains "niimbot" or "d110",
     * case-insensitive), sorted with the last-used device first when it's among them.
     *
     * This reflects pairing, not reachability -- a powered-off printer is still in this
     * list. Use [connect] to actually find one that responds right now.
     */
    @SuppressLint("MissingPermission")
    fun bondedCandidates(): List<BluetoothDevice> {
        val adapter = bluetoothAdapter() ?: return emptyList()
        val remembered = store.lastDeviceAddress
        return adapter.bondedDevices
            .filter { it.looksLikeNiimbot() }
            .sortedByDescending { it.address == remembered }
    }

    /**
     * Tries [bondedCandidates] in order -- last-used first -- and returns the first
     * [NiimbotTransport] that actually connects. A candidate that fails to connect
     * (powered off, out of range) is skipped, not treated as a fatal error, so one
     * unreachable paired printer never prevents this from finding another that works.
     *
     * If no reachable Classic device exists, scans for the D110_M's BLE advertisement
     * and connects through its GATT serial characteristic. This covers units which the
     * NIIMBOT app can see but Android does not expose in [bondedCandidates].
     */
    @SuppressLint("MissingPermission")
    suspend fun connect(scope: CoroutineScope): NiimbotTransport {
        val adapter = bluetoothAdapter() ?: throw NiimbotException("Bluetooth is not available on this device")
        if (!adapter.isEnabled) throw NiimbotException("Bluetooth is turned off")

        val candidates = bondedCandidates()
        var lastError: Exception? = null
        for (device in candidates) {
            val transport = SppTransport(adapter, device, scope)
            try {
                transport.connect()
                store.lastDeviceAddress = device.address
                return transport
            } catch (e: Exception) {
                lastError = e
                runCatching { transport.close() }
            }
        }

        val classicError = lastError?.let { "Classic: ${chain(it)}" }
        var bleError: Exception? = null
        // Dual-mode printers usually use the same address for BLE: try the paired
        // device directly over GATT before scanning for advertisements.
        for (paired in candidates) {
            val transport = BleTransport(context, paired, scope)
            try {
                transport.connect()
                store.lastDeviceAddress = paired.address
                return transport
            } catch (error: Exception) {
                bleError = error
                runCatching { transport.close() }
            }
        }
        val pairedBleError = bleError?.let { "BLE directo: ${chain(it)}" }
        val device = try {
            scanForBlePrinter(adapter, candidates.map { it.address }.toSet())
        } catch (error: Exception) {
            throw NiimbotException(
                listOfNotNull(
                    "No NIIMBOT printer could be reached over Bluetooth Classic or BLE",
                    classicError,
                    pairedBleError,
                    "BLE: ${chain(error)}",
                ).joinToString(" | "),
                error,
            )
        }
        // Some phones reject a GATT connection issued right after stopping the scan
        // (status 133). Wait a moment and retry once before giving up.
        for (attempt in 1..2) {
            val transport = BleTransport(context, device, scope)
            try {
                if (attempt > 1) delay(800) else delay(300)
                transport.connect()
                store.lastDeviceAddress = device.address
                return transport
            } catch (error: Exception) {
                bleError = error
                runCatching { transport.close() }
            }
        }
        throw NiimbotException(
            listOfNotNull(
                "No NIIMBOT printer could be reached over Bluetooth Classic or BLE",
                classicError,
                pairedBleError,
                "BLE ${device.address}: ${bleError?.let { chain(it) }}",
            ).joinToString(" | "),
            bleError,
        )
    }

    private fun chain(error: Throwable): String {
        val parts = ArrayList<String>()
        var e: Throwable? = error
        while (e != null && parts.size < 4) {
            parts.add(e.message ?: e.javaClass.simpleName)
            e = e.cause
        }
        return parts.joinToString(" <- ")
    }

    @SuppressLint("MissingPermission")
    private suspend fun scanForBlePrinter(adapter: BluetoothAdapter, knownAddresses: Set<String> = emptySet()): BluetoothDevice {
        val scanner = adapter.bluetoothLeScanner
            ?: throw NiimbotException("BLE scanner is not available")
        val seen = LinkedHashSet<String>()
        val device = withTimeoutOrNull(12_000) {
            suspendCancellableCoroutine { continuation ->
                lateinit var callback: ScanCallback
                callback = object : ScanCallback() {
                    override fun onScanResult(callbackType: Int, result: ScanResult) {
                        val advertised = result.scanRecord?.deviceName
                        val systemName = runCatching { result.device.name }.getOrNull()
                        if (seen.size < 12) seen.add(advertised ?: systemName ?: result.device.address)
                        if (!looksLikeNiimbot(advertised) && !looksLikeNiimbot(systemName) &&
                            result.device.address !in knownAddresses) return
                        runCatching { scanner.stopScan(this) }
                        if (continuation.isActive) continuation.resume(result.device)
                    }

                    override fun onScanFailed(errorCode: Int) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(
                                NiimbotException("BLE scan failed with code $errorCode")
                            )
                        }
                    }
                }
                continuation.invokeOnCancellation { runCatching { scanner.stopScan(callback) } }
                val settings = ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .build()
                scanner.startScan(null, settings, callback)
            }
        }
        return device ?: throw NiimbotException(
            "BLE scan timed out without finding a NIIMBOT printer; devices seen: " +
                (if (seen.isEmpty()) "none" else seen.joinToString(", "))
        )
    }

    private fun bluetoothAdapter(): BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private fun BluetoothDevice.looksLikeNiimbot(): Boolean {
        return looksLikeNiimbot(name)
    }

    private fun looksLikeNiimbot(name: String?): Boolean {
        val n = name?.lowercase().orEmpty()
        // D110_M advertises "D110_M-…", D11_H advertises "D11_H-…".
        return n.contains("niimbot") || n.contains("d110") || n.contains("d11_h") || n.contains("d11h") || n.startsWith("d11")
    }
}
