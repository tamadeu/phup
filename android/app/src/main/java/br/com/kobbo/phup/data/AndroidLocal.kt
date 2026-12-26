package br.com.kobbo.phup.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.text.BreakIterator
import java.text.Normalizer
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

actual val diskDispatcher: CoroutineDispatcher = Dispatchers.IO

actual class Turn {
    private val lock = ReentrantLock()

    actual fun enter() = lock.lock()

    actual fun leave() = lock.unlock()
}

actual fun LocalFile.readPart(start: Long, size: Int): ByteArray = RandomAccessFile(path, "r").use {
    it.seek(start)
    ByteArray(size).also(it::readFully)
}

actual fun LocalFile.continueAt(start: Long, content: ByteArray): Boolean = RandomAccessFile(path, "rw").use {
    if (it.length() < start) return false
    it.setLength(start)
    it.seek(start)
    it.write(content)
    true
}

actual var LocalFile.changedAt: Long
    get() = File(path).lastModified()
    set(value) {
        File(path).setLastModified(value)
    }

actual fun gzip(content: ByteArray): ByteArray {
    val packed = ByteArrayOutputStream()
    GZIPOutputStream(packed).use { it.write(content) }
    return packed.toByteArray()
}

actual fun gunzip(content: ByteArray): ByteArray = GZIPInputStream(content.inputStream()).use { it.readBytes() }

actual fun normalize(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC)

actual fun withoutAccents(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD).filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }

actual fun visibleLetters(text: String): List<String> {
    val breaks = BreakIterator.getCharacterInstance().apply { setText(text) }
    return buildList {
        var start = breaks.first()
        while (true) {
            val end = breaks.next()
            if (end == BreakIterator.DONE) break
            add(text.substring(start, end))
            start = end
        }
    }
}
