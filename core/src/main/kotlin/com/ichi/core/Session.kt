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
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

const val PROTOCOL_VERSION = 7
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
  /** The last game, once it is over. */
  val recording: StateFlow<Recording?>
  fun act(action: Action)
  fun close()
}

@Serializable
internal sealed interface ClientMsg {
  @Serializable @SerialName("hello") data class Hello(val version: Int, val name: String, val token: String) : ClientMsg
  @Serializable @SerialName("act") data class Act(val phaseId: Int, val action: Action) : ClientMsg
  @Serializable @SerialName("ping") data object Ping : ClientMsg
  @Serializable @SerialName("bye") data object Bye : ClientMsg
  /** A [line] from a phone that is connected through this one. Null once it is gone. */
  @Serializable @SerialName("up") data class Up(val via: Int, val line: String?) : ClientMsg
}

@Serializable
internal sealed interface ServerMsg {
  @Serializable @SerialName("lobby") data class Lobby(val you: Int, val players: List<LobbyPlayer>, val config: GameConfig) : ServerMsg
  @Serializable @SerialName("game") data class Game(val view: GameView) : ServerMsg
  @Serializable @SerialName("problem") data class Problem(val text: String) : ServerMsg
  @Serializable @SerialName("ping") data object Ping : ServerMsg
  @Serializable @SerialName("down") data class Down(val via: Int, val line: String?) : ServerMsg
  /** The finished game, compressed. */
  @Serializable @SerialName("replay") data class Replay(val data: String) : ServerMsg
  @Serializable @SerialName("closed") data class Closed(val reason: String) : ServerMsg
}

// "type" is a field of several messages, so it can't be the discriminator.
private val wire = Json { ignoreUnknownKeys = true; classDiscriminator = "_t" }
private const val PING_MS = 3_000L
private const val SILENCE_MS = 10_000L
/** The first message, from someone who has no seat yet. */
private const val MAX_HELLO = 16 * 1024
private const val MAX_FROM_CLIENT = 128 * 1024
private const val MAX_FROM_HOST = 8 * 1024 * 1024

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

private fun Connection.write(line: String) = synchronized(this) { output.run { write((line + "\n").toByteArray()); flush() } }
private fun Connection.shut() = try { close() } catch (_: IOException) {}

/** Sends pings, and closes a connection that has gone quiet. */
private fun CoroutineScope.keepAlive(c: Connection, heard: () -> Long, ping: () -> Unit) = launch {
  while (isActive) {
    delay(PING_MS)
    if (System.nanoTime() / 1_000_000 - heard() > SILENCE_MS) { c.shut(); break }
    ping()
  }
}
private fun nowMs() = System.nanoTime() / 1_000_000

fun cleanName(raw: String) = raw.filter { !it.isISOControl() }.trim().take(14).ifEmpty { "Player" }

/** The authoritative side: solo play against bots, plus anyone who joins once [listen] is called. */
class HostSession(
  private val scope: CoroutineScope,
  name: String,
  config: GameConfig,
  private val rng: Random = Random.Default,
  private val botSpeed: Double = 1.0,
) : Session {
  private inner class Peer(val link: Connection) {
    var seat = -1
    @Volatile var heard = nowMs()
    /** Phones that are connected through this one. */
    val tunnels = ConcurrentHashMap<Int, Tunnel>()
    val outbox = Channel<ServerMsg>(256, BufferOverflow.DROP_OLDEST)
    fun send(msg: ServerMsg) { outbox.trySend(msg) }
  }

  private val lock = Any()
  private val seats = mutableListOf(LobbyPlayer(0, cleanName(name), false))
  private val tokens = mutableMapOf<String, Int>()
  private val peers = mutableMapOf<Int, Peer>()
  private var nextId = 1
  private var game: GameHost? = null
  private var server: ServerSocket? = null
  private val links = mutableSetOf<Connection>()
  private var closed = false

  override val state = MutableStateFlow(SessionState(0, true, seats.toList(), config.sanitized()))
  override val problems = events()
  override val recording = MutableStateFlow<Recording?>(null)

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
      if (closed || seats.size < 2 || game?.let { !it.isOver && it.peopleIn } == true) return
      game?.close()
      val host = GameHost(scope, state.value.config, seats.map { Seat(it.id, it.name, it.isBot || !it.connected) }, rng, botSpeed = botSpeed) { publish() }
      game = host
      recording.value = null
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
    val g = game
    if (g != null && g.isOver && recording.value == null) {
      val r = g.recording(0)
      recording.value = r
      scope.launch(Dispatchers.IO) {
        // Peers differ only in the seat they watch from.
        val sent = synchronized(lock) { peers.values.toList() }
        sent.forEach { p -> p.send(ServerMsg.Replay(Base64.getEncoder().encodeToString(r.copy(seat = p.seat).encode()))) }
      }
    }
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
        try { accept(SocketConnection(socket)) } catch (_: IOException) {}
      }
    }
    return s.localPort
  }

  /** Lets the phone at the other end of [link] ask for a seat, however it is connected. */
  fun accept(link: Connection) {
    val ok = synchronized(lock) { !closed && links.size < 24 && links.add(link) }
    if (ok) scope.launch(Dispatchers.IO) { serve(Peer(link)) } else link.shut()
  }

  /** The game that is running or was just left, if there is enough of it to keep. */
  fun unfinished(): Recording? = synchronized(lock) { game?.takeIf { !it.isOver }?.recording(0) }?.takeIf { it.turns >= 5 }

  private suspend fun serve(peer: Peer) {
    val link = peer.link
    val alive = scope.keepAlive(link, { peer.heard }) { if (peer.seat >= 0) peer.send(ServerMsg.Ping) }
    var writer: Job? = null
    try {
      val input = BufferedInputStream(link.input)
      val hello = wire.decodeFromString<ClientMsg>(input.readMessage(MAX_HELLO) ?: return) as? ClientMsg.Hello ?: return
      val refusal = if (hello.version != PROTOCOL_VERSION) "This host runs a different version of Ichi" else admit(peer, hello)
      if (refusal != null) {
        link.write(wire.encodeToString<ServerMsg>(ServerMsg.Closed(refusal)))
        return
      }
      writer = scope.launch(Dispatchers.IO) {
        try {
          for (msg in peer.outbox) {
            link.write(wire.encodeToString<ServerMsg>(msg))
            if (msg is ServerMsg.Closed) break
          }
        } catch (_: IOException) {
        } finally { link.shut() }
      }
      while (true) {
          val line = input.readMessage(MAX_FROM_CLIENT) ?: break
          peer.heard = nowMs()
          when (val msg = wire.decodeFromString<ClientMsg>(line)) {
            is ClientMsg.Act -> game?.submit(peer.seat, msg.action, msg.phaseId)?.let { peer.send(ServerMsg.Problem(it)) }
            ClientMsg.Bye -> { leave(peer, forGood = true); break }
            is ClientMsg.Up -> {
              val known = peer.tunnels[msg.via]
              if (msg.line == null) peer.tunnels.remove(msg.via)?.feed(null)
              else if (known != null) known.feed(msg.line)
              else if (peer.tunnels.size < GameEngine.MAX_PLAYERS) Tunnel { peer.send(ServerMsg.Down(msg.via, it)); if (it == null) peer.tunnels.remove(msg.via) }.let {
                peer.tunnels[msg.via] = it
                accept(it)
                it.feed(msg.line)
              }
            }
            ClientMsg.Ping, is ClientMsg.Hello -> {}
          }
      }
    } catch (_: IOException) {
    } catch (_: IllegalArgumentException) { // malformed message
    } finally {
      alive.cancel()
      peer.tunnels.values.forEach { it.feed(null) }
      leave(peer, forGood = false)
      // A last Closed message may still be queued; the writer closes the socket after sending it.
      peer.outbox.close()
      if (writer == null) link.shut()
      synchronized(lock) { links -= link }
    }
  }

  private fun admit(peer: Peer, hello: ClientMsg.Hello): String? {
    val returning: Int?
    synchronized(lock) {
      if (closed) return "The host closed the table"
      returning = tokens[hello.token]
      if (returning != null) {
        peers.remove(returning)?.link?.shut()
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
  private val name: String,
  private val unreachable: String,
  /** Opens a new connection to the table, or throws IOException. */
  private val dial: () -> Connection,
) : Session {
  /** [hosts] is every address the host is known by; the first that answers is used. */
  constructor(scope: CoroutineScope, hosts: List<String>, port: Int, name: String) :
    this(scope, name, "Couldn't reach the table. Check that both phones are on the same Wi-Fi and that the host is still at the table.", { dialTcp(hosts, port) })

  private val token = UUID.randomUUID().toString()
  private val outbox = Channel<ClientMsg>(256, BufferOverflow.DROP_OLDEST)
  @Volatile private var link: Connection? = null
  /** Phones that reach the host through this one. */
  private val children = ConcurrentHashMap<Int, Pair<Connection, Channel<String>>>()
  private val nextChild = java.util.concurrent.atomic.AtomicInteger()
  @Volatile private var closed = false

  override val state = MutableStateFlow(SessionState(-1, false, emptyList(), GameConfig(), link = Link.CONNECTING))
  override val problems = events()
  override val recording = MutableStateFlow<Recording?>(null)

  private val job = scope.launch(Dispatchers.IO) { run() }

  private suspend fun run() {
    var failures = 0
    while (!closed && state.value.ended == null) {
      val connected = try { connect() } catch (_: IOException) { false } catch (_: IllegalArgumentException) { false } catch (_: SecurityException) { false }
      if (closed || state.value.ended != null) return
      failures = if (connected) 1 else failures + 1
      // Someone who never got in should hear about it soon; a dropped player gets longer.
      if (failures > if (state.value.you < 0) 2 else 15) {
        end(if (state.value.you < 0) unreachable else "Lost the connection to the host")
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
      link = s
      if (closed) return false
      var heard = nowMs()
      s.write(wire.encodeToString<ClientMsg>(ClientMsg.Hello(PROTOCOL_VERSION, name, token)))
      while (outbox.tryReceive().isSuccess) { /* taps from before the drop are stale */ }
      val writer = scope.launch(Dispatchers.IO) {
        try { for (msg in outbox) s.write(wire.encodeToString<ClientMsg>(msg)) } catch (_: IOException) { s.shut() }
      }
      val pinger = scope.keepAlive(s, { heard }) { outbox.trySend(ClientMsg.Ping) }
      try {
        val input = BufferedInputStream(s.input)
        while (!closed) {
          val line = input.readMessage(MAX_FROM_HOST) ?: break
          heard = nowMs()
          when (val msg = wire.decodeFromString<ServerMsg>(line)) {
            is ServerMsg.Lobby -> {
              admitted = true
              state.value = state.value.copy(you = msg.you, lobby = msg.players, config = msg.config, view = null, link = Link.ONLINE)
            }
            is ServerMsg.Game -> {
              if (msg.view.phase !is Phase.Over) recording.value = null
              state.value = state.value.copy(view = msg.view, link = Link.ONLINE)
            }
            is ServerMsg.Down -> children[msg.via]?.let { (c, out) -> if (msg.line == null) c.shut() else out.trySend(msg.line) }
            is ServerMsg.Replay -> recording.value = try { Recording.decode(Base64.getDecoder().decode(msg.data)) } catch (_: IOException) { null }
            is ServerMsg.Problem -> problems.tryEmit(msg.text)
            is ServerMsg.Closed -> { end(msg.reason); break }
            ServerMsg.Ping -> {}
          }
        }
      } catch (e: IOException) { if (!admitted) throw e
      } finally {
        writer.cancel(); pinger.cancel()
        // They look for another way in by themselves.
        children.values.forEach { it.first.shut() }
      }
    }
    return admitted
  }

  /** Passes everything between the phone at the other end of [child] and the host. */
  fun relay(child: Connection) {
    if (closed || state.value.link != Link.ONLINE || children.size >= GameEngine.MAX_PLAYERS) return child.shut()
    val via = nextChild.incrementAndGet()
    val out = Channel<String>(256, BufferOverflow.DROP_OLDEST)
    children[via] = child to out
    scope.launch(Dispatchers.IO) { try { for (line in out) child.write(line) } catch (_: IOException) { child.shut() } }
    scope.launch(Dispatchers.IO) {
      try {
        val input = BufferedInputStream(child.input)
        while (true) outbox.trySend(ClientMsg.Up(via, input.readMessage(MAX_FROM_CLIENT) ?: break))
      } catch (_: IOException) {
      } finally {
        children.remove(via)
        out.close()
        child.shut()
        outbox.trySend(ClientMsg.Up(via, null))
      }
    }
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
      try { link?.write(wire.encodeToString<ClientMsg>(ClientMsg.Bye)) } catch (_: IOException) {}
      link?.shut()
      job.cancel()
    }
  }
}

private fun dialTcp(hosts: List<String>, port: Int): Connection {
  var failure: IOException? = null
  for (host in hosts) {
    val s = Socket()
    try { s.connect(InetSocketAddress(host, port), 4_000); return SocketConnection(s) } catch (e: IOException) { try { s.close() } catch (_: IOException) {}; failure = e }
  }
  throw failure ?: IOException("No address")
}
