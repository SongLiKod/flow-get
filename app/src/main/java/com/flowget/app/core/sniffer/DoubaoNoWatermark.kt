package com.flowget.app.core.sniffer

import com.flowget.app.core.api.ApiConfig
import com.flowget.app.core.api.ApiHttp
import com.flowget.app.core.network.HttpClientFactory
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 豆包无水印视频解析（参考开源 userscript / media-parser 的验证链路）：
 * 1. 调 API 管理中的“豆包无水印视频模型”接口取 fallback_api；
 * 2. GET fallback_api 取加密后的视频 URL 与 key_seed；
 * 3. 按 fplay KDF（SHA-512）派生 AES-CBC 密钥解密 URL。
 * 模型/媒体信息接口地址、请求体均来自 API 管理，可随时替换。
 */
internal object DoubaoNoWatermark {
    private const val FPLAY_KDF_SALT =
        "TdTC5rgxYgkOUrPHpnM7pByyRiuCmrWKGWs521cXdST0m69/COjWjSanLjfBqVovHwWlGJKu8pSXMrYqOKrdWA=="

    suspend fun resolve(
        sourceUrl: String,
        shareId: String,
        vid: String,
        cookie: String,
        configs: Map<String, ApiConfig>
    ): String? {
        fetchUnwatermarkedByModel(sourceUrl, shareId, vid, cookie, configs)?.let { return it }
        return fetchByPlayInfo(sourceUrl, shareId, vid, cookie, configs)
    }

    private suspend fun fetchUnwatermarkedByModel(
        sourceUrl: String,
        shareId: String,
        vid: String,
        cookie: String,
        configs: Map<String, ApiConfig>
    ): String? {
        val cfg = configs["builtin_doubao_video_model"]?.takeIf { it.enabled } ?: return null
        val vars = mapOf(
            "url" to sourceUrl,
            "url_raw" to sourceUrl,
            "share_id" to shareId,
            "vid" to vid
        )
        val body = try {
            ApiHttp.execute(
                cfg,
                vars,
                mapOf("Cookie" to cookie, "Referer" to sourceUrl, "Origin" to originOf(cfg, vars))
            ).body
        } catch (_: Throwable) {
            return null
        }
        val model = parseVideoModel(body) ?: return null
        val fallbackApi = model.optString("fallback_api").takeIf { it.startsWith("http") } ?: return null
        val apiUrl = buildCleanApiUrl(fallbackApi) ?: return null
        val infoBody = httpGet(apiUrl) ?: return null
        val root = try {
            JSONObject(infoBody)
        } catch (_: Throwable) {
            return null
        }
        val infoData = root.optJSONObject("video_info")?.optJSONObject("data") ?: return null
        val keySeed = infoData.optString("key_seed")
        val videoList = infoData.optJSONObject("video_list") ?: return null
        val video1 = videoList.optJSONObject("video_1") ?: return null
        val candidates = listOf(
            video1.optString("main_url"),
            video1.optString("backup_url_1"),
            video1.optString("backup_url_2"),
            video1.optString("backup_url_3")
        ).filter { it.isNotBlank() }
        for (raw in candidates) {
            val url = tryDecryptUrl(raw, keySeed)
            if (!url.isNullOrBlank() && url.startsWith("http")) return url
        }
        return null
    }

    private suspend fun fetchByPlayInfo(
        sourceUrl: String,
        shareId: String,
        vid: String,
        cookie: String,
        configs: Map<String, ApiConfig>
    ): String? {
        val cfg = configs["builtin_doubao_play_info"]?.takeIf { it.enabled } ?: return null
        val vars = mapOf(
            "url" to sourceUrl,
            "url_raw" to sourceUrl,
            "share_id" to shareId,
            "vid" to vid
        )
        val body = try {
            ApiHttp.execute(
                cfg,
                vars,
                mapOf("Cookie" to cookie, "Referer" to sourceUrl, "Origin" to originOf(cfg, vars))
            ).body
        } catch (_: Throwable) {
            return null
        }
        val root = try {
            JSONObject(body)
        } catch (_: Throwable) {
            return null
        }
        if (root.optInt("code", -1) != 0) return null
        val data = root.optJSONObject("data") ?: return null
        val raw = data.optJSONObject("original_media_info")?.optString("main_url").orEmpty()
        if (raw.isBlank()) return null
        if (raw.startsWith("http")) return raw
        return tryDecryptUrl(raw, data.optString("key_seed"))
    }

    private fun parseVideoModel(body: String): JSONObject? {
        val root = try {
            JSONObject(body)
        } catch (_: Throwable) {
            return null
        }
        if (root.optInt("code", -1) != 0) return null
        val results = root.optJSONObject("data")?.optJSONArray("results") ?: return null
        val result = results.optJSONObject(0) ?: return null
        val modelText = result.optJSONObject("video_model_result")?.optString("video_model").orEmpty()
        if (modelText.isBlank()) return null
        return try {
            JSONObject(modelText)
        } catch (_: Throwable) {
            null
        }
    }

    private fun originOf(cfg: ApiConfig, vars: Map<String, String>): String {
        val endpoint = ApiHttp.render(cfg.endpointTemplate, vars)
        return try {
            val uri = URI(endpoint)
            if (uri.scheme != null && uri.rawAuthority != null) "${uri.scheme}://${uri.rawAuthority}" else ""
        } catch (_: Throwable) {
            ""
        }
    }

    /** 去掉 force_fids / logo_type 并强制 codec_type=1，保留 key_seed 后请求无水印接口。 */
    internal fun buildCleanApiUrl(fallbackApi: String): String? {
        val uri = try {
            URI(fallbackApi)
        } catch (_: Throwable) {
            return null
        }
        val params = linkedMapOf<String, String>()
        uri.rawQuery?.split('&')?.forEach { pair ->
            if (pair.isBlank()) return@forEach
            val key = decode(pair.substringBefore('='))
            val value = decode(pair.substringAfter('=', ""))
            if (key !in setOf("force_fids", "logo_type")) params[key] = value
        }
        if (params["key_seed"].isNullOrBlank()) return null
        params["codec_type"] = "1"
        val query = params.entries.joinToString("&") { (k, v) -> "${encode(k)}=${encode(v)}" }
        return try {
            URI(uri.scheme, uri.rawAuthority, uri.rawPath, query, uri.rawFragment).toString()
        } catch (_: Throwable) {
            "$fallbackApi&codec_type=1"
        }
    }

    private fun httpGet(url: String): String? {
        val request = Request.Builder().url(url).get().build()
        return HttpClientFactory.forDownload().newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.string()
        }
    }

    internal fun tryDecryptUrl(rawUrl: String, keySeed: String): String? {
        if (rawUrl.isBlank() || keySeed.isBlank()) return null
        return try {
            val encrypted = base64UrlDecode(rawUrl)
            if (encrypted.size <= 4) return null
            val seed = base64UrlDecode(keySeed)
            val salt = base64UrlDecode(FPLAY_KDF_SALT)
            val sha = MessageDigest.getInstance("SHA-512")
            val firstHash = sha.digest(seed)
            val keyMaterial = ByteArray(128)
            System.arraycopy(firstHash, 0, keyMaterial, 0, 64)
            System.arraycopy(salt, 0, keyMaterial, 64, 64)
            val derived = sha.digest(keyMaterial)
            val key = derived.copyOfRange(0, 16)
            val iv = derived.copyOfRange(16, 32)
            val ciphertext = encrypted.copyOfRange(4, encrypted.size)
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                IvParameterSpec(iv)
            )
            val plain = cipher.doFinal(ciphertext)
            String(plain, Charsets.UTF_8).trim()
        } catch (_: Throwable) {
            null
        }
    }

    private fun base64UrlDecode(value: String): ByteArray {
        val normalized = value.replace('-', '+').replace('_', '/').trim()
        val padded = normalized.padEnd((normalized.length + 3) / 4 * 4, '=')
        return java.util.Base64.getDecoder().decode(padded)
    }

    private fun decode(value: String): String = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (_: Throwable) {
        value
    }

    private fun encode(value: String): String = try {
        URLEncoder.encode(value, "UTF-8")
    } catch (_: Throwable) {
        value
    }
}
