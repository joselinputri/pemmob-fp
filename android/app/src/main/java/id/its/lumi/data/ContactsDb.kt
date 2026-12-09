package id.its.lumi.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Kontak darurat disimpan di SQLite (materi P04) supaya tetap bisa dipakai tanpa internet:
 * saat SOS sinyal sering jelek, dan tombol SMS/WhatsApp ke kontak tidak boleh menunggu server.
 * Server tetap jadi salinan utama (dipakai untuk notifikasi); tabel ini cermin lokalnya.
 */
class ContactsDb(ctx: Context) : SQLiteOpenHelper(ctx, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE (
                $ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $NAMA TEXT NOT NULL,
                $NO_HP TEXT NOT NULL,
                $GUARDIAN INTEGER NOT NULL DEFAULT 1,
                $LIVE_AUDIO INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS $TABLE")
        onCreate(db)
    }

    private fun values(c: Contact) = ContentValues().apply {
        put(NAMA, c.name)
        put(NO_HP, c.phone)
        put(GUARDIAN, if (c.isGuardian) 1 else 0)
        put(LIVE_AUDIO, if (c.allowLiveAudio) 1 else 0)
    }

    /** Create */
    fun insert(c: Contact): Long = writableDatabase.insert(TABLE, null, values(c))

    /** Read: urut sesuai waktu ditambahkan. */
    fun all(): List<Contact> {
        val out = ArrayList<Contact>()
        readableDatabase.rawQuery("SELECT $ID, $NAMA, $NO_HP, $GUARDIAN, $LIVE_AUDIO FROM $TABLE ORDER BY $ID", null).use { cur ->
            while (cur.moveToNext()) {
                out += Contact(
                    name = cur.getString(1),
                    phone = cur.getString(2),
                    isGuardian = cur.getInt(3) == 1,
                    allowLiveAudio = cur.getInt(4) == 1,
                    id = cur.getLong(0),
                )
            }
        }
        return out
    }

    /** Update */
    fun update(c: Contact): Int = writableDatabase.update(TABLE, values(c), "$ID = ?", arrayOf(c.id.toString()))

    /** Delete */
    fun delete(id: Long): Int = writableDatabase.delete(TABLE, "$ID = ?", arrayOf(id.toString()))

    /** Samakan isi tabel dengan daftar dari server (satu transaksi). */
    fun replaceAll(list: List<Contact>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(TABLE, null, null)
            list.forEach { db.insert(TABLE, null, values(it)) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun clear() { writableDatabase.delete(TABLE, null, null) }

    companion object {
        const val DB_NAME = "lumi.db"
        const val DB_VERSION = 1
        const val TABLE = "kontak"
        const val ID = "id"
        const val NAMA = "nama"
        const val NO_HP = "no_hp"
        const val GUARDIAN = "is_guardian"
        const val LIVE_AUDIO = "allow_live_audio"
    }
}
