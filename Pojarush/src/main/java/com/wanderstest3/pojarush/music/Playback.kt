package com.wanderstest3.pojarush.music

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Process
import android.util.Log
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One song being played, on a thread of its own: Android's decoder, the effects and the speaker.
 * [onEnd] is called from that thread when it is over, with whether it couldn't be played. */
internal class Playback(private val file: File, from: Long, private val onEnd: (failed: Boolean) -> Unit) : Thread("music") {
    @Volatile var volume = 1f
        set(value) {
            field = value
            runCatching { speaker?.setVolume(value) }
        }
    @Volatile var muffle = 0f
    @Volatile var bass = 0f
    @Volatile var reverb = 0f
    /** How fast it plays, and with it how high it sounds, as a record does. */
    @Volatile var speed = 1f
        set(value) {
            field = value
            runCatching { speaker?.let(::turn) }
        }
    @Volatile private var paused = false
    @Volatile private var closed = false
    @Volatile private var wanted = from.takeIf { it > 0 }
    @Volatile private var speaker: AudioTrack? = null
    /** Where the speaker's own count of frames starts. */
    @Volatile private var start = from
    @Volatile private var rate = 44100
    private var written = 0L
    private val turn = Object()

    /** Where the song is, in milliseconds. */
    val position: Long
        get() = wanted ?: (start + (runCatching { speaker?.playbackHeadPosition }.getOrNull()?.toLong()?.and(0xFFFFFFFFL) ?: 0L) * 1000 / rate)

    fun hold(on: Boolean) = change { paused = on }

    /** Goes on from silence, up to the whole volume in [ms]. */
    fun fadeIn(ms: Long) = change {
        // What waits in the speaker is at the whole volume: it is written again.
        wanted = position
        fade = ms
        paused = false
    }

    /** How long the next sound takes to come up, until the thread sees it. */
    @Volatile private var fade = 0L
    private var fadeAll = 0L
    private var fadeLeft = 0L
    fun seek(to: Long) = change { wanted = to.coerceAtLeast(0) }
    fun close() = change { closed = true }

    private fun change(what: () -> Unit) = synchronized(turn) {
        what()
        turn.notifyAll()
    }

    override fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var failed = false
        try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
                ?: throw IOException("${file.name} has no sound")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            decoder.configure(format, null, null, 0)
            decoder.start()
            play(extractor, decoder)
        } catch (e: Exception) {
            Log.w("PojarushMusic", "${file.name}: $e")
            failed = true
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            extractor.release()
            speaker?.let { runCatching { it.pause(); it.flush() }; it.release() }
            speaker = null
        }
        if (!closed) onEnd(failed)
    }

    private fun play(extractor: MediaExtractor, decoder: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        var fed = false
        var ended = false
        var sound: Sound? = null
        while (!closed) {
            rest()
            wanted?.let { to ->
                extractor.seekTo(to * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                decoder.flush()
                speaker?.run {
                    pause()
                    flush()
                }
                fed = false
                ended = false
                written = 0
                start = extractor.sampleTime.let { if (it >= 0) it / 1000 else to }
                if (wanted == to) wanted = null
                if (!paused) speaker?.play()
            }
            if (ended) {
                // What is in the speaker's queue is still heard, and may be gone back from.
                if (heard() >= written) return
                sleep(20)
                continue
            }
            if (!fed) {
                val input = decoder.dequeueInputBuffer(5_000)
                if (input >= 0) {
                    val size = extractor.readSampleData(decoder.getInputBuffer(input)!!, 0)
                    fed = size < 0
                    decoder.queueInputBuffer(input, 0, maxOf(size, 0), if (fed) 0 else extractor.sampleTime, if (fed) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    if (!fed) extractor.advance()
                }
            }
            val output = decoder.dequeueOutputBuffer(info, 5_000)
            if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) sound = open(decoder.outputFormat)
            if (output < 0) continue
            if (info.size > 0) {
                val one = sound ?: open(decoder.outputFormat).also { sound = it }
                val data = decoder.getOutputBuffer(output)!!
                data.position(info.offset)
                data.limit(info.offset + info.size)
                write(one, one.read(data))
            }
            ended = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            decoder.releaseOutputBuffer(output, false)
            // The speaker only starts with its queue full, and a song may end before that.
            if (ended) sound?.let { silence(it) }
        }
    }

    private fun heard(): Long = speaker?.playbackHeadPosition?.toLong()?.and(0xFFFFFFFFL) ?: written

    private fun turn(speaker: AudioTrack) {
        speaker.playbackRate = (rate * speed.coerceIn(0.25f, 2f)).toInt().coerceAtMost(2 * AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC))
    }

    /** Waits while the player has it paused. */
    private fun rest() {
        if (!paused) return
        runCatching { speaker?.pause() }
        synchronized(turn) { while (paused && !closed && wanted == null) turn.wait() }
        if (!paused && !closed) runCatching { speaker?.play() }
    }

    /** How the decoder gives the sound, and the speaker for it. */
    private class Sound(val channels: Int, val encoding: Int, val effects: SoundEffects) {
        private val out get() = minOf(channels, 2)
        var samples = FloatArray(0)

        /** Fills [samples] with one or two channels of [data] and gives how many frames there are. */
        fun read(data: ByteBuffer): Int {
            data.order(ByteOrder.LITTLE_ENDIAN)
            val floats = encoding == AudioFormat.ENCODING_PCM_FLOAT
            val frames = data.remaining() / (if (floats) 4 else 2) / channels
            if (samples.size < frames * out) samples = FloatArray(frames * out)
            val shorts = if (floats) null else data.asShortBuffer()
            val real = if (floats) data.asFloatBuffer() else null
            for (frame in 0 until frames) for (c in 0 until out) {
                val at = frame * channels + c
                samples[frame * out + c] = real?.get(at) ?: (shorts!!.get(at) / 32768f)
            }
            return frames
        }
    }

    private fun open(format: MediaFormat): Sound {
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
        if (encoding != AudioFormat.ENCODING_PCM_16BIT && encoding != AudioFormat.ENCODING_PCM_FLOAT) throw IOException("sound of kind $encoding")
        start = position
        speaker?.release()
        written = 0
        rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val mask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val least = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_FLOAT)
        speaker = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
            .setBufferSizeInBytes(maxOf(least, rate / 4 * minOf(channels, 2) * 4))
            .build()
            .apply {
                setVolume(volume)
                turn(this)
                if (!paused) play()
            }
        return Sound(channels, encoding, SoundEffects(rate, minOf(channels, 2)))
    }

    private fun write(sound: Sound, frames: Int) {
        sound.effects.muffle = muffle
        sound.effects.bass = bass
        sound.effects.reverb = reverb
        sound.effects.process(sound.samples, frames)
        if (fade > 0) {
            fadeAll = fade * rate / 1000
            fadeLeft = fadeAll
            fade = 0
        }
        if (fadeLeft > 0) {
            val out = minOf(sound.channels, 2)
            for (frame in 0 until frames) {
                val gain = 1f - fadeLeft.toFloat() / fadeAll
                for (c in 0 until out) sound.samples[frame * out + c] *= gain * gain
                if (fadeLeft > 0) fadeLeft--
            }
        }
        written += send(sound.samples, frames * minOf(sound.channels, 2)) / minOf(sound.channels, 2)
    }

    private fun silence(sound: Sound) {
        send(FloatArray(rate / 4 * minOf(sound.channels, 2)))
    }

    /** Gives the speaker the first [size] of [samples], as it takes them, and gives how many it took. */
    private fun send(samples: FloatArray, size: Int = samples.size): Int {
        var at = 0
        while (at < size && !closed && wanted == null) {
            rest()
            val n = speaker!!.write(samples, at, size - at, AudioTrack.WRITE_NON_BLOCKING)
            if (n < 0) throw IOException("the speaker stopped ($n)")
            at += n
            if (n == 0) sleep(10)
        }
        return at
    }
}
