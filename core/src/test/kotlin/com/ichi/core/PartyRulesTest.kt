package com.ichi.core

import com.ichi.core.CardColor.*
import com.ichi.core.Rank.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

/** Playing on after someone is done, going out, the Totem, and the effects that came with them. */
class PartyRulesTest {
  private var nextId = 1000
  private fun c(color: CardColor?, rank: Rank) = Card(nextId++, color, rank)
  private val junk get() = arrayOf(c(GREEN, N1), c(YELLOW, N3), c(BLUE, N8))
  private val quiet = GameConfig(modules = Modules(fieldEffects = FieldEffects(active = emptyList(), rotateEveryTurns = 0, comboBringsEffect = false), ichi = IchiRules(enabled = false)))
  private fun with(vararg ids: String) = quiet.copy(modules = quiet.modules.copy(fieldEffects = quiet.modules.fieldEffects.copy(active = ids.toList())))
  private fun limit(tooMany: TooMany, totem: Boolean = false) = quiet.copy(deck = DeckRules(totem = totem), elimination = Elimination(true, 10, tooMany, 5))

  private inner class Table(config: GameConfig = quiet, n: Int = 3) {
    val e = GameEngine(config, (0 until n).map { Seat(it, "P$it", false) }, Random(1), 0)
    val p0 = (e.phase as Phase.Turn).player
    val p1 = (p0 + 1) % n
    val p2 = (p0 + 2) % n
    init { e.pile.clear(); e.pile += c(RED, N2); e.activeColor = RED }
    fun hand(p: Int) = e.players[p].hand
    fun give(p: Int, vararg cards: Card) { hand(p).clear(); hand(p) += cards }
    fun many(p: Int, n: Int) = give(p, *Array(n) { c(GREEN, N1) })
    fun act(p: Int, a: Action) = assertNull(e.submit(p, a, 0))
    fun play(p: Int, vararg cards: Card, type: PlayType = PlayType.SINGLE) = act(p, Action.Play(cards.map { it.id }, type))
    val turn get() = (e.phase as Phase.Turn).player
    fun whats() = e.viewFor(p0, 0).happenings.map { it.what }
  }

  @Test fun `the others play on until one is left`() {
    val t = Table()
    val last = c(RED, N5)
    t.give(t.p0, last); t.give(t.p1, *junk); t.give(t.p2, *junk)
    t.play(t.p0, last)
    assertEquals(1, t.e.players[t.p0].place)
    assertEquals(t.p1, t.turn)
    // A spectator sees everything, the others don't.
    assertEquals(t.hand(t.p1), t.e.viewFor(t.p0, 0).hands[t.p1])
    assertTrue(t.e.viewFor(t.p1, 0).hands.isEmpty())
    assertNotNull(t.e.submit(t.p0, Action.Draw, 0))
    t.act(t.p1, Action.Draw); t.act(t.p1, Action.Pass)
    assertEquals(t.p2, t.turn)
    t.act(t.p2, Action.Draw); t.act(t.p2, Action.Pass)
    assertEquals("the finished player is passed over", t.p1, t.turn)
    val end = c(null, WILD)
    t.give(t.p1, end)
    t.act(t.p1, Action.Play(listOf(end.id), PlayType.SINGLE, color = RED))
    assertEquals(Phase.Over(t.p0, listOf(t.p0, t.p1, t.p2)), t.e.phase)
  }

  @Test fun `the first empty hand can end the game`() {
    val t = Table(quiet.copy(baseRules = BaseRules(playOn = false)))
    val last = c(RED, N5)
    t.give(t.p0, last); t.give(t.p1, *junk, *junk); t.give(t.p2, *junk)
    t.play(t.p0, last)
    assertEquals(listOf(t.p0, t.p2, t.p1), (t.e.phase as Phase.Over).ranking)
  }

  @Test fun `spectators can be kept from seeing hands`() {
    val t = Table(quiet.copy(baseRules = BaseRules(spectatorsSeeHands = false)))
    val last = c(RED, N5); t.give(t.p0, last); t.play(t.p0, last)
    assertTrue(t.e.viewFor(t.p0, 0).hands.isEmpty())
  }

  @Test fun `too many cards put a player out`() {
    val t = Table(limit(TooMany.OUT))
    t.many(t.p0, 10)
    t.act(t.p0, Action.Draw)
    assertNotNull(t.e.players[t.p0].outAt)
    assertEquals(t.p1, t.turn)
    assertEquals(What.Out(t.p0, false, 11), t.whats().first { it is What.Out })
    t.many(t.p1, 10); t.act(t.p1, Action.Draw)
    assertEquals("the last one standing wins", listOf(t.p2, t.p1, t.p0), (t.e.phase as Phase.Over).ranking)
  }

  @Test fun `whoever goes out leaves their action cards to the others`() {
    val t = Table(limit(TooMany.GIVE_ACTIONS))
    t.many(t.p0, 8); t.hand(t.p0) += listOf(c(BLUE, SKIP), c(null, WILD)); t.give(t.p1, *junk); t.give(t.p2, *junk)
    t.act(t.p0, Action.Draw)
    val got = t.hand(t.p1).size + t.hand(t.p2).size - 6
    assertTrue("$got", got in 2..3)
    assertTrue(t.hand(t.p0).isEmpty())
  }

  @Test fun `action cards can be returned for a turn instead`() {
    val t = Table(limit(TooMany.RETURN_ACTIONS))
    t.many(t.p0, 8); t.hand(t.p0) += listOf(c(BLUE, SKIP), c(null, WILD)); t.give(t.p1, *junk); t.give(t.p2, *junk)
    t.act(t.p0, Action.Draw)
    assertTrue(t.e.players[t.p0].playing)
    assertTrue(t.hand(t.p0).none { it.rank.isAction })
    assertEquals("this turn is the one lost", t.p1, t.turn)
    assertEquals(0, t.e.players[t.p0].skipTurns)
  }

  @Test fun `the Totem saves its holder once`() {
    val t = Table(limit(TooMany.OUT, totem = true))
    t.many(t.p0, 9); t.hand(t.p0) += c(null, TOTEM)
    t.act(t.p0, Action.Draw)
    assertEquals(5, t.hand(t.p0).size)
    assertTrue(t.hand(t.p0).none { it.rank == TOTEM })
    assertEquals(t.p0, t.turn)
  }

  @Test fun `whoever is seen with the Totem is out`() {
    // Shown on purpose.
    Table(limit(TooMany.OUT, totem = true)).let { t ->
      val totem = c(null, TOTEM); t.give(t.p0, totem, *junk)
      t.play(t.p0, totem)
      assertEquals(What.Out(t.p0, true, 4), t.whats().first { it is What.Out }); assertEquals(t.p1, t.turn)
    }
    // Hidden in a stack, even an honest one, that gets contested.
    for (color in listOf(RED, BLUE)) Table(limit(TooMany.OUT, totem = true)).let { t ->
      val s = arrayOf(c(null, TOTEM), c(color, N3), c(RED, N7)); t.give(t.p0, *s, *junk)
      t.play(t.p0, *s, type = PlayType.SAME_COLOR); t.act(t.p1, Action.Contest)
      assertNotNull(t.e.players[t.p0].outAt)
    }
    // The last card in hand.
    Table(limit(TooMany.OUT, totem = true)).let { t ->
      val five = c(RED, N5); t.give(t.p0, c(null, TOTEM), five); t.play(t.p0, five)
      assertNotNull(t.e.players[t.p0].outAt)
    }
    // Nobody looked.
    Table(limit(TooMany.OUT, totem = true)).let { t ->
      val s = arrayOf(c(null, TOTEM), c(RED, N7)); t.give(t.p0, *s, *junk); t.play(t.p0, *s, type = PlayType.SAME_COLOR)
      (0 until 3).filter { it != t.p0 }.forEach { t.act(it, Action.LetGo) }
      assertTrue(t.e.players[t.p0].playing)
    }
  }

  @Test fun `there is one Totem, and only where hands are limited`() {
    assertEquals(1, Deck.build(Random(1), limit(TooMany.OUT, totem = true).sanitized().deck).count { it.rank == TOTEM })
    assertEquals(0, Deck.build(Random(1), quiet.copy(deck = DeckRules(totem = true)).sanitized().deck).count { it.rank == TOTEM })
  }

  @Test fun `Realm of Truth follows Shadow Realm and doubles what bluffers draw`() {
    val t = Table(with("shadow_realm"))
    repeat(3) { val p = t.turn; t.act(p, Action.Draw); t.act(p, Action.Pass) }
    assertEquals(listOf("realm_of_truth"), t.e.viewFor(0, 0).effects.map { it.effect.id })
    val p = t.turn
    val s = arrayOf(c(GREEN, N8), c(BLUE, N4), c(t.e.activeColor, N3)); t.give(p, *s, *junk)
    t.play(p, *s, type = PlayType.SAME_COLOR); t.act((p + 1) % 3, Action.Contest)
    assertEquals(3 + 3 + 6, t.hand(p).size)
  }

  @Test fun `speed effects change the clock and are pointless without one`() {
    fun deadline(id: String) = Table(with(id).copy(timers = Timers(turnSeconds = 20))).e.deadline
    assertEquals(10_000L, deadline("double_speed"))
    assertEquals(40_000L, deadline("half_speed"))
    assertTrue(Presets.byId("double_speed")!!.onlyTime)
    assertFalse(Presets.byId("skip_ahead")!!.onlyTime)
  }

  @Test fun `swaps can be limited to hands of similar size`() {
    val config = quiet.copy(deck = DeckRules(swap = 1), baseRules = BaseRules(swapMaxGap = 3))
    Table(config).let { t ->
      val swap = c(RED, SWAP); t.many(t.p0, 12); t.hand(t.p0) += swap; t.give(t.p1, *junk); t.give(t.p2, *junk)
      t.play(t.p0, swap)
      assertEquals("nobody is close enough", t.p1, t.turn)
    }
    Table(config).let { t ->
      val swap = c(RED, SWAP); t.many(t.p0, 5); t.hand(t.p0) += swap; t.give(t.p1, *junk); t.give(t.p2, c(BLUE, N1))
      t.play(t.p0, swap)
      assertNotNull(t.e.submit(t.p0, Action.Choose(player = t.p2), 0)); t.act(t.p0, Action.Choose(player = t.p1))
      assertEquals(3, t.hand(t.p0).size)
    }
  }

  @Test fun `bots dump cards while nobody may contest`() {
    var stacked = 0
    repeat(30) { seed ->
      val e = GameEngine(with("shadow_realm"), List(3) { Seat(it, "P$it", true) }, Random(seed), 0)
      val p = (e.phase as Phase.Turn).player
      val a = Bot(e.rules, Random(seed)).decide(e.viewFor(p, 0))
      if (a is Action.Play && a.cards.size >= 4) stacked++
    }
    assertTrue("$stacked of 30", stacked >= 27)
  }

  @Test fun `rules of older apps keep working`() {
    val old = """{"game_config":{"modules":{"passive_effects":{"max_active_terrains":2,"active_passives":["double_speed"],"terrain_pool":["double_speed","open_hand"],
      "custom_passives":[{"id":"mine","name":"Mine","type":"passive"},{"id":"other","name":"Other","type":"terrain"}]}}}}"""
    val f = ConfigJson.decode(old).fromOlderApp(3).modules.fieldEffects
    assertEquals(2, f.maxActive)
    assertEquals(listOf("skip_ahead"), f.active)
    assertEquals(listOf("skip_ahead", "open_hand"), f.pool)
    assertEquals(listOf(FieldType.SIDE, FieldType.MAIN), f.custom.map { it.type })
    val new = ConfigJson.encode(ConfigJson.decode(old))
    assertFalse("terrain" in new || "passive" in new)
  }

  @Test fun `recordings can be saved and watched`() {
    val config = quiet.copy(timers = Timers(enabled = false))
    val e = GameEngine(config, List(3) { Seat(it, "P$it", true) }, Random(4), 0)
    val bots = List(3) { Bot(e.rules, Random(it)) }
    val rec = Recorder(e.config, 0)
    rec.add(0, e.openView(0))
    var steps = 0
    while (e.phase !is Phase.Over && steps < 5000) {
      val p = when (val ph = e.phase) { is Phase.Turn -> ph.player; is Phase.Contest -> ph.waitingFor[0]; is Phase.Ichi -> ph.waitingFor[0]; is Phase.Guess -> ph.waitingFor[0]; is Phase.Choice -> ph.player; is Phase.Over -> break }
      assertNull(e.submit(p, bots[p].decide(e.viewFor(p, 0))!!, 0)); rec.add(++steps * 1000L, e.openView(0))
    }
    val bytes = rec.recording(1).encode()
    println("recording: $steps steps, ${bytes.size / 1024} KB")
    assertTrue("${bytes.size}", bytes.size < 300_000)
    val back = Recording.decode(bytes)
    assertEquals(rec.recording(1), back)
    assertEquals(3, back.ranking!!.size)
    val end = back.view(back.frames.lastIndex, 2)
    assertEquals(2, end.you)
    assertEquals(e.viewFor(2, 0).log, end.log)
    assertEquals(e.viewFor(2, 0).happenings, end.happenings)
    assertThrows(java.io.IOException::class.java) { Recording.decode("nonsense".toByteArray()) }
  }

  @Test fun `simulations measure and stop`() {
    var last = 0f
    val f = Simulation.run(RuleSet.BALANCED.applyTo(GameConfig()), 120, threads = 4) { last = maxOf(last, it) }
    assertEquals(120, f.games); assertEquals(1f, last, .001f)
    assertTrue("${f.fairness} ${f.parts}", f.fairness in 1..100)
    assertEquals(5, f.habits.size)
    assertEquals(4, Simulation.habitsFor(GameConfig()).size)
    val t = Thread { try { Simulation.run(GameConfig(), 1_000_000, threads = 2); fail() } catch (_: InterruptedException) {} }
    t.start(); Thread.sleep(300); t.interrupt(); t.join(5_000); assertFalse(t.isAlive)
  }

  @Test fun `dials move the numbers they are about and go back`() {
    val base = RuleSet.STANDARD.applyTo(GameConfig()).sanitized()
    assertEquals(base, Tuning().applyTo(base))
    val harsh = Tuning(bluffing = -2).applyTo(base)
    assertEquals(200, harsh.modules.stackBluffing.bluffPenaltyPercent)
    assertTrue(base.changesTo(harsh).all { it.first.contains("stack_bluffing") })
    assertTrue(Tuning(contesting = 2).applyTo(base).modules.stackBluffing.fixedContestDraw < base.modules.stackBluffing.fixedContestDraw)
    for (b in -2..2) for (co in -2..2) for (p in -2..2) Tuning(b, co, p).applyTo(base).let { assertEquals(it, it.sanitized()) }
  }

  @Test fun `dials left alone change nothing`() {
    for (r in RuleSet.entries) assertEquals(r.config, Tuning().applyTo(r.config))
  }
}
