package br.com.kobbo.phup.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.Contact
import br.com.kobbo.phup.data.Content
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.data.PhoneContact
import br.com.kobbo.phup.data.Place
import br.com.kobbo.phup.data.SharedContact
import br.com.kobbo.phup.media.AudioRecorder
import kotlinx.coroutines.launch
import platform.AVFAudio.AVAudioSession

// Arquivos, galeria, agenda e localização chegam em outra etapa: por enquanto, só avisam.

@Composable
actual fun rememberPickFiles(onPick: (List<FileDraft>) -> Unit): () -> Unit = IosPlatform::notReady

@Composable
actual fun rememberPickGif(onPick: (FileDraft) -> Unit): () -> Unit = IosPlatform::notReady

@Composable
actual fun rememberLinkContact(onPick: (PhoneContact) -> Unit): () -> Unit = IosPlatform::notReady

@Composable
actual fun rememberPickPhone(onPick: (SharedContact) -> Unit): () -> Unit = IosPlatform::notReady

@Composable
actual fun LocationSheet(to: Contact, onDismiss: () -> Unit, onSend: (Place, liveFor: Long?) -> Unit) {
    LaunchedEffect(Unit) {
        IosPlatform.notReady()
        onDismiss()
    }
}

/** O mapa daqui ainda não foi ligado: o lugar abre no app Mapas. */
@Composable
actual fun MapScreen(repository: ChatRepository, chatId: String, messageId: String, onBack: () -> Unit) {
    LaunchedEffect(Unit) {
        val message = repository.chats.value.find { it.contact.id == chatId }?.messages?.find { it.id == messageId }
        (message?.content as? Content.Location)?.place?.let { IosPlatform.open("https://maps.apple.com/?q=${it.latitude},${it.longitude}") }
        onBack()
    }
}

@Composable
actual fun MapPicture(place: Place, person: Contact?, modifier: Modifier) {
    Box(modifier.background(PhupColors.Note), contentAlignment = Alignment.Center) { MapMarker(person) }
}

@Composable
actual fun StickerGrid(repository: ChatRepository, modifier: Modifier, onSend: (FileDraft) -> Unit) =
    PanelNotice("Os stickers ainda não estão disponíveis no iPhone.", null) {}

@Composable
actual fun rememberStartRecording(recorder: AudioRecorder, onStart: () -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    return {
        AVAudioSession.sharedInstance().requestRecordPermission { granted ->
            // A resposta pode vir fora da linha das telas.
            scope.launch {
                if (granted) {
                    onStart()
                    if (!recorder.start()) IosPlatform.toast("O microfone está ocupado")
                } else {
                    IosPlatform.toast("Libere o microfone para o Phup nos Ajustes do iPhone", long = true)
                }
            }
        }
    }
}

@Composable
actual fun pictureReceiver(onPicture: (FileDraft) -> Unit): Modifier = Modifier

/** Um emoji mais novo que o iPhone aparece como um quadro vazio, que é raro. */
actual fun emojiCheck(): (String) -> Boolean = { true }
