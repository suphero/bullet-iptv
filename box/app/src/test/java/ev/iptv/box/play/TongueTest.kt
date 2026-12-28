package ev.iptv.box.play

import org.junit.Assert.assertEquals
import org.junit.Test

class TongueTest {
    @Test fun turkishSoundNeedsNoSubtitles() = assertEquals(Choice(1, null), Tongue.choose(listOf("en", "tr-TR"), listOf("tr"), null))
    @Test fun foreignSoundGetsTurkishSubtitles() = assertEquals(Choice(null, 1), Tongue.choose(listOf("en"), listOf("en", "tur"), null))
    @Test fun nothingTurkishLeavesTheFilmAsItIs() = assertEquals(Choice(null, null), Tongue.choose(listOf("en"), listOf("de", ""), null))
    @Test fun lastChoiceIsTriedFirst() = assertEquals(Choice(0, null), Tongue.choose(listOf("en", "tr"), listOf("tr"), Last("en", null)))
    @Test fun lastSubtitleIsTriedToo() = assertEquals(Choice(0, 1), Tongue.choose(listOf("en", "tr"), listOf("tr", "en"), Last("en", "en")))
    @Test fun aLastChoiceThatIsMissingFallsBack() = assertEquals(Choice(0, null), Tongue.choose(listOf("tr"), listOf("en"), Last("de", "fr")))
    @Test fun codesOfOneLanguageAreTheSame() = assertEquals(Choice(0, null), Tongue.choose(listOf("eng"), listOf("tr"), Last("en-US", null)))
}
