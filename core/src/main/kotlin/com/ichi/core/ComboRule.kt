package com.ichi.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.random.Random

@Serializable
enum class NumberPattern {
  @SerialName("any") ANY,
  /** The same number or symbol. */
  @SerialName("same") SAME,
  @SerialName("different") DIFFERENT,
  /** Each number is [ComboRule.step] above the one before. */
  @SerialName("run") RUN,
  @SerialName("pairs") PAIRS,
  @SerialName("even") EVEN,
  @SerialName("odd") ODD,
  /** Even and odd take turns. */
  @SerialName("alternating") ALTERNATING,
  /** Sets of equal cards, as big as [ComboRule.sets] says: 3 and 2 make a full house. */
  @SerialName("sets") SETS,
}

@Serializable
enum class ColorPattern {
  @SerialName("any") ANY,
  @SerialName("same") SAME,
  @SerialName("different") DIFFERENT,
  /** Any two colors take turns. */
  @SerialName("alternating") ALTERNATING,
  /** Follows [ComboRule.colorSequence], over and over. */
  @SerialName("sequence") SEQUENCE,
}

@Serializable
enum class SumRule {
  @SerialName("none") NONE,
  @SerialName("exactly") EXACTLY,
  @SerialName("at_least") AT_LEAST,
  @SerialName("at_most") AT_MOST,
}

/** One card of an exact combo. Null means any. */
@Serializable
data class CardSlot(val color: CardColor? = null, val rank: Rank? = null)

/**
 * A stack somebody made up: which cards it takes, what it does and what lying about it costs. The order in which the cards
 * are tapped never matters. Where numbers and colors both follow a pattern, they do so along the same line of cards.
 */
@Serializable
data class ComboRule(
  val id: String,
  val name: String,
  val description: String = "",
  val enabled: Boolean = true,
  val minCards: Int = 3,
  val maxCards: Int = 3,
  val kind: CardKind = CardKind.ANY,
  val numbers: NumberPattern = NumberPattern.ANY,
  val step: Int = 1,
  val sets: List<Int> = listOf(3, 2),
  val colors: ColorPattern = ColorPattern.ANY,
  val colorSequence: List<CardColor> = emptyList(),
  /** Adds up the number cards. */
  val sum: SumRule = SumRule.NONE,
  val sumValue: Int = 20,
  /** If not empty, exactly these cards, and the pattern above doesn't count. */
  val exact: List<CardSlot> = emptyList(),
  /** Wild cards stand in for any card. */
  val wildsFit: Boolean = false,
  /** Needs no match with the pile. */
  val onAnything: Boolean = false,
  val results: List<EffectSpec> = emptyList(),
  /** A field effect that this brings in. */
  val startsEffect: String? = null,
  val bluffDraw: Int = 4,
  val contestDraw: Int = 3,
) {
  val sizes get() = if (exact.isNotEmpty()) exact.size..exact.size else if (numbers == NumberPattern.SETS) sets.sum().let { it..it } else minCards..maxCards

  fun sanitized(): ComboRule {
    val least = minCards.coerceIn(2, 10)
    return copy(
      id = id.take(40), name = name.take(30), description = description.take(400),
      minCards = least, maxCards = maxCards.coerceIn(least, 10), step = step.coerceIn(1, 4),
      sets = sets.map { it.coerceIn(1, 5) }.sortedDescending().let { s -> s.indices.lastOrNull { s.take(it + 1).sum() <= 10 }?.let { s.take(it + 1) } }?.takeIf { it.sum() > 1 } ?: listOf(3, 2),
      colorSequence = colorSequence.take(10), sumValue = sumValue.coerceIn(0, 90),
      colors = if (colors == ColorPattern.SEQUENCE && colorSequence.isEmpty()) ColorPattern.ANY else colors,
      exact = exact.take(10).takeIf { it.size > 1 }.orEmpty(),
      results = results.take(5).map { it.sanitized() },
      bluffDraw = bluffDraw.coerceIn(0, 30), contestDraw = contestDraw.coerceIn(0, 30),
    )
  }

  private fun joker(c: Card) = wildsFit && c.rank.isWild

  /** What each place in a stack of [n] asks for. Colors and ranks that aren't [among] the cards are left out. The cards must fill all places of one of these. */
  private fun layouts(n: Int, among: List<Card>? = null): List<List<(Card) -> Boolean>> {
    if (exact.isNotEmpty()) return listOf(exact.map { s -> { c -> joker(c) || (s.color == null || s.color == c.color) && (s.rank == null || s.rank == c.rank) } })
    val byNumber: List<(Int, Card) -> Boolean> = when (numbers) {
      NumberPattern.ANY, NumberPattern.DIFFERENT, NumberPattern.PAIRS, NumberPattern.SETS -> listOf { _, _ -> true }
      NumberPattern.SAME -> (among?.map { it.rank }?.distinct() ?: Rank.entries).map { r -> { _, c -> c.rank == r } }
      NumberPattern.RUN -> (0..9 - (n - 1) * step).map { first -> { i, c -> c.rank.digit == first + i * step } }
      NumberPattern.EVEN -> listOf { _, c -> c.rank.digit?.rem(2) == 0 }
      NumberPattern.ODD -> listOf { _, c -> c.rank.digit?.rem(2) == 1 }
      NumberPattern.ALTERNATING -> (0..1).map { odd -> { i, c -> c.rank.digit?.rem(2) == (i + odd) % 2 } }
    }
    // Alternating colors need two, even if wilds stand in for one of them.
    val all = among?.mapNotNull { it.color }?.distinct()?.let { if (it.size < 2) (it + CardColor.entries).distinct().take(2) else it } ?: CardColor.entries
    val byColor: List<(Int, Card) -> Boolean> = when (colors) {
      ColorPattern.ANY, ColorPattern.DIFFERENT -> listOf { _, _ -> true }
      ColorPattern.SAME -> all.map { x -> { _, c -> c.color == x } }
      ColorPattern.ALTERNATING -> all.flatMap { a -> (all - a).map { b -> { i, c -> c.color == if (i % 2 == 0) a else b } } }
      ColorPattern.SEQUENCE -> listOf { i, c -> colorSequence.isEmpty() || c.color == colorSequence[i % colorSequence.size] }
    }
    return byNumber.flatMap { x -> byColor.map { y -> List(n) { i -> { c -> joker(c) || allowed(c) && x(i, c) && y(i, c) } } } }
  }

  private fun allowed(c: Card) = joker(c) || when (kind) { CardKind.ANY -> true; CardKind.NUMBER -> c.rank.isNumber; CardKind.ACTION -> c.rank.isAction }

  /** The conditions that no single card can break by itself. */
  private fun together(cards: List<Card>): Boolean {
    if (exact.isNotEmpty()) return true
    val real = cards.filterNot(::joker)
    if (numbers == NumberPattern.DIFFERENT && real.distinctBy { it.rank }.size < real.size) return false
    if (numbers == NumberPattern.PAIRS) {
      val single = real.groupingBy { it.rank }.eachCount().values.count { it % 2 == 1 }
      val jokers = cards.size - real.size
      if (jokers < single || (jokers - single) % 2 == 1) return false
    }
    if (numbers == NumberPattern.SETS) {
      // Wilds fill the gaps; the biggest group goes to the biggest set.
      val have = real.groupingBy { it.rank }.eachCount().values.sortedDescending()
      if (have.size > sets.size || have.zip(sets.sortedDescending()).any { (n, most) -> n > most }) return false
    }
    if (colors == ColorPattern.DIFFERENT && ( real.any { it.color == null } || real.distinctBy { it.color }.size < real.size)) return false
    val total = cards.sumOf { it.rank.digit ?: 0 }
    return when (sum) {
      SumRule.NONE -> true
      SumRule.EXACTLY -> total == sumValue
      SumRule.AT_LEAST -> total >= sumValue
      SumRule.AT_MOST -> total <= sumValue
    }
  }

  fun matches(cards: List<Card>): Boolean = cards.size in sizes && together(cards) && layouts(cards.size, cards).any { filled(it, cards) }

  /** Whether every place can get a card of its own. */
  private fun filled(places: List<(Card) -> Boolean>, cards: List<Card>): Boolean {
    val holder = IntArray(cards.size) { -1 }
    fun seat(place: Int, tried: BooleanArray): Boolean = cards.indices.any { c ->
      if (tried[c] || !places[place](cards[c])) return@any false
      tried[c] = true
      (holder[c] < 0 || seat(holder[c], tried)).also { if (it) holder[c] = place }
    }
    return places.indices.all { seat(it, BooleanArray(cards.size)) }
  }

  /** Whether a stack of [count] with [top] in it could be this, for all anyone can see. */
  fun couldBe(top: Card, count: Int): Boolean = count in sizes && layouts(count).any { places -> places.any { it(top) } } &&
    (exact.isNotEmpty() || (colors != ColorPattern.DIFFERENT || count <= CardColor.entries.size) && !(sum == SumRule.AT_MOST && (top.rank.digit ?: 0) > sumValue))

  /** Looks for this combo in [from], the biggest first, or the smallest if [small]. It gives up after a while, so it can miss one. */
  fun find(from: List<Card>, effort: Int = 400, small: Boolean = false, accept: (List<Card>) -> Boolean = { true }): List<Card>? {
    // Equal cards side by side, the biggest groups first, so that sets are soon complete.
    val pool = if (numbers == NumberPattern.SETS) from.groupBy { it.rank }.values.sortedByDescending { if (it[0].rank.isWild) 0 else it.size }.flatten() else from
    for (n in if (small) sizes.toList() else sizes.reversed().toList()) for (places in layouts(n, pool)) {
      var left = effort
      // Only hands of hundreds of cards get anywhere near this.
      var looks = effort * 200
      val taken = mutableListOf<Card>()
      fun fill(): Boolean {
        if (taken.size == n) return together(taken) && accept(taken)
        for (c in pool) {
          if (left <= 0 || looks-- <= 0) return false
          if (!places[taken.size](c) || c in taken) continue
          if (exact.isEmpty() && !joker(c)) {
            if (numbers == NumberPattern.DIFFERENT && taken.any { !joker(it) && it.rank == c.rank }) continue
            if (numbers == NumberPattern.SETS) {
              val same = taken.count { it.rank == c.rank }
              if (same >= sets.max() || same == 0 && taken.filterNot(::joker).distinctBy { it.rank }.size >= sets.size) continue
            }
            if (colors == ColorPattern.DIFFERENT && taken.any { !joker(it) && it.color == c.color }) continue
          }
          left--
          taken += c
          if (fill()) return true
          taken.removeAt(taken.lastIndex)
        }
        return false
      }
      if (fill()) return taken
    }
    return null
  }

  /** Cards that make this combo, or null if there seem to be none. The same rule always gives the same example. */
  fun example(cards: DeckRules = DeckRules()): List<Card>? {
    val deck = Deck.build(Random(5), cards)
    return find(deck.filter { !it.rank.isWild } + deck.filter { it.rank.isWild }, effort = 3_000, small = true)
  }
}

/** Starting points for a combo of your own. */
object ComboIdeas {
  val all = listOf(
    ComboRule("checkered_straight", "Checkered straight", minCards = 5, maxCards = 5, kind = CardKind.NUMBER, numbers = NumberPattern.RUN, colors = ColorPattern.ALTERNATING,
      results = listOf(EffectSpec(EffectTarget.ALL_OPPONENTS, EffectAction.DRAW, 2)), bluffDraw = 8, contestDraw = 5),
    ComboRule("rainbow", "Rainbow", minCards = 4, maxCards = 4, colors = ColorPattern.DIFFERENT, onAnything = true,
      results = listOf(EffectSpec(EffectTarget.SELF, EffectAction.EXTRA_TURN)), bluffDraw = 5, contestDraw = 3),
    ComboRule("twenty_one", "Twenty-one", minCards = 3, maxCards = 4, kind = CardKind.NUMBER, sum = SumRule.EXACTLY, sumValue = 21,
      results = listOf(EffectSpec(EffectTarget.SELF, EffectAction.DISCARD, 1)), bluffDraw = 5, contestDraw = 3),
    ComboRule("secret_code", "Secret code 4-2-0", exact = listOf(CardSlot(rank = Rank.N4), CardSlot(rank = Rank.N2), CardSlot(rank = Rank.N0)), onAnything = true,
      results = listOf(EffectSpec(EffectTarget.SELF, EffectAction.SWAP_HANDS)), bluffDraw = 6, contestDraw = 4),
  )
}
