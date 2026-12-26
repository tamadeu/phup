package br.com.kobbo.phup.data

class Snapshot(
    val deviceId: String?,
    val crypto: List<KeyChange>,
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
    fun save(before: List<StoredChat>, after: List<StoredChat>, crypto: List<KeyChange>)

    /** Aparelho novo: troca as chaves e mantém as conversas. */
    fun startDevice(deviceId: String, chats: List<StoredChat>, crypto: List<KeyChange>)
    fun setKeysUploadedAt(time: Long)
    fun savePhotos(photos: Map<String, StoredPhoto>)
    fun saveBackup(backup: StoredBackup)
    fun saveMoments(moments: StoredMoments)
    fun saveScheduled(scheduled: List<StoredScheduled>)
    fun saveLists(lists: List<ChatList>)
    fun saveAlerts(alerts: AlertSettings)
}

/**
 * O banco de cada celular. As duas versões usam o mesmo SQLite, com o disco confirmando cada gravação:
 * assim nem uma queda de energia faz as chaves voltarem atrás.
 */
interface Database {
    /** Os [values] entram no lugar de cada `?`: texto, número inteiro, bytes ou nada. */
    fun run(command: String, vararg values: Any?)
    fun <T> read(query: String, row: (Row) -> T): List<T>

    /** Grava tudo ou nada. */
    fun transaction(block: () -> Unit)

    interface Row {
        fun text(column: Int): String?
        fun number(column: Int): Long?
        fun bytes(column: Int): ByteArray?
    }
}

/** O formato do banco. Quem o abre cria as tabelas ou as traz da versão em que estavam. */
object ChatTables {
    const val VERSION = 4

    fun fileName(userId: String) = "phup-$userId.db"

    val create = listOf(
        "CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)",
        "CREATE TABLE crypto (key BLOB PRIMARY KEY, value BLOB NOT NULL)",
        "CREATE TABLE chats (id TEXT PRIMARY KEY, data TEXT NOT NULL)",
        """CREATE TABLE messages (
            chat_id TEXT NOT NULL, seq INTEGER NOT NULL, key TEXT NOT NULL, kind TEXT NOT NULL,
            mine INTEGER NOT NULL, text TEXT NOT NULL, sent_at INTEGER NOT NULL, server_id INTEGER,
            failed INTEGER NOT NULL, generation INTEGER NOT NULL, payload BLOB,
            file TEXT, author TEXT, extras TEXT,
            PRIMARY KEY (chat_id, seq)
        )""",
    )

    fun upgrade(oldVersion: Int): List<String> = listOf(
        2 to "ALTER TABLE messages ADD COLUMN file TEXT",
        3 to "ALTER TABLE messages ADD COLUMN author TEXT",
        4 to "ALTER TABLE messages ADD COLUMN extras TEXT",
    ).filter { it.first > oldVersion }.map { it.second }
}

class DatabaseChatStore(private val db: Database) : ChatStore {

    override fun load(): Snapshot {
        val meta = db.read("SELECT key, value FROM meta") { it.text(0)!! to it.text(1)!! }.toMap()
        val messages = db.read("SELECT $COLUMNS FROM messages ORDER BY chat_id, seq") { it.text(0)!! to readMessage(it) }
            .groupBy({ it.first }, { it.second })
        return Snapshot(
            deviceId = meta["device_id"],
            crypto = db.read("SELECT key, value FROM crypto") { KeyChange(it.bytes(0)!!, it.bytes(1)!!) },
            chats = db.read("SELECT data FROM chats") { ApiJson.decodeFromString<StoredChat>(it.text(0)!!) }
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

    override fun save(before: List<StoredChat>, after: List<StoredChat>, crypto: List<KeyChange>) =
        db.transaction { write(before, after, crypto) }

    override fun startDevice(deviceId: String, chats: List<StoredChat>, crypto: List<KeyChange>) = db.transaction {
        db.run("DELETE FROM crypto")
        db.run("DELETE FROM messages")
        db.run("DELETE FROM meta WHERE key NOT IN ('photos', 'backup', 'moments', 'scheduled', 'lists', 'alerts')")
        write(emptyList(), chats, crypto)
        setMeta("device_id", deviceId)
    }

    override fun setKeysUploadedAt(time: Long) = setMeta("keys_uploaded_at", time.toString())

    override fun saveBackup(backup: StoredBackup) = setMeta("backup", ApiJson.encodeToString(backup))

    override fun saveMoments(moments: StoredMoments) = setMeta("moments", ApiJson.encodeToString(moments))

    override fun saveScheduled(scheduled: List<StoredScheduled>) = setMeta("scheduled", ApiJson.encodeToString(scheduled))

    override fun saveLists(lists: List<ChatList>) = setMeta("lists", ApiJson.encodeToString(lists))

    override fun saveAlerts(alerts: AlertSettings) = setMeta("alerts", ApiJson.encodeToString(alerts))

    override fun savePhotos(photos: Map<String, StoredPhoto>) = setMeta("photos", ApiJson.encodeToString(photos))

    private fun write(before: List<StoredChat>, after: List<StoredChat>, crypto: List<KeyChange>) {
        for (change in crypto) {
            if (change.value == null) {
                db.run("DELETE FROM crypto WHERE key = ?", change.key)
            } else {
                db.run("INSERT OR REPLACE INTO crypto (key, value) VALUES (?, ?)", change.key, change.value)
            }
        }
        val old = before.associateBy { it.id }
        for (chat in after) {
            val previous = old[chat.id]
            if (previous === chat) continue
            db.run("INSERT OR REPLACE INTO chats (id, data) VALUES (?, ?)", chat.id, ApiJson.encodeToString(chat))
            // Mensagens nunca mudam de lugar: só grava as novas e as alteradas. Elas só somem ao apagar a conversa.
            if (chat.messages.size < (previous?.messages?.size ?: 0)) {
                db.run("DELETE FROM messages WHERE chat_id = ? AND seq >= ?", chat.id, chat.messages.size.toLong())
            }
            chat.messages.forEachIndexed { seq, message ->
                if (previous?.messages?.getOrNull(seq) !== message) write(chat.id, seq, message)
            }
        }
    }

    private fun write(chatId: String, seq: Int, message: StoredMessage) = with(message) {
        val extras = MessageExtras(reply, reactions, link).takeIf { reply != null || reactions.isNotEmpty() || link != null }
        db.run(
            "INSERT OR REPLACE INTO messages ($COLUMNS) VALUES (${COLUMNS.split(',').joinToString { "?" }})",
            chatId, seq.toLong(), key, kind.name, if (mine) 1L else 0L, text, sentAt, serverId,
            if (failed) 1L else 0L, generation.toLong(), payload,
            file?.let { ApiJson.encodeToString(it) }, author, extras?.let { ApiJson.encodeToString(it) },
        )
    }

    private fun readMessage(row: Database.Row): StoredMessage {
        val extras = row.text(13)?.let { ApiJson.decodeFromString<MessageExtras>(it) }
        return StoredMessage(
            key = row.text(2)!!,
            kind = Kind.valueOf(row.text(3)!!),
            mine = row.number(4) != 0L,
            text = row.text(5)!!,
            sentAt = row.number(6)!!,
            serverId = row.number(7),
            failed = row.number(8) != 0L,
            generation = row.number(9)!!.toInt(),
            payload = row.bytes(10),
            file = row.text(11)?.let { ApiJson.decodeFromString<StoredFile>(it) },
            author = row.text(12),
            reply = extras?.reply,
            reactions = extras?.reactions.orEmpty(),
            link = extras?.link,
        )
    }

    private fun setMeta(key: String, value: String) = db.run("INSERT OR REPLACE INTO meta (key, value) VALUES (?, ?)", key, value)

    private companion object {
        const val COLUMNS = "chat_id, seq, key, kind, mine, text, sent_at, server_id, failed, generation, payload, file, author, extras"
    }
}
