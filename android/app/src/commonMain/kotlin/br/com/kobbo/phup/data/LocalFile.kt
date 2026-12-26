package br.com.kobbo.phup.data

import kotlinx.io.IOException
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray

/** Um arquivo ou uma pasta deste aparelho. O que falha ao gravar ou ler dá [IOException]. */
class LocalFile(val path: String) {
    constructor(folder: LocalFile, name: String) : this("${folder.path}/$name")

    private val at get() = Path(path)

    val name: String get() = path.substringAfterLast('/')

    /** Zero se ele não existe. */
    fun length(): Long = SystemFileSystem.metadataOrNull(at)?.takeIf { it.isRegularFile }?.size ?: 0

    fun exists(): Boolean = SystemFileSystem.exists(at)

    fun makeFolders() = SystemFileSystem.createDirectories(at)

    fun list(): List<LocalFile> = if (exists()) SystemFileSystem.list(at).map { LocalFile(this, it.name) } else emptyList()

    fun readBytes(): ByteArray = SystemFileSystem.source(at).buffered().use { it.readByteArray() }

    fun writeBytes(content: ByteArray) = SystemFileSystem.sink(at).buffered().use { it.write(content) }

    /** `false` se não deu, como o de uma pasta com algo dentro. */
    fun delete(): Boolean = try {
        SystemFileSystem.delete(at, mustExist = false)
        true
    } catch (_: IOException) {
        false
    }

    fun deleteAll() {
        if (SystemFileSystem.metadataOrNull(at)?.isDirectory == true) list().forEach { it.deleteAll() }
        delete()
    }

    /** Toma o lugar do que houver em [target]. `false` se não deu. */
    fun moveTo(target: LocalFile): Boolean = try {
        SystemFileSystem.atomicMove(at, target.at)
        true
    } catch (_: IOException) {
        false
    }

    fun copyTo(target: LocalFile) {
        SystemFileSystem.source(at).buffered().use { from ->
            SystemFileSystem.sink(target.at).buffered().use { it.transferFrom(from) }
        }
    }
}

