package com.flowget.app.core.player

import com.flowget.app.core.common.FLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory

data class DlnaDevice(
    val friendlyName: String,
    val location: String,
    val controlUrl: String,
    val serviceType: String = "urn:schemas-upnp-org:service:AVTransport:1"
)

/** DLNA 投屏：SSDP 发现同网设备 + UPnP AVTransport 推送。 */
class CastController {
    private val client = OkHttpClient.Builder().connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS).readTimeout(8, java.util.concurrent.TimeUnit.SECONDS).build()

    suspend fun discover(timeoutMs: Long = 4000): List<DlnaDevice> = withContext(Dispatchers.IO) {
        val results = LinkedHashMap<String, DlnaDevice>()
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply { soTimeout = timeoutMs.toInt(); broadcast = true }
            val msg = buildString {
                append("M-SEARCH * HTTP/1.1\r\n")
                append("HOST: 239.255.255.250:1900\r\n")
                append("MAN: \"ssdp:discover\"\r\n")
                append("MX: 3\r\n")
                append("ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n")
            }
            val data = msg.toByteArray()
            val addr = InetSocketAddress(InetAddress.getByName("239.255.255.250"), 1900)
            socket.send(DatagramPacket(data, data.size, addr))
            val deadline = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(8192)
            while (System.currentTimeMillis() < deadline) {
                try {
                    val packet = DatagramPacket(buf, buf.size)
                    socket.receive(packet)
                    val text = String(packet.data, 0, packet.length)
                    val location = text.lines().firstOrNull { it.startsWith("LOCATION:", true) }?.substringAfter(':')?.trim() ?: continue
                    if (results.containsKey(location)) continue
                    val device = parseDescription(location)
                    if (device != null) results[location] = device
                } catch (_: java.net.SocketTimeoutException) { break }
                catch (_: Throwable) { }
            }
        } catch (t: Throwable) { FLog.w("CAST", "discover failed: ${t.message}") }
        finally { try { socket?.close() } catch (_: Throwable) { } }
        results.values.toList()
    }

    private fun parseDescription(location: String): DlnaDevice? {
        return try {
            val req = Request.Builder().url(location).get().build()
            val xml = client.newCall(req).execute().use { resp -> if (!resp.isSuccessful) return null; resp.body?.string() ?: return null }
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = false
            val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray()))
            val name = doc.getElementsByTagName("friendlyName").item(0)?.textContent?.trim() ?: return null
            val base = doc.getElementsByTagName("URLBase").item(0)?.textContent?.trim()?.takeIf { it.startsWith("http") } ?: location
            val services = doc.getElementsByTagName("service")
            var control = ""
            var serviceType = "urn:schemas-upnp-org:service:AVTransport:1"
            for (i in 0 until services.length) {
                val s = services.item(i) as? Element ?: continue
                val type = childText(s, "serviceType")
                if (type.contains("AVTransport", true)) {
                    serviceType = type
                    val rel = childText(s, "controlURL")
                    control = if (rel.startsWith("http")) rel else URI(base).resolve(rel).toString()
                    break
                }
            }
            if (control.isBlank()) return null
            DlnaDevice(friendlyName = name, location = location, controlUrl = control, serviceType = serviceType)
        } catch (t: Throwable) { FLog.w("CAST", "parse description failed: ${t.message}"); null }
    }

    private fun childText(parent: Element, local: String): String {
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n.nodeType == Node.ELEMENT_NODE) {
                val el = n as Element
                if ((el.localName ?: el.nodeName.substringAfter(':')) == local) return el.textContent?.trim().orEmpty()
            }
        }
        return ""
    }

    suspend fun cast(device: DlnaDevice, mediaUrl: String, title: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val setOk = soap(device, "SetAVTransportURI", "<InstanceID>0</InstanceID><CurrentURI>${escapeXml(mediaUrl)}</CurrentURI><CurrentURIMetaData>${escapeXml(buildDidl(title, mediaUrl))}</CurrentURIMetaData>")
            if (!setOk) return@withContext false
            soap(device, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")
        } catch (t: Throwable) { FLog.w("CAST", "cast failed: ${t.message}"); false }
    }

    suspend fun stop(device: DlnaDevice): Boolean = withContext(Dispatchers.IO) {
        soap(device, "Stop", "<InstanceID>0</InstanceID>")
    }

    private fun soap(device: DlnaDevice, action: String, body: String): Boolean {
        val envelope = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
<s:Body><u:$action xmlns:u="${device.serviceType}">$body</u:$action></s:Body></s:Envelope>"""
        val request = Request.Builder().url(device.controlUrl)
            .header("Content-Type", "text/xml; charset=\"utf-8\"")
            .header("SOAPACTION", "\"${device.serviceType}#$action\"")
            .post(envelope.toRequestBody("text/xml; charset=utf-8".toMediaType()))
            .build()
        return try {
            client.newCall(request).execute().use { resp -> resp.isSuccessful }
        } catch (t: Throwable) { FLog.w("CAST", "soap $action failed: ${t.message}"); false }
    }

    private fun escapeXml(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun buildDidl(title: String, url: String): String =
        """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"><item id="0" parentID="-1" restricted="1"><dc:title>${escapeXml(title)}</dc:title><res protocolInfo="http-get:*:video/mp4:*">${escapeXml(url)}</res></item></DIDL-Lite>"""
}
