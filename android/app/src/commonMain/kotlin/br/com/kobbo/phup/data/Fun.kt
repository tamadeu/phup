package br.com.kobbo.phup.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

const val MAX_STICKER = 1_500_000L

fun aspectOf(width: Int, height: Int) = if (width > 0 && height > 0) width.toFloat() / height else 1f

/** Um GIF da busca. A mensagem cifrada leva só o endereço, e cada aparelho o carrega do Klipy, como ele exige. */
@Serializable
data class RemoteGif(val url: String, val width: Int = 0, val height: Int = 0, /** Menor, para a lista da busca. */ val preview: String = "") {
    val aspect get() = aspectOf(width, height)

    /** Outro endereço serviria para descobrir o IP de quem abre a conversa. */
    val isValid get() = isKlipy(url)
}

// Só os sinais que não mudam o significado do endereço: assim nenhum leitor entende outro destino.
private val KLIPY = Regex("https://static\\d*\\.klipy\\.com/[A-Za-z0-9._~/%-]*(\\?[A-Za-z0-9._~/%&=-]*)?")

fun isKlipy(url: String): Boolean = url.length < 500 && KLIPY.matches(url)

/** A busca de GIFs. */
interface GifSearch {
    class Page(val gifs: List<RemoteGif>, val more: Boolean)

    /** Sem [query], os que estão em alta. Falha com [kotlinx.io.IOException] sem rede. */
    suspend fun find(query: String, page: Int): Page
}

/** Stickers criados aqui ou guardados de uma conversa, do último usado para o mais antigo. */
interface StickerBox {
    /** Caminhos neste aparelho. */
    val all: StateFlow<List<String>>

    /** Guardar o mesmo de novo só o traz para a frente. `false` se não deu. */
    suspend fun keep(path: String): Boolean
    suspend fun remove(path: String)
}

object NoStickers : StickerBox {
    override val all = MutableStateFlow(emptyList<String>())
    override suspend fun keep(path: String) = false
    override suspend fun remove(path: String) = Unit
}
