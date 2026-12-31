package ev.iptv.box

import ev.iptv.box.link.Careful
import ev.iptv.box.link.Phone
import ev.iptv.box.link.Phones
import ev.iptv.box.link.Store
import ev.iptv.box.data.Shared
import ev.iptv.box.play.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RemoteTest {
    private class Fake : Machine {
        var now = Status(); val did = ArrayList<String>(); val waits = ArrayList<Long>(); var closing: (() -> Unit)? = null; var holdStop = false
        lateinit var changed: (Status) -> Unit
        fun set(s: Status) { now = s; changed(s) }
        override fun play(item: Item, from: Long, wait: Long) { did += "play ${item.key} $from"; waits += wait; set(Status(item, Phase.OPENING, pos = from, dur = if (item.live) 0 else HOUR)) }
        override fun pause() { did += "pause"; if (now.phase != Phase.ENDED) set(now.copy(phase = Phase.PAUSED)) }
        override fun resume() { did += "resume"; set(now.copy(phase = Phase.PLAYING)) }
        override fun seek(ms: Long) { did += "seek $ms"; now = now.copy(pos = ms) }
        override fun audio(id: Int) { did += "audio $id" }
        override fun subtitle(id: Int) { did += "subtitle $id" }
        override fun stop(done: () -> Unit) { did += "stop"; now = Status(); /* the real player says nothing either */ if (holdStop) closing = done else done() }
        override fun park() { did += "park" }
        override fun status() = now
    }
    private val fake = Fake()
    private val sent = ArrayList<JSONObject>(); private val dropped = ArrayList<String>()
    private val timers = ArrayList<Pair<Long, () -> Unit>>(); private var t = 0L
    private val phones = Phones(object : Store { override fun read() = ""; override fun write(text: String) {} })
    private val me = phones.add("iPhone").id
    private val loud = object : Loudness { override var level = 40 }
    private val shelf = object : Shelf { override fun load() = emptyList<Entry>(); override fun put(e: Entry) {} }
    private val positions = Positions(shelf) { t }
    private val shared = Shared(object : Store { override fun read() = ""; override fun write(text: String) {} })
    private val r = Remote(fake, loud, phones, positions, shared, cast = { sent += it }, drop = { dropped += it }, front = { fake.did += "front" }, able = { able },
        later = { ms, f -> val e = (t + ms) to f; timers += e; { timers -= e } })
    init { fake.changed = r::changed }

    /** Whether the app is in front, or can come there. */
    private var able = true
    private fun pass(ms: Long) { val end = t + ms; while (true) { val e = timers.filter { it.first <= end }.minByOrNull { it.first } ?: break; timers -= e; t = e.first; e.second() }; t = end }
    private fun say(text: String): JSONObject? { var a: JSONObject? = null; r.handle(Phone(me, "iPhone"), JSONObject(text).put("n", 7)) { a = it }; return a }
    private fun item(k: String, live: Boolean = false) = JSONObject().put("key", k).put("title", "T$k").put("sub", "S1").put("url", "http://secret.example/$k").put("live", live)
    private fun play(vararg k: String, index: Int = 0, live: Boolean = false, from: Long? = null) =
        say(JSONObject().put("t", "play").put("items", JSONArray(k.map { item(it, live) })).put("index", index).apply { from?.let { put("from", it) } }.toString())
    private fun why(a: JSONObject?) = a!!.also { assertEquals("error", it.getString("t")); assertEquals(7, it.getInt("n")) }.getString("why")
    private fun ok(a: JSONObject?) { assertEquals("ok", a!!.getString("t")); assertEquals(7, a.getInt("n")) }

    @Test fun anUnknownCommandIsRefused() = assertEquals("unknown", why(say("""{"t":"dance"}""")))
    @Test fun missingAndWrongFieldsAreRefused() {
        assertEquals("bad", why(say("""{"t":"play"}""")))
        assertEquals("bad", why(say("""{"t":"play","items":[],"index":0}""")))
        assertEquals("bad", why(play("a", index = 1)))
        assertEquals("bad", why(say("""{"t":"play","index":0,"items":[{"key":"a","title":"A","url":"file:///data/x"}]}""")))
        play("a"); assertEquals("bad", why(say("""{"t":"seek"}"""))); assertEquals("bad", why(say("""{"t":"seek","pos":"x"}"""))); assertEquals("bad", why(say("""{"t":"volume","level":900}""")))
    }
    @Test fun playComesToTheFrontAndAnswers() { ok(play("a")); assertEquals(listOf("front", "play a 0"), fake.did) }
    /** From Android 10 on: sound over another app helps nobody. */
    @Test fun whatCannotBeSeenIsNotOpened() {
        able = false; assertEquals("behind", why(play("a", "b"))); assertEquals(emptyList<String>(), fake.did); assertFalse(r.busy)
        sent.last().run { assertEquals("state", getString("t")); assertEquals("failed", getString("phase")); assertEquals("behind", getString("why")); assertEquals("a", getString("key")); assertEquals("Ta", getString("title")) }
        able = true; ok(play("a", "b")); r.covered(); fake.did.clear(); able = false
        for (c in listOf("resume", "next")) assertEquals(c, "behind", why(say("""{"t":"$c"}"""))); assertEquals(emptyList<String>(), fake.did)
    }
    @Test fun onlyFromAndroid10OnTheAppStaysBehind() { assertTrue(Awake.able(28, false)); assertTrue(Awake.able(29, true)); assertFalse(Awake.able(29, false)); assertFalse(Awake.able(36, false)) }
    @Test fun commandsWithoutAnythingPlayingSaySo() { for (c in listOf("pause", "resume", "next", "prev")) assertEquals(c, "idle", why(say("""{"t":"$c"}"""))) }
    @Test fun aChannelCannotBeWound() { play("a", live = true); assertEquals("live", why(say("""{"t":"seek","pos":5}"""))); assertEquals("live", why(say("""{"t":"skip","delta":5}"""))) }
    @Test fun skippingCountsFromHere() { play("a", from = 100_000); ok(say("""{"t":"skip","delta":-10000}""")); assertTrue("seek 90000" in fake.did) }
    @Test fun stopAnswersOnlyWhenTheConnectionIsClosed() {
        play("a"); fake.holdStop = true
        assertNull(say("""{"t":"stop"}""")); var a: JSONObject? = null
        r.handle(Phone(me, "x"), JSONObject("""{"t":"stop","n":7}""")) { a = it }; assertNull(a); fake.closing!!(); ok(a)
    }
    @Test fun phonesNeverSeeAnAddress() { play("a", "b"); fake.set(fake.now.copy(phase = Phase.PLAYING)); assertTrue(sent.isNotEmpty()); assertFalse((sent + r.state()).any { "secret" in it.toString() }) }
    @Test fun everyoneHearsWhatOnePhoneDid() {
        play("a"); sent.clear(); say("""{"t":"pause"}"""); assertEquals("paused", sent.last().getString("phase"))
        sent.clear(); say("""{"t":"volume","level":55}"""); assertEquals(55, sent.last().getInt("vol")); assertEquals(55, loud.level)
    }
    @Test fun statesAreNumbered() { play("a"); say("""{"t":"pause"}"""); val s = sent.map { it.getLong("seq") }; assertEquals(s.sorted().distinct(), s) }
    @Test fun whilePlayingTheTimeIsToldEveryFiveSeconds() {
        play("a"); say("""{"t":"resume"}"""); sent.clear(); pass(15_000); assertEquals(3, sent.size)
        say("""{"t":"pause"}"""); sent.clear(); pass(60_000); assertEquals(0, sent.size)
    }
    @Test fun goesOnWhereItWasLeftUnlessAskedOtherwise() {
        play("a"); fake.set(fake.now.copy(phase = Phase.PLAYING, pos = 700_000)); say("""{"t":"stop"}""")
        play("a"); assertEquals("play a 700000", fake.did.last()); play("a", from = 0); assertEquals("play a 0", fake.did.last())
    }
    @Test fun thePlaceIsKeptWhilePlaying() { play("a"); fake.set(fake.now.copy(phase = Phase.PLAYING, pos = 700_000)); pass(10_000); assertEquals(700_000, positions.resume("a")) }
    @Test fun aFilmThatNeverStartedKeepsItsOldPlace() {
        positions.save("a", 700_000, HOUR); play("a"); fake.set(Status(fake.now.item, Phase.FAILED, Why.UNAVAILABLE)); say("""{"t":"stop"}"""); assertEquals(700_000, positions.resume("a"))
    }
    @Test fun aChannelKeepsNoPlace() { play("a", live = true); fake.set(fake.now.copy(phase = Phase.PLAYING, pos = 700_000)); say("""{"t":"stop"}"""); assertEquals(0, positions.since(0).size) }

    private fun ended() = fake.set(fake.now.copy(phase = Phase.ENDED, pos = HOUR))
    @Test fun theNextEpisodeStartsAfterTenSecondsWithoutAnyPhone() {
        play("a", "b"); ended(); assertEquals(10, r.state().getInt("countdown")); assertEquals("Tb", r.state().getString("next"))
        pass(9_900); assertFalse("play b 0" in fake.did); pass(200); assertTrue("play b 0" in fake.did); assertFalse(r.state().has("countdown"))
        assertTrue(positions.since(0).single { it.key == "a" }.watched)
    }
    @Test fun afterTheLastEpisodeNothingStarts() { play("a", "b", index = 1); ended(); assertFalse(r.state().has("countdown")); pass(60_000); assertEquals("play b 0", fake.did.last()) }
    @Test fun theCountdownCanBeStopped() {
        for (c in listOf("""{"t":"cancel_next"}""", """{"t":"stop"}""", """{"t":"seek","pos":0}""")) { play("a", "b", from = 0); ended(); ok(say(c)); fake.did.clear(); pass(30_000); assertFalse(c, "play b 0" in fake.did) }
    }
    @Test fun nextAndPreviousWalkTheList() { play("a", "b", "c", index = 1); ok(say("""{"t":"next"}""")); assertEquals("play c 0", fake.did.last()); assertEquals("end", why(say("""{"t":"next"}"""))); ok(say("""{"t":"prev"}""")); assertEquals("play b 0", fake.did.last()) }

    private val hours = 3 * 3_600_000L
    private fun plays(vararg k: String, live: Boolean = false) { play(*k, live = live); fake.set(fake.now.copy(phase = Phase.PLAYING)); fake.did.clear() }
    @Test fun afterThreeHoursAloneTheTvAsks() { plays("a", live = true); pass(hours - 1000); assertFalse(r.asking); pass(2000); assertTrue(r.asking); assertFalse("stop" in fake.did) }
    @Test fun withoutAnAnswerItStopsAfterTwoMinutes() {
        plays("a", live = true); pass(hours + 119_000); assertFalse("stop" in fake.did); pass(2000)
        assertTrue("stop" in fake.did); assertFalse(r.asking); assertEquals("idle", sent.last().getString("phase"))
    }
    @Test fun aKeyAnswersAndThreeHoursBeginAnew() {
        plays("a", live = true); pass(hours + 60_000); r.here(); assertFalse(r.asking)
        pass(hours - 1000); assertFalse(r.asking); assertFalse("stop" in fake.did); pass(2000); assertTrue(r.asking)
    }
    @Test fun theTvIsToldWhenTheQuestionComesAndGoes() {
        plays("a", live = true); val shown = ArrayList<Boolean>(); r.onState = { _, _, _ -> shown += r.asking }
        pass(hours); assertTrue(shown.last()); r.here(); assertFalse(shown.last())
    }
    @Test fun whatAPersonDoesOnAPhoneAnswersToo() {
        for (c in listOf("""{"t":"volume","level":30}""", """{"t":"pause"}""", """{"t":"resume"}""")) { plays("a", live = true); pass(hours + 1000); assertTrue(r.asking); ok(say(c)); assertFalse(c, r.asking) }
    }
    /** A phone in a pocket connects again and asks for these by itself. */
    @Test fun whatAPhoneAsksByItselfIsNoAnswer() {
        plays("a", live = true); pass(hours - 60_000)
        for (c in listOf("positions", "shared", "phones", "numbers")) say("""{"t":"$c"}"""); say("""{"t":"subsize","size":2}"""); say("""{"t":"speak","lang":"tr"}""")
        pass(61_000); assertTrue(r.asking)
    }
    @Test fun episodesThatFollowByThemselvesAreNoAnswer() {
        play("a", "b", from = 0); fake.set(fake.now.copy(phase = Phase.PLAYING)); pass(hours - 60_000); ended(); pass(11_000)
        assertEquals("play b 0", fake.did.last()); fake.set(fake.now.copy(phase = Phase.PLAYING)); pass(50_000); assertTrue(r.asking)
    }
    @Test fun whenNothingPlaysNothingIsAsked() { plays("a", live = true); say("""{"t":"stop"}"""); fake.did.clear(); pass(2 * hours); assertFalse(r.asking); assertFalse("stop" in fake.did) }
    @Test fun aStopEndsTheQuestion() { plays("a", live = true); pass(hours + 1000); r.stop(); assertFalse(r.asking); fake.did.clear(); pass(hours); assertFalse("stop" in fake.did) }
    @Test fun aFilmStoppedThatWayKeepsItsPlace() { plays("a"); fake.now = fake.now.copy(pos = 700_000); pass(hours + 121_000); assertTrue("stop" in fake.did); assertEquals(700_000, positions.resume("a")) }

    @Test fun theHoursCanBeChosen() { val kept = ArrayList<Int>(); r.onAlone = { kept += it }; plays("a", live = true); r.leave(1); assertEquals(1, r.alone); assertEquals(listOf(1), kept); pass(3_599_000); assertFalse(r.asking); pass(2000); assertTrue(r.asking) }
    @Test fun askingCanBeTurnedOff() { plays("a", live = true); r.leave(0); pass(24 * 3_600_000L); assertFalse(r.asking); assertFalse("stop" in fake.did); r.here(); pass(24 * 3_600_000L); assertFalse(r.asking) }

    /** The TV was turned off: the connection is free at once, and turning it on again finds what was on. */
    @Test fun aTvTurnedOffPausesAndFreesTheConnection() {
        for (live in listOf(true, false)) { plays("a", live = live); sent.clear(); r.dark(); assertEquals(listOf("pause", "park"), fake.did); assertEquals("paused", sent.last().getString("phase")) }
        pass(16 * 60_000L); assertTrue("stop" in fake.did)
    }
    @Test fun aFilmPausedBeforeTheTvWentOffLosesItsConnectionToo() { plays("a"); say("""{"t":"pause"}"""); fake.did.clear(); r.dark(); assertEquals(listOf("park"), fake.did) }
    @Test fun whatIsOnlyOpeningStopsWithTheTv() { play("a"); fake.did.clear(); r.dark(); assertEquals(listOf("stop"), fake.did); assertEquals("idle", sent.last().getString("phase")) }
    @Test fun noNextEpisodeForATvThatIsOff() { play("a", "b", from = 0); ended(); fake.did.clear(); r.dark(); pass(60_000); assertEquals(listOf("stop"), fake.did); assertFalse(r.busy) }
    @Test fun aFilmKeepsItsPlaceWhenTheTvGoesOff() { plays("a"); fake.now = fake.now.copy(pos = 700_000); r.dark(); assertEquals(700_000, positions.resume("a")) }
    @Test fun aTvTurnedOffWithNothingPlayingIsNothing() { r.dark(); assertEquals(emptyList<String>(), fake.did); assertEquals(0, sent.size) }

    @Test fun phonesListsNamesAndSaysWhichOneAsks() { val a = say("""{"t":"phones"}""")!!.getJSONArray("phones"); assertEquals("iPhone", a.getJSONObject(0).getString("name")); assertTrue(a.getJSONObject(0).getBoolean("me")) }
    @Test fun aRemovedPhoneIsForgottenBeforeItIsCut() {
        val other = phones.add("Tablet").id; ok(say("""{"t":"unpair","id":"$other"}""")); pass(1000); assertEquals(listOf(other), dropped); assertEquals(1, phones.all().size)
        assertEquals("bad", why(say("""{"t":"unpair","id":"nobody"}""")))
    }
    @Test fun aPhoneMayRemoveItselfAndStillGetsItsAnswer() { ok(say("""{"t":"unpair","id":"$me"}""")); assertEquals(0, dropped.size); pass(1000); assertEquals(listOf(me), dropped) }

    @Test fun aCoveredChannelStopsAndACoveredFilmWaitsAMinute() {
        play("a", live = true); r.covered(); assertEquals("stop", fake.did.last())
        play("a"); r.covered(); assertEquals("pause", fake.did.last()); pass(59_000); assertEquals("pause", fake.did.last()); pass(2_000); assertEquals("stop", fake.did.last())
        play("a"); r.covered(); r.uncovered(); pass(120_000); assertEquals("pause", fake.did.last())
    }
    @Test fun everyoneHearsAStopWhateverWasGoingOn() {
        for (p in listOf(Phase.PLAYING, Phase.PAUSED, Phase.OPENING, Phase.ENDED, Phase.FAILED)) {
            play("a", from = 0); fake.set(fake.now.copy(phase = p)); sent.clear(); shownIdle = false
            say("""{"t":"stop"}"""); assertEquals("$p", "idle", sent.last().getString("phase")); assertTrue(shownIdle)
            sent.clear(); pass(60_000); assertEquals("quiet after $p", 0, sent.size)
        }
    }
    private var shownIdle = false
    init { r.onState = { s, _, _ -> shownIdle = s.item == null } }
    @Test fun aCoveredFilmThatEndsIsToldToo() { play("a"); r.covered(); sent.clear(); pass(61_000); assertEquals("idle", sent.last().getString("phase")) }
    @Test fun aLongPauseFreesTheConnectionAndLaterTheScreen() {
        play("a"); fake.set(fake.now.copy(phase = Phase.PLAYING, pos = 700_000)); say("""{"t":"pause"}""")
        pass(170_000); assertFalse("park" in fake.did); pass(20_000); assertTrue("park" in fake.did); assertFalse("stop" in fake.did)
        pass(15 * 60_000L); assertTrue("stop" in fake.did); assertEquals(700_000, positions.resume("a"))
    }
    @Test fun goingOnEndsTheWait() { play("a"); say("""{"t":"pause"}"""); pass(100_000); say("""{"t":"resume"}"""); pass(3_600_000); assertFalse("park" in fake.did || "stop" in fake.did) }
    @Test fun endAndFailureDoNotStayOnTheScreen() { for (p in listOf(Phase.ENDED, Phase.FAILED)) { fake.did.clear(); play("a"); fake.set(fake.now.copy(phase = p)); pass(16 * 60_000L); assertTrue("$p", "stop" in fake.did) } }
    @Test fun nextComesToTheFrontToo() { play("a", "b"); r.covered(); fake.did.clear(); say("""{"t":"next"}"""); assertEquals(listOf("front", "play b 0"), fake.did) }
    @Test fun pauseStopsTheCountdownAndResumeSkipsIt() {
        play("a", "b", from = 0); ended(); ok(say("""{"t":"pause"}""")); assertFalse(r.state().has("countdown"))
        play("a", "b", from = 0); ended(); ok(say("""{"t":"resume"}""")); assertEquals("play b 0", fake.did.last())
        play("a", "b", from = 0); ended(); r.toggle(); assertEquals("play b 0", fake.did.last())
    }
    @Test fun aStoppedCountdownDoesNotComeBack() { play("a", "b", from = 0); ended(); say("""{"t":"cancel_next"}"""); fake.set(fake.now.copy(why = null)); assertFalse(r.state().has("countdown")) }
    private companion object { const val HOUR = 3_600_000L }

    @Test fun aFavouriteReachesEveryPhone() {
        ok(say("""{"t":"fav","key":"1:5:1:0:Film","on":true}"""))
        val m = sent.single { it.getString("t") == "shared" }; assertEquals("1:5:1:0:Film", m.getJSONArray("fav").getString(0))
        sent.clear(); ok(say("""{"t":"fav","key":"1:5:1:0:Film","on":true}""")); assertEquals(0, sent.size)
    }
    @Test fun sharedAnswersWithItsNumber() { val a = say("""{"t":"shared"}""")!!; assertEquals("shared", a.getString("t")); assertEquals(7, a.getInt("n")); assertEquals(0, a.getJSONArray("fav").length()) }
    @Test fun hidingManyGroupsIsOneChange() {
        ok(say("""{"t":"hide","kind":1,"names":["a","b","c"],"on":true}"""))
        assertEquals(3, sent.single { it.getString("t") == "shared" }.getJSONArray("hidden").length())
    }
    @Test fun aChosenGuideChannelReachesEveryPhoneAndTheTelevision() {
        var told = 0; r.onHouse = { told++ }
        assertEquals(0, say("""{"t":"shared"}""")!!.getJSONArray("picks").length())
        ok(say("""{"t":"guide_pick","key":"k","id":"cok.tr"}"""))
        val p = sent.single { it.getString("t") == "shared" }.getJSONArray("picks").getJSONObject(0)
        assertEquals("k", p.getString("key")); assertEquals("cok.tr", p.getString("id")); assertEquals(1, told)
        assertEquals("bad", why(say("""{"t":"guide_pick","key":"","id":"a"}"""))); assertEquals("bad", why(say("""{"t":"guide_pick","key":"k"}""")))
    }
    @Test fun aBadChangeSaysSo() {
        assertEquals("bad", why(say("""{"t":"fav","on":true}"""))); assertEquals("bad", why(say("""{"t":"hide","kind":9,"names":["a"],"on":true}""")))
        assertEquals("bad", why(say("""{"t":"fav","key":"a"}""")))
    }
    @Test fun aChannelThatPlayedIsRemembered() {
        play("k", live = true); assertEquals(0, shared.json().getJSONArray("recent").length())
        fake.set(fake.now.copy(phase = Phase.PLAYING)); assertEquals("k", shared.json().getJSONArray("recent").getString(0))
        assertEquals(1, sent.count { it.getString("t") == "shared" })
        play("film"); fake.set(fake.now.copy(phase = Phase.PLAYING)); assertEquals(1, shared.json().getJSONArray("recent").length())
    }
    @Test fun aPlaceFromAPhoneIsTaken() {
        ok(say("""{"t":"place","key":"a","pos":700000,"dur":$HOUR,"at":0}""")); assertEquals(700_000, positions.resume("a"))
        ok(say("""{"t":"seen","key":"k"}""")); assertEquals("k", shared.json().getJSONArray("recent").getString(0))
        ok(say("""{"t":"unseen","key":""}""")); assertEquals(0, shared.json().getJSONArray("recent").length())
        assertEquals("bad", why(say("""{"t":"place","key":"a","pos":-5,"dur":1,"at":0}""")))
        // Where somebody is in a film is not news for all; what a row or a page looks like is.
        sent.clear(); ok(say("""{"t":"place","key":"b","pos":700000,"dur":$HOUR,"at":0}""")); assertEquals(0, sent.size)
        ok(say("""{"t":"place","key":"-order","pos":1,"dur":0,"at":5}""")); assertEquals("shared", sent.single().getString("t"))
    }

    @Test fun aPhoneChoosesTheLanguage() {
        val told = mutableListOf<String>(); r.onSpeak = { told += it; Said.speak(it) }
        ok(say("""{"t":"speak","lang":"tr"}""")); assertEquals("tr", r.state().getString("lang"))
        for (bad in listOf("", "../en", "TR")) assertEquals("bad", why(say("""{"t":"speak","lang":"$bad"}""")))
        assertEquals(listOf("tr"), told); Said.speak("en")
    }

    @Test fun aFullDiskDoesNotStopPlaying() {
        val full = object : Store { override fun read() = ""; override fun write(text: String) = throw java.io.IOException("no space") }
        val told = ArrayList<JSONObject>()
        val r = Remote(fake, loud, phones, positions, Shared(Careful(full) { told += JSONObject().put("t", "note").put("why", "full") }), cast = { sent += it }, drop = {}, front = {}, later = { _, _ -> {} })
        var a: JSONObject? = null
        r.handle(Phone(me, "iPhone"), JSONObject("""{"t":"play","n":1,"index":0,"items":[{"key":"k","title":"K","url":"http://h/k","live":true}]}""")) { a = it }
        assertEquals("ok", a!!.getString("t")); assertTrue(fake.did.any { it.startsWith("play k") })
        r.changed(Status(fake.now.item, Phase.PLAYING)); assertEquals(1, told.size)
    }
    @Test fun positionsComeInPages() {
        for (i in 1..2500) positions.given("k$i", 70_000, HOUR, i.toLong())
        val keys = HashSet<String>(); var since = 0L; var pages = 0
        do {
            val m = say("""{"t":"positions","since":$since}""")!!; val all = m.getJSONArray("all"); pages++
            assertTrue(all.length() <= 1000)
            for (i in 0 until all.length()) { keys += all.getJSONObject(i).getString("key"); since = maxOf(since, all.getJSONObject(i).getLong("rev")) }
        } while (m.optBoolean("more"))
        assertEquals(3, pages); assertEquals(2500, keys.size)
    }

    @Test fun theTvsOwnKeysWalkTheListAndStopAtItsEnds() {
        play("a", "b", live = true); fake.did.clear()
        r.surf(-1); assertEquals(emptyList<String>(), fake.did)
        r.surf(1); assertEquals("play b 0", fake.did.last()); r.surf(1); assertEquals("play b 0", fake.did.last())
        assertEquals(1, r.at); assertEquals(listOf("Ta", "Tb"), r.watching.map { it.title })
    }
    /** Pressing on through the channels opens only the last one; its name shows at once. */
    @Test fun aChannelIsOpenedOnceThePressesStop() {
        play("a", "b", "c", live = true); assertEquals(listOf(0L), fake.waits)
        r.surf(1); assertEquals("Tb", r.state().getString("title")); ok(say("""{"t":"next"}""")); ok(say("""{"t":"prev"}"""))
        assertEquals(listOf(0L, 500L, 500L, 500L), fake.waits)
        r.jump(2); assertEquals(0L, fake.waits.last())
    }
    @Test fun anEpisodeIsOpenedAtOnce() {
        play("a", "b", "c"); ok(say("""{"t":"next"}""")); r.surf(-1); ended(); pass(10_000); assertEquals(listOf(0L, 0L, 0L, 0L), fake.waits)
    }
    /** A list that is due would be begun and stopped again in each gap between two episodes. */
    @Test fun theGapBeforeTheNextEpisodeCountsAsPlaying() {
        assertFalse(r.busy); play("a", "b"); assertTrue(r.busy); var told: Boolean? = null; r.onState = { _, _, _ -> told = r.busy }
        ended(); assertTrue(r.busy); assertEquals(true, told); ok(say("""{"t":"cancel_next"}""")); assertEquals(false, told)
        play("b"); ended(); assertFalse(r.busy)
    }
    @Test fun aFilmOfUnknownLengthThatEndedWasWatched() {
        play("a"); fake.set(fake.now.copy(phase = Phase.ENDED, pos = 700_000, dur = 0))
        assertEquals(0, positions.resume("a")); assertTrue(positions.since(0).single().watched)
        say("""{"t":"stop"}"""); assertEquals(0, positions.resume("a"))
    }
    @Test fun theTvPicksAnEpisode() { play("a", "b", "c"); r.jump(2); assertEquals("play c 0", fake.did.last()); r.jump(9); assertEquals("play c 0", fake.did.last()) }
    @Test fun thePhonesHearWhatTheTvsKeysDid() {
        play("a"); fake.set(fake.now.copy(phase = Phase.PLAYING)); sent.clear()
        r.seek(50_000); assertEquals("seek 50000", fake.did.last()); assertEquals(1, sent.size)
        r.choose(true, 4); assertEquals("audio 4", fake.did.last()); r.choose(false, -1); assertEquals("subtitle -1", fake.did.last()); assertEquals(3, sent.size)
    }
    @Test fun theTvsKeysDoNothingWithoutAFilm() { r.seek(5); r.surf(1); r.jump(0); r.choose(true, 1); assertEquals(emptyList<String>(), fake.did) }
    @Test fun theTvsOwnPagesPlayAndKeep() {
        var asked = 0; r.onHouse = { asked++ }
        val a = Item("a", "A", "", "http://x/a", false); val b = Item("b", "B", "", "http://x/b", false)
        r.watch(listOf(a, b), 1, null); assertEquals("play b 0", fake.did.last()); assertEquals("front", fake.did[fake.did.size - 2])
        r.watch(listOf(a), 0, 9000); assertEquals("play a 9000", fake.did.last())
        sent.clear(); r.mine(listOf("a", "b"), true); assertEquals(1, sent.size); assertEquals("shared", sent[0].getString("t")); assertEquals(2, shared.json().getJSONArray("fav").length())
        r.mine(listOf("a", "b"), false); r.mine(listOf("a"), false); assertEquals(2, sent.size); assertEquals(0, shared.json().getJSONArray("fav").length())
        val was = asked; r.off("a"); assertEquals(was + 1, asked)
        // The phones ask for places only when they hear something: what the TV's pages change among them is said.
        sent.clear(); r.off("a"); r.order(true); assertEquals(listOf("shared", "shared"), sent.map { it.getString("t") })
        val e = positions.since(0).single { it.key == "-a" }; assertTrue(e.at >= (positions.since(0).find { it.key == "a" }?.at ?: 0))
    }
}
