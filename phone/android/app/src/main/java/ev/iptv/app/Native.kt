package ev.iptv.app

/** The list store and the picture queue in C. Registered by the library itself. */
object Native {
    const val LIST_READY = 1; const val LIST_MISSING = 2; const val POSTER = 3; const val SCROLL_TEST = 4; const val OPEN_TAB = 5
    const val LIST_NEWS = 6
    const val ASK_CHOOSE = 1
    const val ASK_ACCEPT = 2
    const val ASK_DISCARD = 3
    const val ASK_SCAN = 4
    const val ASK_PRIVACY = 5
    const val ASK_LICENCES = 6
    const val LINK = 7
    const val GUIDE_READY = 11
    const val TAKING = 7
    const val UNREADABLE = 8

    /** How much larger the screen is drawn for letters of [percent] on a window whose shorter side is [side] dp. */
    /** For measuring: this address for every entry of the list. Whatever happens then is not kept. */
    @JvmStatic external fun instead(address: String)
    @JvmStatic external fun zoom(percent: Int, side: Float): Float
    /** 0 opened, 1 there is none, 2 cannot be read now. */
    @JvmStatic external fun listOpen(dir: String): Int
    /** Changes to the list of another folder; the same numbers. */
    @JvmStatic external fun listUse(dir: String): Int
    /** The verdict, or -1 when the file could not be taken in. 0 and 1 wait for [listAccept] or [listDiscard].
        [announced] is the length the sender gave, -1 when unknown, -2 for a file of this device.
        [answer] is the file with what the account said to [coversUrl], for a list that came from its address.
        [counts] gets how many entries there were and are. */
    @JvmStatic external fun listOffer(dir: String, file: String, announced: Long, answer: String?, counts: LongArray): Int
    /** The list in use as it was given, or null. Read it on the worker or before two more lists were accepted. */
    @JvmStatic external fun listBytes(): java.nio.ByteBuffer?
    @JvmStatic external fun listDiscard(dir: String)

    /** Where the account behind a list's address can be asked when it ends; empty for any other address. Never to be logged. */
    @JvmStatic external fun endsUrl(address: ByteArray): ByteArray
    /** Where the same account tells about its series. */
    @JvmStatic external fun coversUrl(address: ByteArray): ByteArray
    /** The end by its answer in seconds since 1970, 0 when there is none; -1 when it says nothing, -2 when the account is refused. */
    @JvmStatic external fun endsIn(answer: ByteArray): Long

    /** Makes the small guide out of [files]; [out] stays as it is without a good one. A place in [Lists.GUIDE_WHY]. */
    @JvmStatic external fun guideMake(files: Array<String>, nowS: Long, pastS: Long, out: String): Int
    /** The same for a small guide that the box made. */
    @JvmStatic external fun guideTake(file: String, out: String): Int

    /** Called by the screens, on the thread that draws. */
    @JvmStatic fun ask(what: Int) = MainActivity.ask(what)
    @JvmStatic fun link(op: Int, gen: Int, data: ByteArray) = MainActivity.link(op, gen, data)
    @JvmStatic external fun listAccept(dir: String): Int
    /** The payload of LIST_READY, or null without a list. */
    @JvmStatic external fun listReady(): ByteArray?
    /** Waits. Fills [rec] with the entry and the version of its list and returns its address, or null when it has none. */
    /** The address of a picture in the list, or null. */
    @JvmStatic external fun picture(version: Int, at: Int, len: Int): String?
    @JvmStatic external fun nextPoster(rec: IntArray): String?
}
