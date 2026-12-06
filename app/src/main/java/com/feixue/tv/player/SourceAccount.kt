package com.feixue.tv.player

import android.graphics.BitmapFactory
import com.feixue.tv.data.source.SourceManager
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

internal object SourceAccount {
    private val origin = SourceManager.DEFAULT_URL.toHttpUrl().newBuilder().encodedPath("/").build()
    private val cookies = mutableMapOf<String, Cookie>()
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .cookieJar(object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, responseCookies: List<Cookie>) {
                synchronized(cookies) { responseCookies.forEach { cookies[it.name] = it } }
            }

            override fun loadForRequest(url: HttpUrl): List<Cookie> = synchronized(cookies) {
                cookies.values.filter { it.expiresAt > System.currentTimeMillis() && it.matches(url) }
            }
        }).build()
    private val gson = Gson()
    @Volatile private var session: Session? = null
    val profile: Profile? get() = session?.profile

    data class Profile(
        val is_login: Int,
        val user_name: String?,
        val group_name: String?,
        val nick_name: String?,
        val points: Long?,
        val vip_expire_time: Long?,
    )
    private data class Session(val profile: Profile)
    private data class Reply(val code: Int, val msg: String?, val info: com.google.gson.JsonElement?)
    private data class Catalog(val vod_play_list: List<Line>?)
    private data class Line(val sid: Int, val from: String?, val urls: List<Entry>?)
    private data class Entry(val nid: Int, val name: String?, val url: String?)
    private data class Playback(val current: Entry?)

    suspend fun captcha() = withContext(Dispatchers.IO) {
        val url = endpoint("index.php/verify/index")
        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("验证码暂时无法加载")
            response.body?.byteStream()?.use { BitmapFactory.decodeStream(it) }
        }
    }

    suspend fun login(name: String, password: String, captcha: String) {
        val account = withContext(Dispatchers.IO) {
            val body = FormBody.Builder().add("user_name", name).add("user_pwd", password)
                .add("verify", captcha).build()
            call(Request.Builder().url(endpoint("index.php/user/login")).post(body))
            gson.fromJson(call(Request.Builder().url(endpoint("api.php/auth/me"))), Profile::class.java)
        }
        if (account?.is_login != 1) throw IOException("源站未确认账号登录")
        session = Session(account)
    }

    fun logout() {
        session = null
        synchronized(cookies) { cookies.clear() }
    }

    suspend fun catalog(id: Int): List<PlaySource> = withContext(Dispatchers.IO) {
        val url = endpoint("api.php/tvplay/catalog").newBuilder().addQueryParameter("vod_id", id.toString()).build()
        val info = gson.fromJson(call(Request.Builder().url(url)), Catalog::class.java)
        info?.vod_play_list.orEmpty().mapNotNull { line ->
            val episodes = line.urls.orEmpty().filter { it.nid > 0 }
                .map { Episode(it.name.orEmpty(), "", it.nid) }
            if (line.sid < 1 || episodes.isEmpty()) null else PlaySource(line.from.orEmpty(), episodes, line.sid)
        }
    }

    suspend fun authorize(id: Int, sid: Int, nid: Int): String = withContext(Dispatchers.IO) {
        val active = session ?: throw IOException("请先登录源站账号")
        val url = endpoint("api.php/tvplay/authorize").newBuilder()
            .addQueryParameter("id", id.toString()).addQueryParameter("sid", sid.toString())
            .addQueryParameter("nid", nid.toString()).build()
        val reply = readReply(Request.Builder().url(url), "源站尚未部署电视播放授权接口")
        if (reply.code == 401 || reply.code == 1401) {
            if (session === active) logout()
            throw IOException("源站登录已过期，请重新登录")
        }
        if (reply.code != 1) throw IOException(reply.msg ?: "网站当前未授权播放此集")
        val info = gson.fromJson(reply.info, Playback::class.java)
        if (session !== active) throw IOException("登录状态已变化，请重试")
        info?.current?.url?.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }
            ?: throw IOException("源站未返回可用的播放地址")
    }

    suspend fun dailySign(): String = withContext(Dispatchers.IO) {
        val active = session ?: throw IOException("请先登录源站账号")
        val account = gson.fromJson(call(Request.Builder().url(endpoint("api.php/auth/me"))), Profile::class.java)
        if (session !== active) throw IOException("登录状态已变化，请重试")
        if (account?.is_login != 1) {
            logout()
            throw IOException("源站登录已过期，请重新登录")
        }
        val response = readReply(Request.Builder().url(endpoint("index.php/qian/sign")))
        response.msg?.takeIf { it.isNotBlank() }
            ?: if (response.code == 1) "签到成功" else "源站签到失败"
    }

    suspend fun memberDetails(): Map<String, String> = withContext(Dispatchers.IO) {
        val page = memberPage()
        listOf("注册时间", "登陆IP", "登陆时间").mapNotNull { label ->
            val pattern = Regex("""<span\b[^>]*>\s*""" + Regex.escape(label) +
                """\s*</span>\s*<input\b[^>]*?\bvalue\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)
            val value = pattern.find(page)?.groupValues?.get(1)?.trim()
            if (value.isNullOrEmpty()) null else label to value
        }.toMap()
    }

    suspend fun updateMember(nickname: String? = null, passwords: Triple<String, String, String>? = null) {
        val refreshed = withContext(Dispatchers.IO) {
            memberPage()
            val csrf = synchronized(cookies) { cookies["csrf_token"]?.value }
            val form = FormBody.Builder()
            if (nickname != null) form.add("user_nick_name", nickname)
            if (passwords != null) {
                form.add("user_pwd", passwords.first).add("user_pwd1", passwords.second).add("user_pwd2", passwords.third)
            }
            val request = Request.Builder().url(endpoint("index.php/user/info"))
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Origin", origin.scheme + "://" + origin.host + ":" + origin.port)
                .post(form.build())
            if (!csrf.isNullOrBlank()) request.header("X-CSRF-Token", csrf)
            call(request)
            if (passwords == null) {
                gson.fromJson(call(Request.Builder().url(endpoint("api.php/auth/me"))), Profile::class.java)
            } else null
        }
        if (refreshed?.is_login == 1) session = Session(refreshed) else logout()
    }

    private fun memberPage(): String {
        if (session == null) throw IOException("请先登录源站账号")
        val request = Request.Builder().url(endpoint("index.php/user/index")).build()
        return http.newCall(request).execute().use { response ->
            if (response.code in 300..399 || response.code == 401) {
                logout()
                throw IOException("源站登录已过期，请重新登录")
            }
            if (!response.isSuccessful) throw IOException("源站会员资料暂时无法读取")
            response.body?.string().orEmpty()
        }
    }

    private fun endpoint(path: String): HttpUrl = checkNotNull(origin.resolve(path))

    private fun call(builder: Request.Builder): com.google.gson.JsonElement? {
        val reply = readReply(builder)
        if (reply.code == 401) logout()
        if (reply.code != 1) throw IOException(reply.msg ?: "源站未授权")
        return reply.info
    }

    private fun readReply(builder: Request.Builder, closedMessage: String = "源站未开放此接口"): Reply {
        http.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("源站请求失败（HTTP " + response.code + "）")
            val body = response.body?.string()?.trim()
            if (body == "closed") throw IOException(closedMessage)
            return gson.fromJson(body, Reply::class.java) ?: throw IOException("源站响应为空")
        }
    }
}
