package ev.iptv.box.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class InviteTest {
    @Test fun textCarriesWhatAPhoneNeeds() = assertEquals(
        "iptvbox://pair?h=192.168.0.6&p=27800&f=ab_-&k=k1&i=box1", Invite("192.168.0.6", 27800, "ab_-", "k1", "box1").text())
}
