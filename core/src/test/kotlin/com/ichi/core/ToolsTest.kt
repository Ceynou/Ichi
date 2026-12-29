package com.ichi.core

import com.ichi.core.CardColor.*
import com.ichi.core.Rank.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

/** What comes with the game can also be made with the tools that players have, and more. */
class ToolsTest {
  private var id = 0
  private fun c(color: CardColor?, rank: Rank) = Card(id++, color, rank)
  private fun table(top: Card, m: Matching?) = Table(top, top.color!!, 0, listOf(Overrides(matching = m)), DeckRules(6).palette)
  private val rules = Rules(GameConfig())
  private fun Matching?.on(top: Card) = CardColor.entries.take(4).flatMap { x -> Rank.entries.filter { it.isNumber }.map { c(x, it) } }.filter { rules.connects(it, table(top, this)) }

  @Test fun `inverted and swapped colors are nothing special`() {
    val inverted = Matching(mapOf(RED to setOf(RED, BLUE), BLUE to setOf(BLUE, RED), GREEN to setOf(GREEN, YELLOW), YELLOW to setOf(YELLOW, GREEN), ORANGE to setOf(ORANGE, VIOLET), VIOLET to setOf(VIOLET, ORANGE)))
    val swapped = Matching(mapOf(RED to setOf(BLUE), BLUE to setOf(RED), GREEN to setOf(YELLOW), YELLOW to setOf(GREEN), ORANGE to setOf(VIOLET), VIOLET to setOf(ORANGE)))
    assertEquals(Presets.byId("inverted_colors").overrides, Overrides(matching = inverted))
    assertEquals(Presets.byId("swapped_colors").overrides, Overrides(matching = swapped))
    assertEquals("red, blue or 6", table(c(RED, N6), inverted).matchText)
    assertEquals("blue or 6", table(c(RED, N6), swapped).matchText)
  }

  @Test fun `older rules keep their colors`() {
    val json = """{"game_config":{"modules":{"field_effects":{"custom":[{"id":"a","name":"A","overrides":{"paired_colors":true}},{"id":"b","name":"B","overrides":{"swapped_colors":true}}]}}}}"""
    val c = ConfigJson.decode(json).sanitized()
    assertEquals(listOf(Matching.pairs(true), Matching.pairs(false)), c.modules.fieldEffects.custom.map { it.overrides.matching })
    assertEquals(c, ConfigJson.decode(ConfigJson.encode(c)).sanitized())
    assertFalse("paired" in ConfigJson.encode(c))
  }

  @Test fun `numbers can match in other ways`() {
    val six = c(RED, N6)
    fun Matching.blues() = on(six).filter { it.color == BLUE }.map { it.rank.digit }
    assertEquals(listOf(5, 6, 7), Matching(numbers = NumberMatch.NEIGHBOR).blues())
    assertEquals(listOf(6, 7, 8, 9), Matching(numbers = NumberMatch.HIGHER).blues())
    assertEquals(listOf(0, 2, 4, 6, 8), Matching(numbers = NumberMatch.PARITY).blues())
    assertEquals(listOf(4), Matching(numbers = NumberMatch.SUM, sum = 10).blues())
    assertEquals(emptyList<Int>(), Matching(numbers = NumberMatch.NONE).blues())
    assertEquals(listOf(RED to N5, RED to N6, RED to N7), Matching(numbers = NumberMatch.NEIGHBOR, both = true).on(six).map { it.color to it.rank })
    assertEquals("red with 5–7", table(six, Matching(numbers = NumberMatch.NEIGHBOR, both = true)).matchText)
    assertEquals("red or 5–7", table(six, Matching(numbers = NumberMatch.NEIGHBOR)).matchText)
    assertTrue(rules.connects(c(BLUE, SKIP), table(c(RED, SKIP), Matching(numbers = NumberMatch.NEIGHBOR, both = true))))
    assertTrue(rules.connects(c(null, WILD), table(six, Matching(numbers = NumberMatch.NONE))))
  }

  @Test fun `an effect can have several triggers, also for an exact card and for drawing`() {
    val seven = FieldEffect("house", "House rules").with(listOf(
      Trigger(Hook.ON_CARD_PLAYED, EffectCondition(cardRank = N5), EffectSpec(EffectTarget.NEXT_PLAYER, EffectAction.DRAW, 2)),
      Trigger(Hook.ON_CARD_PLAYED, EffectCondition(cardColor = RED), EffectSpec(EffectTarget.PREVIOUS_PLAYER, EffectAction.DRAW, 1)),
      Trigger(Hook.ON_DRAW, effect = EffectSpec(EffectTarget.ALL_OPPONENTS, EffectAction.DRAW, 1))))
    val config = GameConfig(timers = Timers(enabled = false), modules = Modules(ichi = IchiRules(enabled = false), fieldEffects = FieldEffects(active = listOf("house"), custom = listOf(seven), comboBringsEffect = false)))
    assertEquals(config, ConfigJson.decode(ConfigJson.encode(config)))
    val e = GameEngine(config, List(3) { Seat(it, "P$it", false) }, Random(1), 0)
    val p = (e.phase as Phase.Turn).player
    val five = c(RED, N5)
    e.pile.clear(); e.pile += c(RED, N2); e.activeColor = RED
    e.players[p].hand += five
    val before = e.players.map { it.hand.size }
    assertNull(e.submit(p, Action.Play(listOf(five.id)), 0))
    assertEquals(before[p] - 1, e.players[p].hand.size)
    assertEquals(before[(p + 1) % 3] + 2, e.players[(p + 1) % 3].hand.size)
    assertEquals(before[(p + 2) % 3] + 1, e.players[(p + 2) % 3].hand.size)
    val q = (e.phase as Phase.Turn).player
    val then = e.players.map { it.hand.size }
    assertNull(e.submit(q, Action.Draw, 0))
    assertEquals(then.map { it + 1 }, e.players.map { it.hand.size })
    assertEquals(q, (e.phase as Phase.Turn).player)
  }

  @Test fun `every built-in stack can be made as a combo`() {
    val r = Random(3)
    fun combo(f: ComboRule.() -> ComboRule) = ComboRule("x", "X", minCards = 2, maxCards = 8).f()
    val digits = combo { copy(kind = CardKind.NUMBER, numbers = NumberPattern.SAME) }
    val colors = combo { copy(colors = ColorPattern.SAME) }
    val actions = combo { copy(kind = CardKind.ACTION, numbers = NumberPattern.SAME) }
    val straight = combo { copy(minCards = 4, numbers = NumberPattern.RUN) }
    val house = combo { copy(numbers = NumberPattern.SETS, sets = listOf(3, 2)) }
    val jackpot = combo { copy(exact = List(3) { CardSlot(rank = N7) }) }
    val deck = Deck.build(Random(1)).filter { !it.rank.isWild }
    val built = Rules(GameConfig(modules = Modules(pokerHands = PokerHands(wildsAsJokers = false))))
    val t = Table(c(RED, N1), RED, 0, emptyList())
    var found = 0
    repeat(60_000) {
      // Few ranks and colors, or hardly anything would ever match.
      val some = deck.filter { it.rank.ordinal in (if (r.nextBoolean()) 5..8 else 6..7) && (r.nextBoolean() || it.color == RED) }.shuffled(r).take(r.nextInt(2, 6))
      if (some.size < 2) return@repeat
      fun same(type: PlayType, rule: ComboRule, ok: Boolean = true) {
        val a = ok && built.matchesType(Claim(type, some.last(), some.size, false), some, t)
        val b = rule.matches(some)
        if (a) found++
        assertEquals("$type $some", a, b)
      }
      same(PlayType.SAME_DIGIT, digits, some.last().rank.isNumber); same(PlayType.SAME_COLOR, colors); same(PlayType.SAME_ACTION, actions, some.last().rank.isAction)
      same(PlayType.JACKPOT, jackpot, some.size == 3 && some.last().rank == N7)
      if (some.size == 5) same(PlayType.FULL_HOUSE, house, some.distinctBy { it.rank }.size == 2)
    }
    assertTrue("$found", found > 1_000)
    assertTrue(straight.matches(listOf(c(RED, N3), c(BLUE, N6), c(RED, N5), c(GREEN, N4))))
    assertFalse(straight.matches(listOf(c(RED, N3), c(BLUE, N6), c(RED, N5))))
    // Bots and the examples need to find one too.
    assertTrue(house.example()!!.let(house::matches))
    assertTrue(combo { copy(numbers = NumberPattern.SETS, sets = listOf(4, 3, 2)) }.example() != null)
  }
}
