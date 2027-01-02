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

    private fun t(vararg of: String) = of.mapIndexed { i, x -> Track(i, x.substringBefore('/'), x.substringAfter('/', ""), false) }
    private fun taken(a: List<Track>, s: List<Track>, sound: Int, sub: Int?) = Last(a[sound].lang, sub?.let { s[it].lang }, Spot(sound, sub, Tongue.layout(a, s)))

    @Test fun twoSoundsOfOneLanguageAreToldApart() { val a = t("tr", "tr"); val s = t("tr", "tr"); assertEquals(Choice(1, 1), Tongue.again(a, s, taken(a, s, 1, 1))) }
    @Test fun soundsWithoutALanguageAreToldApart() { val a = t("", ""); assertEquals(Choice(1, null), Tongue.again(a, t(), taken(a, t(), 1, null))) }
    @Test fun anotherFilmGoesByLanguage() { val a = t("tr", "en"); assertEquals(null, Tongue.again(t("en", "tr"), t(), taken(a, t(), 1, null))) }
    @Test fun aTrackOfAnotherNameIsAnotherFilm() { val s = t("tr/Forced", "tr/Full"); val a = t("en"); assertEquals(null, Tongue.again(a, t("tr", "tr"), taken(a, s, 0, 1))) }
    @Test fun withoutAnEarlierChoiceThereIsNothingToRepeat() { assertEquals(null, Tongue.again(t("tr"), t(), null)); assertEquals(null, Tongue.again(t("tr"), t(), Last("tr", null))) }
}
