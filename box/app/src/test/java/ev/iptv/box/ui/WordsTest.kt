package ev.iptv.box.ui

import ev.iptv.box.play.*
import ev.iptv.box.Said
import java.io.File
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class WordsTest {
    private val read = { f: String -> File("../../phone/words/$f").takeIf { it.exists() }?.readText() }
    @Before fun turkish() { Said.open(read = read); Said.speak("tr") }
    @Test fun a_number_of_things_is_said_in_the_chosen_language() {
        assertEquals("3 bölüm", Said.count("episodes", 3)); assertEquals("1 bölüm", Said.count("episodes", 1))
        Said.speak("en"); assertEquals("3 episodes", Said.count("episodes", 3)); assertEquals("1 episode", Said.count("episodes", 1))
    }
    @Test fun theLanguageChangesTheWords() {
        Said.speak("en")
        assertEquals("Opening…", Words.trouble(Status(film, Phase.OPENING)))
        assertEquals("Next: Film · 5 s", Said.say("tv.next_in", "Film", "5"))
        Said.speak("xx") // no such file: English
        assertEquals("Opening…", Words.trouble(Status(film, Phase.OPENING)))
    }
    @Test fun theFirstLanguageOfTheDeviceThatThereIsCounts() {
        assertEquals("de", Said.first(listOf("ja-JP", "de-AT", "tr-TR"))); assertEquals("pt", Said.first(listOf("pt-BR"))); assertEquals("", Said.first(listOf("ja-JP")))
    }
    private val film = Item("k", "Film", "", "http://x", false)
    @Test fun times() { assertEquals("0:05", Words.time(5_400)); assertEquals("12:03", Words.time(723_000)); assertEquals("1:02:03", Words.time(3_723_000)) }
    @Test fun aRefusedStreamNamesTheLikelyReason() = assertTrue(Words.trouble(Status(film, Phase.FAILED, Why.REFUSED))!!.contains("Başka bir cihazda"))
    @Test fun everyReasonHasItsOwnWords() = assertEquals(Why.entries.size, Why.entries.map { Words.trouble(Status(film, Phase.FAILED, it)) }.toSet().size)
    @Test fun aBreakSaysThatItTriesAgain() = assertTrue(Words.trouble(Status(film, Phase.WAITING, Why.NO_NETWORK))!!.contains("yeniden"))
    @Test fun aLongOpeningSaysHowFarItIs() {
        assertEquals("Hazırlanıyor… %40", Words.trouble(Status(film, Phase.OPENING), 40)); assertEquals("Hazırlanıyor… %40", Words.trouble(Status(film, Phase.WAITING), 40))
        Said.speak("en"); assertEquals("Preparing… 40%", Words.trouble(Status(film, Phase.OPENING), 40))
    }
    @Test fun aFailureIsNotAPreparation() = assertEquals(Words.trouble(Status(film, Phase.FAILED, Why.REFUSED)), Words.trouble(Status(film, Phase.FAILED, Why.REFUSED), 40))
    @Test fun aBreakIsNotAPreparation() = assertEquals(Words.trouble(Status(film, Phase.WAITING, Why.UNAVAILABLE)), Words.trouble(Status(film, Phase.WAITING, Why.UNAVAILABLE), null))
    @Test fun playingNeedsNoWords() = assertNull(Words.trouble(Status(film, Phase.PLAYING)))
    @Test fun tracksAreCalledAsOnThePhones() {
        assertEquals("Türkçe", Words.track(Track(1, "tur", "", true))); assertEquals("İngilizce, Yorumlu", Words.track(Track(1, "en-US", "Yorumlu", false)))
        assertEquals("Stereo", Words.track(Track(1, "und", "Stereo", false))); assertEquals("Dil belirtilmemiş", Words.track(Track(1, "", "", false)))
        assertEquals("İzlandaca", Words.track(Track(1, "isl", "", false)))
    }
}
