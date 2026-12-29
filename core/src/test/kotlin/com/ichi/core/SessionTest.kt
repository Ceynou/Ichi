package com.ichi.core

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.net.Socket
import kotlin.random.Random

class SessionTest {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  @After fun stop() = scope.cancel()

  private suspend fun Session.await(what: String, test: (SessionState) -> Boolean) =
    withTimeoutOrNull(8_000) { state.first(test) } ?: error("Timed out waiting for $what; state was ${state.value}")

  private fun host(config: GameConfig = GameConfig()) = HostSession(scope, "Host", config, Random(3), botSpeed = 40.0)

  @Test fun `join, play, drop, and come back over real sockets`() = runBlocking {
    val host = host(GameConfig(timers = Timers(enabled = false)))
    val port = host.listen(0)
    val guest = ClientSession(scope, listOf("127.0.0.1"), port, "Host")
    guest.await("lobby") { it.lobby.size == 2 }
    assertEquals("Host 2", host.state.value.lobby[1].name)
    host.setConfig(GameConfig(baseRules = BaseRules(startingHand = 9), timers = Timers(enabled = false)))
    guest.await("config") { it.config.baseRules.startingHand == 9 }

    host.startGame()
    val seen = guest.await("game") { it.view != null }.view!!
    assertEquals(9, seen.hand.size)
    assertNotEquals(host.state.value.view!!.hand, seen.hand)
    val sessions = mapOf(0 to host, seen.you to guest)
    val first = (seen.phase as Phase.Turn).player
    sessions.getValue(first).act(Action.Draw)
    guest.await("draw") { it.view?.player(first)?.handCount == 10 }

    guest.close()
    host.await("bot takeover") { s -> s.lobby.any { !it.connected } && s.view!!.player(seen.you).isBot }
    val late = ClientSession(scope, listOf("127.0.0.1"), port, "Late")
    assertEquals("A game is already running", late.await("refusal") { it.ended != null }.ended)
    host.close()
  }

  @Test fun `dropped guest reconnects to the same seat and hand`() = runBlocking {
    val host = host(GameConfig(timers = Timers(enabled = false)))
    val port = host.listen(0)
    // A relay lets the test cut the wire without either side knowing.
    val relay = java.net.ServerSocket(0)
    val open = java.util.concurrent.CopyOnWriteArrayList<Socket>()
    scope.launch(Dispatchers.IO) {
      while (true) {
        val a = try { relay.accept() } catch (_: java.io.IOException) { break }
        val b = Socket("127.0.0.1", port)
        open += a; open += b
        for ((x, y) in listOf(a to b, b to a)) launch { try { x.getInputStream().copyTo(y.getOutputStream()) } catch (_: java.io.IOException) {} }
      }
    }
    val guest = ClientSession(scope, listOf("127.0.0.1"), relay.localPort, "Mika")
    guest.await("lobby") { it.lobby.size == 2 }
    host.startGame()
    val you = guest.await("game") { it.view != null }.view!!.you
    open.forEach { it.close() }
    host.await("takeover") { it.view!!.player(you).isBot }
    guest.await("lost") { it.link == Link.LOST }
    host.await("return") { !it.view!!.player(you).isBot }
    assertEquals(you, guest.await("online") { it.link == Link.ONLINE && it.view != null }.view!!.you)
    host.close()
    assertEquals("The host closed the table", guest.await("closing") { it.ended != null }.ended)
    relay.close()
  }

  @Test fun `garbage from the network is dropped`() = runBlocking {
    val host = host()
    val port = host.listen(0)
    for (junk in listOf("hello\n", "{}\n", "{\"_t\":\"act\"}\n", "x".repeat(40_000))) Socket("127.0.0.1", port).use { s ->
      s.soTimeout = 5_000
      try { s.getOutputStream().write(junk.toByteArray()); assertEquals(-1, s.getInputStream().read()) } catch (_: java.net.SocketException) { /* reset also counts */ }
    }
    assertEquals(1, host.state.value.lobby.size)
    host.close()
  }

  @Test fun `unreachable host reports an error`() = runBlocking {
    val port = java.net.ServerSocket(0).use { it.localPort }
    val s = ClientSession(scope, listOf("127.0.0.1"), port, "Mika")
    assertTrue(s.await("error") { it.ended != null }.ended!!.contains("Couldn't reach"))
  }

  @Test fun `solo game runs to the end while the human idles`() = runBlocking {
    val host = host(GameConfig(timers = Timers(enabled = false)))
    repeat(3) { host.addBot() }
    host.startGame()
    // Without timers the human must act, so let a bot brain drive the host seat.
    val brain = Bot(Rules(host.state.value.config), Random(5))
    withTimeout(50_000) {
      while (host.state.value.view!!.phase !is Phase.Over) {
        brain.decide(host.state.value.view!!)?.let(host::act)
        delay(5)
      }
    }
    host.startGame()
    assertTrue(host.state.value.view!!.phase !is Phase.Over)
    host.close()
  }

  @Test fun `a dead address is skipped for one that answers`() = runBlocking {
    val host = host()
    val port = host.listen(0)
    val guest = ClientSession(scope, listOf("127.0.0.77.invalid", "127.0.0.1"), port, "Mika")
    guest.await("lobby") { it.lobby.size == 2 }
    guest.close(); host.close()
  }

  /** Two ends of a pipe, standing in for a Bluetooth link. */
  private fun wire(): Pair<Connection, Connection> {
    val server = java.net.ServerSocket(0)
    val a = Socket("127.0.0.1", server.localPort); val b = server.accept(); server.close()
    return SocketConnection(a) to SocketConnection(b)
  }

  @Test fun `a phone out of reach joins through another one, and gets the recording`() = runBlocking {
    val host = host(GameConfig(baseRules = BaseRules(startingHand = 3), timers = Timers(enabled = false)))
    val near = ClientSession(scope, "Near", "?") { wire().let { (a, b) -> host.accept(b); a } }
    near.await("lobby") { it.lobby.size == 2 }
    val far = ClientSession(scope, "Far", "?") { wire().let { (a, b) -> near.relay(b); a } }
    far.await("lobby") { it.lobby.size == 3 }
    val farther = ClientSession(scope, "Farther", "?") { wire().let { (a, b) -> far.relay(b); a } }
    farther.await("lobby") { it.lobby.size == 4 }
    assertEquals(listOf("Host", "Near", "Far", "Farther"), host.state.value.lobby.map { it.name })
    host.startGame()
    val you = farther.await("game") { it.view != null }.view!!.you
    assertEquals(3, you)
    // Bots take over the others, so the game comes to its end.
    val sessions = listOf(host, near, far, farther)
    withTimeout(60_000) {
      while (host.recording.value == null) {
        sessions.forEach { s -> s.state.value.view?.let { v ->
          val bot = Bot(Rules(s.state.value.config.sanitized()), Random(v.phaseId))
          (bot.decide(v) ?: return@let).let(s::act)
        } }
        delay(3)
      }
    }
    val r = withTimeout(8_000) { farther.recording.first { it != null } }!!
    assertEquals(3, r.seat)
    assertEquals(4, r.ranking!!.size)
    // When the phone in between leaves, those behind it lose their way too.
    near.close()
    host.await("drop") { s -> s.lobby.drop(1).none { it.connected } }
    host.close()
  }
}
