package com.randaladams.bingocaller

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sin

class BingoTest {
    @Test fun callsEveryNumberOnce() {
        val g = Game()
        val all = List(75) { g.next()!! }
        assertEquals((1..75).toList(), all.sorted())
        assertNull(g.next())
        assertTrue(g.finished)
    }

    @Test fun lettersMatchTheCard() {
        assertEquals(listOf("B 1", "B 15", "I 16", "I 30", "N 31", "N 45", "G 46", "G 60", "O 61", "O 75"),
            listOf(1, 15, 16, 30, 31, 45, 46, 60, 61, 75).map { Game.label(it) })
    }

    @Test fun savesAndRestores() {
        val g = Game().apply { repeat(10) { next() } }
        val r = Game.load(g.save())!!
        assertEquals(g.called, r.called)
        assertEquals(g.next(), r.next())
        assertNull(Game.load(null)); assertNull(Game.load("3:1,2,3")); assertNull(Game.load("junk"))
    }

    @Test fun phrases() {
        assertEquals("B, 14. B, one four.", Game.phrase(14, true))
        assertEquals("O, 65.", Game.phrase(65, false))
    }

    @Test fun knowsMenFromWomen() {
        assertEquals(true, Caller.isMale("en-us-x-iom-local"))
        assertEquals(false, Caller.isMale("en-us-x-sfg-local"))
        assertEquals(true, Caller.isMale("en-US-SMTm00"))
        assertNull(Caller.isMale("en-US-language"))
    }

    @Test fun effectsKeepTheWavValid() {
        val n = 22050
        val b = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
        b.putInt(22050).putInt(44100).putShort(2).putShort(16).put("data".toByteArray()).putInt(n * 2)
        repeat(n) { b.putShort((sin(it * 0.06) * 12000).toInt().toShort()) }
        for (e in VoiceFx.Effect.entries) {
            val out = VoiceFx.apply(b.array(), e)!!
            assertEquals(b.array().size, out.size)
            assertArrayEquals(b.array().copyOf(44), out.copyOf(44))
            assertFalse(out.contentEquals(b.array()))
        }
        assertNull(VoiceFx.apply(ByteArray(10), VoiceFx.Effect.ROBOT))
    }
}
