package com.randaladams.bingocaller

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Prepares recorded speech (16-bit mono WAV) for playing: optional robot or duck voice, an even
 * loudness so the letter is as loud as the number, and a near-silent lead-in so that a speaker
 * which fades in after a quiet spell is at full volume before the first word.
 */
object VoiceFx {
    enum class Effect { ROBOT, DUCK }

    const val LEAD_MS = 400

    /** Loudness of the first quarter second of speech compared with the whole; 1 means equal. */
    var openingBefore = 0f
        private set
    var openingAfter = 0f
        private set

    /** Returns the changed WAV, or null when the format is not one we understand. */
    fun apply(wav: ByteArray, effect: Effect?): ByteArray? {
        if (wav.size < 44) return null
        val b = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var rate = 0
        var channels = 0
        while (pos + 8 <= wav.size) {
            val id = String(wav, pos, 4, Charsets.US_ASCII)
            val size = b.getInt(pos + 4)
            if (id == "fmt ") {
                channels = b.getShort(pos + 10).toInt()
                rate = b.getInt(pos + 12)
                if (b.getShort(pos + 22).toInt() != 16) return null
            } else if (id == "data") {
                if (rate <= 0 || channels != 1) return null
                val start = pos + 8
                // Some engines leave the data length blank when streaming.
                val len = if (size <= 0 || size > wav.size - start) wav.size - start else size
                val x = FloatArray(len / 2) { b.getShort(start + it * 2) / 32768f }
                val speech = trim(if (effect == null) x else process(x, rate, effect), rate)
                if (speech.isEmpty()) return null
                openingBefore = opening(speech, rate)
                val even = level(speech, rate)
                openingAfter = opening(even, rate)
                return write(even, rate)
            }
            if (size < 0) return null
            pos += 8 + size + (size and 1)
        }
        return null
    }

    private fun rms(x: FloatArray, from: Int, to: Int): Float {
        var sum = 0.0
        for (i in from until to) sum += x[i] * x[i]
        return sqrt(sum / (to - from).coerceAtLeast(1)).toFloat()
    }

    private fun opening(x: FloatArray, rate: Int): Float =
        rms(x, 0, (rate / 4).coerceAtMost(x.size)) / rms(x, 0, x.size).coerceAtLeast(1e-6f)

    /** Cuts the silence off both ends, keeping a little so no sound is clipped. */
    private fun trim(x: FloatArray, rate: Int): FloatArray {
        val limit = (x.maxOfOrNull { abs(it) } ?: 0f) * 0.02f
        val first = x.indexOfFirst { abs(it) > limit }
        if (first < 0) return FloatArray(0)
        val last = x.indexOfLast { abs(it) > limit }
        return x.copyOfRange((first - rate / 50).coerceAtLeast(0), (last + rate / 10).coerceAtMost(x.size))
    }

    /** Brings quiet and loud words to the same loudness. */
    private fun level(x: FloatArray, rate: Int): FloatArray {
        val sums = DoubleArray(x.size + 1)
        for (i in x.indices) sums[i + 1] = sums[i] + x[i] * x[i]
        val half = rate / 10
        val loud = FloatArray(x.size) {
            val a = (it - half).coerceAtLeast(0)
            val b = (it + half).coerceAtMost(x.size)
            sqrt((sums[b] - sums[a]) / (b - a)).toFloat()
        }
        val top = loud.maxOrNull() ?: 0f
        if (top <= 0f) return x
        // Anything far below speech is breath or room noise: do not lift it by more than four times.
        val out = FloatArray(x.size) { tanh(x[it] * (0.28f / loud[it].coerceAtLeast(top / 4))) }
        val peak = out.maxOf { abs(it) }
        for (i in out.indices) out[i] = out[i] / peak * 0.95f
        return out
    }

    /** Barely more than nothing, because some speakers switch off on complete silence. */
    fun hush(size: Int) = ShortArray(size) { if (it / 8 % 2 == 0) 4 else -4 }

    private fun write(x: FloatArray, rate: Int): ByteArray {
        val lead = hush(rate * LEAD_MS / 1000)
        val bytes = (lead.size + x.size) * 2
        val b = ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray()).putInt(16)
        b.putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(bytes)
        lead.forEach { b.putShort(it) }
        x.forEach { b.putShort((it * 32000).toInt().coerceIn(-32768, 32767).toShort()) }
        return b.array()
    }

    private fun process(x: FloatArray, rate: Int, effect: Effect): FloatArray {
        val out = FloatArray(x.size)
        when (effect) {
            Effect.ROBOT -> {
                val delay = (rate * 0.009).toInt().coerceAtLeast(1)
                for (i in x.indices) {
                    val ring = x[i] * sin(2 * PI * 55 * i / rate).toFloat()
                    val echo = if (i >= delay) out[i - delay] else 0f
                    out[i] = 0.35f * x[i] + 0.65f * ring + 0.55f * echo
                }
            }
            Effect.DUCK -> for (i in x.indices) {
                val ring = x[i] * sin(2 * PI * 120 * i / rate).toFloat()
                out[i] = tanh(5f * (0.35f * x[i] + 0.65f * ring))
            }
        }
        val peak = out.maxOfOrNull { abs(it) } ?: 0f
        if (peak > 0.001f) for (i in out.indices) out[i] = out[i] / peak * 0.95f
        return out
    }
}
