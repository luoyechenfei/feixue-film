package com.feixue.tv.search

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/**
 * 局域网扫码推送服务：手机访问 http://<电视IP>:<端口>/ 输入关键词后推送到电视。
 */
class QrPushServer(
    private val preferredPort: Int,
    private val pageTitle: String = "飞雪影视 · 扫码搜索",
    private val heading: String = "飞雪影视",
    private val hint: String = "输入片名、演员或导演，推送到电视搜索",
    private val placeholder: String = "例如：两京十五日",
    private val actionText: String = "推送到电视",
    private val resultHint: String = "电视端已开始搜索，请查看电视画面。",
    private val onLogin: ((String, String, String) -> Unit)? = null,
    private val onKeyword: (String) -> Unit,
) {
    private val loginPath = "/login/" + java.util.UUID.randomUUID()
    private val loginUsed = java.util.concurrent.atomic.AtomicBoolean()
    private var serverSocket: ServerSocket? = null
    private var thread: Thread? = null

    var port: Int = 0
        private set

    var accessUrl: String = ""
        private set

    fun start(): Boolean {
        if (serverSocket != null) return true
        val socket = runCatching {
            var bound: ServerSocket? = null
            for (offset in 0..5) {
                bound = runCatching { ServerSocket(preferredPort + offset) }.getOrNull()
                if (bound != null) break
            }
            bound
        }.getOrNull() ?: return false
        serverSocket = socket
        port = socket.localPort
        accessUrl = "http://${localIpAddress()}:$port" + if (onLogin == null) "/" else loginPath
        thread = Thread({ loop(socket) }, "qr-push-server").apply {
            isDaemon = true
            start()
        }
        return true
    }

    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        thread?.interrupt()
        thread = null
    }

    private fun loop(socket: ServerSocket) {
        while (!socket.isClosed) {
            try {
                socket.accept().use { handle(it) }
            } catch (error: Exception) {
                break
            }
        }
    }

    private fun handle(client: Socket) {
        client.soTimeout = 8000
        val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
        val requestLine = reader.readLine() ?: return
        val parts = requestLine.split(' ')
        val method = parts.getOrNull(0) ?: "GET"
        val target = parts.getOrNull(1) ?: "/"

        var contentLength = 0
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            if (line.startsWith("Content-Length:", true)) {
                contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
            }
        }

        val body = if (method.equals("POST", true) && contentLength in 1..8192) {
            val chars = CharArray(contentLength)
            var read = 0
            while (read < contentLength) {
                val result = reader.read(chars, read, contentLength - read)
                if (result <= 0) break
                read += result
            }
            String(chars, 0, read)
        } else {
            ""
        }

        val path = target.substringBefore('?')
        val query = if (target.contains('?')) target.substringAfter('?') else ""
        val params = parseParams(if (method.equals("POST", true)) "$query&$body" else query)
        val keyword = params["kw"] ?: params["keyword"] ?: params["wd"]

        val html = when {
            onLogin != null -> loginPage(path, method, parseParams(body))
            path == "/push" && !keyword.isNullOrBlank() -> {
                onKeyword(keyword)
                resultPage(keyword)
            }
            else -> formPage()
        }
        writeResponse(client, html)
    }

    private fun parseParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        return query.split('&').mapNotNull { pair ->
            val index = pair.indexOf('=')
            if (index <= 0) return@mapNotNull null
            val key = pair.substring(0, index)
            val value = URLDecoder.decode(pair.substring(index + 1), "UTF-8")
            key to value
        }.toMap()
    }

    private fun writeResponse(client: Socket, html: String) {
        val bytes = html.toByteArray(Charsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: text/html; charset=utf-8\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }
        runCatching {
            client.getOutputStream().apply {
                write(header.toByteArray(Charsets.US_ASCII))
                write(bytes)
                flush()
            }
        }
    }

    private fun loginPage(path: String, method: String, params: Map<String, String>): String {
        if (path != loginPath || loginUsed.get()) return "<meta charset=utf-8>二维码已失效"
        if (method == "POST") {
            val user = params["user"].orEmpty().trim()
            val password = params["password"].orEmpty()
            if (user.isNotEmpty() && password.isNotEmpty() && loginUsed.compareAndSet(false, true)) {
                onLogin?.invoke(user, password, params["verify"].orEmpty().trim())
                return "<meta charset=utf-8>已填入电视，请在电视上确认登录。"
            }
        }
        return """
            <!doctype html><html lang="zh-CN"><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <title>飞雪影视 · 扫码登录</title>
            <style>
            body{max-width:400px;margin:auto;padding:24px;background:#09111d;color:white;font:16px sans-serif}
            label{display:block;margin-top:14px} input,button{display:block;width:100%;padding:12px;box-sizing:border-box;font-size:16px}
            button{margin-top:20px}
            </style>
            <h1>填写源站账号</h1>
            <form method="post" action="$loginPath" autocomplete="off">
              <label>账号<input name="user" maxlength="128" required></label>
              <label>密码<input name="password" type="password" maxlength="256" required></label>
              <label>验证码（查看电视屏幕）<input name="verify" maxlength="32"></label>
              <button type="submit">填入电视</button>
            </form></html>
        """.trimIndent()
    }

    private fun formPage(): String = """
        <!doctype html>
        <html><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <title>$pageTitle</title>
        <style>
        body{margin:0;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif;background:#09111d;color:#f4f8fc;display:flex;min-height:100vh;align-items:center;justify-content:center}
        .card{width:100%;max-width:420px;padding:28px;box-sizing:border-box}
        h1{font-size:22px;margin:0 0 6px}
        p{color:#9aafc2;font-size:13px;margin:0 0 20px}
        input{width:100%;box-sizing:border-box;height:50px;border-radius:10px;border:1px solid #174e5b;background:#142233;color:#f4f8fc;font-size:17px;padding:0 14px;outline:none}
        button{width:100%;height:50px;margin-top:14px;border:0;border-radius:10px;background:#7ce8f2;color:#071018;font-size:17px;font-weight:600}
        </style></head>
        <body><div class="card">
        <h1>$heading</h1>
        <p>$hint</p>
        <form method="post" action="/push">
        <input name="kw" placeholder="$placeholder" autocomplete="off" autofocus>
        <button type="submit">$actionText</button>
        </form>
        </div></body></html>
    """.trimIndent()

    private fun resultPage(keyword: String): String = """
        <!doctype html>
        <html><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <title>已推送</title>
        <style>
        body{margin:0;font-family:-apple-system,sans-serif;background:#09111d;color:#f4f8fc;display:flex;min-height:100vh;align-items:center;justify-content:center;text-align:center}
        .card{padding:28px}
        h1{font-size:22px;margin:0 0 10px}
        p{color:#9aafc2;font-size:14px}
        a{display:inline-block;margin-top:18px;padding:12px 22px;border-radius:10px;background:#7ce8f2;color:#071018;text-decoration:none;font-weight:600}
        </style></head>
        <body><div class="card">
        <h1>已推送「${escape(keyword)}」</h1>
        <p>$resultHint</p>
        <a href="/">继续</a>
        </div></body></html>
    """.trimIndent()

    private fun escape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun localIpAddress(): String {
        return runCatching {
            NetworkInterface.getNetworkInterfaces().asSequence()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.asSequence() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { it.isSiteLocalAddress }?.hostAddress
        }.getOrNull() ?: "127.0.0.1"
    }
}
