package com.aiceviri.core

import com.aiceviri.core.audio.AudioClip
import com.aiceviri.core.audio.WavEncoder
import com.aiceviri.core.audio.WavRepair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WavRepairTest {
    private fun wav() = WavEncoder.encode(AudioClip(ShortArray(2400) { (it % 100).toShort() }, 24_000))

    @Test
    fun fixesStreamingSizes() {
        val broken = wav()
        for (i in 4..7) broken[i] = 0xFF.toByte()
        for (i in 40..43) broken[i] = 0xFF.toByte()
        val fixed = WavRepair.repair(broken)
        assertEquals(fixed.size - 8, WavRepair.getInt(fixed, 4))
        assertEquals(fixed.size - 44, WavRepair.getInt(fixed, 40))
    }

    @Test
    fun keepsValidWav() {
        val ok = wav()
        assertTrue(ok.contentEquals(WavRepair.repair(ok)))
    }

    @Test
    fun wrapsRawPcm() {
        val fixed = WavRepair.repair(ByteArray(4800) { 1 })
        assertTrue(WavRepair.isRiff(fixed))
        assertEquals(4800, WavRepair.getInt(fixed, 40))
        assertEquals(24_000, WavRepair.getInt(fixed, 24))
    }
}
