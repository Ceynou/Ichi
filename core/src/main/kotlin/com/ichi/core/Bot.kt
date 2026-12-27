package com.ichi.core

import kotlin.random.Random

/** Decides from a [GameView] alone, so a bot knows exactly what a person in its seat would. */
class Bot(
  private val rules: Rules,
  private val rng: Random,
  /** How often it bluffs. */
  private val nerve: Double = 0.12 + rng.nextDouble() * 0.2,
  private val suspicion: Double = rng.nextDouble() * 0.12,
  /** Multiplies how likely it is to contest. */
  private val doubtful: Double = 1.0,
) {

  /** Milliseconds to "think" before acting in the current phase. */
  fun delayFor(v: GameView): Long = when (val ph = v.phase) {
    is Phase.Turn -> rng.nextLong(900, 2200)
    is Phase.Contest -> rng.nextLong(900, 3200)
    is Phase.Ichi -> if (ph.player == v.you) rng.nextLong(900, 2600) else rng.nextLong(1500, 3400)
    is Phase.Guess -> rng.nextLong(800, 2500)
    is Phase.Choice -> rng.nextLong(900, 2000)
    is Phase.Over -> 0
  }

  fun decide(v: GameView): Action? = when (val ph = v.phase) {
    is Phase.Turn -> if (ph.player == v.you) turn(v, ph) else null
    is Phase.Contest -> if (v.you !in ph.waitingFor) null else if (rng.nextDouble() < doubt(v, ph).let { if (it >= 1) it else it * doubtful }) Action.Contest else Action.LetGo
    is Phase.Ichi -> when {
      v.you !in ph.waitingFor -> null
      ph.player == v.you || rng.nextDouble() < 0.35 -> Action.CallIchi
      else -> Action.LetGo
    }
    is Phase.Guess -> if (v.you in ph.waitingFor) guess(v) else null
    is Phase.Choice -> if (ph.player == v.you) choose(v, ph) else null
    is Phase.Over -> null
  }

  /** A move that is always legal, in case [decide] ever picks something the engine refuses. */
  fun fallback(v: GameView): Action? = when (val ph = v.phase) {
    is Phase.Turn -> if (ph.hasDrawn && v.table.pendingDraw == 0) Action.Pass else Action.Draw
    is Phase.Contest, is Phase.Ichi -> Action.LetGo
    is Phase.Guess -> Action.Guess(null)
    is Phase.Choice -> Action.Choose()
    is Phase.Over -> null
  }

  private fun turn(v: GameView, ph: Phase.Turn): Action {
    val usable = { p: Action.Play -> ph.mustUse == null || ph.mustUse in p.cards }
    val plays = rules.genuinePlays(v.hand, v.table).filter(usable)
    val stacksOk = rules.config.modules.stackBluffing.enabled
    if (stacksOk && rng.nextDouble() < nerve * if (plays.isEmpty()) 1.6 else 0.7) bluff(v)?.takeIf(usable)?.let { return it }
    if (plays.isEmpty()) return fallback(v)!!
    val urgent = v.players.any { it.id != v.you && it.handCount <= 2 }
    return plays.maxBy { play ->
      val cards = play.cards.map { id -> v.hand.first { it.id == id } }
      val top = cards.last()
      cards.size * 10.0 + rng.nextDouble() * 4 +
        (if (top.rank.isAction) (if (urgent) 6 else 1) else 2) -
        cards.count { it.rank.isWild } * (if (v.hand.size > 3) 9 else 0) +
        (if (play.type >= PlayType.JACKPOT) 5 else if (play.type.isPoker && rules.config.modules.pokerHands.reward != PokerReward.NONE) 3 else 0)
    }
  }

  private fun bluff(v: GameView): Action.Play? {
    if (v.hand.size < 2) return null
    val size = if (rng.nextInt(3) == 0) 3 else 2
    val options = v.hand.shuffled(rng).take(5).flatMap { top ->
      // Get rid of what can't be played honestly.
      val junk = (v.hand - top).shuffled(rng).sortedBy { rules.connects(it, v.table) }
      (listOf(size, 3, 4) + rules.combos.map { it.sizes.first }).distinct().filter { it <= v.hand.size }.flatMap { n -> rules.claimsFor(junk.take(n - 1) + top, v.table).filter { !it.genuine }.map { it to junk.take(n - 1) + top } }
    }
    // Of a few ideas, the one that is easiest to believe for what it would cost.
    val (option, cards) = options.shuffled(rng).take(4).minByOrNull { (o, _) -> disbelief(o.claim, v.table) * (o.claim.count + rules.cheaterDrawsAtLeast(o.claim, v.table)) / o.claim.count } ?: return null
    return Action.Play(cards.map { it.id }, option.claim.type, option.claim.usePile, bestColor(v).takeIf { cards.last().rank.isWild }, option.claim.rule?.id)
  }

  private fun doubt(v: GameView, ph: Phase.Contest): Double {
    val prize = if (rules.config.modules.stackBluffing.catchReward == CatchReward.NONE) 0.0 else 0.05
    val base = prize + disbelief(ph.asClaim, v.table)
    // The one card that would make it true may be in this very hand.
    rules.hiddenMatches(ph.asClaim, v.table)?.let { need ->
      if (v.hand.count { (it.color to it.rank) in need } >= need.sumOf { rules.config.deck.perColor(it.second) }) return 1.0
    }
    if (ph.type == PlayType.SAME_DIGIT || ph.type == PlayType.SAME_ACTION || ph.type == PlayType.JACKPOT || ph.type == PlayType.SQUARE) {
      val held = v.hand.count { it.rank == ph.top.rank }
      if (held + ph.count > rules.config.deck.copiesOf(ph.top.rank)) return 1.0
      return (base + suspicion + held * 0.12 + stakes(v, ph)).coerceAtMost(0.95)
    }
    return (base + suspicion + stakes(v, ph)).coerceAtMost(0.9)
  }

  /** How unlikely a claim sounds to someone who knows nothing else. */
  private fun disbelief(c: Claim, t: Table) = disbelief(c.type, c.count) + when {
    !rules.needsHiddenMatch(c, t) -> 0.0
    c.type == PlayType.SAME_COLOR && rules.hiddenMatches(c, t) != null -> 0.2
    else -> 0.08
  }

  private fun disbelief(type: PlayType, count: Int) = when (type) {
    PlayType.SAME_COLOR -> 0.03 + 0.05 * (count - 2)
    PlayType.SAME_DIGIT, PlayType.SAME_ACTION -> 0.10 + 0.17 * (count - 2)
    PlayType.STRAIGHT -> 0.12 + 0.06 * (count - 3)
    PlayType.JACKPOT -> 0.35
    PlayType.FOUR_OF_A_KIND, PlayType.FULL_HOUSE -> 0.3
    // Four 4s or more are far rarer than the claim.
    PlayType.SQUARE -> 0.45
    PlayType.CUSTOM -> 0.3
    PlayType.SINGLE -> 0.0
  }

  /** Letting a last-cards bluff through loses the game. */
  private fun stakes(v: GameView, ph: Phase.Contest) = when (v.player(ph.owner).handCount) { 0 -> 0.45; 1 -> 0.15; else -> 0.0 }

  private fun guess(v: GameView): Action {
    // Colors and ranks this bot holds itself are a little less likely.
    if (rng.nextInt(10) == 0) return Action.Guess(null)
    val color = v.table.colors.minBy { c -> v.hand.count { it.color == c } + rng.nextDouble() * 3 }
    val rank = rules.config.deck.ranks.filter { !it.isWild && it != Rank.N0 }.minBy { r -> v.hand.count { it.rank == r } + rng.nextDouble() * 2 }
    return Action.Guess(color, rank)
  }

  private fun choose(v: GameView, ph: Phase.Choice): Action = when (ph.kind) {
    ChoiceKind.SWAP_HANDS -> {
      val smallest = v.players.filter { it.id != v.you }.minBy { it.handCount }
      if (smallest.handCount < v.hand.size) Action.Choose(player = smallest.id) else Action.Choose()
    }
    ChoiceKind.DISCARD -> Action.Choose(card = v.hand.sortedBy { it.rank.isAction }.first().id)
    ChoiceKind.TAKE_CARD -> Action.Choose()
  }

  private fun bestColor(v: GameView) =
    v.hand.mapNotNull { it.color }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: v.table.colors.random(rng)
}
