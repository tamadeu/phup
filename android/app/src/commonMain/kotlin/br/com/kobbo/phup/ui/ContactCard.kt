package br.com.kobbo.phup.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import br.com.kobbo.phup.data.SharedContact

/** Um contato da agenda dentro do balão. */
@Composable
fun ContactContent(contact: SharedContact, mine: Boolean, onOptions: (() -> Unit)?) {
    val platform = rememberPlatform()
    Column(
        Modifier.width(232.dp).combinedClickable(
            interactionSource = null, indication = null,
            onLongClickLabel = "Opções", onLongClick = onOptions, onClick = {},
        ),
    ) {
        ContactRow(contact, if (mine) PhupColors.OnMine else PhupColors.Ink, if (mine) PhupColors.MineMuted else PhupColors.Muted)
        // Quem mandou já tem o contato.
        if (!mine) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                CardAction("Salvar", Modifier.weight(1f)) { platform.saveContact(contact) }
                CardAction("Ligar", Modifier.weight(1f)) { platform.dial(contact.phones.first()) }
            }
        }
    }
}

@Composable
private fun CardAction(label: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick).heightIn(min = 44.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = MaterialTheme.typography.labelLarge, color = PhupColors.Accent) }
}

@Composable
private fun ContactRow(contact: SharedContact, color: Color, muted: Color) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Initials(contact.name, 42.dp)
        Column(Modifier.weight(1f)) {
            Text(contact.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
            contact.phones.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = muted) }
        }
    }
}

/** Mostra o que vai sair do aparelho antes de enviar. */
@Composable
fun SendContactDialog(contact: SharedContact, to: String, onDismiss: () -> Unit, onSend: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Enviar contato?", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Para $to", style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted)
                ContactRow(contact, PhupColors.Ink, PhupColors.Muted)
            }
        },
        confirmButton = { TextButton(onSend) { Text("Enviar") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
    )
}
