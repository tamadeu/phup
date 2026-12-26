package br.com.kobbo.phup.data

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import java.io.File

class AndroidAccountStorage(private val context: Context) : AccountStorage {
    private val preferences = context.getSharedPreferences("conta", Context.MODE_PRIVATE)

    override val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}"

    override fun read(): Map<String, String> =
        preferences.all.mapNotNull { (key, value) -> (value as? String)?.let { key to it } }.toMap()

    override fun write(values: Map<String, String>) = preferences.edit(commit = true) {
        clear()
        values.forEach { (key, value) -> putString(key, value) }
    }

    override fun openStore(userId: String): ChatStore = DatabaseChatStore(AndroidDatabase(context, ChatTables.fileName(userId)))

    override fun deleteStore(userId: String) {
        context.deleteDatabase(ChatTables.fileName(userId))
    }

    override fun mediaFolder(userId: String) = LocalFile(File(context.filesDir, "media-$userId").path)
}
