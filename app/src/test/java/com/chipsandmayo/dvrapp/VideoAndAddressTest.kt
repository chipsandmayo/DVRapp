package com.chipsandmayo.dvrapp

import com.chipsandmayo.dvrapp.net.checkCode
import com.chipsandmayo.dvrapp.net.cleanAddress
import com.chipsandmayo.dvrapp.video.Fmp4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VideoAndAddressTest {
    @Test fun addresses() {
        assertEquals("192.168.1.20:8443", cleanAddress(" 192.168.1.20 "))
        assertEquals("my.server:9000", cleanAddress("https://my.server:9000/"))
        assertEquals("my.server:443", cleanAddress("my.server:443"))
        for (bad in listOf("", "http://my.server", "a b", "me@server", "https://")) assertNull(bad, cleanAddress(bad))
        assertEquals("ABCD-0123-4567-89AB-CDEF", checkCode("abcd0123456789abcdef9999"))
    }

    // The build makes these files with FFmpeg, using the same options as the DVR. They hold 5 seconds at 10 frames a second.
    @Test fun h264() = check("h264.mp4", "video/avc", 2)
    @Test fun h265() = check("h265.mp4", "video/hevc", 1)

    private fun check(name: String, mime: String, setups: Int) {
        val file = File(System.getenv("SAMPLES") ?: return, name)
        val reader = Fmp4()
        val frames = reader.read(file.readBytes())
        val format = reader.format!!
        assertEquals(mime, format.mime)
        assertEquals(640 to 360, format.width to format.height)
        assertEquals(setups, format.setup.size)
        assertEquals(50, frames.size)
        assertTrue(frames[0].key)
        assertEquals(5, frames.count { it.key })
        assertEquals(100_000L, frames[1].timeUs - frames[0].timeUs)
        assertTrue(frames.all { it.data.size > 4 && it.data[3] == 1.toByte() })
    }
}
