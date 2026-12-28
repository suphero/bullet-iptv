package ev.iptv.box.ui

import ev.iptv.box.play.*
import org.junit.Assert.*
import org.junit.Test

class WordsTest {
    private val film = Item("k", "Film", "", "http://x", false)
    @Test fun times() { assertEquals("0:05", Words.time(5_400)); assertEquals("12:03", Words.time(723_000)); assertEquals("1:02:03", Words.time(3_723_000)) }
    @Test fun aRefusedStreamNamesTheLikelyReason() = assertTrue(Words.trouble(Status(film, Phase.FAILED, Why.REFUSED))!!.contains("Başka bir cihazda"))
    @Test fun everyReasonHasItsOwnWords() = assertEquals(Why.entries.size, Why.entries.map { Words.trouble(Status(film, Phase.FAILED, it)) }.toSet().size)
    @Test fun aBreakSaysThatItTriesAgain() = assertTrue(Words.trouble(Status(film, Phase.WAITING, Why.NO_NETWORK))!!.contains("yeniden"))
    @Test fun playingNeedsNoWords() = assertNull(Words.trouble(Status(film, Phase.PLAYING)))
}
