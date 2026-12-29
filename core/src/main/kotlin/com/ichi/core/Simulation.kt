package com.ichi.core

import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.random.Random

/** Ways to play, for finding out which of them some rules favor. */
enum class Habit(val title: String, val words: String, internal val nerve: Double, internal val doubt: Double) {
  CAREFUL("Careful", "Never bluffs and rarely contests", 0.0, .15),
  STEADY("All-rounder", "A little of everything", .2, 1.0),
  BLUFFER("Bluffer", "Bluffs whenever it can", .75, .6),
  CONTESTER("Contester", "Rarely bluffs, contests a lot", .08, 2.6),
  HOARDER("Hoarder", "Contests everything and draws, then swaps the big hand away", 0.0, 3.0),
}

/** What came out of many bot games. */
class Findings(val players: Int, val habits: List<Habit>) {
  var games = 0; private set
  private var unfinished = 0; private var idle = 0; private var turns = 0; private var leaderWins = 0.0
  private var contests = 0; private var caught = 0; private var hugeDraws = 0; private var stackedCards = 0; private var cards = 0
  var out = 0; private set
  private val lengths = mutableListOf<Int>()
  private val byType = DoubleArray(PlayType.entries.size)
  private val seats = IntArray(Habit.entries.size); private val wins = IntArray(Habit.entries.size)

  internal fun add(o: Findings) {
    games += o.games; unfinished += o.unfinished; idle += o.idle; turns += o.turns; leaderWins += o.leaderWins
    contests += o.contests; caught += o.caught; hugeDraws += o.hugeDraws; stackedCards += o.stackedCards; cards += o.cards; out += o.out
    lengths += o.lengths
    for (i in byType.indices) byType[i] += o.byType[i]
    for (i in seats.indices) { seats[i] += o.seats[i]; wins[i] += o.wins[i] }
  }

  /** Wins compared with an equal share: 1 is average. */
  fun wins(h: Habit) = wins[h.ordinal].toDouble() / max(1, seats[h.ordinal]) * players
  /** Times everyone had a turn, in the median game. */
  val rounds get() = percentile(50)
  val longRounds get() = percentile(90)
  private fun percentile(p: Int) = lengths.sorted().let { if (it.isEmpty()) 99.0 else it[it.size * p / 100].toDouble() / players }
  /** Contests that were right. */
  val caughtShare get() = caught.toDouble() / max(1, contests)
  /** Turns on which nothing was played. */
  val idleShare get() = idle.toDouble() / max(1, turns)
  /** Games in which someone drew 10 or more cards at once. */
  val hugeShare get() = hugeDraws.toDouble() / max(1, games)
  /** Wins by whoever led halfway. */
  val leaderShare get() = leaderWins / max(1, games - unfinished)
  val stackShare get() = stackedCards.toDouble() / max(1, cards)
  val topType get() = PlayType.entries[byType.indices.maxBy { byType[it] }]
  val topTypeShare get() = byType.max() / max(1, stackedCards)

  /** What is off, by how much. 1 is clearly off. The limits were set before looking at any result. */
  val parts: Map<String, Double> get() {
    fun outside(x: Double, low: Double, high: Double, scale: Double) = max(0.0, max(low - x, x - high)) / scale
    val shares = habits.map(::wins)
    return linkedMapOf(
      "One way of playing wins too often" to outside(shares.max(), 0.0, 1.2, .2) + outside(shares.min(), .7, 9.0, .25),
      "Games are too short or too long" to outside(rounds, 6.0, 14.0, 5.0) + outside(longRounds, 0.0, 35.0, 15.0),
      "Contests are too easy or too risky" to outside(caughtShare, .3, .6, .15),
      "Too many turns pass without a card" to outside(idleShare, 0.0, .25, .1),
      "Whoever leads early mostly wins" to outside(leaderShare * players / 4, 0.0, .45, .1),
      "Someone often draws 10 or more at once" to outside(hugeShare, 0.0, .2, .15),
      "Everyone makes the same claim" to outside(topTypeShare, 0.0, .6, .2),
    )
  }
  /** 100 is as even as it gets. */
  val fairness get() = (100 - 14 * parts.values.sumOf { minOf(it, 3.0) }).coerceIn(0.0, 100.0).toInt()

  internal fun play(config: GameConfig, seed: Int, hoard: Int = HOARD) {
    val r = Random(seed)
    val e = GameEngine(config, List(players) { Seat(it, "P$it", true) }, r, 0)
    val who = List(players) { habits.random(r) }
    val bots = who.map { Bot(e.rules, r, it.nerve, r.nextDouble() * .12, it.doubt, if (it == Habit.HOARDER) hoard else 0) }
    val leaders = mutableListOf<List<Int>>()
    var turn = -1; var acted = true; var huge = false; var seen = 0
    games++
    for (step in 0 until 5_000) {
      val ph = e.phase
      if (ph is Phase.Over) {
        lengths += turn; turns += turn
        leaders.getOrNull(leaders.size / 2)?.let { if (ph.winner in it) leaderWins += 1.0 / it.size }
        who.forEach { seats[it.ordinal]++ }
        wins[who[ph.winner].ordinal]++
        if (huge) hugeDraws++
        out += e.players.count { it.outAt != null }
        return
      }
      val p = when (ph) {
        is Phase.Turn -> ph.player
        is Phase.Contest -> ph.waitingFor.random(r)
        is Phase.Ichi -> ph.waitingFor.random(r)
        is Phase.Guess -> ph.waitingFor.random(r)
        is Phase.Choice -> ph.player
        is Phase.Over -> return
      }
      val v = e.viewFor(p, 0)
      if (v.turn != turn) {
        if (!acted) idle++
        turn = v.turn; acted = false
        val inPlay = e.players.filter { it.playing }
        val least = inPlay.minOf { it.hand.size }
        leaders += inPlay.filter { it.hand.size == least }.map { it.id }
      }
      val a = bots[p].decide(v)!!
      if (a is Action.Play) {
        acted = true; cards += a.cards.size
        if (a.cards.size > 1) { stackedCards += a.cards.size; byType[a.type.ordinal] += a.cards.size.toDouble() }
      }
      if (e.submit(p, a, 0) != null) e.submit(p, bots[p].fallback(v)!!, 0)?.let { error("$it after $a") }
      val now = e.viewFor(p, 0)
      if (a == Action.Contest) { contests++; if (now.reveal?.good == false) caught++ }
      if (now.happenings.any { h -> h.seq > seen && h.what.let { it is What.Drew && it.count >= 10 } }) huge = true
      seen = now.happenings.lastOrNull()?.seq ?: seen
    }
    unfinished++
  }
}

/** As many cards as a hoarder collects. */
private const val HOARD = 8

object Simulation {
  /** The habits worth trying with these rules. Without a way to swap, hoarding is only playing badly. */
  fun habitsFor(c: GameConfig) = Habit.entries.filter { it != Habit.HOARDER || c.deck.swap > 0 }

  /**
   * Plays [games] bot games with [config], every seat with a random habit. [progress] goes from 0 to 1 and may be called from
   * any thread. Interrupting the calling thread stops it with an [InterruptedException].
   */
  fun run(config: GameConfig, games: Int, players: Int = 4, habits: List<Habit> = habitsFor(config), threads: Int = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(1, 6), hoard: Int = HOARD, progress: (Float) -> Unit = {}): Findings {
    // Who comes second doesn't matter here.
    val rules = config.sanitized().let { it.copy(baseRules = it.baseRules.copy(playOn = false)) }
    val pool = Executors.newFixedThreadPool(threads) { Thread(it, "simulation").apply { isDaemon = true; priority = Thread.MIN_PRIORITY + 1 } }
    val done = AtomicInteger()
    try {
      val parts = 24
      val jobs = List(parts) { part -> pool.submit(Callable {
        Findings(players, habits).also { f ->
          var g = part
          while (g < games) {
            if (Thread.interrupted()) throw InterruptedException()
            f.play(rules, g * 7919 + 17, hoard)
            progress(done.incrementAndGet().toFloat() / games)
            g += parts
          }
        }
      }) }
      return Findings(players, habits).also { all -> jobs.forEach { all.add(try { it.get() } catch (e: ExecutionException) { throw e.cause ?: e }) } }
    } finally { pool.shutdownNow() }
  }
}
