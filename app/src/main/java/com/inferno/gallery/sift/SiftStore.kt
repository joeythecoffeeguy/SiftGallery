package com.inferno.gallery.sift

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Sift keeps its results in a small database of its own ("sift.db"), apart from the gallery's
 * main database, so the main database's layout is exactly the upstream one.
 */
class SiftStore private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "sift.db", null, 2) {

    data class Row(
        val mediaId: Long,
        val explicit: Float,
        val suggestive: Float,
        val dateModified: Long,
        val size: Long,
        val cleared: Boolean
    )

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS flags (
                media_id INTEGER NOT NULL PRIMARY KEY,
                p_explicit REAL NOT NULL,
                p_suggestive REAL NOT NULL,
                date_modified INTEGER NOT NULL,
                size INTEGER NOT NULL,
                cleared INTEGER NOT NULL DEFAULT 0,
                scanned_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    // Results made by an older set of models are thrown away; the next scan redoes them.
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS flags")
        onCreate(db)
    }

    @Synchronized
    fun all(): List<Row> {
        val out = ArrayList<Row>()
        readableDatabase.rawQuery(
            "SELECT media_id, p_explicit, p_suggestive, date_modified, size, cleared FROM flags",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out += Row(c.getLong(0), c.getFloat(1), c.getFloat(2), c.getLong(3), c.getLong(4), c.getInt(5) != 0)
            }
        }
        return out
    }

    /** Saves results. A "not this" mark made by the person is kept while the file is unchanged. */
    @Synchronized
    fun upsert(rows: List<Row>) {
        if (rows.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            val now = System.currentTimeMillis()
            for (r in rows) {
                val v = ContentValues().apply {
                    put("media_id", r.mediaId)
                    put("p_explicit", r.explicit)
                    put("p_suggestive", r.suggestive)
                    put("date_modified", r.dateModified)
                    put("size", r.size)
                    put("cleared", if (r.cleared) 1 else 0)
                    put("scanned_at", now)
                }
                db.insertWithOnConflict("flags", null, v, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun setCleared(ids: Collection<Long>, cleared: Boolean) {
        if (ids.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            val v = ContentValues().apply { put("cleared", if (cleared) 1 else 0) }
            for (id in ids) db.update("flags", v, "media_id = ?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun delete(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (id in ids) db.delete("flags", "media_id = ?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun clear() {
        writableDatabase.delete("flags", null, null)
    }

    companion object {
        @Volatile
        private var instance: SiftStore? = null

        fun get(context: Context): SiftStore =
            instance ?: synchronized(this) {
                instance ?: SiftStore(context).also { instance = it }
            }
    }
}
