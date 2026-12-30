package ev.iptv.box.play

import org.junit.Assert.assertEquals
import org.junit.Test

class AddressTest {
    @Test fun mostAddressesAreJustThat() { val a = Address.of("http://h/1.ts?a=b"); assertEquals("http://h/1.ts?a=b", a.url); assertEquals(emptyMap<String, String>(), a.headers) }
    @Test fun whatTheServerWantsToBeToldIsTakenApart() {
        val a = Address.of("http://h/1.ts|User-Agent=My%20App/1.0+x&Referer=http://r/?a%3Db%26c")
        assertEquals("http://h/1.ts", a.url); assertEquals(mapOf("User-Agent" to "My App/1.0+x", "Referer" to "http://r/?a=b&c"), a.headers)
    }
    /** A line end would begin a header of its own, and a phone of any version may have sent it. */
    @Test fun nothingThatIsNoHeaderGoesOut() =
        assertEquals(mapOf("Origin" to "o"), Address.of("http://h/1|User-Agent=a%0D%0AHost: x&Referer=ş&Bad Name=x&=y&Cookie=%zz&Origin=o").headers)
    @Test fun aBarWithoutAHeaderBelongsToTheAddress() = assertEquals("http://h/a|b", Address.of("http://h/a|b").url)
}
