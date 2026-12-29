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
  /** Collects this many cards to swap them away. 0 means it doesn't. */
  private val hoard: Int = 0,
) {

  /** Milliseconds to "think" before acting in the current phase. */
  fun delayFor(v: GameView): Long = when (val ph = v.phase) {
    is Phase.Turn -> rng.nextLong(900, 2200)
    is Phase.Contest -> if (ph.count == 1) rng.nextLong(400, 1100) else rng.nextLong(900, 3200)
    is Phase.Ichi -> if (ph.player == v.you) rng.nextLong(900, 2600) else rng.nextLong(1500, 3400)
    is Phase.Guess -> rng.nextLong(800, 2500)
    is Phase.Choice -> rng.nextLong(900, 2000)
    is Phase.Over -> 0
  }

  fun decide(v: GameView): Action? = when (val ph = v.phase) {
    is Phase.Turn -> if (ph.player == v.you) turn(v, ph) else null
    is Phase.Contest -> if (v.you !in ph.waitingFor) null else if (rng.nextDouble() < doubt(v, ph).let { if (it >= 1) it else if (hoard > 0) 1.0 else it * doubtful * (1 + (v.table.bluffMultiplier - 1) * .4) }) Action.Contest else Action.LetGo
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
    val totem = v.hand.firstOrNull { it.rank == Rank.TOTEM }
    // A hand of nothing but the Totem is a lost one.
    val plays = rules.genuinePlays(v.hand, v.table).filter(usable).filter { totem == null || v.hand.size - it.cards.size > 1 }
    val stacksOk = rules.config.modules.stackBluffing.enabled
    if (hoard > 0) hoard(v, ph, plays)?.let { return it }
    if (stacksOk && v.table.contestsDisabled) dump(v)?.takeIf(usable)?.let { return it }
    // Getting rid of the Totem takes a stack that nobody looks into.
    if (stacksOk && totem != null && v.hand.size <= 4) bluff(v, totem)?.takeIf(usable)?.let { return it }
    if (stacksOk && rng.nextDouble() < nerve / v.table.bluffMultiplier * if (plays.isEmpty()) 1.6 else 0.7) bluff(v)?.takeIf(usable)?.let { return it }
    if (plays.isEmpty() && rules.anythingGoes && rng.nextDouble() < nerve) sneak(v)?.takeIf(usable)?.let { return it }
    if (plays.isEmpty()) return fallback(v)!!
    val urgent = v.players.any { it.id != v.you && it.playing && it.handCount <= 2 }
    return plays.maxBy { play ->
      val cards = play.cards.map { id -> v.hand.first { it.id == id } }
      val top = cards.last()
      cards.size * 10.0 + rng.nextDouble() * 4 +
        (if (top.rank.isAction) (if (urgent) 6 else 1) else 2) -
        cards.count { it.rank.isWild } * (if (v.hand.size > 3) 9 else 0) +
        (if (play.type >= PlayType.JACKPOT) 5 else if (play.type.isPoker && rules.config.modules.pokerHands.reward != PokerReward.NONE) 3 else 0)
    }
  }

  /** Any card at all, in the hope that nobody looks. */
  private fun sneak(v: GameView): Action.Play? = v.hand.filter { it.rank != Rank.TOTEM }.randomOrNull(rng)?.let { card ->
    rules.claimsFor(listOf(card), v.table).firstOrNull()?.let { play(v, it.claim, listOf(card)) }
  }

  /** Nobody may contest, so the biggest lie is the best one. */
  private fun dump(v: GameView): Action.Play? {
    val hand = v.hand.sortedByDescending { it.rank == Rank.TOTEM }
    val m = rules.config.modules
    // Bigger stacks can't be claimed, and equal cards make equal claims.
    val most = maxOf(m.stackBluffing.maxStackSize, m.square.largest, rules.combos.maxOfOrNull { it.sizes.last } ?: 0)
    val best = hand.filter { it.rank != Rank.TOTEM }.distinctBy { it.color to it.rank }.flatMap { top ->
      val rest = hand - top
      (2..minOf(hand.size, most)).flatMap { n -> rules.claimsFor(rest.take(n - 1) + top, v.table).map { it.claim to rest.take(n - 1) + top } }
    }.maxByOrNull { (c, cards) ->
      val extra = when {
        c.type == PlayType.SQUARE && m.square.reward == JackpotReward.DISCARD_EXTRA -> c.count
        c.type.isPoker && m.pokerHands.reward == PokerReward.DISCARD_ONE -> 1
        else -> 0
      }
      minOf(cards.size + extra, hand.size) * 10 + (if (cards.last().rank.isAction) 3 else 0) - cards.count { it.rank.isWild } + rng.nextDouble()
    } ?: return null
    return play(v, best.first, best.second)
  }

  private fun hoard(v: GameView, ph: Phase.Turn, plays: List<Action.Play>): Action? {
    val size = v.hand.size
    val least = v.players.filter { it.id != v.you && it.playing }.minOf { it.handCount }
    val limit = rules.config.elimination.run { if (enabled) maxHand else Int.MAX_VALUE }
    val max = rules.config.baseRules.swapMaxGap
    val swap = plays.firstOrNull { p -> p.cards.size == 1 && v.hand.first { it.id == p.cards[0] }.rank == Rank.SWAP }
    val closes = max == 0 || size - 1 - least <= max
    val full = size >= hoard || size + 4 > limit || max > 0 && size - least >= max
    if (swap != null && closes && size - least >= 3 && (full || least <= 3)) return swap
    // Without a Swap it is time to play like everyone else at some point.
    if (rules.config.deck.swap == 0 || v.table.pendingDraw > 0 || full || size < 5 && v.hand.none { it.rank == Rank.SWAP }) return null
    return if (ph.hasDrawn) Action.Pass else Action.Draw
  }

  private fun play(v: GameView, c: Claim, cards: List<Card>) =
    Action.Play(cards.map { it.id }, c.type, c.usePile, bestColor(v).takeIf { cards.last().rank.isWild }, c.rule?.id)

  /** With [hide], a lie that has that card in it. */
  private fun bluff(v: GameView, hide: Card? = null): Action.Play? {
    if (v.hand.size < 2) return null
    val totem = v.hand.firstOrNull { it.rank == Rank.TOTEM }
    val size = if (rng.nextInt(3) == 0) 3 else 2
    val options = v.hand.filter { it != totem }.shuffled(rng).take(5).flatMap { top ->
      // Get rid of what can't be played honestly.
      val junk = listOfNotNull(hide) + (v.hand - top).filter { it != totem }.shuffled(rng).sortedBy { rules.connects(it, v.table) }
      (listOf(size, 3, 4) + rules.combos.map { it.sizes.first }).distinct().filter { it <= junk.size + 1 && (totem == null || hide != null || v.hand.size - it > 1) }.flatMap { n -> rules.claimsFor(junk.take(n - 1) + top, v.table).filter { !it.genuine && rules.visibleLie(it.claim, v.table) == null }.map { it to junk.take(n - 1) + top } }
    }
    // Of a few ideas, the one that is easiest to believe for what it would cost.
    val (option, cards) = options.shuffled(rng).take(4).minByOrNull { (o, _) -> disbelief(o.claim, v.table) * (o.claim.count + rules.cheaterDrawsAtLeast(o.claim, v.table)) / o.claim.count } ?: return null
    return play(v, option.claim, cards)
  }

  private fun doubt(v: GameView, ph: Phase.Contest): Double {
    // It takes an attentive player to see it in time.
    if (rules.visibleLie(ph.asClaim, v.table) != null) return NOTICES
    if (ph.count == 1) return 0.0
    val prize = if (rules.config.modules.stackBluffing.catchReward == CatchReward.NONE) 0.0 else 0.05
    val doubts = disbelief(ph.asClaim, v.table)
    val decks = v.table.decks
    // The cards they chose from. The more there were, the likelier a big claim is true.
    val from = v.player(ph.owner).handCount + ph.count
    // The one card that would make it true may be in this very hand.
    rules.hiddenMatches(ph.asClaim, v.table)?.let { need ->
      if (v.hand.count { (it.color to it.rank) in need } >= need.sumOf { rules.config.deck.perColor(it.second) } * decks) return 1.0
    }
    if (ph.type == PlayType.SAME_DIGIT || ph.type == PlayType.SAME_ACTION || ph.type == PlayType.JACKPOT || ph.type == PlayType.SQUARE) {
      val held = v.hand.count { it.rank == ph.top.rank }
      val left = rules.config.deck.copiesOf(ph.top.rank) * decks - held
      if (ph.count > left) return 1.0
      val real = chance(ph.count, from, left, rules.config.deck.size * decks - v.hand.size)
      return (prize + minOf(doubts + held * 0.12, LIARS / (LIARS + real)) + suspicion + stakes(v, ph)).coerceAtMost(0.95)
    }
    return (prize + doubts * minOf(1.0, 10.0 / from) + suspicion + stakes(v, ph)).coerceAtMost(0.9)
  }

  /** How likely [drawn] cards out of [all] hold at least [n] of the [good] ones. */
  private fun chance(n: Int, drawn: Int, good: Int, all: Int): Double {
    val total = maxOf(all, drawn)
    // One good card after the other: how likely each number of them is in the hand.
    var odds = doubleArrayOf(1.0)
    for (i in 0 until good) {
      val next = DoubleArray(odds.size + 1)
      odds.forEachIndexed { k, p -> val hit = ((drawn - k).coerceAtLeast(0).toDouble() / (total - i).coerceAtLeast(1)).coerceAtMost(1.0); next[k + 1] += p * hit; next[k] += p * (1 - hit) }
      odds = next
    }
    return odds.drop(n).sum()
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
      val gap = rules.config.baseRules.swapMaxGap
      val smallest = v.players.filter { it.id != v.you && it.playing && (gap == 0 || v.hand.size - it.handCount <= gap) }.minByOrNull { it.handCount } ?: return Action.Choose()
      if (smallest.handCount < v.hand.size || v.hand.any { it.rank == Rank.TOTEM } && v.hand.size <= 3) Action.Choose(player = smallest.id) else Action.Choose()
    }
    ChoiceKind.DISCARD -> Action.Choose(card = v.hand.sortedBy { if (it.rank == Rank.TOTEM && v.hand.size <= 6) -1 else if (it.rank == Rank.TOTEM) 2 else if (it.rank.isAction) 1 else 0 }.first().id)
    ChoiceKind.TAKE_CARD -> Action.Choose()
  }

  private fun bestColor(v: GameView) =
    v.hand.mapNotNull { it.color }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: v.table.colors.random(rng)

  private companion object {
    /** How often someone sees that a card isn't allowed. */
    const val NOTICES = 0.6
    /** How often someone claims a set they don't have, next to how often they have it. */
    const val LIARS = 0.03
  }
}
