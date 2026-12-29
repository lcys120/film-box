package com.factory.filmbox

import android.content.Context
import android.net.wifi.WifiManager
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

/** 轻量 DLNA 投屏：SSDP 发现 + UPnP AVTransport SOAP 控制，无第三方依赖。 */
data class CastDevice(val name: String, val controlUrl: String, val serviceType: String)

object DlnaCast {

    fun discover(context: Context, timeoutMs: Int = 3500): List<CastDevice> {
        val locations = linkedSetOf<String>()
        var lock: WifiManager.MulticastLock? = null
        var socket: DatagramSocket? = null
        try {
            runCatching {
                val wifi = context.applicationContext
                    .getSystemService(Context.WIFI_SERVICE) as WifiManager
                lock = wifi.createMulticastLock("filmbox-dlna").apply {
                    setReferenceCounted(false); acquire()
                }
            }
            socket = DatagramSocket().apply { broadcast = true; soTimeout = 700 }
            val targets = listOf(
                "urn:schemas-upnp-org:service:AVTransport:1",
                "urn:schemas-upnp-org:device:MediaRenderer:1"
            )
            val addr = InetAddress.getByName("239.255.255.250")
            for (st in targets) {
                val msg = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n" +
                    "MAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $st\r\n\r\n"
                val bytes = msg.toByteArray()
                repeat(2) {
                    runCatching { socket.send(DatagramPacket(bytes, bytes.size, addr, 1900)) }
                }
            }
            val deadline = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(4096)
            while (System.currentTimeMillis() < deadline) {
                try {
                    val packet = DatagramPacket(buf, buf.size)
                    socket.receive(packet)
                    val text = String(packet.data, 0, packet.length)
                    Regex("(?im)^LOCATION:\\s*(\\S+)").find(text)
                        ?.groupValues?.get(1)?.let { locations.add(it.trim()) }
                } catch (e: Exception) {
                    // 超时继续等到 deadline
                }
            }
        } catch (e: Exception) {
            // 发现失败返回空，UI 人话提示
        } finally {
            runCatching { socket?.close() }
            runCatching { if (lock?.isHeld == true) lock?.release() }
        }
        return locations.mapNotNull { fetchDevice(it) }
            .distinctBy { it.controlUrl }
    }

    private fun fetchDevice(location: String): CastDevice? = runCatching {
        val xml = httpGet(location) ?: return null
        val name = Regex("<friendlyName>([^<]+)</friendlyName>")
            .find(xml)?.groupValues?.get(1)?.trim().orEmpty()
            .ifBlank { "电视/盒子" }
        // 找 AVTransport 服务块
        val serviceBlocks = Regex("<service>(.*?)</service>", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml).map { it.groupValues[1] }.toList()
        val block = serviceBlocks.firstOrNull { it.contains("AVTransport") } ?: return null
        val serviceType = Regex("<serviceType>([^<]+)</serviceType>")
            .find(block)?.groupValues?.get(1)?.trim()
            ?: "urn:schemas-upnp-org:service:AVTransport:1"
        val controlPath = Regex("<controlURL>([^<]+)</controlURL>")
            .find(block)?.groupValues?.get(1)?.trim() ?: return null
        val base = Regex("<URLBase>([^<]+)</URLBase>").find(xml)
            ?.groupValues?.get(1)?.trim()
        val controlUrl = when {
            controlPath.startsWith("http") -> controlPath
            !base.isNullOrBlank() -> URL(URL(base), controlPath).toString()
            else -> URL(URL(location), controlPath).toString()
        }
        CastDevice(name, controlUrl, serviceType)
    }.getOrNull()

    private fun httpGet(url: String): String? = runCatching {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 4000; conn.readTimeout = 4000
        conn.setRequestProperty("User-Agent", "FilmBox/1.5 DLNA")
        if (conn.responseCode !in 200..299) return null
        BufferedReader(InputStreamReader(conn.inputStream, "UTF-8")).use { it.readText() }
    }.getOrNull()

    private fun soap(device: CastDevice, action: String, args: String): Boolean = runCatching {
        val body = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:$action xmlns:u="${device.serviceType}">$args</u:$action></s:Body></s:Envelope>"""
        val conn = URL(device.controlUrl).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 5000; conn.readTimeout = 8000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
        conn.setRequestProperty("SOAPAction", "\"${device.serviceType}#$action\"")
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        runCatching { conn.inputStream?.close() }
        code in 200..299
    }.getOrDefault(false)

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\"", "&quot;")

    fun cast(device: CastDevice, url: String, title: String): Boolean {
        val mime = if (url.lowercase().contains(".m3u8")) "application/vnd.apple.mpegurl"
            else "video/*"
        val meta = esc(
            """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"><item id="0" parentID="-1" restricted="1"><dc:title>${esc(title)}</dc:title><upnp:class>object.item.videoItem</upnp:class><res protocolInfo="http-get:*:$mime:*">${esc(url)}</res></item></DIDL-Lite>"""
        )
        val setOk = soap(
            device, "SetAVTransportURI",
            "<InstanceID>0</InstanceID><CurrentURI>${esc(url)}</CurrentURI>" +
                "<CurrentURIMetaData>$meta</CurrentURIMetaData>"
        )
        if (!setOk) return false
        return soap(device, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")
    }

    fun pause(device: CastDevice) =
        soap(device, "Pause", "<InstanceID>0</InstanceID>")

    fun resume(device: CastDevice) =
        soap(device, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")

    fun stop(device: CastDevice) =
        soap(device, "Stop", "<InstanceID>0</InstanceID>")

    fun seek(device: CastDevice, positionMs: Long): Boolean {
        val s = (positionMs / 1000).coerceAtLeast(0)
        val target = "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
        return soap(
            device, "Seek",
            "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>$target</Target>"
        )
    }
}
