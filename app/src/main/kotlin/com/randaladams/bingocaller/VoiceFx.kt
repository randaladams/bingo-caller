package com.randaladams.bingocaller

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.tanh

/** Turns recorded speech (16-bit WAV) into a robot or duck voice. */
object VoiceFx {
    enum class Effect { ROBOT, DUCK }

    /** Returns the changed WAV, or null when the format is not one we understand. */
    fun apply(wav: ByteArray, effect: Effect): ByteArray? {
        if (wav.size < 44) return null
        val b = ByteBuffer.wrap(wav.copyOf()).order(ByteOrder.LITTLE_ENDIAN)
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
                process(x, rate, effect).forEachIndexed { i, v ->
                    b.putShort(start + i * 2, (v * 32000).toInt().coerceIn(-32768, 32767).toShort())
                }
                return b.array()
            }
            if (size < 0) return null
            pos += 8 + size + (size and 1)
        }
        return null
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
