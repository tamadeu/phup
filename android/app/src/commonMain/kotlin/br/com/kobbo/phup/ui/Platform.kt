package br.com.kobbo.phup.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import br.com.kobbo.phup.data.AlertSound
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.data.LocalStore
import br.com.kobbo.phup.data.PhoneContact
import br.com.kobbo.phup.data.SharedContact
import br.com.kobbo.phup.media.AudioRecorder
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

    /** Uma página do site do Phup, como "termos". */
    fun openPage(path: String)

    /** Abre um arquivo recebido no app que souber lidar com ele. */
    fun openFile(path: String, name: String)
    fun openPhoneContact(phone: PhoneContact)
    fun copy(text: String)

    /** Tira da central de avisos o que a pessoa já está lendo. */
    fun clearNotifications(chatId: String)

    /** Preferências pequenas, separadas por assunto. */
    fun store(name: String): LocalStore

    /** `false` onde o sistema não acorda o app na hora marcada: aí não dá para agendar mensagens. */
    val sendsWhileClosed: Boolean

    /** `false` se o sistema pode atrasar o que foi agendado até a pessoa liberar os alarmes. */
    val exactAlarms: Boolean
    fun askForExactAlarms()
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

/** Abre o seletor de arquivos do sistema, que não pede permissão. */
@Composable
expect fun rememberPickFiles(onPick: (List<FileDraft>) -> Unit): () -> Unit

@Composable
expect fun rememberPickGif(onPick: (FileDraft) -> Unit): () -> Unit

/** Abre a agenda para ligar uma pessoa ao contato dela. O app recebe só o escolhido. */
@Composable
expect fun rememberLinkContact(onPick: (PhoneContact) -> Unit): () -> Unit

/** Abre a agenda para a pessoa escolher um número. O app recebe só ele e o nome, também sem permissão. */
@Composable
expect fun rememberPickPhone(onPick: (SharedContact) -> Unit): () -> Unit

/** Pede o microfone na primeira vez e começa a gravar. */
@Composable
expect fun rememberStartRecording(recorder: AudioRecorder, onStart: () -> Unit): () -> Unit

/** Recebe a imagem colada no campo de mensagem ou mandada pelo teclado. */
@Composable
expect fun pictureReceiver(onPicture: (FileDraft) -> Unit): Modifier

/** Diz se este aparelho tem desenho para um emoji. */
expect fun emojiCheck(): (String) -> Boolean
