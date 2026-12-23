package dev.typemore.ime

import org.json.JSONObject
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** A tiny streaming chat server on localhost. Replies "<text>" wrapped in 【】, in small pieces. */
class FakeLlm(private val status: Int = 200, private val stop: String? = null, private val delayMs: Long = 0, private val models: List<String> = listOf("m-1", "m-2"), private val message: String = "bad key", private val refuse: (JSONObject) -> Boolean = { false }) : AutoCloseable {
    class Req(val path: String, val headers: Map<String, String>, val body: JSONObject)
    private val ss = ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1")); val url = "http://127.0.0.1:${ss.localPort}"; val seen = CopyOnWriteArrayList<Req>(); val listed = CopyOnWriteArrayList<Req>()
    /** Runs [f] with every plain-http request of this process, whatever its host, answered by this server. */
    fun <T> everywhere(f: () -> T): T { System.setProperty("http.proxyHost", "127.0.0.1"); System.setProperty("http.proxyPort", "${ss.localPort}"); try { return f() } finally { System.clearProperty("http.proxyHost"); System.clearProperty("http.proxyPort") } }
    init { thread(isDaemon = true) { while (!ss.isClosed) { val s = try { ss.accept() } catch (_: Exception) { break }; thread(isDaemon = true) { try { s.use { serve(it) } } catch (_: Exception) {} } } } }
    private fun serve(s: java.net.Socket) {
        val i = s.getInputStream().buffered(); fun line(): String { val b = java.io.ByteArrayOutputStream(); while (true) { val c = i.read(); if (c < 0 || c == 10) break; if (c != 13) b.write(c) }; return b.toString("UTF-8") }
        val path = line().split(' ')[1]; val h = HashMap<String, String>(); while (true) { val l = line(); if (l.isEmpty()) break; h[l.substringBefore(':').lowercase()] = l.substringAfter(':').trim() }
        val n = h["content-length"]?.toInt() ?: 0; val b = ByteArray(n); var p = 0; while (p < n) { val r = i.read(b, p, n - p); if (r < 0) break; p += r }; val o = s.getOutputStream(); fun put(t: String) { o.write(t.toByteArray()); o.flush() }
        if (path.endsWith("/models")) { listed += Req(path, h, JSONObject()); val ok = h["authorization"] != "Bearer wrong-key"; val t = if (ok) """{"data":[${models.joinToString(",") { "{\"id\":\"$it\"}" }}]}""" else """{"error":{"message":"no"}}"""; put("HTTP/1.1 ${if (ok) "200 OK" else "401 X"}\r\nContent-Type: application/json\r\nContent-Length: ${t.length}\r\nConnection: close\r\n\r\n$t"); return }
        val body = JSONObject(String(b)); seen += Req(path, h, body)
        val status = if (refuse(body)) 400 else status
        if (status != 200) { val t = """{"error":{"message":"$message"}}"""; put("HTTP/1.1 $status X\r\nContent-Type: application/json\r\nContent-Length: ${t.length}\r\nConnection: close\r\n\r\n$t"); return }
        val m = body.getJSONArray("messages"); val u = m.getJSONObject(m.length() - 1).getString("content").substringAfter("<text>\n").substringBefore("\n</text>"); put("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n")
        for (c in "【$u】".chunked(2)) { if (delayMs > 0) Thread.sleep(delayMs); put(if (path.endsWith("/messages")) "event: content_block_delta\ndata: ${JSONObject().put("type", "content_block_delta").put("delta", JSONObject().put("type", "text_delta").put("text", c))}\n\n" else "data: ${JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("delta", JSONObject().put("content", c))))}\n\n") }
        put(if (path.endsWith("/messages")) "data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"${stop ?: "end_turn"}\"}}\n\ndata: {\"type\":\"message_stop\"}\n\n" else "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"${stop ?: "stop"}\"}]}\n\ndata: [DONE]\n\n")
    }
    override fun close() = ss.close()
}
