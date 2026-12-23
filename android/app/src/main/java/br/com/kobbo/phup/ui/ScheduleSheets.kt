package br.com.kobbo.phup.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import br.com.kobbo.phup.data.ScheduledMessage
import br.com.kobbo.phup.push.Schedule
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private val HOUR = DateTimeFormatter.ofPattern("HH:mm")
private val DAY = DateTimeFormatter.ofPattern("EEE, d 'de' MMM", Locale.forLanguageTag("pt-BR"))

/** "Hoje às 18:00", "Amanhã às 08:00" ou "sex., 2 de jan. às 09:30". */
fun scheduleLabel(at: Long): String {
    val moment = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
    val today = LocalDate.now()
    val day = when (moment.toLocalDate()) {
        today -> "Hoje"
        today.plusDays(1) -> "Amanhã"
        else -> moment.format(DAY)
    }
    return "$day às ${moment.format(HOUR)}"
}

private fun suggestions(now: ZonedDateTime): List<Pair<String, ZonedDateTime>> {
    fun at(days: Long, hour: Int) = now.toLocalDate().plusDays(days).atTime(hour, 0).atZone(now.zone)
    return buildList {
        add("Daqui a 1 hora" to now.plusHours(1).truncatedTo(ChronoUnit.MINUTES))
        if (now.hour < 17) add("Hoje à noite" to at(0, 19))
        add("Amanhã de manhã" to at(1, 8))
        add("Amanhã à noite" to at(1, 19))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleSheet(onDismiss: () -> Unit, onSchedule: (Long) -> Unit) {
    val context = LocalContext.current
    var picking by rememberSaveable { mutableStateOf(false) }
    if (picking) {
        MomentPicker(onDismiss, onSchedule)
        return
    }
    val options = remember { suggestions(ZonedDateTime.now()) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color.White) {
        Text("Quando enviar?", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        Column(Modifier.navigationBarsPadding().padding(bottom = 8.dp)) {
            options.forEach { (label, time) ->
                Row(
                    Modifier.fillMaxWidth().clickable { onSchedule(time.toInstant().toEpochMilli()) }.padding(horizontal = 16.dp, vertical = 13.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(label, style = MaterialTheme.typography.titleMedium)
                    Text(time.format(HOUR), style = MaterialTheme.typography.bodyLarge, color = PhupColors.Muted)
                }
            }
            ActionRow(PhupIcons.Clock, "Escolher data e hora") { picking = true }
            Text(
                "Quem envia é este celular: ele precisa estar ligado e com internet na hora. Se não estiver, a mensagem sai assim que der.",
                style = MaterialTheme.typography.bodyMedium,
                color = PhupColors.Muted,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            if (!Schedule.isExact(context)) {
                Text(
                    "O Android pode atrasar alguns minutos. Para sair na hora certa, libere os alarmes para o Phup.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = PhupColors.Muted,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                TextButton({ Schedule.askForExact(context) }, Modifier.padding(horizontal = 4.dp)) { Text("Liberar alarmes") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MomentPicker(onDismiss: () -> Unit, onSchedule: (Long) -> Unit) {
    // O calendário trabalha com a meia-noite em UTC do dia escolhido.
    val today = remember { LocalDate.now() }
    val date = rememberDatePickerState(
        initialSelectedDateMillis = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) =
                !Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate().isBefore(today)

            override fun isSelectableYear(year: Int) = year >= today.year
        },
    )
    val soon = remember { LocalTime.now().plusHours(1) }
    val time = rememberTimePickerState(soon.hour, 0, is24Hour = true)
    var choosingTime by rememberSaveable { mutableStateOf(false) }
    if (!choosingTime) {
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = { TextButton({ choosingTime = true }, enabled = date.selectedDateMillis != null) { Text("Continuar") } },
            dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
        ) { DatePicker(date, title = { Text("Que dia?", Modifier.padding(start = 24.dp, end = 12.dp, top = 20.dp)) }) }
        return
    }
    val day = Instant.ofEpochMilli(date.selectedDateMillis ?: 0).atZone(ZoneOffset.UTC).toLocalDate()
    val chosen = day.atTime(time.hour, time.minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val past = chosen <= System.currentTimeMillis()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (past) "Escolha um horário futuro" else scheduleLabel(chosen), style = MaterialTheme.typography.titleLarge) },
        text = { TimePicker(time) },
        confirmButton = { TextButton({ onSchedule(chosen) }, enabled = !past) { Text("Agendar") } },
        dismissButton = { TextButton({ choosingTime = false }) { Text("Voltar") } },
    )
}

/** Lembrete acima do campo de mensagem. */
@Composable
fun ScheduledPill(scheduled: List<ScheduledMessage>, onClick: () -> Unit) {
    Row(
        Modifier
            .shadow(3.dp, CircleShape)
            .clip(CircleShape)
            .background(Color.White)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(PhupIcons.Clock, contentDescription = null, tint = PhupColors.Accent, modifier = Modifier.size(16.dp))
        Text(
            if (scheduled.size == 1) "Agendada: ${scheduleLabel(scheduled[0].sendAt)}" else "${scheduled.size} mensagens agendadas",
            style = MaterialTheme.typography.labelLarge,
            color = PhupColors.Accent,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduledSheet(scheduled: List<ScheduledMessage>, onDismiss: () -> Unit, onSendNow: (String) -> Unit, onCancel: (String) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color.White) {
        Text("Mensagens agendadas", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        LazyColumn(Modifier.navigationBarsPadding()) {
            items(scheduled, key = { it.id }) { message ->
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(scheduleLabel(message.sendAt), style = MaterialTheme.typography.labelLarge, color = PhupColors.Accent)
                    Text(message.text, style = MaterialTheme.typography.bodyLarge, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    Row {
                        TextButton({ onSendNow(message.id) }) { Text("Enviar agora") }
                        TextButton({ onCancel(message.id) }) { Text("Apagar", color = PhupColors.Missed) }
                    }
                }
            }
        }
    }
}
