package com.ichi.game

import com.ichi.game.ui.Look
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.serialization.json.Json
import android.app.Application
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import com.ichi.core.ClientSession
import com.ichi.core.Link
import com.ichi.core.Recording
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

enum class Screen { HOME, JOIN, RULES, GUIDE, WALKTHROUGH, TABLE, REPLAYS, REPLAY }

/** A rule set someone saved under a name. */
data class Preset(val name: String, val config: GameConfig)

/** Goes up when defaults change, so that saved rules can follow. */
private const val RULES = 4

class AppModel(app: Application) : AndroidViewModel(app) {
  private val prefs = app.getSharedPreferences("ichi", 0)
  /** Outlives the view model just long enough for sessions to say goodbye to their peers. */
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  val lan = Lan(app)
  val nearby = Nearby(app)
  val replays = Replays(File(app.filesDir, "replays"))
  /** The recording on screen. */
  val replay = MutableStateFlow<Recording?>(null)
  private var beforeReplay = Screen.HOME

  val screen = MutableStateFlow(Screen.HOME)
  val name = MutableStateFlow(prefs.getString("name", "") ?: "")
  val config = MutableStateFlow(prefs.getString("config", null)?.let { runCatching { ConfigJson.decode(it) }.getOrNull() }?.let { val saved = prefs.getInt("rules", 1); if (saved < RULES) it.fromOlderApp(saved) else it } ?: GameConfig())
  val session = MutableStateFlow<Session?>(null)
  /** "address:port" while the table is open to the network; empty if this phone has no Wi-Fi or hotspot address yet. */
  val address = MutableStateFlow<String?>(null)
  val notice = MutableStateFlow<String?>(null)

  val presets = MutableStateFlow(loadPresets())
  /** The saved rule set that [config] started from, if it did. */
  val preset = MutableStateFlow(prefs.getString("preset", null)?.takeIf { name -> presets.value.any { it.name == name } })

  private fun loadPresets(): List<Preset> = try {
    val saved = prefs.getInt("presets_rules", RULES)
    prefs.getString("presets", null)?.let { Json.decodeFromString<Map<String, String>>(it) }.orEmpty()
      .mapNotNull { (name, c) -> runCatching { Preset(name, ConfigJson.decode(c).let { if (saved < RULES) it.fromOlderApp(saved) else it }.sanitized()) }.getOrNull() }
  } catch (_: IllegalArgumentException) { emptyList() }

  private fun keepPresets(all: List<Preset>, current: String?) {
    presets.value = all; preset.value = current
    prefs.edit { putString("presets", Json.encodeToString(all.associate { it.name to ConfigJson.encode(it.config) })).putInt("presets_rules", RULES).putString("preset", current) }
  }

  /** Saves the rules as they are now. An older set of that name is replaced. */
  fun savePreset(name: String) {
    val new = Preset(name.trim().take(24).ifEmpty { return }, config.value)
    keepPresets(if (presets.value.any { it.name == new.name }) presets.value.map { if (it.name == new.name) new else it } else presets.value + new, new.name)
  }
  fun usePreset(name: String?) {
    keepPresets(presets.value, name)
    presets.value.firstOrNull { it.name == name }?.let { setConfig(it.config) }
  }
  fun renamePreset(old: String, new: String) {
    val to = new.trim().take(24)
    if (to.isNotEmpty() && presets.value.none { it.name == to }) keepPresets(presets.value.map { if (it.name == old) it.copy(name = to) else it }, if (preset.value == old) to else preset.value)
  }
  fun deletePreset(name: String) = keepPresets(presets.value.filter { it.name != name }, preset.value.takeIf { it != name })

  /** Set once someone finishes the walkthrough or chooses to skip it. */
  val learned = MutableStateFlow(prefs.getBoolean("learned", false))

  fun setLearned() {
    learned.value = true
    prefs.edit { putBoolean("learned", true) }
  }

  init {
    Motion.wanted = if (prefs.contains("motion")) prefs.getBoolean("motion", false) else null
    Look.load(prefs)
    scope.launch(Dispatchers.IO) {
      Sounds.open(app)
      replays.load()
      session.collectLatest { s -> s?.recording?.collect { if (it != null) replays.save(it) } }
    }
  }

  fun openReplay(startedAt: Long) {
    scope.launch(Dispatchers.IO) { val r = replays.open(startedAt); if (r != null) show(r) else notice.value = "This game can't be read any more" }
  }
  fun show(r: Recording) { beforeReplay = screen.value; replay.value = r; screen.value = Screen.REPLAY }
  fun closeReplay() { screen.value = beforeReplay; replay.value = null }
  fun deleteReplay(startedAt: Long) { scope.launch(Dispatchers.IO) { replays.delete(startedAt) } }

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

  /** Lets phones without Wi-Fi in. */
  fun openToBluetooth() {
    val host = session.value as? HostSession ?: return
    val table = NearbyTable(Random.nextInt(), "$playerName's table", 0)
    scope.launch(Dispatchers.IO) {
      if (!nearby.open(table, host::accept)) notice.value = "Couldn't open the table over Bluetooth. Check that Bluetooth is on."
      else if (session.value === host) TableService.start(getApplication()) else nearby.close()
    }
  }

  fun joinNearby(table: NearbyTable) {
    leaveTable()
    val s = ClientSession(scope, playerName, "Couldn't reach the table. Check that Bluetooth is on and move closer to someone who is at the table.") { nearby.dial(table.id) }
    session.value = s
    screen.value = Screen.TABLE
    // Whoever is in the table's reach takes in those who aren't.
    scope.launch(Dispatchers.IO) {
      session.takeWhile { it === s }.combine(s.state.map { it.link == Link.ONLINE }.distinctUntilChanged()) { _, online -> online }.distinctUntilChanged().collect { online ->
        if (online) nearby.open(table.copy(hops = nearby.hops), s::relay) else nearby.close()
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
    val unfinished = (old as? HostSession)?.unfinished()
    session.value = null
    address.value = null
    lan.stopAnnouncing()
    TableService.stop(getApplication())
    if (old != null) scope.launch(Dispatchers.IO) { nearby.close(); old.close(); unfinished?.let(replays::save) }
    screen.value = Screen.HOME
  }

  override fun onCleared() {
    leaveTable()
    lan.stopSearching()
    Sounds.close()
  }
}
