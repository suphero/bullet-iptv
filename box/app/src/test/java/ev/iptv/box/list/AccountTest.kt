package ev.iptv.box.list

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AccountTest {
    @Test fun anAccountIsTwoAddresses() = assertEquals(
        "http://h:80/get.php?username=ali&password=p%26s&type=m3u_plus&output=ts" to "http://h:80/xmltv.php?username=ali&password=p%26s", accountOf("h:80", "ali", "p&s"))
    @Test fun halfAnAccountIsNone() { assertNull(accountOf("h", "", "p")); assertNull(accountOf("", "u", "p")); assertNull(accountOf("a b", "u", "p")) }
}
