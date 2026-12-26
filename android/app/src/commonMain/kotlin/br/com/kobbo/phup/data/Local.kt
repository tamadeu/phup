package br.com.kobbo.phup.data

import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.InvocationKind
import kotlin.contracts.contract
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineDispatcher

/** Onde rodam as leituras e gravações, que fazem a linha esperar pelo disco. */
expect val diskDispatcher: CoroutineDispatcher

/** Deixa passar uma linha por vez. A mesma pode entrar de novo. */
expect class Turn() {
    fun enter()
    fun leave()
}

@OptIn(ExperimentalContracts::class)
inline fun <T> Turn.hold(block: () -> T): T {
    contract { callsInPlace(block, InvocationKind.EXACTLY_ONCE) }
    enter()
    try {
        return block()
    } finally {
        leave()
    }
}

/** Lê [size] bytes a partir de [start]. Falha se o arquivo acaba antes. */
expect fun LocalFile.readPart(start: Long, size: Int): ByteArray

/** Deixa o arquivo com [start] bytes e põe [content] em seguida. `false` se ele tem menos que isso. */
expect fun LocalFile.continueAt(start: Long, content: ByteArray): Boolean

expect var LocalFile.changedAt: Long

expect fun gzip(content: ByteArray): ByteArray

/** Falha com [kotlinx.io.IOException] se o conteúdo não é um gzip inteiro. */
expect fun gunzip(content: ByteArray): ByteArray

/** Uma forma só para a mesma letra, que cada teclado pode escrever de um jeito (NFKC). */
expect fun normalize(text: String): String

/** Sem os sinais que ficam sobre as letras, para a busca achar "coração" com "coracao". */
expect fun withoutAccents(text: String): String

/** O texto separado como a pessoa o vê: um emoji pode ocupar várias letras. */
expect fun visibleLetters(text: String): List<String>

@OptIn(ExperimentalUuidApi::class)
fun newId(): String = Uuid.random().toString()

/** `false` se [text] não é um id escrito da forma de sempre, que pode entrar em um endereço. */
@OptIn(ExperimentalUuidApi::class)
fun isId(text: String): Boolean = runCatching { Uuid.parse(text).toString() == text }.getOrDefault(false)

/** O id que qualquer aparelho calcula a partir de [name] (UUID versão 3, sem espaço de nomes). */
@OptIn(ExperimentalUuidApi::class)
fun idFromName(name: String): String {
    val hash = Crypto.md5(name.encodeToByteArray())
    hash[6] = (hash[6].toInt() and 0x0f or 0x30).toByte()
    hash[8] = (hash[8].toInt() and 0x3f or 0x80).toByte()
    return Uuid.fromByteArray(hash).toString()
}
