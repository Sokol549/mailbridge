package io.github.sokol549.mailbridge.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class Contact(
    val email: String,
    val name: String,
    val fingerprint: String?,
    val pubkey: String?,
    val repliedHandshake: Boolean,
    val isBot: Boolean,
)

data class Msg(
    val id: Long,
    val chat: String,
    val outgoing: Boolean,
    val text: String,
    val time: Long,
    val status: Int, // 0 = pending key, 1 = sent, 2 = failed, 3 = received
)

data class ChatRow(
    val contact: Contact,
    val lastText: String,
    val lastTime: Long,
    val outgoing: Boolean,
    val unread: Int,
)

class Db(context: Context) : SQLiteOpenHelper(context, "mailbridge.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE contacts(
               email TEXT PRIMARY KEY,
               name TEXT NOT NULL,
               fingerprint TEXT,
               pubkey TEXT,
               replied INTEGER DEFAULT 0,
               is_bot INTEGER DEFAULT 0,
               unread INTEGER DEFAULT 0)"""
        )
        db.execSQL(
            """CREATE TABLE messages(
               id INTEGER PRIMARY KEY AUTOINCREMENT,
               chat TEXT NOT NULL,
               outgoing INTEGER NOT NULL,
               text TEXT NOT NULL,
               time INTEGER NOT NULL,
               status INTEGER NOT NULL)"""
        )
        db.execSQL("CREATE INDEX idx_messages_chat ON messages(chat, time)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    private fun contactRow(cur: Cursor): Contact = Contact(
        email = cur.getString(0),
        name = cur.getString(1),
        fingerprint = if (cur.isNull(2)) null else cur.getString(2),
        pubkey = if (cur.isNull(3)) null else cur.getString(3),
        repliedHandshake = cur.getInt(4) == 1,
        isBot = cur.getInt(5) == 1,
    )

    // -- contacts -------------------------------------------------------------
    fun upsertContact(c: Contact) {
        val cv = ContentValues().apply {
            put("email", c.email)
            put("name", c.name)
            put("fingerprint", c.fingerprint)
            put("pubkey", c.pubkey)
            put("replied", if (c.repliedHandshake) 1 else 0)
            put("is_bot", if (c.isBot) 1 else 0)
        }
        writableDatabase.insertWithOnConflict(
            "contacts", null, cv, SQLiteDatabase.CONFLICT_IGNORE
        )
    }

    fun getContact(email: String): Contact? {
        readableDatabase.rawQuery(
            "SELECT email,name,fingerprint,pubkey,replied,is_bot FROM contacts WHERE email=?",
            arrayOf(email)
        ).use { cur ->
            if (cur.moveToFirst()) return contactRow(cur)
        }
        return null
    }

    fun setContactKey(email: String, fingerprint: String, pubkey: String) {
        val cv = ContentValues().apply {
            put("fingerprint", fingerprint)
            put("pubkey", pubkey)
        }
        writableDatabase.update("contacts", cv, "email=?", arrayOf(email))
    }

    fun markHandshakeReplied(email: String) {
        writableDatabase.execSQL("UPDATE contacts SET replied=1 WHERE email=?", arrayOf(email))
    }

    fun listContacts(): List<Contact> {
        val out = mutableListOf<Contact>()
        readableDatabase.rawQuery(
            "SELECT email,name,fingerprint,pubkey,replied,is_bot FROM contacts", null
        ).use { cur ->
            while (cur.moveToNext()) out += contactRow(cur)
        }
        return out
    }

    fun addUnread(chat: String) {
        writableDatabase.execSQL("UPDATE contacts SET unread=unread+1 WHERE email=?", arrayOf(chat))
    }

    fun resetUnread(chat: String) {
        writableDatabase.execSQL("UPDATE contacts SET unread=0 WHERE email=?", arrayOf(chat))
    }

    // -- messages -------------------------------------------------------------
    fun insertMessage(chat: String, outgoing: Boolean, text: String, time: Long, status: Int): Long {
        val cv = ContentValues().apply {
            put("chat", chat)
            put("outgoing", if (outgoing) 1 else 0)
            put("text", text)
            put("time", time)
            put("status", status)
        }
        return writableDatabase.insert("messages", null, cv)
    }

    private fun msgRow(cur: Cursor): Msg = Msg(
        id = cur.getLong(0),
        chat = cur.getString(1),
        outgoing = cur.getInt(2) == 1,
        text = cur.getString(3),
        time = cur.getLong(4),
        status = cur.getInt(5),
    )

    private val MSG_COLS = "id,chat,outgoing,text,time,status"

    fun messages(chat: String): List<Msg> {
        val out = mutableListOf<Msg>()
        readableDatabase.rawQuery(
            "SELECT $MSG_COLS FROM messages WHERE chat=? ORDER BY time ASC, id ASC",
            arrayOf(chat)
        ).use { cur ->
            while (cur.moveToNext()) out += msgRow(cur)
        }
        return out
    }

    fun pendingMessages(chat: String): List<Msg> {
        val out = mutableListOf<Msg>()
        readableDatabase.rawQuery(
            "SELECT $MSG_COLS FROM messages WHERE chat=? AND status=0 ORDER BY time ASC",
            arrayOf(chat)
        ).use { cur ->
            while (cur.moveToNext()) out += msgRow(cur)
        }
        return out
    }

    fun setMessageStatus(id: Long, status: Int) {
        val cv = ContentValues().apply { put("status", status) }
        writableDatabase.update("messages", cv, "id=?", arrayOf(id.toString()))
    }

    // -- chat list --------------------------------------------------------------
    fun listChats(): List<ChatRow> {
        val out = mutableListOf<ChatRow>()
        readableDatabase.rawQuery(
            """SELECT c.email,c.name,c.fingerprint,c.pubkey,c.replied,c.is_bot,
                      IFNULL(m.text,''), IFNULL(m.time,0), IFNULL(m.outgoing,0), c.unread
               FROM contacts c
               LEFT JOIN messages m ON m.id = (SELECT MAX(id) FROM messages x WHERE x.chat = c.email)
               ORDER BY IFNULL(m.time,0) DESC, c.name ASC""",
            null
        ).use { cur ->
            while (cur.moveToNext()) {
                out += ChatRow(
                    contact = contactRow(cur),
                    lastText = cur.getString(6),
                    lastTime = cur.getLong(7),
                    outgoing = cur.getInt(8) == 1,
                    unread = cur.getInt(9),
                )
            }
        }
        return out
    }
}
