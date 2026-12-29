package com.ichi.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** The table after one change. [view] holds every hand, and only what is new in its log and happenings. */
@Serializable
data class Frame(val atMs: Long, val view: GameView)

/** A whole game, to be watched again from any seat. */
@Serializable
data class Recording(
  val startedAt: Long,
  val config: GameConfig,
  /** The seat of whoever saved it. */
  val seat: Int,
  val frames: List<Frame>,
) {
  val players get() = frames.first().view.players
  val lengthMs get() = frames.last().atMs
  val turns get() = frames.last().view.turn
  /** Null if the game was left before its end. */
  val ranking get() = (frames.last().view.phase as? Phase.Over)?.ranking

  /** Frame [i] as [seat] would have seen it with every hand open. */
  fun view(i: Int, seat: Int = this.seat): GameView {
    val v = frames[i].view
    val log = ArrayDeque<LogEntry>(); val whats = ArrayDeque<Happening>()
    var j = i
    while (j >= 0 && (log.size < 40 || whats.size < 32)) {
      if (log.size < 40) log.addAll(0, frames[j].view.log)
      if (whats.size < 32) whats.addAll(0, frames[j].view.happenings)
      j--
    }
    return v.copy(you = seat, hand = v.hands[seat].orEmpty(), log = log.takeLast(40), happenings = whats.takeLast(32), remainingMs = null, totalMs = null)
  }

  fun encode(): ByteArray = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).bufferedWriter().use { it.write(json.encodeToString(serializer(), this)) } }.toByteArray()

  companion object {
    private val json = Json { ignoreUnknownKeys = true; classDiscriminator = "_t" }
    private const val MAX_BYTES = 64 * 1024 * 1024

    /** Throws IOException if [bytes] aren't a recording. */
    fun decode(bytes: ByteArray): Recording {
      val text = GZIPInputStream(ByteArrayInputStream(bytes)).use { zip ->
        val out = ByteArrayOutputStream(); val buf = ByteArray(16 * 1024)
        while (true) { val n = zip.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > MAX_BYTES) throw IOException("Recording too long") }
        out.toString("UTF-8")
      }
      return try { json.decodeFromString(serializer(), text).also { if (it.frames.isEmpty()) throw IOException("Empty recording") } } catch (e: IllegalArgumentException) { throw IOException("Not a recording", e) }
    }
  }
}

/** Collects the frames of a running game. */
internal class Recorder(private val config: GameConfig, private val startMs: Long) {
  private val startedAt = System.currentTimeMillis()
  private val frames = mutableListOf<Frame>()
  private var logSeq = 0
  private var whatSeq = 0

  fun add(now: Long, v: GameView) {
    if (frames.size >= 5_000) return
    frames += Frame(now - startMs, v.copy(log = v.log.filter { it.seq > logSeq }, happenings = v.happenings.filter { it.seq > whatSeq }))
    logSeq = v.log.lastOrNull()?.seq ?: logSeq
    whatSeq = v.happenings.lastOrNull()?.seq ?: whatSeq
  }

  fun recording(seat: Int) = Recording(startedAt, config, seat, frames.toList())
}
