package com.ichi.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class PlayType(val label: String) {
  @SerialName("single") SINGLE("Single"),
  @SerialName("same_digit") SAME_DIGIT("Same digit"),
  @SerialName("same_color") SAME_COLOR("Same color"),
  @SerialName("same_action") SAME_ACTION("Same action"),
  @SerialName("straight") STRAIGHT("Straight"),
  @SerialName("four_of_a_kind") FOUR_OF_A_KIND("Four of a kind"),
  @SerialName("full_house") FULL_HOUSE("Full house"),
  @SerialName("jackpot") JACKPOT("Jackpot"),
  @SerialName("square") SQUARE("Shape"),
  @SerialName("custom") CUSTOM("Own combo");

  val isPoker get() = this == STRAIGHT || this == FOUR_OF_A_KIND || this == FULL_HOUSE
}

/** Everything public that decides whether a play is legal. */
@Serializable
data class Table(
  val pileTop: Card,
  val activeColor: CardColor,
  val pendingDraw: Int,
  val overrides: List<Overrides>,
  /** The colors in this game. */
  val colors: List<CardColor> = DeckRules().palette,
  /** How many decks have been shuffled in so far. */
  val decks: Int = 1,
) {
  val matching get() = overrides.lastOrNull { it.matching != null }?.matching
  /** Colors that match the pile right now. */
  val playableColors: List<CardColor> get() = matching?.colors?.get(activeColor)?.filter { it in colors }?.sortedBy { if (it == activeColor) -1 else it.ordinal }?.ifEmpty { null } ?: listOf(activeColor)
  /** Color and number must both match, as both are on the pile. */
  val needsBoth get() = matching?.both == true && pileTop.rank.isNumber

  /** Whether [card] matches by color, number or symbol. Wilds and draw stacks are another matter. */
  fun fits(card: Card): Boolean {
    val color = card.color in playableColors
    val m = matching ?: return color || card.rank == pileTop.rank
    val pile = pileTop.rank.digit
    val digit = card.rank.digit
    return if (pile == null || digit == null) color || m.numbers != NumberMatch.NONE && card.rank == pileTop.rank
    else if (m.both) color && m.numberFits(pile, digit) else color || m.numberFits(pile, digit)
  }

  /** The numbers or the symbol that match the pile, in short, such as "7", "6–8" or "Even". Null if there are none. */
  val numberText: String? get() {
    val top = pileTop.rank
    if (top.isWild || matching?.numbers == NumberMatch.NONE) return null
    val m = matching
    val pile = top.digit
    if (m == null || pile == null || m.numbers == NumberMatch.SAME) return top.label
    val all = (0..9).filter { m.numberFits(pile, it) }
    return when {
      all.isEmpty() -> null
      all.size == 10 -> "any number"
      all.size == 1 -> "${all[0]}"
      m.numbers == NumberMatch.PARITY -> if (pile % 2 == 0) "even" else "odd"
      else -> "${all.first()}–${all.last()}"
    }
  }
  val contestsDisabled get() = overrides.any { it.contestsDisabled }
  val onlyNextContests get() = overrides.any { it.onlyNextPlayerContests }
  val skipGrantsBonusTurn get() = overrides.any { it.skipGrantsBonusTurn }
  val bluffMultiplier get() = overrides.fold(1) { n, o -> n * o.bluffMultiplier }
  val turnTimePercent get() = overrides.fold(100) { n, o -> n * o.turnTimePercent / 100 }
  val maxStack get() = overrides.mapNotNull { it.maxStack }.minOrNull()
  val revealHighestDigit get() = overrides.any { it.revealHighestDigit }
  val ichiDisabled get() = overrides.any { it.ichiDisabled }
  /** What the next victim would draw. */
  val victimDraws get() = overrides.filter { it.capLimitsDrawStacks }.mapNotNull { it.penaltyCap }.minOrNull()?.let { minOf(it, pendingDraw) } ?: pendingDraw
  /** What goes on the pile, in words. */
  val matchText: String get() {
    val those = playableColors.map { it.name.lowercase() }
    val number = numberText
    fun or(all: List<String>) = if (all.size == 1) all[0] else all.dropLast(1).joinToString() + " or " + all.last()
    return if (needsBoth) "${or(those)} with ${number ?: "no number"}" else or(those + listOfNotNull(number))
  }
  val penaltyCap get() = overrides.mapNotNull { it.penaltyCap }.minOrNull()
}

/**
 * What a player says about a stack. The rest of the claim follows from the visible [top] card: a Same digit claim is about
 * its digit, a Straight ends on it, and so on.
 */
data class Claim(val type: PlayType, val top: Card, val count: Int, val usePile: Boolean, val rule: ComboRule? = null) {
  /** Cards in the claimed hand, including the pile card if it is used. */
  val length get() = count + if (usePile) 1 else 0
  val straightEnd get() = top.rank.digit ?: -1
  val straightStart get() = straightEnd - length + 1

  fun describe(): String = when (type) {
    PlayType.SINGLE -> top.toString()
    PlayType.SAME_DIGIT -> "$count × ${top.rank.label}"
    PlayType.SAME_COLOR -> "$count × ${top.color?.name?.lowercase()}"
    PlayType.SAME_ACTION -> "$count × ${top.rank.label}"
    PlayType.STRAIGHT -> "Straight ${(straightStart..straightEnd).joinToString("-")}"
    PlayType.FOUR_OF_A_KIND -> "Four of a kind, ${top.rank.label}"
    PlayType.FULL_HOUSE -> "Full house with ${top.rank.label}"
    PlayType.JACKPOT -> "Jackpot 7-7-7"
    PlayType.SQUARE -> "${Square.nameOf(count)} $count × ${top.rank.label}"
    PlayType.CUSTOM -> rule?.name ?: "?"
  } + if (usePile) " (with the pile card)" else ""
}

class Rules(val config: GameConfig) {
  private val m = config.modules
  /** The made-up combos in this game. */
  val combos = m.customCombos.filter { it.enabled }

  /** Whether [card] alone may go on the pile. */
  fun connects(card: Card, t: Table): Boolean =
    if (t.pendingDraw > 0) canChain(card.rank, t)
    else card.rank.isWild || t.fits(card)

  private fun canChain(rank: Rank, t: Table): Boolean = rank == Rank.SHIELD || config.baseRules.drawStacking && when (rank) {
    Rank.WILD4 -> true
    Rank.DRAW2 -> t.pileTop.rank != Rank.WILD4 || config.baseRules.draw2OnDraw4
    else -> false
  }

  /** Even plays that everyone can see are wrong are accepted. */
  val anythingGoes = m.stackBluffing.enabled && m.stackBluffing.anythingGoes

  /** Why this claim can't be made, or null if it can. */
  fun claimProblem(c: Claim, t: Table): String? = problem(c, t, anythingGoes)

  /** What everyone at the table can see is wrong with a play that only [anythingGoes] lets through. */
  fun visibleLie(c: Claim, t: Table): String? = if (anythingGoes) problem(c, t, false) else null

  private fun copies(rank: Rank, t: Table) = config.deck.copiesOf(rank) * t.decks

  /** With [lax], only what makes no sense as a claim is a problem. */
  private fun problem(c: Claim, t: Table, lax: Boolean): String? {
    val top = c.top
    if (c.type == PlayType.SINGLE) return when {
      c.count != 1 || c.usePile -> "A single is one card"
      top.rank == Rank.TOTEM && t.pendingDraw == 0 -> null
      (!lax || top.rank == Rank.TOTEM) && !connects(top, t) -> if (t.pendingDraw > 0) "Answer with a draw card${if (config.deck.shield > 0) ", a Shield," else ""} or take ${t.victimDraws}" else "$top doesn't match the pile"
      else -> null
    }
    if (c.count < 2) return "A stack needs 2 or more cards"
    if (top.rank == Rank.TOTEM) return "Everyone would see the Totem"
    t.maxStack?.let { if (c.count > it) return "Stacks can hold $it cards at most right now" }
    if (c.type != PlayType.CUSTOM && c.type != PlayType.SQUARE && c.count > m.stackBluffing.maxStackSize) return "Stacks can hold ${m.stackBluffing.maxStackSize} cards at most"
    if (!lax && t.pendingDraw > 0 && (c.type != PlayType.SAME_ACTION || !canChain(top.rank, t))) return "Only ${if (config.deck.shield > 0) "draw cards or a Shield" else "draw cards"} can answer a draw stack"
    if (c.usePile && !(c.type.isPoker && m.pokerHands.allowTopPileCard)) return "The pile card can't be used here"
    if (c.type.isPoker && !m.pokerHands.enabled) return "Poker hands are off"
    if (c.type.isPoker && top.rank.isWild) return "Put a non-wild card on top"
    if (!lax && m.stackBluffing.connect == StackConnect.VISIBLE_CARD && !c.usePile && c.rule?.onAnything != true && !connects(top, t)) return "The visible card must go on the pile"
    val total = c.length
    return when (c.type) {
      PlayType.SINGLE -> null
      PlayType.SAME_DIGIT -> when {
        !m.combos.sameDigit -> "Same digit is off"
        !top.rank.isNumber -> "Put a number card on top"
        !lax && c.count > copies(top.rank, t) -> "The deck doesn't have that many"
        else -> null
      }
      PlayType.SAME_COLOR -> when {
        !m.combos.sameColor -> "Same color is off"
        top.color == null -> "Put a colored card on top"
        !lax && !connects(top, t) && partners(c, t).isEmpty() -> "That color can't go on this pile"
        else -> null
      }
      PlayType.SAME_ACTION -> when {
        !m.combos.sameAction -> "Same action is off"
        !top.rank.isAction -> "Put an action card on top"
        !lax && c.count > copies(top.rank, t) -> "The deck doesn't have that many"
        else -> null
      }
      PlayType.STRAIGHT -> when {
        !top.rank.isNumber -> "Put the highest number on top"
        total < m.pokerHands.minCards -> "A straight needs ${m.pokerHands.minCards} cards"
        c.straightStart < 0 -> "A straight can't start below 0"
        c.usePile && t.pileTop.rank.digit != c.straightStart -> "The pile card must start the straight"
        else -> null
      }
      PlayType.FOUR_OF_A_KIND -> when {
        !m.pokerHands.fourOfAKind -> "Four of a kind is off"
        total != 4 -> "Four of a kind is 4 cards"
        c.usePile && t.pileTop.rank != top.rank -> "The pile card must have the same rank"
        else -> null
      }
      PlayType.FULL_HOUSE -> when {
        total != 5 -> "A full house is 5 cards"
        c.usePile && t.pileTop.rank.isWild -> "The pile card can't be a wild"
        else -> null
      }
      PlayType.JACKPOT -> when {
        !m.jackpot.enabled -> "Jackpot is off"
        c.count != 3 || top.rank != Rank.N7 -> "A jackpot is exactly three 7s"
        else -> null
      }
      PlayType.SQUARE -> when {
        !m.square.enabled -> "Shapes are off"
        c.count !in m.square.smallest..m.square.largest -> "A shape is ${m.square.smallest} to ${m.square.largest} cards"
        !top.rank.isNumber || !m.square.anyNumber && top.rank.digit != c.count -> "A shape is four 4s, five 5s and so on"
        !lax && c.count > copies(top.rank, t) -> "The deck doesn't have that many"
        else -> null
      }
      PlayType.CUSTOM -> when {
        c.rule == null -> "This game doesn't have that combo"
        !c.rule.couldBe(top, c.count) -> "That can't be a ${c.rule.name}"
        else -> null
      }
    }
  }

  /** The cards that go on the pile and also belong in the claimed stack. */
  private fun partners(c: Claim, t: Table): List<Pair<CardColor, Rank>> =
    (if (c.type == PlayType.SAME_COLOR) Rank.entries.filter { config.deck.perColor(it) > 0 || it == t.pileTop.rank }.filter { !it.isWild }.map { c.top.color!! to it } else t.colors.map { it to c.top.rank })
      .filter { (color, rank) -> t.fits(Card(-1, color, rank)) }

  /** The truth behind a claim. [cards] is the whole stack and must already pass [claimProblem]. */
  fun isGenuine(c: Claim, cards: List<Card>, t: Table): Boolean =
    visibleLie(c, t) == null && fitsPile(c, cards, t) && matchesType(c, cards, t)

  /** Whether the stack may go on the pile at all, whatever is claimed about it. */
  fun fitsPile(c: Claim, cards: List<Card>, t: Table): Boolean = c.usePile || c.rule?.onAnything == true || when (m.stackBluffing.connect) {
    StackConnect.ANY_CARD -> cards.any { connects(it, t) }
    StackConnect.VISIBLE_CARD -> connects(cards.last(), t)
    StackConnect.BOTTOM_CARD -> connects(cards.first(), t)
  }

  /** Why [cards] can't be played, which only their owner is told. A false claim is a bluff anyway, so it needn't match either. */
  fun pileProblem(c: Claim, cards: List<Card>, t: Table): String? =
    if (cards.size < 2 || m.stackBluffing.mismatchIsBluff && m.stackBluffing.enabled || anythingGoes || fitsPile(c, cards, t) || !matchesType(c, cards, t)) null
    else if (m.stackBluffing.connect == StackConnect.BOTTOM_CARD) "The first card must match the pile" else "One of the cards must match the pile"

  /**
   * The cards of which one must be hidden in the stack for the claim to be true, because the visible card doesn't match the pile.
   * Null if nothing that narrow follows from the claim.
   */
  fun hiddenMatches(c: Claim, t: Table): List<Pair<CardColor, Rank>>? = when {
    !needsHiddenMatch(c, t) || connects(c.top, t) -> null
    c.type in listOf(PlayType.SAME_COLOR, PlayType.SAME_DIGIT, PlayType.SAME_ACTION, PlayType.JACKPOT, PlayType.SQUARE) -> partners(c, t).ifEmpty { null }
    else -> null
  }

  /** Whether a hidden card must match the pile for the claim to be true. */
  fun needsHiddenMatch(c: Claim, t: Table) = (m.stackBluffing.mismatchIsBluff || anythingGoes) && visibleLie(c, t) == null && c.count > 1 && !c.usePile && c.rule?.onAnything != true && when (m.stackBluffing.connect) {
    StackConnect.ANY_CARD -> !connects(c.top, t)
    StackConnect.VISIBLE_CARD -> false
    StackConnect.BOTTOM_CARD -> true
  }

  /** [needsHiddenMatch] in words, such as "One hidden card must be a green Shield". */
  fun hiddenMatchText(c: Claim, t: Table): String? {
    if (!needsHiddenMatch(c, t)) return null
    val which = if (m.stackBluffing.connect == StackConnect.BOTTOM_CARD) "The bottom card" else "One hidden card"
    val cards = hiddenMatches(c, t)?.takeIf { it.size <= 4 } ?: return "$which must match ${t.matchText}"
    val colors = cards.map { it.first.name.lowercase() }.distinct().joinToString(" or ")
    return "$which must be ${if (colors[0] in "aeiou") "an" else "a"} $colors ${cards.map { it.second.label }.distinct().joinToString(" or ")}"
  }

  /** Whether the claim holds, leaving aside the pile. */
  fun matchesType(c: Claim, cards: List<Card>, t: Table): Boolean = when (c.type) {
    PlayType.SINGLE -> true
    PlayType.SAME_DIGIT, PlayType.SAME_ACTION, PlayType.JACKPOT, PlayType.SQUARE -> cards.all { it.rank == c.top.rank }
    PlayType.CUSTOM -> c.rule!!.matches(cards)
    PlayType.SAME_COLOR -> cards.all { it.color == c.top.color }
    PlayType.STRAIGHT -> straightMismatches(c, cards) == 0
    PlayType.FOUR_OF_A_KIND -> cards.all { it.rank == c.top.rank || isJoker(it) }
    PlayType.FULL_HOUSE -> {
      val counts = (cards.filterNot(::isJoker).map { it.rank } + listOfNotNull(t.pileTop.rank.takeIf { c.usePile }))
        .groupingBy { it }.eachCount().values
      cards.none { it.rank.isWild && !isJoker(it) } && counts.size <= 2 && counts.all { it <= 3 }
    }
  }

  private fun isJoker(card: Card) = card.rank.isWild && m.pokerHands.wildsAsJokers

  /** Cards that have no place in the claimed straight. */
  fun straightMismatches(c: Claim, cards: List<Card>): Int {
    val needed = (c.straightStart + (if (c.usePile) 1 else 0))..c.straightEnd
    val fitting = cards.mapNotNull { it.rank.digit }.filter { it in needed }.distinct().size + cards.count(::isJoker)
    return cards.size - fitting
  }

  /** Cards that stay on the pile when the stack in [cards] is caught. */
  fun stayingCards(cards: List<Card>): List<Card> = when (m.stackBluffing.returnMode) {
    ReturnMode.ALL_TO_HAND -> emptyList()
    ReturnMode.ACTION_STAYS, ReturnMode.ACTION_STAYS_BUT_DRAW -> cards.filter { it.rank.isAction }
    ReturnMode.TOP_STAYS_REST_RETURN -> cards.takeLast(1)
  }

  /**
   * Draws for a caught cheater. A module's own penalty replaces the core one and ignores the core draw cap, following the
   * priority order: field effect, combo module, core contest rules.
   */
  fun cheaterPenalty(c: Claim, cards: List<Card>, pool: Int, t: Table): Int {
    val s = m.stackBluffing
    val actionTax = if (s.returnMode == ReturnMode.ACTION_STAYS_BUT_DRAW) stayingCards(cards).size else 0
    // Someone who ducked a draw stack owes it on top of the usual.
    val ducked = pool > 0 && c.top.rank.drawValue == 0 && c.top.rank != Rank.SHIELD
    val module: Int? = when {
      pool > 0 -> (pool * config.baseRules.punishmentMultiplierOnStack)
        .let { if (config.baseRules.drawStackPenaltyCap > 0) minOf(it, config.baseRules.drawStackPenaltyCap) else it }
      c.type == PlayType.JACKPOT -> m.jackpot.cheaterDraw
      c.type == PlayType.SQUARE -> m.square.cheaterDraws(c.count)
      c.type == PlayType.CUSTOM -> c.rule!!.bluffDraw
      c.type == PlayType.STRAIGHT -> when (m.pokerHands.straightPunishmentMode) {
        StraightPunishment.CLAIMED_NEXT_RANK -> c.straightEnd + 1
        StraightPunishment.NEXT_RANK_PLUS_LEN -> c.straightEnd + c.length
        StraightPunishment.MAX_CARD_IN_STACK -> cards.maxOf { it.rank.digit ?: 0 } + 1
        StraightPunishment.MISMATCH_COUNT_X_K -> straightMismatches(c, cards).coerceAtLeast(1) * m.pokerHands.mismatchK
        StraightPunishment.HAND_DUMP_TAX -> c.count / 2
      }
      else -> null
    }
    val base = if (s.returnMode == ReturnMode.ACTION_STAYS_BUT_DRAW) actionTax else c.count
    val core = maxOf(if (s.capMode == CapMode.CAPPED) minOf(base, s.drawCap) else base, s.minCheaterDraw)
    val combo = module?.let { maxOf(it, actionTax) }?.let { if (s.capComboPenalties && s.capMode == CapMode.CAPPED) minOf(it, s.drawCap) else it }
    return underCap(scaled(if (ducked) combo!! + core else combo ?: core, t), t)
  }

  private fun scaled(n: Int, t: Table) = (n * m.stackBluffing.bluffPenaltyPercent * t.bluffMultiplier + 50) / 100

  /** Draws for a contestor who was wrong. [pool] is above 0 when the stack was a genuine draw stack. */
  fun contestorPenalty(c: Claim, pool: Int, t: Table): Int {
    val s = m.stackBluffing
    fun capped(n: Int) = if (s.capComboPenalties && s.capMode != CapMode.UNCAPPED) minOf(n, s.drawCap) else n
    return underCap(when {
      absorbsPool(pool) -> capped(pool + config.baseRules.contestorPoolBonus)
      c.type == PlayType.JACKPOT -> capped(if (m.jackpot.symmetricOnContest) m.jackpot.cheaterDraw else m.jackpot.contestorDraw)
      c.type == PlayType.SQUARE -> capped(m.square.contestorDraws(c.count))
      c.type == PlayType.CUSTOM -> capped(c.rule!!.contestDraw)
      s.contestPenaltyMode == ContestPenalty.STACK_SIZE -> if (s.capMode == CapMode.UNCAPPED) c.count else minOf(c.count, s.drawCap)
      else -> s.fixedContestDraw
    }, t)
  }

  /** How often the visible action card takes effect. */
  fun times(c: Claim) = if (c.type == PlayType.SAME_ACTION && m.combos.sameActionMultiplies) c.count else 1

  /** The draw stack that a play making this claim would pass on or call off, or 0 if there is none. */
  fun poolOf(c: Claim, pendingDraw: Int) =
    if (c.top.rank.drawValue > 0 && (c.type == PlayType.SAME_ACTION || c.count == 1)) pendingDraw + times(c) * c.top.rank.drawValue else pendingDraw

  /** The least a bluffer would draw, going only by what everyone can see. */
  fun cheaterDrawsAtLeast(c: Claim, t: Table) = cheaterPenalty(c, listOf(c.top), poolOf(c, t.pendingDraw), t)

  /** Whether [cheaterDrawsAtLeast] is already the full penalty, whatever the hidden cards are. */
  fun cheaterDrawIsKnown(c: Claim) = m.stackBluffing.returnMode != ReturnMode.ACTION_STAYS_BUT_DRAW &&
    !(c.type == PlayType.STRAIGHT && m.pokerHands.straightPunishmentMode in listOf(StraightPunishment.MAX_CARD_IN_STACK, StraightPunishment.MISMATCH_COUNT_X_K))

  fun absorbsPool(pool: Int) = pool > 0 && m.stackBluffing.contestPenaltyMode != ContestPenalty.FIXED

  private fun underCap(n: Int, t: Table) = t.penaltyCap?.let { minOf(n, it) } ?: n

  /** True claims about [cards] that can't be made because nothing in them matches the pile. */
  fun trueButUnfit(cards: List<Card>, t: Table): List<Claim> = if (cards.isEmpty()) emptyList() else allClaims(cards)
    .filter { claimProblem(it, t) == null && pileProblem(it, cards, t) != null }

  private fun allClaims(cards: List<Card>) = PlayType.entries.filter { it != PlayType.CUSTOM }.flatMap { type -> listOf(false, true).map { Claim(type, cards.last(), cards.size, it) } } +
    combos.map { Claim(PlayType.CUSTOM, cards.last(), cards.size, false, it) }

  /** Every claim that could be made about [cards] (visible card last): genuine ones first, then those that only fail to match the pile. */
  fun claimsFor(cards: List<Card>, t: Table): List<ClaimOption> {
    if (cards.isEmpty()) return emptyList()
    val options = allClaims(cards)
      .filter { claimProblem(it, t) == null && pileProblem(it, cards, t) == null }
      .map { ClaimOption(it, isGenuine(it, cards, t), matchesType(it, cards, t)) }
      .filter { it.genuine || m.stackBluffing.enabled }
    // Someone who really has something special will want to say so.
    return options.sortedByDescending { if (!it.genuine) (if (it.holds) 1 else 0) else if (it.claim.type >= PlayType.JACKPOT) 3 else 2 }
  }

  /** Genuine plays available from [held]; not exhaustive for stacks, but never misses a legal single. */
  fun genuinePlays(held: List<Card>, t: Table): List<Action.Play> {
    val hand = held.filter { it.rank != Rank.TOTEM }
    val max = m.stackBluffing.maxStackSize
    val favourite = hand.mapNotNull { it.color }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: t.activeColor
    val groups = buildList<List<Card>> {
      hand.forEach { add(listOf(it)) }
      hand.groupBy { it.rank }.values.forEach { g -> for (n in 2..minOf(g.size, maxOf(max, if (m.square.enabled) m.square.largest else 0))) add(g.sortedBy { connects(it, t) }.takeLast(n)) }
      hand.filter { it.color != null }.groupBy { it.color }.values.forEach { g ->
        if (g.size >= 2) add(g.sortedWith(compareBy({ connects(it, t) }, { it.rank.ordinal })).takeLast(max).sortedBy { it.rank.ordinal }.let { s -> if (connects(s.last(), t)) s else s.sortedBy { connects(it, t) } })
      }
      val byDigit = hand.filter { it.rank.isNumber }.groupBy { it.rank.digit!! }
      for (start in 0..9) for (end in start + 1..minOf(9, start + max - 1)) {
        val run = (start..end).map { d -> byDigit[d]?.let { g -> g.firstOrNull { connects(it, t) } ?: g.first() } }
        if (run.all { it != null }) add(run.filterNotNull())
      }
      val sets = hand.filter { !it.rank.isWild }.groupBy { it.rank }.values
      for (three in sets) for (two in sets) if (three !== two && three.size >= 3 && two.size >= 2) add(two.take(2) + three.take(3))
      // The pile card can be one of the five.
      if (m.pokerHands.allowTopPileCard) sets.firstOrNull { it[0].rank == t.pileTop.rank }?.let { same ->
        for (other in sets) if (other !== same) {
          if (other.size >= 3) add(same.take(1) + other.take(3))
          if (other.size >= 2 && same.size >= 2) add(same.take(2) + other.take(2))
        }
      }
      val fitting = hand.sortedByDescending { connects(it, t) }
      combos.forEach { rule -> rule.find(fitting) { found -> rule.onAnything || found.any { connects(it, t) } }?.let { found -> add(found.sortedByDescending { it.rank.isWild }) } }
    }.toMutableList()
    if (m.stackBluffing.connect == StackConnect.BOTTOM_CARD) groups += groups.mapNotNull { g ->
      g.dropLast(1).firstOrNull { connects(it, t) }?.let { first -> listOf(first) + (g - first) }
    }
    return groups.distinct().flatMap { cards ->
      claimsFor(cards, t).filter { it.genuine }.map {
        Action.Play(cards.map(Card::id), it.claim.type, it.claim.usePile, favourite.takeIf { cards.last().rank.isWild }, it.claim.rule?.id)
      }
    }
  }

  companion object {
  }
}

/** [holds]: the claim is right, even if nothing matches the pile. */
data class ClaimOption(val claim: Claim, val genuine: Boolean, val holds: Boolean = genuine)
