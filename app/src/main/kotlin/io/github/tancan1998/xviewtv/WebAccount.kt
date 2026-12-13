package io.github.tancan1998.xviewtv

import io.github.tancan1998.xviewtv.core.network.*
import org.json.JSONObject

internal data class WebAccount(val id: String, val username: String, val name: String)
internal class VerifiedSession(val session: WebSession, val account: WebAccount) {
    override fun toString() = "VerifiedSession([redacted])"
}

internal object WebIdentity {
    fun parse(html: String): WebAccount {
        try {
            val legacy = initialObject(html, "__INITIAL_STATE__")
            if (legacy == null) {
                val data = initialObject(html, "__INITIAL_DATA__")
                    ?: throw WebSessionFailure("网页协议变化或需要浏览器验证，未发现当前账号。")
                val id = data.opt("viewerId") as? String
                val username = data.opt("viewerScreenName") as? String
                if (id == null || username == null) throw WebSessionFailure("会话已失效，请重新导入 Cookie。")
                return account(id, username, username)
            }
            val session = legacy.getJSONObject("session")
            if (session.optBoolean("isRestrictedSession")) throw WebSessionFailure("账号会话受限，请在浏览器完成人工验证。")
            val id = session.getString("user_id")
            val user = legacy.getJSONObject("entities").getJSONObject("users").getJSONObject("entities").getJSONObject(id)
            require(user.getString("id_str") == id)
            val username = user.getString("screen_name")
            return account(id, username, user.optString("name", username))
        } catch (failure: WebSessionFailure) { throw failure }
        catch (_: Exception) { throw WebSessionFailure("未取得匹配的当前账号身份，原账号未改变。") }
    }

    private fun account(id: String, username: String, name: String): WebAccount {
        require(id.matches(Regex("[0-9]{1,30}")) && username.matches(Regex("[A-Za-z0-9_]{1,30}")))
        return WebAccount(id, username, name.take(100))
    }

    private fun initialObject(html: String, field: String): JSONObject? {
        val marker = Regex("window\\.$field\\s*=\\s*(?=\\{)").find(html) ?: return null
        val start = marker.range.last + 1
        var depth = 0; var quoted = false; var escaped = false; var end = -1
        for (i in start until html.length) {
            val c = html[i]
            if (quoted) {
                if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') quoted = false
            } else when (c) {
                '"' -> quoted = true
                '{' -> depth++
                '}' -> { depth--; if (depth == 0) { end = i + 1; break } }
            }
        }
        require(end >= 0)
        return JSONObject(html.substring(start, end))
    }
    fun verify(config: ProxyConfig, session: WebSession) = VerifiedSession(session, parse(NetworkPolicy.readAuthenticatedHome(config, session)))
}
