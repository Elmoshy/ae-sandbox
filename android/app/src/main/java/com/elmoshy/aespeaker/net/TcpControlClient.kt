package com.elmoshy.aespeaker.net

import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class TcpControlClient(
    private val host: String,
    private val port: Int,
    private val onMessage: (JSONObject) -> Unit,
    private val onConnected: () -> Unit,
    private val onDisconnected: (String) -> Unit,
) {
    private val running = AtomicBoolean(false)
    private val outQueue = LinkedBlockingQueue<String>(256)
    @Volatile private var socket: Socket? = null
    private var readerThread: Thread? = null
    private var writerThread: Thread? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        readerThread = thread(name = "ae-tcp-rx", isDaemon = true) {
            try {
                val s = Socket()
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(host, port), 2500)
                socket = s
                if (!running.get()) {
                    s.close()
                    return@thread
                }
                startWriter(s)
                onConnected()
                val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                while (running.get()) {
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (trimmed.isEmpty()) continue
                    try {
                        onMessage(JSONObject(trimmed))
                    } catch (_: Throwable) {
                    }
                }
                if (running.get()) onDisconnected("Connection closed")
            } catch (t: Throwable) {
                if (running.get()) onDisconnected(t.message ?: "Connect failed")
            } finally {
                stop()
            }
        }
    }

    private fun startWriter(s: Socket) {
        writerThread = thread(name = "ae-tcp-tx", isDaemon = true) {
            try {
                val writer = BufferedWriter(OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8))
                while (running.get()) {
                    val line = outQueue.take()
                    writer.write(line)
                    writer.newLine()
                    writer.flush()
                }
            } catch (_: Throwable) {
            }
        }
    }

    fun send(obj: JSONObject) {
        if (!running.get()) return
        outQueue.offer(obj.toString())
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        try {
            socket?.close()
        } catch (_: Throwable) {
        }
        socket = null
        writerThread?.interrupt()
        readerThread?.interrupt()
        outQueue.clear()
    }
}
