package com.ichi.game

import android.app.Application
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import com.ichi.core.ClientSession
import com.ichi.core.ConfigJson
import com.ichi.core.DEFAULT_PORT
import com.ichi.core.GameConfig
import com.ichi.core.fromOlderApp
import com.ichi.core.HostSession
import com.ichi.core.Session
import com.ichi.game.ui.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.IOException

enum class Screen { HOME, JOIN, RULES, GUIDE, WALKTHROUGH, TABLE }

/** Goes up when defaults change, so that saved rules can follow. */
private const val RULES = 3

class AppModel(app: Application) : AndroidViewModel(app) {
  private val prefs = app.getSharedPreferences("ichi", 0)
  /** Outlives the view model just long enough for sessions to say goodbye to their peers. */
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  val lan = Lan(app)

  val screen = MutableStateFlow(Screen.HOME)
  val name = MutableStateFlow(prefs.getString("name", "") ?: "")
  val config = MutableStateFlow(prefs.getString("config", null)?.let { runCatching { ConfigJson.decode(it) }.getOrNull() }?.let { val saved = prefs.getInt("rules", 1); if (saved < RULES) it.fromOlderApp(saved) else it } ?: GameConfig())
  val session = MutableStateFlow<Session?>(null)
  /** "address:port" while the table is open to the network; empty if this phone has no Wi-Fi or hotspot address yet. */
  val address = MutableStateFlow<String?>(null)
  val notice = MutableStateFlow<String?>(null)

  /** Set once someone finishes the walkthrough or chooses to skip it. */
  val learned = MutableStateFlow(prefs.getBoolean("learned", false))

  fun setLearned() {
    learned.value = true
    prefs.edit { putBoolean("learned", true) }
  }

  init { Motion.wanted = if (prefs.contains("motion")) prefs.getBoolean("motion", false) else null }

  fun setMotion(on: Boolean) {
    Motion.wanted = on
    prefs.edit { putBoolean("motion", on) }
  }

  private val playerName get() = name.value.ifBlank { "Player" }

  fun setName(value: String) {
    name.value = value.take(14)
    prefs.edit { putString("name", name.value) }
  }

  fun setConfig(value: GameConfig) {
    config.value = value.sanitized()
    prefs.edit { putString("config", ConfigJson.encode(config.value)).putInt("rules", RULES) }
    (session.value as? HostSession)?.setConfig(config.value)
  }

  fun hostTable(bots: Int, overWifi: Boolean) {
    leaveTable()
    val host = HostSession(scope, playerName, config.value)
    repeat(bots) { host.addBot() }
    session.value = host
    screen.value = Screen.TABLE
    if (overWifi) openToWifi()
  }

  fun openToWifi() {
    val host = session.value as? HostSession ?: return
    if (address.value != null) return
    scope.launch(Dispatchers.IO) {
      try {
        val port = host.listen()
        if (session.value !== host) return@launch
        lan.announce("$playerName's table", port)
        TableService.start(getApplication())
        // The address changes when Wi-Fi or the hotspot is switched on or off.
        while (session.value === host) {
          address.value = lan.localAddress()?.let { "$it:$port" } ?: ""
          delay(2_000)
        }
        if (session.value == null) {
          address.value = null
          TableService.stop(getApplication())
        }
      } catch (_: IOException) {
        notice.value = "Couldn't open the table to the network"
      }
    }
  }

  fun join(hosts: List<String>, port: Int) {
    leaveTable()
    session.value = ClientSession(scope, hosts, port, playerName)
    screen.value = Screen.TABLE
  }

  /** Accepts "192.168.1.20" or "192.168.1.20:47474". Returns false if it is neither. */
  fun joinByAddress(text: String): Boolean {
    val parts = text.trim().split(':')
    val port = if (parts.size == 1) DEFAULT_PORT else parts[1].toIntOrNull()
    if (parts.size > 2 || port == null || port !in 1..65535 || !parts[0].matches(Regex("[A-Za-z0-9.-]+"))) return false
    join(listOf(parts[0]), port)
    return true
  }

  fun leaveTable() {
    val old = session.value
    session.value = null
    address.value = null
    lan.stopAnnouncing()
    TableService.stop(getApplication())
    if (old != null) scope.launch(Dispatchers.IO) { old.close() }
    screen.value = Screen.HOME
  }

  override fun onCleared() {
    leaveTable()
    lan.stopSearching()
  }
}
