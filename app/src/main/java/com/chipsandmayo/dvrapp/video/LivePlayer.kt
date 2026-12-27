package com.chipsandmayo.dvrapp.video

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Surface
import com.chipsandmayo.dvrapp.net.ServerClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Shows one camera's live video on a surface, about as soon as it arrives.
 * Reconnects by itself until it's closed.
 */
class LivePlayer(
    private val client: ServerClient,
    private val camera: String,
    private val low: Boolean,
    private val surface: Surface,
    private val onSize: (Int, Int) -> Unit,
    private val onPlaying: (Boolean) -> Unit,
    private val onFrame: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var closed = false
    private var session: Session? = null
    // Set when this phone can't decode the camera's own video, so the server's simpler version is used.
    @Volatile private var simple = low

    init { connect() }

    private fun connect() {
        if (!closed) session = Session()
    }

    fun close() {
        closed = true
        main.removeCallbacksAndMessages(null)
        session?.stop()
        session = null
    }

    private inner class Session : WebSocketListener() {
        private val reader = Fmp4()
        private val frames = LinkedBlockingQueue<Frame>()
        @Volatile private var stopped = false
        @Volatile private var newest = 0L
        @Volatile private var decoder: Thread? = null
        private var waitForKey = true
        private val socket = client.openLive(camera, simple, this)

        fun stop() {
            stopped = true
            socket.cancel()
            // The surface goes away after this returns, so the decoder must have let go of it.
            decoder?.interrupt()
            decoder?.join(1000)
        }

        private fun ended() {
            if (stopped) return
            stopped = true
            socket.cancel()
            decoder?.interrupt()
            main.post { if (!closed) { onPlaying(false); main.postDelayed(::connect, 1500) } }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (stopped) return
            try {
                for (frame in reader.read(bytes.toByteArray())) {
                    // If decoding falls far behind, skip to the next full picture.
                    if (frames.size > 250) { frames.clear(); waitForKey = true }
                    if (waitForKey && !frame.key) continue
                    waitForKey = false
                    newest = frame.timeUs
                    frames.put(frame)
                }
                val format = reader.format
                if (decoder == null && format != null) {
                    main.post { if (!closed) onSize(format.width, format.height) }
                    decoder = Thread({ decode(format) }, "live $camera").apply { start() }
                } else if (format == null) fallBack()
            } catch (e: Exception) { ended() }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); ended() }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = ended()

        private fun fallBack() { simple = true; ended() }

        private fun decode(format: VideoFormat) {
            var codec: MediaCodec? = null
            var shown = false
            try {
                codec = MediaCodec.createDecoderByType(format.mime)
                val settings = MediaFormat.createVideoFormat(format.mime, format.width, format.height)
                format.setup.forEachIndexed { i, data -> settings.setByteBuffer("csd-$i", ByteBuffer.wrap(data)) }
                if (Build.VERSION.SDK_INT >= 30) settings.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                codec.configure(settings, surface, null, 0)
                codec.start()

                val info = MediaCodec.BufferInfo()
                var next: Frame? = null
                var startedAt = 0L // Clock time that matches video time zero.
                var catchingUp = true
                while (!stopped) {
                    if (next == null) next = frames.poll(if (shown) 5 else 15, TimeUnit.MILLISECONDS)
                    next?.let { frame ->
                        val slot = codec.dequeueInputBuffer(0)
                        if (slot >= 0) {
                            codec.getInputBuffer(slot)!!.put(frame.data)
                            codec.queueInputBuffer(slot, 0, frame.data.size, frame.timeUs, 0)
                            next = null
                        }
                    }
                    val out = codec.dequeueOutputBuffer(info, 2_000)
                    if (out < 0) continue

                    // Frames that are behind, such as the first burst, are shown at once until the video has caught up.
                    // After that each is shown a moment late, which hides small delays on the network.
                    val now = System.nanoTime() / 1000
                    val behind = newest - info.presentationTimeUs
                    if (behind > 400_000) catchingUp = true
                    if (catchingUp && behind <= 100_000) { catchingUp = false; startedAt = now + SMOOTHING - info.presentationTimeUs }
                    if (!catchingUp) {
                        val due = startedAt + info.presentationTimeUs
                        if (due < now - 100_000 || due > now + 500_000) startedAt = now + SMOOTHING - info.presentationTimeUs
                        val wait = startedAt + info.presentationTimeUs - now
                        if (wait > 0) Thread.sleep(wait / 1000)
                    }
                    codec.releaseOutputBuffer(out, true)
                    onFrame()
                    if (!shown) { shown = true; main.post { if (!closed) onPlaying(true) } }
                }
            } catch (e: InterruptedException) {
                // Closing.
            } catch (e: Exception) {
                // This phone couldn't decode the full video. Ask for the simple version, and don't try the other again.
                if (!stopped) { if (!shown && !simple) fallBack() else ended() }
            } finally {
                try { codec?.stop() } catch (_: Exception) { }
                codec?.release()
            }
        }
    }

    private companion object { const val SMOOTHING = 60_000L }
}
