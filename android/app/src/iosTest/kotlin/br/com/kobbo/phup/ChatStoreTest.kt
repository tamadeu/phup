package br.com.kobbo.phup

import br.com.kobbo.phup.data.AlertSettings
import br.com.kobbo.phup.data.ChatTables
import br.com.kobbo.phup.data.Database
import br.com.kobbo.phup.data.DatabaseChatStore
import br.com.kobbo.phup.data.KeyChange
import br.com.kobbo.phup.data.Kind
import br.com.kobbo.phup.data.LocalFile
import br.com.kobbo.phup.data.StoredBackup
import br.com.kobbo.phup.data.StoredChat
import br.com.kobbo.phup.data.StoredFile
import br.com.kobbo.phup.data.StoredMessage
import br.com.kobbo.phup.data.StoredPhoto
import br.com.kobbo.phup.data.UserDto
import br.com.kobbo.phup.data.newId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.io.files.SystemTemporaryDirectory

/** O histórico em um banco de verdade, fechado e aberto de novo. */
class ChatStoreTest {
    private val folder = LocalFile("$SystemTemporaryDirectory/phup-${newId()}").apply { makeFolders() }
    private val path = LocalFile(folder, "teste.db").path

    private fun open(): Pair<Database, DatabaseChatStore> = openDatabase(path).let { it to DatabaseChatStore(it) }
    private fun load() = open().second.load()

    @AfterTest
    fun clean() = folder.deleteAll()

    private fun chat(vararg messages: StoredMessage) =
        StoredChat("c1", UserDto("beto", "beto", "Beto"), openedAt = 5, messages = messages.toList())

    private val hello = StoredMessage("m1", Kind.Text, true, "olá 👋 'aspas'", 10, serverId = 3, payload = byteArrayOf(0, -1, 7))
    private val photo = StoredMessage(
        "m2", Kind.Photo, false, "", 20, author = "beto", file = StoredFile("f1", "chave", 40, 30), reactions = mapOf("ana" to "❤️"),
    )

    @Test
    fun startsEmpty() {
        val empty = load()
        assertNull(empty.deviceId)
        assertEquals(0, empty.chats.size + empty.crypto.size)
    }

    @Test
    fun keepsMessagesAndKeys() {
        val store = open().second
        store.startDevice("a1", emptyList(), listOf(KeyChange(byteArrayOf(1), byteArrayOf(2)), KeyChange(byteArrayOf(0, 1), ByteArray(0))))
        val first = listOf(chat(hello, photo))
        store.save(emptyList(), first, listOf(KeyChange(byteArrayOf(1), null), KeyChange(byteArrayOf(3), byteArrayOf(4, 0, 5))))
        store.setKeysUploadedAt(99)
        store.savePhotos(mapOf("beto" to StoredPhoto("retrato", 7)))

        val again = load()
        assertEquals("a1", again.deviceId)
        assertEquals(99, again.keysUploadedAt)
        assertEquals("retrato", again.photos.getValue("beto").file)
        assertEquals(mapOf("0,1" to "", "3" to "4,0,5"), again.crypto.associate { it.key.joinToString(",") to it.value!!.joinToString(",") })
        val (one, two) = again.chats.single().messages
        assertEquals("olá 👋 'aspas'", one.text)
        assertEquals(3, one.serverId)
        assertContentEquals(byteArrayOf(0, -1, 7), one.payload)
        assertNull(two.serverId)
        assertNull(two.payload)
        assertEquals("f1", two.file?.id)
        assertEquals("beto", two.author)
        assertEquals("❤️", two.reactions["ana"])
    }

    @Test
    fun erasedMessagesGoAway() {
        val store = open().second
        val full = listOf(chat(hello, photo))
        store.save(emptyList(), full, emptyList())
        store.save(full, listOf(chat(hello)), emptyList())
        assertEquals(listOf("m1"), load().chats.single().messages.map { it.key })
    }

    @Test
    fun allOrNothing() {
        val (db, store) = open()
        store.save(emptyList(), listOf(chat(hello)), listOf(KeyChange(byteArrayOf(1), byteArrayOf(1))))
        assertFailsWith<IllegalStateException> {
            db.transaction {
                db.run("DELETE FROM messages")
                db.run("DELETE FROM crypto")
                error("o app fechou no meio")
            }
        }
        val after = load()
        assertEquals(1, after.chats.single().messages.size)
        assertEquals(1, after.crypto.size)
        store.setKeysUploadedAt(1) // o banco continua servindo
    }

    @Test
    fun newDeviceKeepsWhatIsNotAKey() {
        val store = open().second
        store.startDevice("a1", emptyList(), listOf(KeyChange(byteArrayOf(1), byteArrayOf(1))))
        store.saveBackup(StoredBackup(savedAt = 8))
        store.saveAlerts(AlertSettings())
        store.setKeysUploadedAt(5)
        store.startDevice("a2", listOf(chat(hello)), listOf(KeyChange(byteArrayOf(2), byteArrayOf(2))))
        val after = load()
        assertEquals("a2", after.deviceId)
        assertEquals(8, after.backup.savedAt)
        assertEquals(0, after.keysUploadedAt)
        assertEquals(2, after.crypto.single().key.single().toInt())
        assertEquals(1, after.chats.single().messages.size)
    }

    @Test
    fun oldTablesGainTheNewColumns() {
        assertEquals(3, ChatTables.upgrade(1).size)
        assertEquals(listOf("ALTER TABLE messages ADD COLUMN extras TEXT"), ChatTables.upgrade(3))
        assertEquals(emptyList(), ChatTables.upgrade(ChatTables.VERSION))
    }
}
