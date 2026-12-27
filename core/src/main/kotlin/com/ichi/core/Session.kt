package com.ichi.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import kotlin.random.Random

const val PROTOCOL_VERSION = 4
const val DEFAULT_PORT = 47_474

@Serializable
data class LobbyPlayer(val id: Int, val name: String, val isBot: Boolean, val connected: Boolean = true)

enum class Link { CONNECTING, ONLINE, LOST }

data class SessionState(
  val you: Int,
  val isHost: Boolean,
  val lobby: List<LobbyPlayer>,
  val config: GameConfig,
  /** Null while in the lobby. */
  val view: GameView? = null,
  val link: Link = Link.ONLINE,
  /** Why the session ended, once it has. */
  val ended: String? = null,
)

interface Session {
  val state: StateFlow<SessionState>
  /** Short refusals such as "Too late". */
  val problems: SharedFlow<String>
  fun act(action: Action)
  fun close()
}

@Serializable
internal sealed interface ClientMsg {
  @Serializable @SerialName("hello") data class Hello(val version: Int, val name: String, val token: String) : ClientMsg
  @Serializable @SerialName("act") data class Act(val phaseId: Int, val action: Action) : ClientMsg
  @Serializable @SerialName("ping") data object Ping : ClientMsg
  @Serializable @SerialName("bye") data object Bye : ClientMsg
}

@Serializable
internal sealed interface ServerMsg {
  @Serializable @SerialName("lobby") data class Lobby(val you: Int, val players: List<LobbyPlayer>, val config: GameConfig) : ServerMsg
  @Serializable @SerialName("game") data class Game(val view: GameView) : ServerMsg
  @Serializable @SerialName("problem") data class Problem(val text: String) : ServerMsg
  @Serializable @SerialName("ping") data object Ping : ServerMsg
  @Serializable @SerialName("closed") data class Closed(val reason: String) : ServerMsg
}

// "type" is a field of several messages, so it can't be the discriminator.
private val wire = Json { ignoreUnknownKeys = true; classDiscriminator = "_t" }
private const val PING_MS = 3_000L
private const val SILENCE_MS = 10_000
private const val MAX_FROM_CLIENT = 16 * 1024
private const val MAX_FROM_HOST = 512 * 1024

private fun events() = MutableSharedFlow<String>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

/** Reads one newline-terminated message, refusing oversized ones. Null at end of stream. */
private fun InputStream.readMessage(limit: Int): String? {
  val buf = java.io.ByteArrayOutputStream()
  while (true) {
    val b = read()
    if (b < 0) return null
    if (b == '\n'.code) return buf.toString(Charsets.UTF_8.name())
    if (buf.size() >= limit) throw IOException("Message too long")
    buf.write(b)
  }
}

private fun Socket.write(line: String) = synchronized(this) { getOutputStream().run { write((line + "\n").toByteArray()); flush() } }
private fun Socket.shut() = try { close() } catch (_: IOException) {}

fun cleanName(raw: String) = raw.filter { !it.isISOControl() }.trim().take(14).ifEmpty { "Player" }

/** The authoritative side: solo play against bots, plus anyone who joins once [listen] is called. */
class HostSession(
  private val scope: CoroutineScope,
  name: String,
  config: GameConfig,
  private val rng: Random = Random.Default,
  private val botSpeed: Double = 1.0,
) : Session {
  private inner class Peer(val socket: Socket) {
    var seat = -1
    val outbox = Channel<ServerMsg>(64, BufferOverflow.DROP_OLDEST)
    fun send(msg: ServerMsg) { outbox.trySend(msg) }
  }

  private val lock = Any()
  private val seats = mutableListOf(LobbyPlayer(0, cleanName(name), false))
  private val tokens = mutableMapOf<String, Int>()
  private val peers = mutableMapOf<Int, Peer>()
  private var nextId = 1
  private var game: GameHost? = null
  private var server: ServerSocket? = null
  private val sockets = mutableSetOf<Socket>()
  private var closed = false

  override val state = MutableStateFlow(SessionState(0, true, seats.toList(), config.sanitized()))
  override val problems = events()

  // ---- Lobby ----

  fun setConfig(config: GameConfig) = change { if (game == null) state.value = state.value.copy(config = config.sanitized()) }

  fun addBot() = change {
    if (game != null || seats.size >= GameEngine.MAX_PLAYERS) return@change
    val free = BOT_NAMES.filter { n -> seats.none { it.name == n } }
    seats += LobbyPlayer(nextId++, free.random(rng), true)
  }

  fun remove(id: Int) = change {
    if (game != null || id == 0) return@change
    seats.removeAll { it.id == id }
    tokens.values.remove(id)
    peers.remove(id)?.send(ServerMsg.Closed("The host removed you"))
  }

  fun startGame() {
    synchronized(lock) {
      if (closed || seats.size < 2 || game?.isOver == false) return
      game?.close()
      val host = GameHost(scope, state.value.config, seats.map { Seat(it.id, it.name, it.isBot || !it.connected) }, rng, botSpeed = botSpeed) { publish() }
      game = host
      host.start()
    }
    publish()
  }

  /** Ends the current game and drops players who are gone. */
  fun backToLobby() = change {
    game?.close()
    game = null
    seats.filter { !it.connected }.forEach { gone -> seats.remove(gone); tokens.values.remove(gone.id) }
  }

  private fun change(block: () -> Unit) {
    synchronized(lock) { if (!closed) block() }
    publish()
  }

  private fun publish() = synchronized(lock) {
    if (closed) return@synchronized
    state.value = state.value.copy(lobby = seats.toList(), view = game?.view(0))
    peers.values.forEach(::sendState)
  }

  private fun sendState(p: Peer) {
    val g = game
    if (g == null) p.send(ServerMsg.Lobby(p.seat, seats.toList(), state.value.config)) else p.send(ServerMsg.Game(g.view(p.seat)))
  }

  override fun act(action: Action) {
    val s = state.value.view ?: return
    game?.submit(0, action, s.phaseId)?.let(problems::tryEmit)
  }

  // ---- Network ----

  /** Opens the table to the local network and returns the port. Call off the main thread. */
  @Throws(IOException::class)
  fun listen(preferredPort: Int = DEFAULT_PORT): Int {
    fun open(port: Int) = ServerSocket().apply {
      reuseAddress = true
      try { bind(InetSocketAddress(port)) } catch (e: IOException) { close(); throw e }
    }
    val s = try { open(preferredPort) } catch (e: IOException) { if (preferredPort == 0) throw e else open(0) }
    synchronized(lock) {
      if (closed) { s.close(); throw IOException("Session closed") }
      server = s
    }
    scope.launch(Dispatchers.IO) {
      while (isActive) {
        val socket = try { s.accept() } catch (_: IOException) { break }
        val ok = synchronized(lock) { !closed && sockets.size < 24 && sockets.add(socket) }
        if (ok) launch { serve(Peer(socket)) } else socket.shut()
      }
    }
    return s.localPort
  }

  private suspend fun serve(peer: Peer) {
    val socket = peer.socket
    var writer: Job? = null
    try {
      socket.tcpNoDelay = true
      socket.soTimeout = SILENCE_MS
      val input = BufferedInputStream(socket.getInputStream())
      val hello = wire.decodeFromString<ClientMsg>(input.readMessage(MAX_FROM_CLIENT) ?: return) as? ClientMsg.Hello ?: return
      val refusal = if (hello.version != PROTOCOL_VERSION) "This host runs a different version of Ichi" else admit(peer, hello)
      if (refusal != null) {
        socket.write(wire.encodeToString<ServerMsg>(ServerMsg.Closed(refusal)))
        return
      }
      writer = scope.launch(Dispatchers.IO) {
        try {
          for (msg in peer.outbox) {
            socket.write(wire.encodeToString<ServerMsg>(msg))
            if (msg is ServerMsg.Closed) break
          }
        } catch (_: IOException) {
        } finally { socket.shut() }
      }
      val pinger = scope.launch { while (isActive) { delay(PING_MS); peer.send(ServerMsg.Ping) } }
      try {
        while (true) {
          when (val msg = wire.decodeFromString<ClientMsg>(input.readMessage(MAX_FROM_CLIENT) ?: break)) {
            is ClientMsg.Act -> game?.submit(peer.seat, msg.action, msg.phaseId)?.let { peer.send(ServerMsg.Problem(it)) }
            ClientMsg.Bye -> { leave(peer, forGood = true); break }
            ClientMsg.Ping, is ClientMsg.Hello -> {}
          }
        }
      } finally { pinger.cancel() }
    } catch (_: IOException) {
    } catch (_: IllegalArgumentException) { // malformed message
    } finally {
      leave(peer, forGood = false)
      // A last Closed message may still be queued; the writer closes the socket after sending it.
      peer.outbox.close()
      if (writer == null) socket.shut()
      synchronized(lock) { sockets -= socket }
    }
  }

  private fun admit(peer: Peer, hello: ClientMsg.Hello): String? {
    val returning: Int?
    synchronized(lock) {
      if (closed) return "The host closed the table"
      returning = tokens[hello.token]
      if (returning != null) {
        peers.remove(returning)?.socket?.shut()
        val i = seats.indexOfFirst { it.id == returning }
        seats[i] = seats[i].copy(connected = true)
        peer.seat = returning
      } else {
        if (game != null) return "A game is already running"
        if (seats.size >= GameEngine.MAX_PLAYERS) return "The table is full"
        val base = cleanName(hello.name)
        val name = generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base $it" }.first { n -> seats.none { it.name == n } }
        peer.seat = nextId++
        seats += LobbyPlayer(peer.seat, name, false)
        tokens[hello.token] = peer.seat
      }
      peers[peer.seat] = peer
      peer.send(ServerMsg.Lobby(peer.seat, seats.toList(), state.value.config))
    }
    if (returning != null) game?.setBot(returning, false)
    publish()
    return null
  }

  private fun leave(peer: Peer, forGood: Boolean) {
    val running: GameHost?
    synchronized(lock) {
      if (closed || peers[peer.seat] !== peer) return
      peers.remove(peer.seat)
      running = game
      val i = seats.indexOfFirst { it.id == peer.seat }
      if (running == null) { seats.removeAt(i); tokens.values.remove(peer.seat) }
      else {
        seats[i] = seats[i].copy(connected = false)
        if (forGood) tokens.values.remove(peer.seat)
      }
    }
    running?.setBot(peer.seat, true)
    publish()
  }

  override fun close() {
    synchronized(lock) {
      if (closed) return
      closed = true
      game?.close()
      peers.values.forEach { it.send(ServerMsg.Closed("The host closed the table")); it.outbox.close() }
      peers.clear()
      server?.let { try { it.close() } catch (_: IOException) {} }
    }
  }

  companion object {
    val BOT_NAMES = listOf("Kuma", "Tanuki", "Kitsune", "Neko", "Usagi", "Tora", "Hebi", "Saru", "Panda", "Kappa")
  }
}

/** A player at someone else's table. Reconnects by itself when the link drops. */
class ClientSession(
  private val scope: CoroutineScope,
  /** Every address the host is known by; the first that answers is used. */
  private val hosts: List<String>,
  private val port: Int,
  private val name: String,
) : Session {
  private val token = UUID.randomUUID().toString()
  private val outbox = Channel<ClientMsg>(32, BufferOverflow.DROP_OLDEST)
  @Volatile private var socket: Socket? = null
  @Volatile private var closed = false

  override val state = MutableStateFlow(SessionState(-1, false, emptyList(), GameConfig(), link = Link.CONNECTING))
  override val problems = events()

  private val job = scope.launch(Dispatchers.IO) { run() }

  private suspend fun run() {
    var failures = 0
    while (!closed && state.value.ended == null) {
      val connected = try { connect() } catch (_: IOException) { false } catch (_: IllegalArgumentException) { false } catch (_: SecurityException) { false }
      if (closed || state.value.ended != null) return
      failures = if (connected) 1 else failures + 1
      // Someone who never got in should hear about it soon; a dropped player gets longer.
      if (failures > if (state.value.you < 0) 2 else 15) {
        end(if (state.value.you < 0) "Couldn't reach the table. Check that both phones are on the same Wi-Fi and that the host is still at the table." else "Lost the connection to the host")
        return
      }
      state.value = state.value.copy(link = if (state.value.you < 0) Link.CONNECTING else Link.LOST)
      delay(1_500)
    }
  }

  /** Returns true if the host let us in before the link dropped. */
  private fun connect(): Boolean {
    var admitted = false
    dial().use { s ->
      socket = s
      if (closed) return false
      s.tcpNoDelay = true
      s.soTimeout = SILENCE_MS
      s.write(wire.encodeToString<ClientMsg>(ClientMsg.Hello(PROTOCOL_VERSION, name, token)))
      while (outbox.tryReceive().isSuccess) { /* taps from before the drop are stale */ }
      val writer = scope.launch(Dispatchers.IO) {
        try { for (msg in outbox) s.write(wire.encodeToString<ClientMsg>(msg)) } catch (_: IOException) { s.shut() }
      }
      val pinger = scope.launch { while (isActive) { delay(PING_MS); outbox.trySend(ClientMsg.Ping) } }
      try {
        val input = BufferedInputStream(s.getInputStream())
        while (!closed) {
          when (val msg = wire.decodeFromString<ServerMsg>(input.readMessage(MAX_FROM_HOST) ?: break)) {
            is ServerMsg.Lobby -> {
              admitted = true
              state.value = state.value.copy(you = msg.you, lobby = msg.players, config = msg.config, view = null, link = Link.ONLINE)
            }
            is ServerMsg.Game -> state.value = state.value.copy(view = msg.view, link = Link.ONLINE)
            is ServerMsg.Problem -> problems.tryEmit(msg.text)
            is ServerMsg.Closed -> { end(msg.reason); break }
            ServerMsg.Ping -> {}
          }
        }
      } catch (e: IOException) { if (!admitted) throw e
      } finally { writer.cancel(); pinger.cancel() }
    }
    return admitted
  }

  private fun dial(): Socket {
    var failure: IOException? = null
    for (host in hosts) {
      val s = Socket()
      try { s.connect(InetSocketAddress(host, port), 4_000); return s } catch (e: IOException) { s.shut(); failure = e }
      if (closed) break
    }
    throw failure ?: IOException("No address")
  }

  private fun end(reason: String) { state.value = state.value.copy(ended = reason) }

  override fun act(action: Action) {
    outbox.trySend(ClientMsg.Act(state.value.view?.phaseId ?: return, action))
  }

  override fun close() {
    if (closed) return
    closed = true
    // The seat can go to a bot for good. The host also copes if this never arrives.
    scope.launch(Dispatchers.IO) {
      try { socket?.takeIf { it.isConnected }?.write(wire.encodeToString<ClientMsg>(ClientMsg.Bye)) } catch (_: IOException) {}
      socket?.shut()
      job.cancel()
    }
  }
}
