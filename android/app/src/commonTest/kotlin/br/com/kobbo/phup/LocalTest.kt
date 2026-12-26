package br.com.kobbo.phup

import br.com.kobbo.phup.data.Crypto
import br.com.kobbo.phup.data.KlipySearch
import br.com.kobbo.phup.data.LocalFile
import br.com.kobbo.phup.data.StickerFolder
import br.com.kobbo.phup.data.StoredFile
import br.com.kobbo.phup.data.changedAt
import br.com.kobbo.phup.data.continueAt
import br.com.kobbo.phup.data.gunzip
import br.com.kobbo.phup.data.gzip
import br.com.kobbo.phup.data.idFromName
import br.com.kobbo.phup.data.isId
import br.com.kobbo.phup.data.newId
import br.com.kobbo.phup.data.normalize
import br.com.kobbo.phup.data.partId
import br.com.kobbo.phup.data.readPart
import kotlin.io.encoding.Base64
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.io.IOException
import kotlinx.io.files.SystemTemporaryDirectory

/** O que cada celular faz do seu jeito precisa dar o mesmo resultado nos dois. */
class LocalTest {
    private val folder = LocalFile("$SystemTemporaryDirectory/phup-${newId()}").apply { makeFolders() }
    private val file = LocalFile(folder, "arquivo")

    @AfterTest
    fun clean() = folder.deleteAll()

    @Test
    fun idsMatchTheOnesAlreadyInUse() {
        // Do UUID.nameUUIDFromBytes do Java: arquivos já guardados e enviados dependem dele.
        assertEquals("5d41402a-bc4b-3a76-b971-9d911017c592", idFromName("hello"))
        assertEquals("d41d8cd9-8f00-3204-a980-0998ecf8427e", idFromName(""))
        assertEquals("a", StoredFile("a", "").partId(0))
        assertEquals(idFromName("a/2"), StoredFile("a", "").partId(2))
        assertTrue(isId(newId()))
        for (wrong in listOf("", "../x", "5D41402A-BC4B-3A76-B971-9D911017C592", "5d41402abc4b3a76b9719d911017c592", "1-1-1-1-1")) {
            assertFalse(isId(wrong), wrong)
        }
    }

    @Test
    fun digests() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Crypto.sha256("abc".encodeToByteArray()).toHexString())
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Crypto.sha256(ByteArray(0)).toHexString())
        assertFalse(Crypto.randomBytes(32).contentEquals(Crypto.randomBytes(32)))
    }

    @Test
    fun fileGrowsPieceByPiece() {
        assertFalse(file.continueAt(4, byteArrayOf(1)))
        assertTrue(file.continueAt(0, byteArrayOf(1, 2, 3, 4)))
        // Um pedaço gravado pela metade antes de o app fechar sai do caminho.
        assertTrue(file.continueAt(2, byteArrayOf(7, 8, 9)))
        assertContentEquals(byteArrayOf(1, 2, 7, 8, 9), file.readBytes())
        assertEquals(5, file.length())
        assertContentEquals(byteArrayOf(7, 8), file.readPart(2, 2))
        assertFailsWith<IOException> { file.readPart(4, 2) }
        assertFailsWith<IOException> { LocalFile(folder, "outro").readPart(0, 1) }
    }

    @Test
    fun filesMoveAndDisappear() {
        file.writeBytes(byteArrayOf(1, 2))
        file.writeBytes(byteArrayOf(3))
        val other = LocalFile(folder, "outro").apply { writeBytes(byteArrayOf(9, 9, 9)) }
        assertTrue(file.moveTo(other))
        assertFalse(file.exists())
        assertContentEquals(byteArrayOf(3), other.readBytes())
        assertFalse(file.moveTo(other))
        other.copyTo(file)
        assertContentEquals(byteArrayOf(3), file.readBytes())
        assertEquals(setOf("arquivo", "outro"), folder.list().map { it.name }.toSet())
        file.changedAt = 1_700_000_000_000
        assertEquals(1_700_000_000_000, file.changedAt)
        file.delete()
        file.delete()
        assertFailsWith<IOException> { file.readBytes() }
        folder.deleteAll()
        assertFalse(folder.exists())
        assertEquals(emptyList(), folder.list())
    }

    @Test
    fun gzipOpensOnBothSides() {
        for (size in listOf(0, 1, 5_000, 700_000)) {
            val content = Random(size).nextBytes(size)
            assertContentEquals(content, gunzip(gzip(content)))
        }
        val text = "phup ".repeat(100_000).encodeToByteArray()
        val packed = gzip(text)
        assertTrue(packed.size < 5_000)
        assertContentEquals(text, gunzip(packed))
        // De outro programa: um backup do Android precisa abrir aqui.
        assertEquals("olá", gunzip(Base64.decode(FROM_ELSEWHERE)).decodeToString())
        assertFailsWith<IOException> { gunzip(packed.copyOf(packed.size / 2)) }
        assertFailsWith<IOException> { gunzip("não é gzip".encodeToByteArray()) }
    }

    @Test
    fun sameLetterSameForm() {
        assertEquals("caf\u00e9", normalize("cafe\u0301"))
        assertEquals("fi1", normalize("\ufb01\u00b9"))
        assertEquals("", normalize(""))
    }

    @Test
    fun stickersKeepTheLastUsedFirst() = runBlocking {
        val stickers = StickerFolder(LocalFile(folder, "stickers"))
        val one = LocalFile(folder, "um").apply { writeBytes(byteArrayOf(1)) }
        val two = LocalFile(folder, "dois").apply { writeBytes(byteArrayOf(2)) }
        assertTrue(stickers.keep(one.path))
        LocalFile(stickers.all.value.single()).changedAt = 1_000
        assertTrue(stickers.keep(two.path))
        assertEquals(listOf(2, 1), stickers.all.value.map { LocalFile(it).readBytes().single().toInt() })
        assertFalse(stickers.keep(LocalFile(folder, "nenhum").path))
        stickers.remove(stickers.all.value.first())
        assertEquals(1, StickerFolder(LocalFile(folder, "stickers")).all.value.size)
    }

    @Test
    fun searchBecomesAnAddress() = assertEquals("a%C3%A7%C3%A3o%20%26%20%2B1~", KlipySearch.escaped("ação & +1~"))
}

private const val FROM_ELSEWHERE = "H4sIAAAAAAAC/8vPObwQAP4dykIEAAAA"
