package com.ichi.core

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

/** Full bot games under random rules, checking after every step that nothing is lost, leaked or stuck. */
class FuzzTest {
  private inline fun <reified T : Enum<T>> Random.pick() = enumValues<T>().random(this)

  private fun randomEffect(r: Random, i: Int) = FieldEffect("custom_$i", "Custom $i",
    type = r.pick(), duration = EffectDuration(r.pick(), r.nextInt(1, 9)), triggerHook = r.pick(),
    condition = EffectCondition(CardColor.entries.random(r).takeIf { r.nextBoolean() }, r.pick(), null, r.nextInt(1, 4), r.nextBoolean()),
    effect = EffectSpec(r.pick(), r.pick(), r.nextInt(1, 3)),
    overrides = Overrides(r.nextInt(8) == 0, r.nextBoolean(), if (r.nextBoolean()) null else randomMatching(r), penaltyCap = r.nextInt(0, 5).takeIf { r.nextBoolean() }, capLimitsDrawStacks = r.nextBoolean(), skipGrantsBonusTurn = r.nextBoolean(), revealHighestDigit = r.nextBoolean(), ichiDisabled = r.nextInt(5) == 0, bluffMultiplier = r.nextInt(1, 4), turnTimePercent = listOf(50, 100, 200).random(r), maxStack = r.nextInt(1, 6).takeIf { r.nextInt(4) == 0 }),
    followedBy = Presets.all.random(r).id.takeIf { r.nextInt(3) == 0 },
    also = List(r.nextInt(3)) { Trigger(r.pick(), EffectCondition(cardRank = r.pick<Rank>().takeIf { r.nextBoolean() }), EffectSpec(r.pick(), r.pick(), r.nextInt(1, 3))) })

  private fun randomMatching(r: Random) = Matching(CardColor.entries.filter { r.nextBoolean() }.associateWith { CardColor.entries.filter { r.nextInt(3) == 0 }.toSet() }, r.pick(), r.nextInt(0, 19), r.nextBoolean())

  private fun randomCombo(r: Random, i: Int) = ComboRule("combo_$i", "Combo $i", enabled = r.nextInt(5) > 0, minCards = r.nextInt(2, 5), maxCards = r.nextInt(2, 7), kind = r.pick(), numbers = r.pick(), step = r.nextInt(1, 4), sets = List(r.nextInt(1, 4)) { r.nextInt(1, 5) },
    colors = r.pick(), colorSequence = List(r.nextInt(4)) { r.pick<CardColor>() }, sum = r.pick(), sumValue = r.nextInt(5, 30),
    exact = if (r.nextInt(4) > 0) emptyList() else List(r.nextInt(1, 5)) { CardSlot(r.pick<CardColor>().takeIf { r.nextBoolean() }, r.pick<Rank>().takeIf { r.nextBoolean() }) },
    wildsFit = r.nextBoolean(), onAnything = r.nextBoolean(), results = List(r.nextInt(3)) { EffectSpec(r.pick(), r.pick(), r.nextInt(1, 3)) },
    startsEffect = Presets.all.random(r).id.takeIf { r.nextBoolean() }, bluffDraw = r.nextInt(0, 9), contestDraw = r.nextInt(0, 9))

  private fun randomConfig(r: Random): GameConfig {
    val custom = List(r.nextInt(4)) { randomEffect(r, it) }
    val ids = (Presets.all + custom).map { it.id }
    return GameConfig(
      BaseRules(r.nextInt(3, 13), r.nextBoolean(), r.nextBoolean(), r.nextBoolean(), r.pick(), r.nextInt(1, 4), r.nextInt(0, 15), r.nextInt(0, 3), r.nextInt(1, 4), r.nextBoolean(), r.nextBoolean(), if (r.nextBoolean()) 0 else r.nextInt(1, 8), r.nextBoolean()),
      DeckRules(r.nextInt(4, 8), r.nextInt(3), r.nextInt(3), r.nextInt(3), r.nextInt(3), r.nextInt(3), r.nextBoolean()),
      Timers(enabled = r.nextInt(4) > 0, timeoutAction = r.pick(), speedBlitz = r.nextBoolean(), suddenDeath = r.nextBoolean()),
      Elimination(r.nextBoolean(), r.nextInt(10, 30), r.pick(), r.nextInt(3, 12)),
      Modules(
        StackBluffing(r.nextInt(5) > 0, r.nextInt(2, 9), r.pick(), r.pick(), r.nextInt(1, 8), r.pick(), r.nextInt(0, 5), r.nextInt(0, 3), r.pick(), r.pick(), r.nextBoolean(), r.pick(), r.nextBoolean(), r.nextBoolean(), anythingGoes = r.nextInt(4) == 0),
        Combos(r.nextBoolean(), r.nextBoolean(), r.nextBoolean(), r.nextBoolean(), r.nextBoolean(), r.nextInt(2, 5)),
        PokerHands(r.nextBoolean(), r.nextInt(3, 6), r.nextBoolean(), r.nextBoolean(), r.nextBoolean(), r.pick(), r.nextInt(1, 4), r.pick()),
        Jackpot(r.nextBoolean(), r.pick(), r.nextBoolean(), r.nextBoolean()),
        Square(r.nextBoolean(), r.nextBoolean(), r.nextInt(3, 7), r.nextInt(3, 9), r.pick(), r.nextBoolean(), r.nextInt(0, 40), r.nextBoolean()),
        List(r.nextInt(4)) { randomCombo(r, it) },
        IchiRules(r.nextInt(5) > 0, r.nextInt(0, 4), r.nextBoolean(), guessMode = r.pick(), coloredActionsAreAction = r.nextBoolean()),
        FieldEffects(r.nextInt(5) > 0, r.nextInt(1, 4), r.nextBoolean(), ids.shuffled(r).take(r.nextInt(4)), ids.shuffled(r).take(r.nextInt(ids.size)), r.nextInt(0, 15), r.nextBoolean(), custom),
      ),
    )
  }

  /** Returns the number of steps, or null if the game was still going at the limit. */
  private fun playOut(seed: Int, config: GameConfig, limit: Int): Int? {
    val r = Random(seed)
    val n = r.nextInt(2, 9)
    val e = GameEngine(config, List(n) { Seat(it, "P$it", true) }, r, 0)
    val deck = e.config.deck
    val watchersSee = e.config.baseRules.spectatorsSeeHands
    val bots = List(n) { Bot(e.rules, r) }
    var now = 0L
    repeat(limit) { step ->
      if (e.phase is Phase.Over) {
        val over = e.phase as Phase.Over
        assertEquals("seed $seed: ranking", (0 until n).toSet(), over.ranking.toSet())
        assertEquals(over.winner, over.ranking[0])
        assertTrue("seed $seed: winner", e.players[over.winner].run { place == 1 || playing && e.players.count { it.playing } == 1 })
        return step
      }
      val phase = e.phase
      val onTable = e.players.flatMap { it.hand } + e.drawPile + e.pile
      val hidden = if (phase is Phase.Contest) phase.count else 0
      assertEquals("seed $seed step $step: cards", deck.size + (e.decks - 1) * deck.copy(totem = false).size, onTable.size + hidden)
      assertEquals("seed $seed: duplicates", onTable.size, onTable.distinctBy { it.id }.size)
      if (phase !is Phase.Contest) assertTrue("seed $seed: empty hand", e.players.all { it.playing == it.hand.isNotEmpty() })
      e.config.elimination.run { if (enabled && phase !is Phase.Contest) assertTrue("seed $seed: too many cards", e.players.all { it.hand.size <= maxHand }) }
      assertTrue("seed $seed: game goes on alone", e.players.count { it.playing } > 1)
      for (q in 0 until n) e.viewFor(q, now).let { v ->
        assertEquals("seed $seed: hands leaked", watchersSee && !e.players[q].playing, v.hands.isNotEmpty())
        if (v.hands.isEmpty()) assertTrue(v.stack.isEmpty())
      }
      assertTrue(e.pendingDraw >= 0)

      now += 100
      val movers = when (phase) {
        is Phase.Turn -> listOf(phase.player)
        is Phase.Contest -> phase.waitingFor
        is Phase.Ichi -> phase.waitingFor
        is Phase.Guess -> phase.waitingFor
        is Phase.Choice -> listOf(phase.player)
        is Phase.Over -> emptyList()
      }
      assertTrue("seed $seed: nobody can act in $phase", movers.isNotEmpty())
      assertTrue("seed $seed: a spectator has to act in $phase", movers.all { e.players[it].playing })
      if (e.deadline != null && r.nextInt(12) == 0) { now = e.deadline!!; assertTrue(e.tick(now)); return@repeat }
      val p = movers.random(r)
      val v = e.viewFor(p, now)
      val a = bots[p].decide(v)
      assertNotNull("seed $seed: bot idle in $phase", a)
      val error = e.submit(p, a!!, now, v.phaseId)
      assertNull("seed $seed: bot made an illegal move $a in $phase", error)
    }
    return null
  }

  @Test fun `random rules never break the game`() {
    val games = 1500
    val finished = (0 until games).toList().parallelStream().filter { seed -> playOut(seed, randomConfig(Random(seed * 31 + 7)), 2000) != null }.count()
    println("random rules: $finished of $games games finished within 2000 steps")
    assertTrue("only $finished finished", finished > games / 2)
  }

  @Test fun `default rules always finish`() {
    val steps = (0 until 500).toList().parallelStream().map { seed -> playOut(seed, GameConfig(), 20_000) ?: error("seed $seed never finished") }.sorted().toList()
    println("default rules: median ${steps[250]} steps, max ${steps.last()}")
  }
}
