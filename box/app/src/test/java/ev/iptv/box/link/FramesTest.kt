package ev.iptv.box.link

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class FramesTest {
    @Test fun frameOverTheLimitIsRefusedBeforeReadingIt() {
        assertNull(Frames.read(byteArrayOf(0x7f, -1, -1, -1).inputStream(), 1024))
        assertNull(Frames.read(byteArrayOf(-1, -1, -1, -1, 1).inputStream(), 1024))
    }
    @Test fun whatIsWrittenIsRead() {
        val o = ByteArrayOutputStream(); Frames.write(o, "şarkı".toByteArray()); Frames.write(o, ByteArray(0))
        val i = o.toByteArray().inputStream()
        assertEquals("şarkı", String(Frames.read(i, 7)!!)); assertEquals(0, Frames.read(i, 7)!!.size); assertNull(Frames.read(i, 7))
    }
    @Test fun aCutFrameIsNothing() = assertNull(Frames.read(byteArrayOf(0, 0, 0, 5, 1, 2).inputStream(), 1024))
}
