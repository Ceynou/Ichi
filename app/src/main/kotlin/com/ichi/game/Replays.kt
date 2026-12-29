package com.ichi.game

import android.util.Log
import com.ichi.core.Recording
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What the list shows about a saved game. */
@Serializable
data class SavedGame(val startedAt: Long, val names: List<String>, /** Null if it was left early. */ val winner: String?, val turns: Int, val minutes: Int, val place: Int?)

/** The last games played on this phone, each in its own file. Call from a background thread. */
class Replays(private val dir: File) {
  val list = MutableStateFlow<List<SavedGame>>(emptyList())
  private val index get() = File(dir, "index.json")
  private fun file(startedAt: Long) = File(dir, "$startedAt.game")

  @Synchronized fun load() {
    list.value = try { Json.decodeFromString<List<SavedGame>>(index.readText()).filter { file(it.startedAt).exists() } } catch (_: IOException) { emptyList() } catch (_: IllegalArgumentException) { emptyList() }
  }

  @Synchronized fun save(r: Recording) {
    if (list.value.any { it.startedAt == r.startedAt }) return
    try {
      dir.mkdirs()
      file(r.startedAt).writeBytes(r.encode())
      val order = r.ranking
      val names = r.players.map { it.name }
      val game = SavedGame(r.startedAt, names, order?.let { o -> r.players.first { it.id == o[0] }.name }, r.turns, (r.lengthMs / 60_000).toInt(), order?.indexOf(r.seat)?.takeIf { it >= 0 }?.plus(1))
      write(listOf(game) + list.value)
    } catch (e: IOException) { Log.w("Ichi", "Can't save the game", e) }
  }

  fun open(startedAt: Long): Recording? = try { Recording.decode(file(startedAt).readBytes()) } catch (e: IOException) { Log.w("Ichi", "Can't read the game", e); null }

  @Synchronized fun delete(startedAt: Long) { file(startedAt).delete(); try { write(list.value.filter { it.startedAt != startedAt }) } catch (_: IOException) {} }

  private fun write(all: List<SavedGame>) {
    all.drop(MOST).forEach { file(it.startedAt).delete() }
    index.writeText(Json.encodeToString(all.take(MOST)))
    list.value = all.take(MOST)
  }

  companion object { const val MOST = 50 }
}
