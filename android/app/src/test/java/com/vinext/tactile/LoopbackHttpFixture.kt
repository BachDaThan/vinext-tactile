package com.vinext.tactile

import com.vinext.tactile.gate.IpEndpoint
import com.vinext.tactile.gate.IpFallback
import com.vinext.tactile.gate.IpResponses
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Real HTTP/1.1 over loopback sockets, using only Java APIs also exposed by Android.
 * Android Gradle's unit-test compiler does not expose the JDK-specific jdk.httpserver
 * module. No simulated HttpURLConnection or additional server dependency is used.
 */
internal class LoopbackHttpFixture : AutoCloseable {
    val hits = ConcurrentLinkedQueue<String>()
    private val handlers = ConcurrentHashMap<String, (Exchange) -> Unit>()
    private val failures = ConcurrentLinkedQueue<Throwable>()
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val workers = Executors.newFixedThreadPool(3) { action ->
        Thread(action, "ip-http-fixture-worker").apply { isDaemon = true }
    }
    private val listener = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    private val acceptor = Thread({
        while (!listener.isClosed) {
            val socket = try { listener.accept() } catch (error: IOException) {
                if (!listener.isClosed) failures.add(error)
                break
            }
            sockets.add(socket)
            try {
                workers.execute {
                    try {
                        socket.use {
                            socket.soTimeout = 2_000
                            val input = socket.getInputStream()
                            fun line(): String {
                                val text = StringBuilder()
                                while (text.length < 8_192) {
                                    val byte = input.read()
                                    if (byte < 0) throw IOException("Incomplete HTTP request")
                                    if (byte == 10) return text.toString().removeSuffix("\r")
                                    text.append(byte.toChar())
                                }
                                throw IOException("HTTP request line too long")
                            }
                            val request = line().split(' ')
                            require(request.size == 3 && request[0] == "GET") { "Expected a real HTTP GET" }
                            var headerBytes = 0
                            while (true) {
                                val header = line()
                                if (header.isEmpty()) break
                                headerBytes += header.length
                                require(headerBytes <= 16_384) { "HTTP headers too large" }
                            }
                            val path = URI(request[1]).path
                            hits.add(path)
                            val exchange = Exchange(socket)
                            val handler = handlers[path]
                            if (handler == null) exchange.reply(404) else handler(exchange)
                        }
                    } catch (_: IOException) {
                        // Cancellation/oversize tests deliberately close the client's socket.
                    } catch (error: Exception) {
                        if (!listener.isClosed) failures.add(error)
                    } finally {
                        sockets.remove(socket)
                    }
                }
            } catch (error: RuntimeException) {
                sockets.remove(socket)
                socket.close()
                if (!listener.isClosed) failures.add(error)
            }
        }
    }, "ip-http-fixture-accept").apply { isDaemon = true; start() }

    fun endpoint(path: String, format: IpResponses.Format = IpResponses.Format.CUSTOM) =
        IpEndpoint("http://127.0.0.1:${listener.localPort}$path", format, "fixture $path")

    fun handle(path: String, handler: (Exchange) -> Unit) { handlers[path] = handler }

    fun reply(path: String, status: Int, body: String, chunked: Boolean = false) = handle(path) { exchange ->
        exchange.reply(status, body.toByteArray(Charsets.UTF_8), chunked)
    }

    fun client(vararg paths: String) = IpFallback(paths.map { endpoint(it) }, { it.openConnection() as HttpURLConnection })

    override fun close() {
        listener.close()
        acceptor.join(1_000L)
        sockets.forEach { runCatching { it.close() } }
        workers.shutdownNow()
        check(!acceptor.isAlive && workers.awaitTermination(1, TimeUnit.SECONDS)) { "HTTP fixture threads did not stop" }
        check(failures.isEmpty()) { "Unexpected HTTP fixture failure: ${failures.firstOrNull()}" }
    }

    class Exchange(private val socket: Socket) {
        fun reply(status: Int, body: ByteArray = ByteArray(0), chunked: Boolean = false, headers: Map<String, String> = emptyMap()) {
            val reason = when (status) {
                200 -> "OK"; 302 -> "Found"; 404 -> "Not Found"; 429 -> "Too Many Requests"; 500 -> "Internal Server Error"
                else -> throw IllegalArgumentException("Unexpected fixture HTTP status")
            }
            val output = socket.getOutputStream()
            val framing = if (chunked) "Transfer-Encoding: chunked" else "Content-Length: ${body.size}"
            val head = buildString {
                append("HTTP/1.1 $status $reason\r\nConnection: close\r\n$framing\r\n")
                headers.forEach { (name, value) ->
                    require(name.none { it == '\r' || it == '\n' } && value.none { it == '\r' || it == '\n' })
                    append("$name: $value\r\n")
                }
                append("\r\n")
            }
            output.write(head.toByteArray(Charsets.ISO_8859_1))
            if (chunked) {
                var offset = 0
                while (offset < body.size) {
                    val count = minOf(1_024, body.size - offset)
                    output.write("${count.toString(16)}\r\n".toByteArray(Charsets.US_ASCII))
                    output.write(body, offset, count)
                    output.write("\r\n".toByteArray(Charsets.US_ASCII))
                    offset += count
                }
                output.write("0\r\n\r\n".toByteArray(Charsets.US_ASCII))
            } else output.write(body)
            output.flush()
        }
    }
}
