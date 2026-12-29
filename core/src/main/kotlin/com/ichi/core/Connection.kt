package com.ichi.core

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue

/** A two-way stream to another phone, over Wi-Fi, Bluetooth or a phone in between. [close] also ends a blocked read. */
interface Connection : Closeable {
  val input: InputStream
  val output: OutputStream
}

class SocketConnection(private val socket: Socket) : Connection {
  init { socket.tcpNoDelay = true }
  override val input: InputStream = socket.getInputStream()
  override val output: OutputStream = socket.getOutputStream()
  override fun close() = try { socket.close() } catch (_: IOException) {}
}

/** The far end of a relay: whole lines come in through [feed] and leave through [send]. Null means closed. */
internal class Tunnel(private val send: (String?) -> Unit) : Connection {
  private val lines = LinkedBlockingQueue<ByteArray>(256)
  @Volatile private var closed = false

  fun feed(line: String?) {
    if (line == null) end() else if (!lines.offer((line + "\n").toByteArray())) close()
  }

  override val input = object : InputStream() {
    private var now = ByteArray(0)
    private var at = 0
    override fun read(): Int {
      while (at >= now.size) { if (closed && lines.isEmpty()) return -1; now = lines.take(); at = 0; if (now.isEmpty()) return -1 }
      return now[at++].toInt() and 0xff
    }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
      if (len == 0) return 0
      val first = read()
      if (first < 0) return -1
      b[off] = first.toByte()
      val n = minOf(len - 1, now.size - at)
      now.copyInto(b, off + 1, at, at + n)
      at += n
      return n + 1
    }
  }

  override val output = object : OutputStream() {
    private val line = ByteArrayOutputStream()
    override fun write(b: Int) {
      if (closed) throw IOException("Closed")
      if (b == '\n'.code) { send(line.toString("UTF-8")); line.reset() } else line.write(b)
    }
  }

  private fun end() { closed = true; lines.clear(); lines.offer(ByteArray(0)) }

  override fun close() {
    if (closed) return
    end()
    send(null)
  }
}
