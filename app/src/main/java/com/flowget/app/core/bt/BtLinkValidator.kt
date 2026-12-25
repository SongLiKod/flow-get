package com.flowget.app.core.bt

import android.content.Context
import com.flowget.app.core.common.FlowResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.swig.settings_pack
import java.io.File
import kotlin.random.Random

sealed class BtLinkStatus {
    object Checking : BtLinkStatus()
    data class Valid(val name: String, val size: Long, val files: Int, val elapsedMs: Long) : BtLinkStatus()
    data class NoMetadata(val reason: String) : BtLinkStatus()
    data class Invalid(val reason: String) : BtLinkStatus()
}

/** BT 磁力链接校验：先校验格式，再用临时 libtorrent 会话尝试获取种子元数据；超时/无节点返回未验证而不是误判无效。 */
class BtLinkValidator(private val context: Context) {
    suspend fun validate(magnet: String, timeoutSec: Int = 8): BtLinkStatus = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val parsed = TorrentParser.parseMagnet(magnet)
        if (parsed !is FlowResult.Success) {
            val fail = parsed as? FlowResult.Failure
            return@withContext BtLinkStatus.Invalid(fail?.detail ?: fail?.code?.title ?: "磁力链接格式无效")
        }
        val info = parsed.data
        val tmpDir = File(context.cacheDir, "bt_validate/${info.infoHash.take(10)}_${System.currentTimeMillis()}").apply { mkdirs() }
        var session: SessionManager? = null
        try {
            val sp = SettingsPack.defaultSettings()
            sp.setEnableDht(true)
            sp.activeDownloads(1).activeSeeds(0).connectionsLimit(60)
            try {
                val port = 20000 + Random.nextInt(30000)
                sp.setString(settings_pack.string_types.listen_interfaces.swigValue(), "0.0.0.0:$port")
                sp.setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), false)
                sp.setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), false)
                sp.setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), false)
            } catch (_: Throwable) { }
            val s = SessionManager()
            session = s
            s.start(SessionParams(sp))
            val bytes = try {
                s.fetchMagnet(magnet, timeoutSec.coerceIn(3, 20), tmpDir)
            } catch (t: Throwable) {
                return@withContext BtLinkStatus.NoMetadata("BT 校验引擎不可用或请求失败：${t.message ?: "未知错误"}")
            }
            if (bytes == null || bytes.isEmpty()) {
                return@withContext BtLinkStatus.NoMetadata("${timeoutSec}s 内未获取到种子元数据（可能无做种或当前网络受限）")
            }
            when (val torrent = TorrentParser.parse(bytes)) {
                is FlowResult.Success -> BtLinkStatus.Valid(
                    name = torrent.data.name,
                    size = torrent.data.totalSize,
                    files = torrent.data.files.size,
                    elapsedMs = System.currentTimeMillis() - started
                )
                is FlowResult.Failure -> BtLinkStatus.Invalid(torrent.detail ?: "返回的种子文件无效")
                else -> BtLinkStatus.Invalid("返回内容无法解析")
            }
        } catch (t: Throwable) {
            BtLinkStatus.NoMetadata("校验失败：${t.message ?: "BT 引擎不可用"}")
        } finally {
            try { session?.stop() } catch (_: Throwable) { }
            try { tmpDir.deleteRecursively() } catch (_: Throwable) { }
        }
    }
}
