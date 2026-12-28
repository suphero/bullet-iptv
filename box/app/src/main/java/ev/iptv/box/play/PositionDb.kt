package ev.iptv.box.play

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import java.util.concurrent.Executors

/** Keeps the places on disk. Writes on its own thread, so that the picture never waits for the disk. */
class PositionDb(context: Context) : SQLiteOpenHelper(context, "positions.db", null, 2), Shelf {
    private val writer = Executors.newSingleThreadExecutor()
    override fun onCreate(db: SQLiteDatabase) = db.execSQL("create table place (key text primary key, pos integer, dur integer, at integer, rev integer not null default 0) without rowid")
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        db.execSQL("alter table place add column rev integer not null default 0")
        db.execSQL("update place set rev = at") // until now the time was the order
    }

    override fun load(): List<Entry> = try {
        readableDatabase.rawQuery("select key, pos, dur, at, rev from place", null).use { c -> List(c.count) { c.moveToNext(); Entry(c.getString(0), c.getLong(1), c.getLong(2), c.getLong(3), c.getLong(4)) } }
    } catch (e: SQLiteException) { Log.w("BOX", "places not read"); emptyList() }

    override fun put(e: Entry) = writer.execute {
        val v = ContentValues().apply { put("key", e.key); put("pos", e.pos); put("dur", e.dur); put("at", e.at); put("rev", e.rev) }
        try { writableDatabase.insertWithOnConflict("place", null, v, SQLiteDatabase.CONFLICT_REPLACE) } catch (x: SQLiteException) { Log.w("BOX", "place not kept") }
    }
}
