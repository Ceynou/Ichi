package com.ichi.game

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import com.ichi.core.Connection
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** A table that can be reached over Bluetooth. [hops] is 0 at the host, and one more for each phone in between. */
data class NearbyTable(val id: Int, val name: String, val hops: Int)

/**
 * Tables over Bluetooth, without Wi-Fi and without pairing. Phones announce the table they sit at and take in others, so a
 * phone that is too far from the host joins through one in between. Needs Android 10.
 */
@SuppressLint("MissingPermission") // [missingPermissions] is asked for before anything here is used.
class Nearby(private val context: Context) {
  /** One phone that leads to a table. */
  private class Way(val table: NearbyTable, val device: BluetoothDevice, val port: Int, val strength: Int, val seen: Long)

  private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
  private val ways = MutableStateFlow<Map<String, Way>>(emptyMap())
  val found = MutableStateFlow<List<NearbyTable>>(emptyList())
  /** Whether this phone is announcing a table. */
  val open = MutableStateFlow(false)
  private var server: BluetoothServerSocket? = null
  private var announcing: AdvertiseCallback? = null
  private var scanning: ScanCallback? = null
  private var searches = 0

  val available get() = Build.VERSION.SDK_INT >= 29 && adapter != null && context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
  val isOn get() = try { adapter?.isEnabled == true } catch (_: SecurityException) { false }
  /** Over how many phones the host was reached last. */
  @Volatile var hops = 0
    private set

  fun missingPermissions(): List<String> = (if (Build.VERSION.SDK_INT >= 31) listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT)
    else listOf(Manifest.permission.ACCESS_FINE_LOCATION)).filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

  /** Announces [table] and hands every phone that connects to [accept]. Returns false if Bluetooth can't do that. */
  @Synchronized fun open(table: NearbyTable, accept: (Connection) -> Unit): Boolean {
    close()
    if (!available || Build.VERSION.SDK_INT < 29) return false
    try {
      val advertiser = adapter?.bluetoothLeAdvertiser ?: return false
      val socket = adapter.listenUsingInsecureL2capChannel()
      server = socket
      thread(name = "bluetooth door", isDaemon = true) {
        while (true) {
          val s = try { socket.accept() } catch (_: IOException) { break }
          try { accept(BluetoothConnection(s)) } catch (_: IOException) {}
        }
      }
      val facts = ByteBuffer.allocate(7).put(VERSION).putInt(table.id).put(socket.psm.toByte()).put(table.hops.toByte()).array()
      val callback = object : AdvertiseCallback() {
        override fun onStartSuccess(settings: AdvertiseSettings) { open.value = true }
        override fun onStartFailure(code: Int) { Log.w(TAG, "Announce failed: $code") }
      }
      announcing = callback
      advertiser.startAdvertising(
        AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY).setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH).setConnectable(true).build(),
        AdvertiseData.Builder().addServiceData(SERVICE, facts).build(),
        AdvertiseData.Builder().addManufacturerData(NAME, short(table.name)).build(), callback)
      return true
    } catch (e: IOException) { Log.w(TAG, "Can't open", e) } catch (e: RuntimeException) { Log.w(TAG, "Can't open", e) }
    close()
    return false
  }

  @Synchronized fun close() {
    announcing?.let { try { adapter?.bluetoothLeAdvertiser?.stopAdvertising(it) } catch (_: RuntimeException) {} }
    announcing = null
    try { server?.close() } catch (_: IOException) {}
    server = null
    open.value = false
  }

  /** Calls may overlap; the last one to stop ends the search. */
  @Synchronized fun search() {
    searches++
    if (scanning != null || !available) return
    val callback = object : ScanCallback() {
      override fun onScanResult(type: Int, r: ScanResult) {
        val b = r.scanRecord?.getServiceData(SERVICE)?.takeIf { it.size >= 7 && it[0] == VERSION }?.let(ByteBuffer::wrap) ?: return
        b.get()
        val id = b.getInt(); val port = b.get().toInt() and 0xff; val hops = b.get().toInt()
        val name = r.scanRecord?.getManufacturerSpecificData(NAME)?.toString(Charsets.UTF_8) ?: "A table"
        val now = System.currentTimeMillis()
        ways.update { old -> old.filterValues { now - it.seen < STALE } + (r.device.address to Way(NearbyTable(id, name, hops), r.device, port, r.rssi, now)) }
        found.value = ways.value.values.groupBy { it.table.id }.map { (_, all) -> all.minBy { it.table.hops }.table }.sortedBy { it.id }
      }
      override fun onScanFailed(code: Int) { Log.w(TAG, "Search failed: $code") }
    }
    try {
      val scanner = adapter?.bluetoothLeScanner ?: return
      scanner.startScan(listOf(ScanFilter.Builder().setServiceData(SERVICE, byteArrayOf(VERSION), byteArrayOf(-1)).build()), ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
      scanning = callback
    } catch (e: RuntimeException) { Log.w(TAG, "Can't search", e) }
  }

  @Synchronized fun stopSearching() {
    searches = (searches - 1).coerceAtLeast(0)
    if (searches > 0) return
    scanning?.let { try { adapter?.bluetoothLeScanner?.stopScan(it) } catch (_: RuntimeException) {} }
    scanning = null
    found.value = emptyList()
  }

  /** Connects to table [id] by the shortest way that works. Blocks, for a few seconds if the table has to be found first. */
  fun dial(id: Int): Connection {
    if (Build.VERSION.SDK_INT < 29) throw IOException("Too old")
    val since = System.currentTimeMillis()
    search()
    try {
      val tried = mutableSetOf<String>()
      var last = IOException("Table not found")
      while (System.currentTimeMillis() - since < 8_000) {
        val way = ways.value.values.filter { it.table.id == id && it.device.address !in tried && System.currentTimeMillis() - it.seen < 4_000 }
          .sortedWith(compareBy({ it.table.hops }, { -it.strength })).firstOrNull()
        if (way == null) { Thread.sleep(200); continue }
        tried += way.device.address
        try {
          val s = way.device.createInsecureL2capChannel(way.port)
          try { s.connect() } catch (e: IOException) { s.close(); throw e }
          hops = way.table.hops + 1
          return BluetoothConnection(s)
        } catch (e: IOException) { Log.i(TAG, "No way through ${way.table.hops}: ${e.message}"); last = e }
      }
      throw last
    } finally { stopSearching() }
  }

  private fun short(name: String): ByteArray {
    var s = name
    while (s.toByteArray().size > 26) s = s.dropLast(1)
    return s.toByteArray()
  }

  private companion object {
    const val TAG = "IchiNearby"
    const val VERSION: Byte = 1
    /** The number set aside for things without a maker. */
    const val NAME = 0xFFFF
    const val STALE = 12_000L
    val SERVICE: ParcelUuid = ParcelUuid.fromString("6d3f1c1e-51c4-4a0e-9d0b-1c41a7be1c51")
  }
}

private class BluetoothConnection(private val socket: BluetoothSocket) : Connection {
  override val input = socket.inputStream
  override val output = socket.outputStream
  override fun close() = try { socket.close() } catch (_: IOException) {}
}
