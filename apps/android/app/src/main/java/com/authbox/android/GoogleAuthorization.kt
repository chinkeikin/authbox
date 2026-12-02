package com.authbox.android

import android.net.Uri
import org.json.JSONObject
import java.net.URI

internal class GoogleAuthorization(
    val flowId: String,
    private val clientProof: String,
    val launchUri: Uri,
    private val expiresAt: Long,
    private val createdAt: Long,
) {
    fun active(): Boolean = System.currentTimeMillis() in createdAt until expiresAt

    fun payload(): JSONObject {
        require(active()) { "Google 授权已过期，请重新发起" }
        return obj("flowId" to flowId, "clientProof" to clientProof)
    }

    companion object {
        fun read(origin: String, encoded: String): GoogleAuthorization {
            val value = JSONObject(encoded)
            fields(value, "flowId", "clientProof", "expiresAt", "launchUrl")
            val id = text(value, "flowId")
            uuid(id)
            val proof = text(value, "clientProof")
            require(unb64(proof).size == 32)
            val url = URI(text(value, "launchUrl"))
            require(url.scheme == "https" && "${url.scheme}://${url.rawAuthority}" == origin &&
                url.rawPath == "/v1/auth/google/authorize" && url.rawFragment == null)
            val query = requireNotNull(url.rawQuery)
            require(query.matches(Regex("launch=[A-Za-z0-9_-]{43}")) && unb64(query.substringAfter('=')).size == 32)
            val now = System.currentTimeMillis()
            val expiry = number(value, "expiresAt")
            require(expiry in (now + 1)..(now + 660000)) { "Google 授权有效期不正确" }
            return GoogleAuthorization(id, proof, Uri.parse(url.toASCIIString()), expiry, now)
        }
    }
}

internal data class GoogleBinding(val enabled: Boolean, val email: String?)

internal fun ApiClient.googleEnabled() = JSONObject(request("/v1/auth/google/status")).getBoolean("enabled")
