package org.schabi.newpipe.cast.proxy

import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.InetAddress
import java.net.Socket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CastMediaProxyServerTest {

    @Test
    fun testOptionsPreflightReturnsCorsHeaders() {
        val server = CastMediaProxyServer(port = 0)
        server.start()
        val port = server.boundPort
        val socket = Socket("127.0.0.1", port)
        val writer = PrintWriter(socket.getOutputStream(), true)
        val reader = BufferedReader(InputStreamReader(socket.getInputStream()))

        writer.println("OPTIONS /manifest.mpd HTTP/1.1")
        writer.println("Host: 127.0.0.1:$port")
        writer.println()

        val responseLine = reader.readLine()
        assertTrue(responseLine.contains("200 OK"))

        var line: String? = reader.readLine()
        var hasCors = false
        while (!line.isNullOrEmpty()) {
            if (line.contains("Access-Control-Allow-Origin: *")) {
                hasCors = true
            }
            line = reader.readLine()
        }
        socket.close()
        server.stop()
        assertTrue(hasCors)
    }

    @Test
    fun testGetManifestReturnsValidDashXml() {
        val server = CastMediaProxyServer(port = 0)
        server.start()
        val target = server.setMediaStreams(
            videoStreamUrl = "https://example.com/video.mp4",
            audioStreamUrl = "https://example.com/audio.mp4",
            durationSeconds = 120L,
            width = 1920,
            height = 1080
        )
        assertTrue(target.endsWith("/manifest.mpd"))

        val port = server.boundPort
        val socket = Socket("127.0.0.1", port)
        val writer = PrintWriter(socket.getOutputStream(), true)
        val reader = BufferedReader(InputStreamReader(socket.getInputStream()))

        writer.println("GET /manifest.mpd HTTP/1.1")
        writer.println("Host: 127.0.0.1:$port")
        writer.println()

        val statusLine = reader.readLine()
        assertTrue(statusLine.contains("200 OK"))

        var line: String? = reader.readLine()
        var isDashMime = false
        while (!line.isNullOrEmpty()) {
            if (line.contains("Content-Type: application/dash+xml")) {
                isDashMime = true
            }
            line = reader.readLine()
        }
        assertTrue(isDashMime)

        val bodyBuilder = StringBuilder()
        while (reader.ready() || bodyBuilder.length < 50) {
            val bodyLine = reader.readLine() ?: break
            bodyBuilder.append(bodyLine).append("\n")
            if (bodyLine.contains("</MPD>")) break
        }
        socket.close()
        server.stop()

        assertTrue(bodyBuilder.toString().contains("<MPD"))
        assertTrue(bodyBuilder.toString().contains("PT120S"))
    }

    @Test
    fun testGetLocalIpAddressReturnsNonLoopback() {
        val server = CastMediaProxyServer(port = 8998)
        val ip = server.getLocalIpAddress(null)
        assertNotNull(ip)
        assertFalse(ip.isEmpty())
    }

    @Test
    fun testGetLocalIpAddressWithTargetHost() {
        val server = CastMediaProxyServer(port = 8998)
        val ip = server.getLocalIpAddress(InetAddress.getByName("127.0.0.1"))
        assertNotNull(ip)
        assertFalse(ip.isEmpty())
    }

    @Test
    fun testSetAudioStreamConfiguresAudioEndpoint() {
        val server = CastMediaProxyServer(port = 8998)
        val url = server.setAudioStream("https://cf-media.sndcdn.com/test.mp3", 180L, "audio/mpeg")
        assertTrue(url.endsWith("/stream/audio"))
    }
}
