package com.zoya.ai

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EdgeVoiceTest {
    // Expected values produced by the open-source edge-tts 7.4.2 library.
    @Test fun tokenMatchesEdgeTts() {
        assertEquals("2CD23A2CA0B2595A-F3C846C370E05F9CC83ACC5F995C5F5D87A4D0F14CE8936A0F902E64099E38A2", EdgeDrm.secMsGec(1700000000.0))
        assertEquals("C08C300A1F2F7A3D-D249D0653F929A9B63D145F4454F407C1110856B75215A28EE29BF95476A5E1F", EdgeDrm.secMsGec(1765700000.5))
        assertEquals("99E54519B490BE5C-E162DB0977FBDCB9B86DD8148BF1BCDC3C0303176CE39852A42B415935C20654", EdgeDrm.secMsGec(1800000123.9))
    }

    @Test fun ssmlAndFrames() {
        assertEquals("Microsoft Server Speech Text to Speech Voice (hi-IN, SwaraNeural)", EdgeTts.fullVoiceName("hi-IN-SwaraNeural"))
        assertEquals("a &lt;b&gt; &amp; &apos;c&apos;", EdgeTts.escapeXml("a <b> & 'c'"))
        val header = "Path:audio".toByteArray()
        val frame = byteArrayOf(0, header.size.toByte()) + header + byteArrayOf(9, 8, 7)
        assertArrayEquals(byteArrayOf(9, 8, 7), EdgeTts.audioFromFrame(frame))
        val meta = "Path:turn.start".toByteArray()
        assertNull(EdgeTts.audioFromFrame(byteArrayOf(0, meta.size.toByte()) + meta))
    }
}
