package com.chipsandmayo.dvrapp.video

/** What the decoder needs to know before the first frame. */
class VideoFormat(val mime: String, val width: Int, val height: Int, val setup: List<ByteArray>)

/** One frame, ready for Android's decoder. */
class Frame(val data: ByteArray, val timeUs: Long, val key: Boolean)

/**
 * Takes apart the live video from the server: MP4 in small pieces, usually one frame each.
 * Every message holds whole pieces, so nothing is kept between messages except the format.
 */
class Fmp4 {
    var format: VideoFormat? = null
        private set
    private var timescale = 90_000L
    private var lengthSize = 4
    private var defaultDuration = 0L
    private var defaultSize = 0

    fun read(message: ByteArray): List<Frame> {
        val frames = mutableListOf<Frame>()
        var at = 0
        while (at + 8 <= message.size) {
            val end = at + message.int(at)
            require(end >= at + 8 && end <= message.size) { "Broken video data" }
            when (message.type(at)) {
                "moov" -> readFormat(message, at, end)
                "moof" -> readFrames(message, at, end, frames)
            }
            at = end
        }
        return frames
    }

    private fun readFormat(b: ByteArray, start: Int, end: Int) {
        for (trak in b.children(start + 8, end, "trak")) {
            val mdia = b.child(trak, "mdia") ?: continue
            val handler = b.child(mdia, "hdlr") ?: continue
            if (String(b, handler.first + 16, 4, Charsets.US_ASCII) != "vide") continue
            b.child(mdia, "mdhd")?.let { timescale = b.uint(it.first + if (b[it.first + 8].toInt() == 1) 28 else 20) }
            val table = b.child(b.child(mdia, "minf") ?: continue, "stbl")?.let { b.child(it, "stsd") } ?: continue
            val entry = table.first + 16
            val entryEnd = entry + b.int(entry)
            val width = b.short(entry + 32)
            val height = b.short(entry + 34)
            for (box in b.children(entry + 86, entryEnd)) when (b.type(box.first)) {
                "avcC" -> format = VideoFormat("video/avc", width, height, readAvc(b, box.first + 8))
                "hvcC" -> format = VideoFormat("video/hevc", width, height, readHevc(b, box.first + 8))
            }
        }
        val defaults = b.children(start + 8, end, "mvex").firstOrNull()?.let { b.child(it, "trex") }
        if (defaults != null) {
            defaultDuration = b.uint(defaults.first + 20)
            defaultSize = b.int(defaults.first + 24)
        }
    }

    private fun readAvc(b: ByteArray, start: Int): List<ByteArray> {
        lengthSize = (b[start + 4].toInt() and 3) + 1
        var at = start + 5
        val result = mutableListOf<ByteArray>()
        for (mask in intArrayOf(0x1F, 0xFF)) {
            var all = ByteArray(0)
            repeat(b[at++].toInt() and mask) {
                val size = b.short(at)
                all += START + b.copyOfRange(at + 2, at + 2 + size)
                at += 2 + size
            }
            result += all
        }
        return result
    }

    private fun readHevc(b: ByteArray, start: Int): List<ByteArray> {
        lengthSize = (b[start + 21].toInt() and 3) + 1
        var at = start + 23
        var all = ByteArray(0)
        repeat(b[start + 22].toInt() and 0xFF) {
            val count = b.short(at + 1)
            at += 3
            repeat(count) {
                val size = b.short(at)
                all += START + b.copyOfRange(at + 2, at + 2 + size)
                at += 2 + size
            }
        }
        return listOf(all)
    }

    private fun readFrames(b: ByteArray, moof: Int, end: Int, into: MutableList<Frame>) {
        val traf = b.children(moof + 8, end, "traf").firstOrNull() ?: return
        var duration = defaultDuration
        var size = defaultSize
        var flags = 0
        b.child(traf, "tfhd")?.let {
            val f = b.int(it.first + 8) and 0xFFFFFF
            var at = it.first + 16
            if (f and 0x01 != 0) at += 8
            if (f and 0x02 != 0) at += 4
            if (f and 0x08 != 0) { duration = b.uint(at); at += 4 }
            if (f and 0x10 != 0) { size = b.int(at); at += 4 }
            if (f and 0x20 != 0) flags = b.int(at)
        }
        var time = b.child(traf, "tfdt")?.let { if (b[it.first + 8].toInt() == 1) b.long(it.first + 12) else b.uint(it.first + 12) } ?: 0L
        val trun = b.child(traf, "trun") ?: return
        val f = b.int(trun.first + 8) and 0xFFFFFF
        val count = b.int(trun.first + 12)
        var at = trun.first + 16
        var data = end + 8
        if (f and 0x01 != 0) { data = moof + b.int(at); at += 4 }
        val firstFlags = if (f and 0x04 != 0) b.int(at).also { at += 4 } else null
        for (i in 0 until count) {
            val d = if (f and 0x100 != 0) b.uint(at).also { at += 4 } else duration
            val s = if (f and 0x200 != 0) b.int(at).also { at += 4 } else size
            val own = if (f and 0x400 != 0) b.int(at).also { at += 4 } else flags
            val shift = if (f and 0x800 != 0) b.int(at).also { at += 4 } else 0
            require(s >= 0 && data + s <= b.size) { "Broken video data" }
            val sample = if (i == 0 && firstFlags != null) firstFlags else own
            into += Frame(withStartCodes(b, data, s), (time + shift) * 1_000_000 / timescale, sample and 0x10000 == 0)
            data += s
            time += d
        }
    }

    /** MP4 puts the length before each part of a frame. Android's decoder wants a marker there instead. */
    private fun withStartCodes(b: ByteArray, start: Int, size: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(size + 16)
        var at = start
        val end = start + size
        while (at + lengthSize <= end) {
            var length = 0
            repeat(lengthSize) { length = (length shl 8) or (b[at++].toInt() and 0xFF) }
            require(length >= 0 && at + length <= end) { "Broken video data" }
            // The server blanks out some repeated settings with filler. There's no need to trouble the decoder with it.
            if (length > 0 && !(format?.mime == "video/avc" && b[at].toInt() and 31 == 12)) { out.write(START); out.write(b, at, length) }
            at += length
        }
        return out.toByteArray()
    }

    private companion object {
        val START = byteArrayOf(0, 0, 0, 1)

        fun ByteArray.short(i: Int) = ((this[i].toInt() and 0xFF) shl 8) or (this[i + 1].toInt() and 0xFF)
        fun ByteArray.int(i: Int) = (short(i) shl 16) or short(i + 2)
        fun ByteArray.uint(i: Int) = int(i).toLong() and 0xFFFFFFFFL
        fun ByteArray.long(i: Int) = (uint(i) shl 32) or uint(i + 4)
        fun ByteArray.type(i: Int) = String(this, i + 4, 4, Charsets.US_ASCII)

        /** Boxes between two positions, as start and end. */
        fun ByteArray.children(from: Int, to: Int, type: String? = null): List<Pair<Int, Int>> {
            val found = mutableListOf<Pair<Int, Int>>()
            var at = from
            while (at + 8 <= to) {
                val end = at + int(at)
                if (end < at + 8 || end > to) break
                if (type == null || type(at) == type) found += at to end
                at = end
            }
            return found
        }

        fun ByteArray.child(parent: Pair<Int, Int>, type: String) = children(parent.first + 8, parent.second, type).firstOrNull()
    }
}
