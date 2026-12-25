package com.flowget.app.core.netdisk

import android.content.Context
import android.util.Base64
import com.flowget.app.core.api.ApiCategories
import com.flowget.app.core.api.ApiConfig
import com.flowget.app.core.api.ApiConfigRepository
import com.flowget.app.core.api.ApiHttp
import com.flowget.app.core.common.ErrorCode
import com.flowget.app.core.common.FLog
import com.flowget.app.core.common.FlowResult
import com.flowget.app.core.common.HeadersJson
import com.flowget.app.core.network.HttpClientFactory
import com.flowget.app.core.network.RequestDecorator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties

enum class NetdiskProvider(val displayName: String, val officialHost: String, val loginUrl: String, val shareUrlPrefix: String) {
    BAIDU("百度网盘", "pan.baidu.com", "https://pan.baidu.com/", "https://pan.baidu.com/s/"),
    QUARK("夸克网盘", "pan.quark.cn", "https://pan.quark.cn/", "https://pan.quark.cn/s/"),
    ALIYUN("阿里云盘", "www.alipan.com", "https://www.alipan.com/", "https://www.alipan.com/s/"),
    PAN115("115 网盘", "115.com", "https://115.com/", "https://115.com/s/"),
    TIANYI("天翼云盘", "cloud.189.cn", "https://cloud.189.cn/", "https://cloud.189.cn/t/"),
    LANZOU("蓝奏云", "lanzou.com", "https://www.lanzou.com/", "https://www.lanzou.com/"),
    OTHER("其他网盘", "", "", "")
}

data class NetdiskLink(
    val provider: NetdiskProvider,
    val url: String,
    val shareId: String,
    val extractCode: String? = null,
    val originalText: String = ""
) {
    val requiresExtractCode: Boolean get() = provider in listOf(NetdiskProvider.BAIDU, NetdiskProvider.QUARK, NetdiskProvider.TIANYI, NetdiskProvider.LANZOU)
    val officialUrl: String get() = when (provider) {
        NetdiskProvider.BAIDU -> "https://pan.baidu.com/s/$shareId"
        NetdiskProvider.QUARK -> "https://pan.quark.cn/s/$shareId"
        NetdiskProvider.ALIYUN -> "https://www.alipan.com/s/$shareId"
        NetdiskProvider.PAN115 -> "https://115.com/s/$shareId"
        NetdiskProvider.TIANYI -> "https://cloud.189.cn/t/$shareId"
        else -> url
    }
}

data class NetdiskEntry(val name: String, val size: Long = 0, val isDirectory: Boolean = false, val directUrl: String? = null, val pickCode: String? = null, val id: String = "")

data class NetdiskParseResult(
    val link: NetdiskLink,
    val entries: List<NetdiskEntry> = emptyList(),
    val directLinksAvailable: Boolean = false,
    val restrictedReason: String? = null,
    val needLogin: Boolean = false,
    val needExtractCode: Boolean = false,
    val officialFlowUrl: String = ""
)

/** 网盘链接识别：主流网盘分享链接、提取码识别与访问边界提示。 */
object NetdiskRecognizer {
    private val patterns = listOf(
        NetdiskProvider.BAIDU to Regex("https?://pan\\.baidu\\.com/s/([A-Za-z0-9_\\-]+)"),
        NetdiskProvider.QUARK to Regex("https?://pan\\.quark\\.cn/s/([A-Za-z0-9_\\-]+)"),
        NetdiskProvider.ALIYUN to Regex("https?://(?:www\\.)?(?:aliyundrive|alipan)\\.com/s/([A-Za-z0-9_\\-]+)"),
        NetdiskProvider.PAN115 to Regex("https?://115\\.com/s/([A-Za-z0-9_\\-]+)"),
        NetdiskProvider.TIANYI to Regex("https?://cloud\\.189\\.cn/t/([A-Za-z0-9_\\-]+)"),
        NetdiskProvider.LANZOU to Regex("https?://[A-Za-z0-9.]*lanzou[a-z]?\\.com/[a-zA-Z0-9_/\\-]+")
    )
    private val codeRegex = Regex("(?:提取码|访问码|密码|pwd|code)\\s*[:：=]?\\s*([A-Za-z0-9]{4})", RegexOption.IGNORE_CASE)
    private val pwdParam = Regex("[?&]pwd=([A-Za-z0-9]{4})", RegexOption.IGNORE_CASE)

    fun recognize(text: String): FlowResult<NetdiskLink> {
        val input = text.trim()
        if (input.isBlank()) return FlowResult.Failure(ErrorCode.NET_UNSUPPORTED, "请输入网盘分享链接或分享文案")
        for ((provider, regex) in patterns) {
            val m = regex.find(input) ?: continue
            val url = m.value
            val shareId = if (provider == NetdiskProvider.LANZOU) url.substringAfterLast('/') else m.groupValues.getOrNull(1).orEmpty()
            val code = codeRegex.find(input)?.groupValues?.get(1)
                ?: pwdParam.find(input)?.groupValues?.get(1)
                ?: pwdParam.find(url)?.groupValues?.get(1)
            return FlowResult.Success(NetdiskLink(provider, url, shareId, code, input))
        }
        return FlowResult.Failure(ErrorCode.NET_UNSUPPORTED, "未能识别的分享链接：目前支持百度/夸克/阿里云盘/115/天翼/蓝奏等公开分享链接")
    }
}

/** 登录态安全存储：Cookie/授权信息经 Android Keystore AES-GCM 加密后保存在本地，不记录账号密码。 */
class NetdiskAuthStore(context: Context) {
    private val prefs = context.getSharedPreferences("flowget_netdisk_auth", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build()
        )
        return gen.generateKey()
    }

    fun saveSession(provider: NetdiskProvider, cookies: String, extraJson: String = "{}") {
        try {
            val payload = JSONObject().put("cookies", cookies).put("extra", extraJson).put("savedAt", System.currentTimeMillis()).toString()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val encrypted = cipher.doFinal(payload.toByteArray())
            val iv = cipher.iv
            val blob = ByteArray(1 + iv.size + encrypted.size)
            blob[0] = iv.size.toByte()
            System.arraycopy(iv, 0, blob, 1, iv.size)
            System.arraycopy(encrypted, 0, blob, 1 + iv.size, encrypted.size)
            prefs.edit().putString(provider.name, Base64.encodeToString(blob, Base64.NO_WRAP)).apply()
        } catch (t: Throwable) { FLog.e("NETDISK", "save session failed", t) }
    }

    fun getSession(provider: NetdiskProvider): JSONObject? {
        val encoded = prefs.getString(provider.name, null) ?: return null
        return try {
            val blob = Base64.decode(encoded, Base64.NO_WRAP)
            val ivLen = blob[0].toInt() and 0xFF
            val iv = blob.copyOfRange(1, 1 + ivLen)
            val cipherText = blob.copyOfRange(1 + ivLen, blob.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            JSONObject(String(cipher.doFinal(cipherText)))
        } catch (t: Throwable) { FLog.w("NETDISK", "read session failed: ${t.message}"); null }
    }

    fun getCookies(provider: NetdiskProvider): String? = getSession(provider)?.optString("cookies")?.takeIf { it.isNotBlank() }
    fun hasSession(provider: NetdiskProvider): Boolean = getCookies(provider) != null
    fun logout(provider: NetdiskProvider) { prefs.edit().remove(provider.name).apply() }
    fun logoutAll() { prefs.edit().clear().apply() }

    companion object {
        private const val ALIAS = "flowget_netdisk_auth_v1"
    }
}

/** 网盘文件列表与接管：优先使用 API 管理中配置的解析 API，失败后回退内置分享页解析；不破解提取码、加密与限流限制。 */
class NetdiskService(
    private val authStore: NetdiskAuthStore,
    private val apiRepo: ApiConfigRepository? = null
) {
    private val client get() = HttpClientFactory.shared()

    suspend fun parseShare(link: NetdiskLink, extractCodeInput: String? = null, cookieOverride: String? = null): NetdiskParseResult = withContext(Dispatchers.IO) {
        val code = extractCodeInput?.takeIf { it.isNotBlank() } ?: link.extractCode
        if (link.requiresExtractCode && code.isNullOrBlank()) {
            return@withContext NetdiskParseResult(
                link = link, restrictedReason = "该分享需要提取码，请输入正确的提取码（不提供绕过入口）",
                needExtractCode = true, officialFlowUrl = link.officialUrl
            )
        }
        val cookies = cookieOverride?.takeIf { it.isNotBlank() } ?: authStore.getCookies(link.provider)
        if (link.provider == NetdiskProvider.ALIYUN && cookies.isNullOrBlank()) {
            return@withContext NetdiskParseResult(
                link = link, restrictedReason = "阿里云盘分享通常需要登录授权后访问，请在官方授权页登录",
                needLogin = true, officialFlowUrl = link.officialUrl
            )
        }
        try {
            val urlWithCode = if (!code.isNullOrBlank()) {
                val sep = if (link.url.contains('?')) "&" else "?"
                "${link.url}${sep}pwd=$code"
            } else link.url
            val allApis = apiRepo?.listAll().orEmpty()
            var lastApiError: String? = null
            val netdiskApis = allApis.filter {
                it.category == ApiCategories.NETDISK && it.id != "builtin_netdisk_page" && it.enabled &&
                    it.method != "PAGE" && providerMatches(it, link.provider)
            }.sortedWith(compareByDescending<ApiConfig> { it.provider.isNotBlank() && !it.provider.equals("ANY", true) }.thenBy { it.sortOrder }.thenBy { it.name })
            for (api in netdiskApis) {
                try {
                    val response = ApiHttp.execute(
                        api,
                        mapOf(
                            "url" to urlWithCode,
                            "share_url" to link.url,
                            "code" to code.orEmpty(),
                            "pwd" to code.orEmpty(),
                            "provider" to link.provider.name
                        )
                    )
                    val parsed = parseApiPayload(link, response.body, code)
                    if (parsed != null) return@withContext parsed
                    lastApiError = "${api.name} 返回内容无法解析"
                } catch (e: Exception) {
                    lastApiError = "${api.name} 失败：${e.message ?: "网络错误"}"
                }
            }
            val pageApi = allApis.firstOrNull { it.id == "builtin_netdisk_page" }
            val pageParserEnabled = apiRepo == null || pageApi?.enabled == true
            if (!pageParserEnabled) {
                return@withContext NetdiskParseResult(
                    link,
                    restrictedReason = lastApiError ?: "未启用网盘解析 API 或内置页面解析",
                    officialFlowUrl = link.officialUrl
                )
            }
            val template = apiRepo?.let { pageApi?.endpointTemplate?.takeIf { it.isNotBlank() } } ?: "{url}"
            val vars = mapOf(
                "url" to urlWithCode,
                "share_url" to link.url,
                "code" to code.orEmpty(),
                "pwd" to code.orEmpty(),
                "provider" to link.provider.name
            )
            val fetchUrl = if (template.trim() in setOf("{url}", "{url_raw}", "{share_url}", "{share_url_raw}")) {
                urlWithCode
            } else ApiHttp.render(template, vars)
            val method = if (apiRepo == null) "GET" else (pageApi?.method?.uppercase()?.takeIf { it == "GET" || it == "POST" } ?: "GET")
            val customHeaders = if (apiRepo == null) null else pageApi?.headersJson?.takeIf { it.isNotBlank() }?.let { HeadersJson.parseObject(it) }
            val builder = Request.Builder().url(fetchUrl)
            if (method == "POST") {
                val bodyText = ApiHttp.render(pageApi?.bodyTemplate.orEmpty(), vars)
                val contentType = customHeaders?.optString("Content-Type")?.takeIf { it.isNotBlank() } ?: "application/json; charset=utf-8"
                builder.post(bodyText.toRequestBody(contentType.toMediaType()))
            } else {
                builder.get()
            }
            if (customHeaders == null || customHeaders.optString("User-Agent").isBlank()) {
                builder.header("User-Agent", HttpClientFactory.currentUserAgent())
            }
            if (customHeaders == null || customHeaders.optString("Referer").isBlank()) {
                builder.header("Referer", link.provider.loginUrl)
            }
            if (!cookies.isNullOrBlank() && (customHeaders == null || customHeaders.optString("Cookie").isBlank())) {
                builder.header("Cookie", cookies)
            }
            if (customHeaders == null || customHeaders.optString("Accept-Encoding").isBlank()) {
                builder.header("Accept-Encoding", "identity")
            }
            customHeaders?.keys()?.forEach { key ->
                val value = customHeaders.optString(key)
                if (key.isNotBlank() && value.isNotBlank()) builder.header(key, value)
            }
            val html = client.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext NetdiskParseResult(
                    link, restrictedReason = "网盘解析页返回 HTTP ${resp.code}，可能链接失效或需要登录" + (lastApiError?.let { "；API：$it" } ?: ""),
                    needLogin = resp.code == 401 || resp.code == 403, officialFlowUrl = link.officialUrl
                )
                resp.body?.string().orEmpty()
            }
            parseHtmlOrJson(link, html, code)
        } catch (e: Exception) {
            NetdiskParseResult(link, restrictedReason = "解析失败：${e.message ?: "网络异常"}", officialFlowUrl = link.officialUrl)
        }
    }

    private fun providerMatches(api: ApiConfig, provider: NetdiskProvider): Boolean {
        val p = api.provider.trim().uppercase()
        return p.isBlank() || p == "ANY" || p == provider.name || p.equals(provider.displayName, true)
    }

    private fun parseApiPayload(link: NetdiskLink, body: String, code: String?): NetdiskParseResult? {
        if (body.isBlank()) return null
        val root = runCatching { JSONObject(body) }.getOrNull()
        if (root != null) {
            val entries = mutableListOf<NetdiskEntry>()
            fun firstNonBlank(vararg values: String): String = values.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
            fun appendEntry(name: String, size: Long, isDir: Boolean, direct: String?, pickCode: String = "", id: String = "") {
                val cleanName = name.trim()
                if (cleanName.isBlank()) return
                val cleanDirect = direct?.trim()?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) || it.startsWith("magnet:", true) }
                if (entries.none { it.name == cleanName && it.directUrl == cleanDirect }) {
                    entries.add(NetdiskEntry(cleanName.take(200), size, isDir, cleanDirect, pickCode.takeIf { it.isNotBlank() }, id))
                }
            }
            fun walkObject(obj: JSONObject, inArray: Boolean) {
                val name = firstNonBlank(
                    obj.optString("file_name"), obj.optString("server_filename"), obj.optString("filename"),
                    obj.optString("name"), obj.optString("title")
                )
                val direct = firstNonBlank(
                    obj.optString("direct_url"), obj.optString("directUrl"), obj.optString("download_url"),
                    obj.optString("downloadUrl"), obj.optString("dlink"), obj.optString("url"),
                    obj.optString("link"), obj.optString("magnet")
                ).takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) || it.startsWith("magnet:", true) }
                val size = obj.optLong("size", obj.optLong("file_size", obj.optLong("length", 0L)))
                val isDir = obj.optBoolean("is_dir", obj.optBoolean("isdir", obj.optBoolean("isDir", obj.optBoolean("directory", false))))
                val fileLike = obj.has("file_name") || obj.has("server_filename") || obj.has("filename") ||
                    obj.has("file_size") || obj.has("is_dir") || obj.has("dlink") || obj.has("direct_url") || obj.has("download_url")
                if (name.isNotBlank() && (inArray || fileLike)) {
                    appendEntry(name, size, isDir, direct, obj.optString("pick_code"), obj.optString("id"))
                }
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    when (val child = obj.opt(key)) {
                        is JSONObject -> walkObject(child, false)
                        is JSONArray -> for (i in 0 until child.length()) {
                            when (val item = child.opt(i)) {
                                is JSONObject -> walkObject(item, true)
                                else -> { }
                            }
                        }
                        else -> { }
                    }
                }
            }
            walkObject(root, false)
            if (entries.isEmpty()) {
                val single = firstNonBlank(
                    root.optString("direct_url"), root.optString("download_url"), root.optString("downloadUrl"),
                    root.optString("url"), root.optString("dlink")
                ).takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) || it.startsWith("magnet:", true) }
                if (single != null) {
                    val name = firstNonBlank(root.optString("file_name"), root.optString("name"), root.optString("title")).ifBlank { link.shareId.ifBlank { "pan_file" } }
                    appendEntry(name, root.optLong("size", 0L), false, single)
                }
            }
            if (entries.isNotEmpty()) {
                val hasDirect = entries.any { !it.directUrl.isNullOrBlank() }
                val message = firstNonBlank(root.optString("message"), root.optString("msg"), root.optString("error"), root.optString("reason"))
                return NetdiskParseResult(
                    link = link,
                    entries = entries.take(500),
                    directLinksAvailable = hasDirect,
                    restrictedReason = if (hasDirect) null else message.ifBlank { "API 已返回文件列表，但未返回可接管直链" },
                    officialFlowUrl = link.officialUrl
                )
            }
        }
        val parsedHtml = parseHtmlOrJson(link, body, code)
        if (parsedHtml.entries.isNotEmpty() || parsedHtml.directLinksAvailable) return parsedHtml
        return null
    }

    private fun parseHtmlOrJson(link: NetdiskLink, html: String, code: String?): NetdiskParseResult {
        if (html.isBlank()) return NetdiskParseResult(link, restrictedReason = "分享页内容为空，请在官方流程中确认链接有效性", officialFlowUrl = link.officialUrl)
        val title = Regex("<title[^>]*>([^<]+)</title>", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.trim().orEmpty()
        val entries = mutableListOf<NetdiskEntry>()
        // 尝试提取常见文件列表 JSON（公开分享页内的初始数据）
        val escaped = html.replace("\\u0026", "&").replace("\\/", "/")
        val fileNamePatterns = listOf(
            Regex("\"(?:server_filename|file_name|name)\"\\s*:\\s*\"([^\"]{1,200})\"\\s*(?:,\\s*\"[^\"]*\"\\s*){0,6}?\"(?:size|file_size)\"\\s*:\\s*\"?(\\d+)\"?"),
            Regex("\"(?:file_name|server_filename)\"\\s*:\\s*\"([^\"]{1,200})\"")
        )
        fileNamePatterns.forEach { pattern ->
            pattern.findAll(escaped).forEach { m ->
                val name = m.groupValues[1].replace("\\u0026", "&").trim()
                if (name.isNotBlank() && entries.none { it.name == name } && !name.contains("<") && name.length < 180) {
                    val size = m.groupValues.getOrNull(2)?.toLongOrNull() ?: 0L
                    entries.add(NetdiskEntry(name = name, size = size))
                }
            }
        }
        val directLinks = Regex("https?://[^\"'\\s<>]+(?:download|dlink|dl)[^\"'\\s<>]*", RegexOption.IGNORE_CASE).findAll(escaped)
            .map { it.value.replace("\\u0026", "&") }.filter { it.length > 20 }.take(30).toList()
        if (directLinks.isNotEmpty() && entries.isNotEmpty()) {
            val merged = entries.mapIndexed { idx, e -> e.copy(directUrl = directLinks.getOrNull(idx)) }
            return NetdiskParseResult(link, merged, directLinksAvailable = true)
        }
        if (entries.isNotEmpty()) {
            val reason = when {
                link.provider == NetdiskProvider.BAIDU && code.isNullOrBlank() -> "已读取公开文件列表，但直链获取需要提取码与官方登录态；请使用官方通道下载"
                code != null && entries.isEmpty() -> "提取码可能不正确或分享已失效"
                else -> "已识别文件列表，直链受官方防盗链/登录态限制，无法直接接管时请使用官方通道"
            }
            return NetdiskParseResult(link, entries, directLinksAvailable = false, restrictedReason = if (entries.any { it.directUrl != null }) null else reason, officialFlowUrl = link.officialUrl)
        }
        // 页面是否提示提取码错误
        if (html.contains("提取码", true) && (html.contains("错误", true) || html.contains("不正确", true))) {
            return NetdiskParseResult(link, restrictedReason = "提取码错误或失效，请核对后重试", needExtractCode = true, officialFlowUrl = link.officialUrl)
        }
        if (html.contains("登录", true) || html.contains("login", true)) {
            return NetdiskParseResult(link, restrictedReason = "需要登录官方账号后访问（已提供官方授权登录入口）", needLogin = true, officialFlowUrl = link.officialUrl)
        }
        return NetdiskParseResult(link, entries = listOf(NetdiskEntry(title.ifBlank { "分享内容" }, directUrl = null)), restrictedReason = "未能从分享页解析出文件直链；请在官方流程中下载或登录后重试", officialFlowUrl = link.officialUrl)
    }
}
