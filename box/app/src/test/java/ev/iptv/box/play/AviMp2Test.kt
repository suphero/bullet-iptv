package ev.iptv.box.play

import org.junit.Assert.*
import org.junit.Test

class AviMp2Test {
    private fun header(tag: Int, kind: String = "auds", pad: Int = 0) = ByteArray(pad) + "strh".toByteArray() + byteArrayOf(8, 0, 0, 0) + kind.toByteArray() + ByteArray(4) +
        "strf".toByteArray() + byteArrayOf(4, 0, 0, 0) + byteArrayOf(tag.toByte(), 0, 2, 0)
    private fun tagOf(b: ByteArray) = b[b.size - 4].toInt()

    @Test fun layerTwoIsGivenAsLayerThree() { val b = header(0x50, pad = 7); assertTrue(AviMp2.patch(b, 0, b.size)); assertEquals(0x55, tagOf(b)) }
    @Test fun otherSoundIsLeftAlone() { for (t in listOf(0x55, 0x2000, 1)) { val b = header(t); assertFalse(AviMp2.patch(b, 0, b.size)); assertEquals(t.toByte().toInt(), tagOf(b)) } }
    @Test fun thePictureIsLeftAlone() { val b = header(0x50, "vids"); assertFalse(AviMp2.patch(b, 0, b.size)) }
    @Test fun aCutHeaderDoesNoHarm() { val b = header(0x50); for (n in 0 until b.size - 2) assertFalse("$n", AviMp2.patch(b.copyOf(n), 0, n)) }
    @Test fun bytesOutsideAreNotTouched() { val b = header(0x50); assertFalse(AviMp2.patch(b, 0, b.size - 4)); assertEquals(0x50, tagOf(b)) }
}
