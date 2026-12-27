package com.ichi.game

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import java.net.Inet4Address
import java.net.NetworkInterface

data class FoundTable(val name: String, val hosts: List<String>, val port: Int)

/** Announces and finds tables on the local network. Joining by address works even where discovery is blocked. */
class Lan(private val context: Context) {
  private val nsd = context.getSystemService(NsdManager::class.java)
  val found = MutableStateFlow<List<FoundTable>>(emptyList())
  private var registration: NsdManager.RegistrationListener? = null
  private var discovery: NsdManager.DiscoveryListener? = null
  private val toResolve = ArrayDeque<NsdServiceInfo>()
  private var resolving = false

  fun announce(name: String, port: Int) {
    stopAnnouncing()
    val info = NsdServiceInfo().apply { serviceName = name; serviceType = TYPE; setPort(port) }
    val listener = object : NsdManager.RegistrationListener {
      override fun onRegistrationFailed(i: NsdServiceInfo, code: Int) { Log.w(TAG, "Announce failed: $code") }
      override fun onUnregistrationFailed(i: NsdServiceInfo, code: Int) {}
      override fun onServiceRegistered(i: NsdServiceInfo) {}
      override fun onServiceUnregistered(i: NsdServiceInfo) {}
    }
    registration = listener
    nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
  }

  fun stopAnnouncing() {
    registration?.let { runCatching { nsd.unregisterService(it) } }
    registration = null
  }

  fun search() {
    stopSearching()
    found.value = emptyList()
    val listener = object : NsdManager.DiscoveryListener {
      override fun onStartDiscoveryFailed(type: String, code: Int) { Log.w(TAG, "Discovery failed: $code") }
      override fun onStopDiscoveryFailed(type: String, code: Int) {}
      override fun onDiscoveryStarted(type: String) {}
      override fun onDiscoveryStopped(type: String) {}
      override fun onServiceFound(info: NsdServiceInfo) = synchronized(toResolve) { toResolve += info; resolveNext(this) }
      override fun onServiceLost(info: NsdServiceInfo) { found.value = found.value.filter { it.name != info.serviceName } }
    }
    discovery = listener
    nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
  }

  /** Older Android versions can only resolve one service at a time. */
  @Suppress("DEPRECATION")
  private fun resolveNext(owner: NsdManager.DiscoveryListener): Unit = synchronized(toResolve) {
    if (resolving || discovery !== owner) return
    val next = toResolve.removeFirstOrNull() ?: return
    resolving = true
    nsd.resolveService(next, object : NsdManager.ResolveListener {
      override fun onResolveFailed(info: NsdServiceInfo, code: Int) = done()
      override fun onServiceResolved(info: NsdServiceInfo) {
        val addresses = if (Build.VERSION.SDK_INT >= 34) info.hostAddresses else listOfNotNull(info.host)
        val hosts = addresses.sortedByDescending { it is Inet4Address }.mapNotNull { it.hostAddress }
        if (hosts.isNotEmpty() && discovery === owner) found.value = found.value.filter { it.name != info.serviceName } + FoundTable(info.serviceName, hosts, info.port)
        done()
      }
      private fun done() = synchronized(toResolve) {
        resolving = false
        discovery?.let(::resolveNext) ?: Unit
      }
    })
  }

  fun stopSearching() {
    discovery?.let { runCatching { nsd.stopServiceDiscovery(it) } }
    discovery = null
    synchronized(toResolve) { toResolve.clear() }
  }

  /** This phone's address on Wi-Fi or its own hotspot. */
  fun localAddress(): String? = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
      .filter { it.isUp && !it.isLoopback }
      .sortedByDescending { it.name.startsWith("wlan") || it.name.startsWith("ap") || it.name.startsWith("swlan") }
      .flatMap { it.inetAddresses.toList() }
      .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
  }.getOrNull()

  /** The permission to ask for, or null if local network access is already available. */
  fun missingPermission(): String? = Manifest.permission.ACCESS_LOCAL_NETWORK.takeIf {
    Build.VERSION.SDK_INT >= 37 && context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
  }

  private companion object {
    const val TYPE = "_ichi-cards._tcp"
    const val TAG = "IchiLan"
  }
}
