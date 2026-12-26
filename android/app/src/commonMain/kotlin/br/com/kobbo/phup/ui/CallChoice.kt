package br.com.kobbo.phup.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import br.com.kobbo.phup.data.Contact

/** Escolhe como ligar para alguém. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CallChoiceSheet(contact: Contact?, onDismiss: () -> Unit, onCall: (String, Boolean) -> Unit) {
    if (contact == null) return
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color.White) {
        for (video in listOf(false, true)) {
            SourceRow(if (video) PhupIcons.Video else PhupIcons.Phone, if (video) "Chamada de vídeo" else "Chamada de voz") {
                onDismiss()
                onCall(contact.id, video)
            }
        }
        Box(Modifier.navigationBarsPadding().height(12.dp))
    }
}
