package br.com.kobbo.phup.ui

import android.graphics.Paint
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.media.importPicture
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
actual fun pictureReceiver(onPicture: (FileDraft) -> Unit): Modifier {
    val context = LocalContext.current
    val platform = rememberPlatform()
    val scope = rememberCoroutineScope()
    val deliver by rememberUpdatedState(onPicture)
    val receiver = remember {
        object : ReceiveContentListener {
            override fun onReceive(transferableContent: TransferableContent): TransferableContent? {
                if (!transferableContent.hasMediaType(MediaType.Image)) return transferableContent
                return transferableContent.consume { item ->
                    val uri = item.uri ?: return@consume false
                    scope.launch {
                        importPicture(context, uri, stickers = true)
                            .onSuccess { deliver(it) }
                            .onFailure { platform.toast(it.message.orEmpty()) }
                    }
                    true
                }
            }
        }
    }
    return Modifier.contentReceiver(receiver)
}

actual fun emojiCheck(): (String) -> Boolean = Paint()::hasGlyph
