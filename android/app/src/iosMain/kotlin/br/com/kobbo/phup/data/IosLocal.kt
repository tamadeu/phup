@file:OptIn(ExperimentalForeignApi::class)

package br.com.kobbo.phup.data

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.io.IOException
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.NSRecursiveLock
import platform.Foundation.NSString
import platform.Foundation.create
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.decomposedStringWithCanonicalMapping
import platform.Foundation.precomposedStringWithCompatibilityMapping
import platform.Foundation.rangeOfComposedCharacterSequenceAtIndex
import platform.Foundation.timeIntervalSince1970
import platform.posix.SEEK_SET
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fseeko
import platform.posix.fwrite
import platform.posix.truncate
import platform.zlib.MAX_WBITS
import platform.zlib.ZLIB_VERSION
import platform.zlib.Z_DEFAULT_COMPRESSION
import platform.zlib.Z_DEFAULT_STRATEGY
import platform.zlib.Z_DEFLATED
import platform.zlib.Z_FINISH
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.deflate
import platform.zlib.deflateBound
import platform.zlib.deflateEnd
import platform.zlib.deflateInit2_
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.z_stream

actual val diskDispatcher: CoroutineDispatcher = Dispatchers.IO

actual class Turn {
    private val lock = NSRecursiveLock()

    actual fun enter() = lock.lock()

    actual fun leave() = lock.unlock()
}

actual fun LocalFile.readPart(start: Long, size: Int): ByteArray {
    val file = fopen(path, "rb") ?: throw IOException("o arquivo não abre")
    try {
        val content = ByteArray(size)
        if (fseeko(file, start, SEEK_SET) != 0) throw IOException("o arquivo não abre nesse ponto")
        val read = if (size == 0) 0uL else content.usePinned { fread(it.addressOf(0), 1u, size.convert(), file) }
        if (read != size.toULong()) throw IOException("o arquivo acabou antes")
        return content
    } finally {
        fclose(file)
    }
}

actual fun LocalFile.continueAt(start: Long, content: ByteArray): Boolean {
    if (length() < start) return false
    if (exists() && truncate(path, start) != 0) throw IOException("o arquivo não abre")
    val file = fopen(path, "ab") ?: throw IOException("o arquivo não abre")
    val written = if (content.isEmpty()) 0uL else content.usePinned { fwrite(it.addressOf(0), 1u, content.size.convert(), file) }
    // Só ao fechar se sabe se o que faltava coube no aparelho.
    if (fclose(file) != 0 || written != content.size.toULong()) throw IOException("sem espaço")
    return true
}

actual var LocalFile.changedAt: Long
    get() {
        val date = NSFileManager.defaultManager.attributesOfItemAtPath(path, null)?.get(NSFileModificationDate) as? NSDate
        return ((date?.timeIntervalSince1970 ?: 0.0) * 1_000).toLong()
    }
    set(value) {
        val date = NSDate.dateWithTimeIntervalSince1970(value / 1_000.0)
        NSFileManager.defaultManager.setAttributes(mapOf<Any?, Any?>(NSFileModificationDate to date), path, null)
    }

/** Somar isto à janela do zlib pede o formato do gzip. */
private const val GZIP = 16

actual fun gzip(content: ByteArray): ByteArray = memScoped {
    val stream = alloc<z_stream>()
    val opened = deflateInit2_(
        stream.ptr, Z_DEFAULT_COMPRESSION, Z_DEFLATED, MAX_WBITS + GZIP, 8, Z_DEFAULT_STRATEGY, ZLIB_VERSION, sizeOf<z_stream>().convert(),
    )
    check(opened == Z_OK) { "zlib: $opened" }
    try {
        val packed = ByteArray(deflateBound(stream.ptr, content.size.convert()).toInt())
        // O vazio também precisa de um endereço válido.
        val source = if (content.isEmpty()) ByteArray(1) else content
        val result = source.usePinned { from ->
            packed.usePinned { to ->
                stream.next_in = from.addressOf(0).reinterpret()
                stream.avail_in = content.size.toUInt()
                stream.next_out = to.addressOf(0).reinterpret()
                stream.avail_out = packed.size.toUInt()
                deflate(stream.ptr, Z_FINISH)
            }
        }
        check(result == Z_STREAM_END) { "zlib: $result" }
        packed.copyOf(packed.size - stream.avail_out.toInt())
    } finally {
        deflateEnd(stream.ptr)
    }
}

actual fun gunzip(content: ByteArray): ByteArray = memScoped {
    if (content.isEmpty()) throw IOException("conteúdo vazio")
    val stream = alloc<z_stream>()
    val opened = inflateInit2_(stream.ptr, MAX_WBITS + GZIP, ZLIB_VERSION, sizeOf<z_stream>().convert())
    check(opened == Z_OK) { "zlib: $opened" }
    try {
        val pieces = mutableListOf<ByteArray>()
        content.usePinned { from ->
            stream.next_in = from.addressOf(0).reinterpret()
            stream.avail_in = content.size.toUInt()
            do {
                val piece = ByteArray(PIECE)
                val result = piece.usePinned {
                    stream.next_out = it.addressOf(0).reinterpret()
                    stream.avail_out = PIECE.toUInt()
                    inflate(stream.ptr, Z_NO_FLUSH)
                }
                // Se nada mais sai antes do fim, o conteúdo está cortado ou alterado.
                if (result != Z_OK && result != Z_STREAM_END) throw IOException("conteúdo danificado")
                pieces += piece.copyOf(PIECE - stream.avail_out.toInt())
            } while (result != Z_STREAM_END)
        }
        val whole = ByteArray(pieces.sumOf { it.size })
        pieces.fold(0) { at, piece ->
            piece.copyInto(whole, at)
            at + piece.size
        }
        whole
    } finally {
        inflateEnd(stream.ptr)
    }
}

private const val PIECE = 256 * 1024

@Suppress("CAST_NEVER_SUCCEEDS") // o texto do Kotlin é um NSString no iPhone
actual fun normalize(text: String): String = (text as NSString).precomposedStringWithCompatibilityMapping

@Suppress("CAST_NEVER_SUCCEEDS")
actual fun withoutAccents(text: String): String =
    (text as NSString).decomposedStringWithCanonicalMapping.filter { it.category != CharCategory.NON_SPACING_MARK }

@Suppress("CAST_NEVER_SUCCEEDS")
actual fun visibleLetters(text: String): List<String> {
    val whole = text as NSString
    return buildList {
        var start = 0
        while (start < text.length) {
            val end = whole.rangeOfComposedCharacterSequenceAtIndex(start.convert()).useContents { (location + length).toInt() }
            add(text.substring(start, end))
            start = end
        }
    }
}
