package ev.iptv.box.link

import org.junit.Assert.*
import org.junit.Test

class PhonesTest {
    private class Memory : Store { var text = ""; override fun read() = text; override fun write(text: String) { this.text = text } }
    private val s = Memory()

    @Test fun storedPhonesDoNotContainTheToken() {
        val added = Phones(s).add("iPhone")
        assertFalse(s.text.contains(added.token))
        assertEquals("iPhone", Phones(s).check(added.token)?.name)
    }
    @Test fun aWrongTokenIsNobody() { Phones(s).add("iPhone"); assertNull(Phones(s).check("x")); assertNull(Phones(s).check("")) }
    @Test fun removingOnePhoneKeepsTheOther() {
        val p = Phones(s); val a = p.add("A"); val b = p.add("B")
        assertTrue(p.remove(a.id)); assertFalse(p.remove(a.id))
        assertNull(p.check(a.token)); assertEquals(b.id, Phones(s).check(b.token)?.id)
    }
    @Test fun namesAreCleanedAndShortened() {
        val p = Phones(s); p.add("a\nb\t" + "x".repeat(100)); p.add("  ")
        assertEquals("a b " + "x".repeat(36), p.all()[0].name); assertEquals("Telefon", p.all()[1].name)
        assertEquals(2, Phones(s).all().size)
    }
    @Test fun aDamagedFileMeansNoPhonesInsteadOfACrash() { s.text = "{broken"; assertEquals(0, Phones(s).all().size) }
}
