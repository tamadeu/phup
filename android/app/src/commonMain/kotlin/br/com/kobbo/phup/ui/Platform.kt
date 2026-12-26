package br.com.kobbo.phup.ui

import androidx.compose.runtime.Composable
import br.com.kobbo.phup.data.AlertSound
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.data.SharedContact
import br.com.kobbo.phup.media.PHOTO_SIDE

/** As páginas públicas são sempre as de produção, que é onde as lojas também as procuram. */
const val SITE = "https://phup.kobbo.com.br"
const val SUPPORT = "contato@kobbo.com.br"

/** O que as telas pedem ao aparelho e cada sistema faz do seu jeito. */
interface Platform {
    /** Um recado curto, que some sozinho. */
    fun toast(text: String, long: Boolean = false)
    fun askForHelp()
    fun inviteFriends(username: String?)

    /** O QR code de quem usa o app, para mandar por onde quiser. */
    fun shareCode(username: String)
    fun openNotificationSettings()

    /** Abre a agenda com o contato preenchido, para a pessoa conferir e salvar. */
    fun saveContact(contact: SharedContact)

    /** Abre o telefone com o número, sem ligar. */
    fun dial(number: String)
}

fun Platform.notReady() = toast("Ainda não disponível nesta versão")

fun invitation(username: String?): String {
    val me = username?.let { " Meu usuário é @$it." }.orEmpty()
    return "Vem conversar comigo no Phup!$me ${username?.let(::personLink) ?: SITE}"
}

@Composable
expect fun rememberPlatform(): Platform

/**
 * Abre a lista de sons do celular com o atual marcado e entrega o escolhido, ou `null` para o de sempre.
 * O resultado é `null` onde o sistema não oferece essa lista.
 */
@Composable
expect fun rememberSoundPicker(ringtone: Boolean, onPick: (AlertSound?) -> Unit): ((current: AlertSound?) -> Unit)?

/** As barras do sistema por cima do app, com ícones que combinam com [palette]. */
@Composable
expect fun SystemBars(palette: Palette)

/** Ícones claros na barra do sistema enquanto uma foto ou um desenho escuro ocupa o topo da tela. */
@Composable
expect fun LightStatusBarIcons()

/** Escolhe uma foto na galeria ou na câmera e a entrega já reduzida. */
@Composable
expect fun PhotoSourceSheet(
    open: Boolean,
    onDismiss: () -> Unit,
    onRemove: (() -> Unit)? = null,
    /** Outras coisas para enviar, além de fotos. */
    more: @Composable () -> Unit = {},
    /** Entrega GIFs como estão, em vez de só o primeiro quadro. */
    gifs: Boolean = false,
    /** O lado maior da foto entregue, em pontos. */
    side: Int = PHOTO_SIDE,
    onPhoto: (FileDraft) -> Unit,
)
