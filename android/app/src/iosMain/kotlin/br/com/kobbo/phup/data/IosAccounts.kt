@file:OptIn(ExperimentalForeignApi::class)

package br.com.kobbo.phup.data

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask
import platform.UIKit.UIDevice

/**
 * Tudo em uma pasta só, que não vai para o iCloud: uma cópia das chaves em outro aparelho
 * quebraria as conversas. Ela some junto com o app, e o token também.
 */
class IosAccountStorage(
    private val folder: LocalFile = LocalFile(
        NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).first() as String + "/phup",
    ),
) : AccountStorage {
    private val account = LocalFile(folder, "conta.json")

    init {
        folder.makeFolders()
        NSURL.fileURLWithPath(folder.path).setResourceValue(true, NSURLIsExcludedFromBackupKey, null)
    }

    override val deviceName: String = UIDevice.currentDevice.model

    override fun read(): Map<String, String> =
        runCatching { ApiJson.decodeFromString<Map<String, String>>(account.readBytes().decodeToString()) }.getOrDefault(emptyMap())

    override fun write(values: Map<String, String>) {
        if (values.isEmpty()) {
            account.delete()
            return
        }
        // Trocar o arquivo de uma vez não deixa um pela metade se o app fechar no meio.
        val fresh = LocalFile(folder, "conta.json.novo")
        fresh.writeBytes(ApiJson.encodeToString(values).encodeToByteArray())
        check(fresh.moveTo(account)) { "a conta não foi gravada" }
    }

    override fun openStore(userId: String): ChatStore =
        DatabaseChatStore(SqliteDatabase(LocalFile(folder, ChatTables.fileName(userId)).path))

    /** Quem ainda estava gravando termina em um arquivo que já não está em pasta nenhuma, e some com ele. */
    override fun deleteStore(userId: String) {
        for (ending in listOf("", "-wal", "-shm")) LocalFile(folder, ChatTables.fileName(userId) + ending).delete()
    }

    override fun mediaFolder(userId: String) = LocalFile(folder, "media-$userId")
}
