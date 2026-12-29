package com.ichi.core

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.random.Random

/**
 * Plays many bot games per rule set and measures how balanced they are. Run with "./gradlew :core:balance".
 * Every seat gets a random habit, so a rule set where one habit always wins shows up as unbalanced.
 */
object Balance {
  private fun Double.f() = "%.2f".format(this)
  private val nerves = listOf(0.0, 0.15, 0.35, 0.7)
  private val doubts = listOf(0.0, 1.0, 2.5)

  class Stats(val players: Int) {
    var games = 0; var unfinished = 0; var idle = 0; var turns = 0; var starterWins = 0.0; var leaderWins = 0.0
    var stacks = 0; var bluffs = 0; var contests = 0; var caught = 0; var hugeDraws = 0; var stackedCards = 0; var cards = 0
    val lengths = mutableListOf<Int>()
    val byType = DoubleArray(PlayType.entries.size)
    val nerveSeats = IntArray(4); val nerveWins = IntArray(4); val doubtSeats = IntArray(3); val doubtWins = IntArray(3)

    fun add(o: Stats) {
      games += o.games; unfinished += o.unfinished; idle += o.idle; turns += o.turns; starterWins += o.starterWins; leaderWins += o.leaderWins
      stacks += o.stacks; bluffs += o.bluffs; contests += o.contests; caught += o.caught; hugeDraws += o.hugeDraws; stackedCards += o.stackedCards; cards += o.cards
      lengths += o.lengths
      for (i in byType.indices) byType[i] += o.byType[i]
      for (i in 0..3) { nerveSeats[i] += o.nerveSeats[i]; nerveWins[i] += o.nerveWins[i] }
      for (i in 0..2) { doubtSeats[i] += o.doubtSeats[i]; doubtWins[i] += o.doubtWins[i] }
    }

    /** Wins compared with an equal share: 1 is average. */
    val nerve get() = List(4) { nerveWins[it].toDouble() / max(1, nerveSeats[it]) * players }
    val doubt get() = List(3) { doubtWins[it].toDouble() / max(1, doubtSeats[it]) * players }
    val rounds get() = lengths.sorted().let { if (it.isEmpty()) 99.0 else it[it.size / 2].toDouble() / players }
    val longRounds get() = lengths.sorted().let { if (it.isEmpty()) 99.0 else it[it.size * 9 / 10].toDouble() / players }
    val idleShare get() = idle.toDouble() / turns
    val leader get() = leaderWins / max(1, games - unfinished)
    val caughtShare get() = caught.toDouble() / max(1, contests)
    val huge get() = hugeDraws.toDouble() / games
    /** How much of all stacked cards the most common claim takes. */
    val topType get() = byType.max() / max(1, stackedCards)
    val stackShare get() = stackedCards.toDouble() / max(1, cards)

    /** 0 is ideal. Each part is 1 when it is clearly off. Set before looking at any result. */
    val parts: Map<String, Double> get() {
      fun outside(x: Double, low: Double, high: Double, scale: Double) = max(0.0, max(low - x, x - high)) / scale
      fun spread(l: List<Double>) = outside(l.max() - l.min(), 0.0, 0.2, 0.4)
      return linkedMapOf(
        "length" to outside(rounds, 6.0, 14.0, 5.0) + outside(longRounds, 0.0, 30.0, 15.0),
        // Some bluffing should beat none, and beat bluffing all the time.
        "bluffing" to spread(nerve) + outside(max(nerve[1], nerve[2]) - max(nerve[0], nerve[3]), 0.0, 9.0, 0.2),
        "contesting" to spread(doubt) + outside(doubt[1] - doubt[0], 0.0, 9.0, 0.2),
        "contests" to outside(caughtShare, 0.35, 0.6, 0.15),
        "idle" to outside(idleShare, 0.0, 0.25, 0.1),
        "comeback" to outside(leader * players / 4, 0.0, 0.45, 0.1),
        "blowout" to outside(huge, 0.0, 0.15, 0.15),
        "variety" to outside(topType, 0.0, 0.45, 0.2),
        "depth" to outside(stackShare, 0.35, 0.8, 0.2),
      )
    }
    val score get() = parts.values.sumOf { minOf(it, 3.0) }
  }

  /** How much hoarding cards for a Swap pays, among bots of every habit. */
  private fun habits(games: Int) {
    fun GameConfig.gap(n: Int) = base { copy(swapMaxGap = n) }
    val b = RuleSet.BALANCED.config
    val swap = std.deck { copy(swap = 1) }
    for (n in listOf(2, 4, 6)) for ((name, c) in listOf("balanced" to b, "balanced, gap 5" to b.gap(5), "standard + swap" to swap)) for (h in listOf(6, 8, 10, 14)) Simulation.run(c, games, n, Habit.entries, 10, h).let { f ->
      println("$n players, $name, hoards $h | fairness ${f.fairness} | " + Habit.entries.joinToString(" ") { "${it.title} ${f.wins(it).f()}" } + " | rounds ${f.rounds.f()}")
    }
  }

  /** What one card is worth: a player starts with it in place of a random card. */
  private fun cards(games: Int) {
    val c = RuleSet.BALANCED.config.deck { copy(drop = 1, rain = 1) }.base { copy(playOn = false) }
    val pool = Executors.newFixedThreadPool(10)
    val jobs = listOf(2, 4, 6).flatMap { n -> listOf(Rank.N5, Rank.SKIP, Rank.REVERSE, Rank.DRAW2, Rank.AGAIN, Rank.SHIELD, Rank.DROP, Rank.RAIN, Rank.SWAP, Rank.WILD, Rank.WILD4).map { rank ->
      Triple(n, rank, pool.submit(Callable { (0 until games).count { seed ->
        val r = Random(seed); val e = GameEngine(c, List(n) { Seat(it, "P$it", true) }, r, 0)
        val bots = List(n) { Bot(e.rules, r, nerves.random(r), 0.05, doubts.random(r)) }
        val me = r.nextInt(n); val hand = e.players[me].hand
        val i = e.drawPile.indexOfFirst { it.rank == rank }
        if (i >= 0) { val old = hand.removeAt(0); hand += e.drawPile[i]; e.drawPile[i] = old }
        var steps = 0
        while (e.phase !is Phase.Over && steps++ < 4000) {
          val p = when (val ph = e.phase) { is Phase.Turn -> ph.player; is Phase.Contest -> ph.waitingFor.random(r); is Phase.Ichi -> ph.waitingFor.random(r); is Phase.Guess -> ph.waitingFor.random(r); is Phase.Choice -> ph.player; is Phase.Over -> break }
          e.submit(p, bots[p].decide(e.viewFor(p, 0))!!, 0)
        }
        (e.phase as? Phase.Over)?.winner == me
      } })) } }
    jobs.groupBy { it.first }.forEach { (n, l) -> println("$n players: " + l.joinToString { "${it.second.label} ${(it.third.get().toDouble() / games * n).f()}" }) }
    pool.shutdown()
  }

  private fun game(config: GameConfig, n: Int, seed: Int, s: Stats) {
    val r = Random(seed)
    val e = GameEngine(config.copy(baseRules = config.baseRules.copy(playOn = false)), List(n) { Seat(it, "P$it", true) }, r, 0)
    val ns = List(n) { r.nextInt(4) }; val ds = List(n) { r.nextInt(3) }
    val bots = List(n) { Bot(e.rules, r, nerves[ns[it]], r.nextDouble() * 0.12, doubts[ds[it]]) }
    val starter = (e.phase as? Phase.Turn)?.player
    val leaders = mutableListOf<List<Int>>()
    var turn = -1; var acted = true; var huge = false
    s.games++
    for (step in 0 until 6000) {
      val ph = e.phase
      if (ph is Phase.Over) {
        s.lengths += turn; s.turns += turn
        if (ph.winner == starter) s.starterWins++
        leaders.getOrNull(leaders.size / 2)?.let { if (ph.winner in it) s.leaderWins += 1.0 / it.size }
        repeat(n) { s.nerveSeats[ns[it]]++; s.doubtSeats[ds[it]]++ }
        s.nerveWins[ns[ph.winner]]++; s.doubtWins[ds[ph.winner]]++
        if (huge) s.hugeDraws++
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
        if (!acted) s.idle++
        turn = v.turn; acted = false
        val least = e.players.minOf { it.hand.size }
        leaders += e.players.filter { it.hand.size == least }.map { it.id }
      }
      val a = bots[p].decide(v)!!
      if (a is Action.Play) {
        acted = true; s.cards += a.cards.size
        if (a.cards.size > 1) {
          val cards = a.cards.map { id -> v.hand.first { it.id == id } }
          val claim = Claim(a.type, cards.last(), cards.size, a.usePile, e.rules.combos.firstOrNull { it.id == a.rule })
          s.stacks++; s.stackedCards += cards.size; s.byType[a.type.ordinal] += cards.size.toDouble()
          if (!e.rules.isGenuine(claim, cards, v.table)) s.bluffs++
        }
      }
      val seen = v.happenings.lastOrNull()?.seq ?: 0
      check(e.submit(p, a, 0) == null)
      if (a == Action.Contest) { s.contests++; if (e.viewFor(p, 0).reveal?.good == false) s.caught++ }
      if (e.viewFor(p, 0).happenings.any { h -> h.seq > seen && h.what.let { it is What.Drew && it.count >= 10 } }) huge = true
    }
    s.unfinished++
  }

  private val threads = 8
  fun runAll(configs: List<Pair<String, GameConfig>>, games: Int, n: Int = 4): List<Triple<String, GameConfig, Stats>> {
    val pool = Executors.newFixedThreadPool(threads)
    val jobs = configs.map { (name, c) -> name to List(8) { part -> pool.submit(Callable { Stats(n).also { s -> repeat(games / 8) { g -> game(c, n, g * 8 + part, s) } } }) } }
    return jobs.mapIndexed { i, (name, parts) -> Triple(name, configs[i].second, Stats(n).also { all -> parts.forEach { all.add(it.get()) } }) }.also { pool.shutdown() }
  }

  private const val HEAD = "score | rounds p90 | win by bluffing none/some/more/lots | win by contesting never/some/often | caught idle leader huge top stacked first | rule set"
  private fun line(name: String, s: Stats) = "${s.score.f()} | ${s.rounds.f()} ${s.longRounds.f()} | ${s.nerve.joinToString(" ") { it.f() }} | ${s.doubt.joinToString(" ") { it.f() }} | " +
    "${s.caughtShare.f()} ${s.idleShare.f()} ${s.leader.f()} ${s.huge.f()} ${s.topType.f()}(${PlayType.entries[s.byType.indices.maxBy { s.byType[it] }]}) ${s.stackShare.f()} ${(s.starterWins / s.games * s.players).f()} | $name" +
    if (s.unfinished > 0) " UNFINISHED ${s.unfinished}" else ""

  private val std = GameConfig()
  private fun GameConfig.base(f: BaseRules.() -> BaseRules) = copy(baseRules = baseRules.f())
  private fun GameConfig.deck(f: DeckRules.() -> DeckRules) = copy(deck = deck.f())
  private fun GameConfig.mod(f: Modules.() -> Modules) = copy(modules = modules.f())
  private fun GameConfig.stack(f: StackBluffing.() -> StackBluffing) = mod { copy(stackBluffing = stackBluffing.f()) }

  /** Plain Uno: single cards only. */
  val plain = GameConfig(BaseRules(startingHand = 7, drawStacking = false, drawSkipsTurn = true, playAfterDraw = PlayAfterDraw.DRAWN_CARD), modules = Modules(
    StackBluffing(enabled = false), Combos(false, false, false, false), PokerHands(false), Jackpot(false), Square(false), ichi = IchiRules(guessChallenge = false), fieldEffects = FieldEffects(false)))

  private fun variants() = listOf(
    "plain Uno" to plain, "simple" to RuleSet.SIMPLE.config, "standard" to std,
    "hand 7" to std.base { copy(startingHand = 7) }, "hand 8" to std.base { copy(startingHand = 8) }, "hand 12" to std.base { copy(startingHand = 12) },
    "drawing a stack ends the turn" to std.base { copy(drawSkipsTurn = true) }, "drawing ends the turn" to std.base { copy(playAfterDraw = PlayAfterDraw.NONE) },
    "5 colors" to std.deck { copy(colors = 5) }, "6 colors" to std.deck { copy(colors = 6) }, "7 colors" to std.deck { copy(colors = 7) },
    "+again" to std.deck { copy(again = 1) }, "+shield" to std.deck { copy(shield = 1) }, "+drop" to std.deck { copy(drop = 1) }, "+rain" to std.deck { copy(rain = 1) }, "+swap" to std.deck { copy(swap = 1) },
    "all five actions" to std.deck { DeckRules(4, 1, 1, 1, 1, 1) }, "5 colors, all actions" to std.deck { DeckRules(5, 1, 1, 1, 1, 1) }, "7 colors, all actions" to std.deck { DeckRules(7, 1, 1, 1, 1, 1) },
    "stacks up to 3" to std.stack { copy(maxStackSize = 3) }, "stacks up to 4" to std.stack { copy(maxStackSize = 4) }, "stacks up to 5" to std.stack { copy(maxStackSize = 5) },
    "no same color" to std.mod { copy(combos = combos.copy(sameColor = false)) }, "big stacks skip" to std.mod { copy(combos = combos.copy(bigComboReward = true)) },
    "caught: old penalty" to std.stack { copy(returnMode = ReturnMode.ACTION_STAYS_BUT_DRAW, capMode = CapMode.CAPPED) },
    "wrong contest 1" to std.stack { copy(fixedContestDraw = 1) }, "wrong contest 3" to std.stack { copy(fixedContestDraw = 3) }, "wrong contest stack size" to std.stack { copy(contestPenaltyMode = ContestPenalty.STACK_SIZE, capMode = CapMode.UNCAPPED) },
    "no catch reward" to std.stack { copy(catchReward = CatchReward.NONE) }, "catch: turn and discard" to std.stack { copy(catchReward = CatchReward.TAKE_TURN_AND_DISCARD) },
    "visible card must match" to std.stack { copy(connect = StackConnect.VISIBLE_CARD) },
    "poker: no reward" to std.mod { copy(pokerHands = pokerHands.copy(reward = PokerReward.NONE)) }, "poker: extra turn" to std.mod { copy(pokerHands = pokerHands.copy(reward = PokerReward.EXTRA_TURN)) }, "poker: straights from 3" to std.mod { copy(pokerHands = pokerHands.copy(minCards = 3)) },
    "no shapes" to std.mod { copy(square = Square(false)) }, "shapes from 3, max 12" to std.mod { copy(square = Square(smallest = 3, maxDraw = 12)) },
    "no jackpot" to std.mod { copy(jackpot = Jackpot(false)) }, "no field effects" to std.mod { copy(fieldEffects = FieldEffects(false)) }, "no Ichi" to std.mod { copy(ichi = IchiRules(false)) },
  )

  /** A random mix of the knobs that matter, always with stacks and bluffing. */
  private fun mix(r: Random): Pair<String, GameConfig> {
    fun <T> pick(vararg x: T) = x.random(r)
    val hand = pick(7, 8, 9, 10); val colors = pick(4, 4, 5, 6); val max = pick(3, 4, 5, 6); val wrong = pick(1, 2, 3, 0)
    val extra = List(5) { pick(0, 1) }; val catch = pick(CatchReward.TAKE_TURN, CatchReward.TAKE_TURN_AND_DISCARD, CatchReward.DISCARD); val poker = pick(PokerReward.DISCARD_ONE, PokerReward.EXTRA_TURN, PokerReward.TAKE_CARD)
    val straight = pick(3, 4); val shapeCap = pick(0, 10, 12, 16); val field = pick(true, true, false); val sameColor = pick(true, true, false); val visible = pick(false, false, true); val ends = pick(false, true)
    val c = std.base { copy(startingHand = hand, drawSkipsTurn = ends) }.copy(deck = DeckRules(colors, extra[0], extra[1], extra[2], extra[3], extra[4]))
      .stack { copy(maxStackSize = max, fixedContestDraw = if (wrong == 0) 2 else wrong, contestPenaltyMode = if (wrong == 0) ContestPenalty.STACK_SIZE else contestPenaltyMode, catchReward = catch, connect = if (visible) StackConnect.VISIBLE_CARD else StackConnect.ANY_CARD) }
      .mod { copy(combos = combos.copy(sameColor = sameColor), pokerHands = pokerHands.copy(minCards = straight, reward = poker), square = square.copy(maxDraw = shapeCap), fieldEffects = fieldEffects.copy(enabled = field)) }
    return "hand $hand, $colors colors, max $max, wrong ${if (wrong == 0) "size" else wrong}, again/shield/drop/rain/swap ${extra.joinToString("")}, catch $catch, poker $poker, straight $straight, shapes $shapeCap, field $field, same color $sameColor, visible $visible, draw ends turn $ends" to c
  }

  /** Balanced is what the searches agreed on. Here it is changed one rule at a time. */
  private val candidate = RuleSet.BALANCED.config

  private fun tuning() = listOf(
    "candidate" to candidate, "wrong contest 1" to candidate.stack { copy(fixedContestDraw = 1) }, "stacks up to 5" to candidate.stack { copy(maxStackSize = 5) },
    "shapes draw 16 at most" to candidate.mod { copy(square = square.copy(maxDraw = 16)) }, "hand 8" to candidate.base { copy(startingHand = 8) },
    "no again" to candidate.deck { copy(again = 0) }, "no shield" to candidate.deck { copy(shield = 0) }, "no swap" to candidate.deck { copy(swap = 0) }, "+drop" to candidate.deck { copy(drop = 1) }, "+rain" to candidate.deck { copy(rain = 1) }, "4 colors" to candidate.deck { copy(colors = 4) },
    "taking a draw stack ends the turn" to candidate.base { copy(drawSkipsTurn = true) }, "straights from 3" to candidate.mod { copy(pokerHands = pokerHands.copy(minCards = 3)) },
    "standard" to std,
  )

  @JvmStatic fun main(args: Array<String>) {
    println(HEAD)
    when (args.firstOrNull() ?: "variants") {
      "variants" -> runAll(variants(), args.getOrNull(1)?.toInt() ?: 2400).forEach { (n, _, s) -> println(line(n, s)) }
      "tune" -> runAll(tuning(), args.getOrNull(1)?.toInt() ?: 3200).forEach { (n, _, s) -> println(line(n, s)) }
      "tables" -> for (n in listOf(2, 3, 4, 6, 8)) runAll(listOf("plain Uno" to plain) + (RuleSet.entries.map { it.title to it.config }), 2400, n)
        .forEach { (name, _, s) -> println(line("$n players: $name", s)) }
      "habits" -> habits(args.getOrNull(1)?.toInt() ?: 3000)
      "cards" -> cards(args.getOrNull(1)?.toInt() ?: 3000)
      "search" -> {
        val r = Random(args.getOrNull(2)?.toInt() ?: 1)
        val first = runAll(List(args.getOrNull(1)?.toInt() ?: 300) { mix(r) }, 400).sortedBy { it.third.score }
        val best = runAll(first.take(12).map { it.first to it.second }, 3200).sortedBy { it.third.score }
        best.forEach { (n, _, s) -> println(line(n, s)) }
      }
    }
  }
}
