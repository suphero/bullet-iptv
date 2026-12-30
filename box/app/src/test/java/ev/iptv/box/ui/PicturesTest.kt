package ev.iptv.box.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PicturesTest {
    @Test fun aPosterIsMadeSmallerOnlyWhileItStillFillsItsPlace() {
        assertEquals(2, Pictures.smaller(600, 900, 220, 330, false))
        assertEquals(1, Pictures.smaller(600, 900, 440, 660, false))
        assertEquals(1, Pictures.smaller(500, 281, 220, 330, false)) // a still cut to a poster: its height counts
        assertEquals(1, Pictures.smaller(100, 100, 220, 330, false))
    }
    @Test fun aLogoShownWholeNeedsOnlyWhatIsSeen() {
        assertEquals(4, Pictures.smaller(1000, 200, 250, 140, true))
        assertEquals(1, Pictures.smaller(1000, 200, 250, 140, false))
    }
    @Test fun aSmallPictureIsAskedForLarger() {
        assertEquals("http://image.tmdb.org/t/p/w500/a.jpg", Pictures.sharper("http://image.tmdb.org/t/p/w185/a.jpg"))
        for (a in listOf("http://image.tmdb.org/t/p/w780/a.jpg", "http://image.tmdb.org/t/p/original/a.jpg", "http://image.tmdb.org/t/p/w300_and_h450_bestv2/a.jpg", "http://h/t/p/w185/a.jpg", "")) assertEquals(a, Pictures.sharper(a))
    }
}
