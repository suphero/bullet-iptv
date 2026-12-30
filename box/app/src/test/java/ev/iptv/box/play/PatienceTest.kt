package ev.iptv.box.play

import androidx.media3.common.C
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.FallbackOptions
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import java.io.IOException
import java.net.SocketException
import org.junit.Assert.*
import org.junit.Test

class PatienceTest {
    /** Media3 counts from one again whenever a little data came. */
    private fun error(count: Int = 1) = LoadErrorInfo::class.java.constructors.single().newInstance(null, null, SocketException("reset"), count) as LoadErrorInfo

    @Test fun theWaitIsOursHoweverOftenMedia3StartsToCountAgain() {
        val t = Tries { 0 }; val p = Patience { t.next(true, Why.UNAVAILABLE) }
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 15000L, C.TIME_UNSET), (0..5).map { p.getRetryDelayMsFor(error()) })
    }
    @Test fun withoutAWaitTheErrorIsFinal() { val p = Patience { null }; for (n in 1..3) assertEquals(C.TIME_UNSET, p.getRetryDelayMsFor(error(n))) }
    /** Another variant of the same stream would be asked for at once. */
    @Test fun noOtherVariantIsTried() = assertNull(Patience { null }.getFallbackSelectionFor(FallbackOptions(1, 0, 3, 0), LoadErrorInfo::class.java.constructors.single().newInstance(null, null, refused(), 1) as LoadErrorInfo))
    private fun refused(): IOException = androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException::class.java.constructors.first { it.parameterCount == 6 }
        .newInstance(403, null, null, emptyMap<String, List<String>>(), null, ByteArray(0)) as IOException
    /** While a wait runs, an empty buffer must not make a second try of it. */
    @Test fun aRunningWaitIsNotCutShort() { for (type in listOf(C.DATA_TYPE_MEDIA, C.DATA_TYPE_MEDIA_PROGRESSIVE_LIVE)) assertEquals(Int.MAX_VALUE, Patience { null }.getMinimumLoadableRetryCount(type)) }
}
