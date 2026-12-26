package br.com.kobbo.phup.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import uniffi.phup_crypto.Change

class Snapshot(
    val deviceId: String?,
    val crypto: List<Change>,
    val chats: List<StoredChat>,
    val keysUploadedAt: Long,
    /** Por id da pessoa ou do grupo. */
    val photos: Map<String, StoredPhoto>,
    val backup: StoredBackup,
    val moments: StoredMoments,
    val scheduled: List<StoredScheduled>,
    val lists: List<ChatList>,
    val alerts: AlertSettings,
)

/**
 * O histórico e as chaves deste aparelho. O servidor apaga o que já entregou, então esta é a única cópia.
 *
 * Mensagens e estado da criptografia são gravados juntos: a chave de uma mensagem some depois
 * do uso, e gravar só um dos dois perderia a mensagem para sempre.
 */
interface ChatStore {
    fun load(): Snapshot
    fun save(before: List<StoredChat>, after: List<StoredChat>, crypto: List<Change>)

    /** Aparelho novo: troca as chaves e mantém as conversas. */
    fun startDevice(deviceId: String, chats: List<StoredChat>, crypto: List<Change>)
    fun setKeysUploadedAt(time: Long)
    fun savePhotos(photos: Map<String, StoredPhoto>)
    fun saveBackup(backup: StoredBackup)
    fun saveMoments(moments: StoredMoments)
    fun saveScheduled(scheduled: List<StoredScheduled>)
    fun saveLists(lists: List<ChatList>)
    fun saveAlerts(alerts: AlertSettings)
}

class SqliteChatStore(context: Context, userId: String) : ChatStore {
    private val helper = object : SQLiteOpenHelper(context, fileName(userId), null, 4) {
        // Cada mensagem grava algumas vezes. Assim cada gravação espera o disco uma vez só, e mesmo
        // uma queda de energia não faz as chaves voltarem atrás.
        override fun onConfigure(db: SQLiteDatabase) {
            db.enableWriteAheadLogging()
            db.execSQL("PRAGMA synchronous = FULL")
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
            db.execSQL("CREATE TABLE crypto (key BLOB PRIMARY KEY, value BLOB NOT NULL)")
            db.execSQL("CREATE TABLE chats (id TEXT PRIMARY KEY, data TEXT NOT NULL)")
            db.execSQL(
                """CREATE TABLE messages (
                    chat_id TEXT NOT NULL, seq INTEGER NOT NULL, key TEXT NOT NULL, kind TEXT NOT NULL,
                    mine INTEGER NOT NULL, text TEXT NOT NULL, sent_at INTEGER NOT NULL, server_id INTEGER,
                    failed INTEGER NOT NULL, generation INTEGER NOT NULL, payload BLOB,
                    file TEXT, author TEXT, extras TEXT,
                    PRIMARY KEY (chat_id, seq)
                )""",
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) db.execSQL("ALTER TABLE messages ADD COLUMN file TEXT")
            if (oldVersion < 3) db.execSQL("ALTER TABLE messages ADD COLUMN author TEXT")
            if (oldVersion < 4) db.execSQL("ALTER TABLE messages ADD COLUMN extras TEXT")
        }
    }

    override fun load(): Snapshot {
        val db = helper.readableDatabase
        val meta = db.read("SELECT key, value FROM meta") { getString(0) to getString(1) }.toMap()
        val columns = "chat_id, seq, key, kind, mine, text, sent_at, server_id, failed, generation, payload, file, author, extras"
        val messages = db.read("SELECT $columns FROM messages ORDER BY chat_id, seq") { getString(0) to readMessage() }
            .groupBy({ it.first }, { it.second })
        return Snapshot(
            deviceId = meta["device_id"],
            crypto = db.read("SELECT key, value FROM crypto") { Change(getBlob(0), getBlob(1)) },
            chats = db.read("SELECT data FROM chats") { ApiJson.decodeFromString<StoredChat>(getString(0)) }
                .map { it.copy(messages = messages[it.id].orEmpty()) },
            keysUploadedAt = meta["keys_uploaded_at"]?.toLong() ?: 0,
            photos = meta["photos"]?.let { ApiJson.decodeFromString<Map<String, StoredPhoto>>(it) }.orEmpty(),
            backup = meta["backup"]?.let { ApiJson.decodeFromString<StoredBackup>(it) } ?: StoredBackup(),
            moments = meta["moments"]?.let { ApiJson.decodeFromString<StoredMoments>(it) } ?: StoredMoments(),
            scheduled = meta["scheduled"]?.let { ApiJson.decodeFromString<List<StoredScheduled>>(it) }.orEmpty(),
            lists = meta["lists"]?.let { ApiJson.decodeFromString<List<ChatList>>(it) }.orEmpty(),
            alerts = meta["alerts"]?.let { ApiJson.decodeFromString<AlertSettings>(it) } ?: AlertSettings(),
        )
    }

    override fun save(before: List<StoredChat>, after: List<StoredChat>, crypto: List<Change>) =
        transaction { write(it, before, after, crypto) }

    override fun startDevice(deviceId: String, chats: List<StoredChat>, crypto: List<Change>) = transaction { db ->
        db.delete("crypto", null, null)
        db.delete("messages", null, null)
        db.delete("meta", "key NOT IN ('photos', 'backup', 'moments', 'scheduled', 'lists', 'alerts')", null)
        write(db, emptyList(), chats, crypto)
        setMeta(db, "device_id", deviceId)
    }

    override fun setKeysUploadedAt(time: Long) = transaction { setMeta(it, "keys_uploaded_at", time.toString()) }

    override fun saveBackup(backup: StoredBackup) = transaction { setMeta(it, "backup", ApiJson.encodeToString(backup)) }

    override fun saveMoments(moments: StoredMoments) = transaction { setMeta(it, "moments", ApiJson.encodeToString(moments)) }

    override fun saveScheduled(scheduled: List<StoredScheduled>) =
        transaction { setMeta(it, "scheduled", ApiJson.encodeToString(scheduled)) }

    override fun saveLists(lists: List<ChatList>) = transaction { setMeta(it, "lists", ApiJson.encodeToString(lists)) }

    override fun saveAlerts(alerts: AlertSettings) = transaction { setMeta(it, "alerts", ApiJson.encodeToString(alerts)) }

    override fun savePhotos(photos: Map<String, StoredPhoto>) =
        transaction { setMeta(it, "photos", ApiJson.encodeToString(photos)) }

    private fun write(db: SQLiteDatabase, before: List<StoredChat>, after: List<StoredChat>, crypto: List<Change>) {
        for (change in crypto) {
            val value = change.value
            if (value == null) {
                db.compileStatement("DELETE FROM crypto WHERE key = ?").use {
                    it.bindBlob(1, change.key)
                    it.executeUpdateDelete()
                }
            } else {
                db.replaceOrThrow("crypto", null, ContentValues().apply { put("key", change.key); put("value", value) })
            }
        }
        val old = before.associateBy { it.id }
        for (chat in after) {
            val previous = old[chat.id]
            if (previous === chat) continue
            val data = ApiJson.encodeToString(chat)
            db.replaceOrThrow("chats", null, ContentValues().apply { put("id", chat.id); put("data", data) })
            // Mensagens nunca mudam de lugar: só grava as novas e as alteradas. Elas só somem ao apagar a conversa.
            if (chat.messages.size < (previous?.messages?.size ?: 0)) {
                db.delete("messages", "chat_id = ? AND seq >= ${chat.messages.size}", arrayOf(chat.id))
            }
            chat.messages.forEachIndexed { seq, message ->
                if (previous?.messages?.getOrNull(seq) !== message) {
                    db.replaceOrThrow("messages", null, message.toValues(chat.id, seq))
                }
            }
        }
    }

    private fun StoredMessage.toValues(chatId: String, seq: Int) = ContentValues().apply {
        put("chat_id", chatId)
        put("seq", seq)
        put("key", key)
        put("kind", kind.name)
        put("mine", mine)
        put("text", text)
        put("sent_at", sentAt)
        put("server_id", serverId)
        put("failed", failed)
        put("generation", generation)
        put("payload", payload)
        put("file", file?.let { ApiJson.encodeToString(it) })
        put("author", author)
        val extras = MessageExtras(reply, reactions, link).takeIf { reply != null || reactions.isNotEmpty() || link != null }
        put("extras", extras?.let { ApiJson.encodeToString(it) })
    }

    private fun Cursor.readMessage(): StoredMessage {
        val extras = getString(13)?.let { ApiJson.decodeFromString<MessageExtras>(it) }
        return StoredMessage(
            key = getString(2),
            kind = Kind.valueOf(getString(3)),
            mine = getInt(4) != 0,
            text = getString(5),
            sentAt = getLong(6),
            serverId = if (isNull(7)) null else getLong(7),
            failed = getInt(8) != 0,
            generation = getInt(9),
            payload = getBlob(10),
            file = getString(11)?.let { ApiJson.decodeFromString<StoredFile>(it) },
            author = getString(12),
            reply = extras?.reply,
            reactions = extras?.reactions.orEmpty(),
            link = extras?.link,
        )
    }

    private fun setMeta(db: SQLiteDatabase, key: String, value: String) {
        db.replaceOrThrow("meta", null, ContentValues().apply { put("key", key); put("value", value) })
    }

    private fun transaction(block: (SQLiteDatabase) -> Unit) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            block(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun <T> SQLiteDatabase.read(query: String, row: Cursor.() -> T): List<T> =
        rawQuery(query, null).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.row()) } }

    companion object {
        fun fileName(userId: String) = "phup-$userId.db"
    }
}
