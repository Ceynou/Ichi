package com.ichi.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

/** Runs one [GameEngine] in real time: phase timeouts, bots, and a callback after every change. */
class GameHost(
  private val scope: CoroutineScope,
  config: GameConfig,
  seats: List<Seat>,
  private val rng: Random = Random.Default,
  private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
  /** Divides bot thinking time; tests use it to run fast. */
  private val botSpeed: Double = 1.0,
  private val onChange: () -> Unit,
) {
  private val lock = Any()
  private val engine = GameEngine(config, seats, rng, clock())
  private val recorder = Recorder(engine.config, clock())
  private val bots = seats.associate { it.id to Bot(engine.rules, rng) }
  private val botSeats = seats.filter { it.isBot }.map { it.id }.toMutableSet()
  private var timer: Job? = null
  private val thinking = mutableMapOf<Int, Job>()
  private var scheduledPhase = -1
  private var closed = false
  private var revealSeen = 0
  private var revealAt = Long.MIN_VALUE / 2

  val isOver get() = synchronized(lock) { engine.phase is Phase.Over }

  /** Whether anyone but bots can still win. */
  val peopleIn get() = synchronized(lock) { engine.anyPlaying(bots.keys - botSeats) }

  /** The game so far, as seen from [seat]. */
  fun recording(seat: Int) = synchronized(lock) { recorder.recording(seat) }

  private fun record() = recorder.add(clock(), engine.openView(clock()))

  fun start() = synchronized(lock) { record(); schedule() }

  fun view(player: Int): GameView = synchronized(lock) { engine.viewFor(player, clock()) }

  fun submit(player: Int, action: Action, phaseId: Int?): String? {
    synchronized(lock) {
      if (closed) return "The game has ended"
      engine.submit(player, action, clock(), phaseId)?.let { return it }
      record()
      schedule()
    }
    onChange()
    return null
  }

  fun setBot(player: Int, isBot: Boolean) {
    synchronized(lock) {
      engine.setBot(player, isBot)
      record()
      if (isBot) botSeats += player else { botSeats -= player; thinking.remove(player)?.cancel() }
      if (isBot && !closed) think(player)
    }
    onChange()
  }

  fun close() = synchronized(lock) {
    closed = true
    timer?.cancel()
    thinking.values.forEach { it.cancel() }
  }

  private fun schedule() {
    if (closed || engine.phaseId == scheduledPhase) return
    scheduledPhase = engine.phaseId
    val seq = engine.revealSeq
    if (seq != revealSeen) { revealSeen = seq; revealAt = clock() }
    timer?.cancel()
    thinking.values.forEach { it.cancel() }
    thinking.clear()
    engine.deadline?.let { due ->
      timer = scope.launch {
        delay((due - clock()).coerceAtLeast(0) + 1)
        val changed = synchronized(lock) { (!closed && engine.tick(clock())).also { if (it) { record(); schedule() } } }
        if (changed) onChange()
      }
    }
    botSeats.forEach(::think)
  }

  private fun think(player: Int) {
    val bot = bots.getValue(player)
    val seen = engine.viewFor(player, clock())
    // Those who only watch needn't wait as long.
    val peopleIn = engine.anyPlaying(bots.keys - botSeats)
    if (!mustAct(seen)) return
    thinking[player] = scope.launch {
      // People need a moment to read a reveal before a bot moves on.
      val reading = if (seen.phase is Phase.Turn) (READING_MS - (clock() - revealAt)).coerceAtLeast(0) else 0
      delay(((bot.delayFor(seen) + reading) / (if (peopleIn) botSpeed else botSpeed * 2)).toLong())
      val now = view(player)
      if (now.phaseId != seen.phaseId || !mustAct(now)) return@launch
      val action = bot.decide(now) ?: return@launch
      if (submit(player, action, now.phaseId) != null) bot.fallback(now)?.let { submit(player, it, now.phaseId) }
    }
  }

  private companion object { const val READING_MS = 2_200L }

  private fun mustAct(v: GameView): Boolean = when (val ph = v.phase) {
    is Phase.Turn -> ph.player == v.you
    is Phase.Contest -> v.you in ph.waitingFor
    is Phase.Ichi -> v.you in ph.waitingFor
    is Phase.Guess -> v.you in ph.waitingFor
    is Phase.Choice -> ph.player == v.you
    is Phase.Over -> false
  }
}
