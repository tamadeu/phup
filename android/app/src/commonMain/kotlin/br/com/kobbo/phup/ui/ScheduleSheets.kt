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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import br.com.kobbo.phup.data.ScheduledMessage
import br.com.kobbo.phup.data.clockTime
import br.com.kobbo.phup.data.localTime
import br.com.kobbo.phup.data.nowMillis
import br.com.kobbo.phup.data.toMillis
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atTime
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.number
import kotlinx.datetime.plus

private const val DAY_MS = 24 * 60 * 60_000L
private val WEEK = listOf("seg.", "ter.", "qua.", "qui.", "sex.", "sáb.", "dom.")
private val MONTHS = listOf("jan.", "fev.", "mar.", "abr.", "mai.", "jun.", "jul.", "ago.", "set.", "out.", "nov.", "dez.")

/** "Hoje às 18:00", "Amanhã às 08:00" ou "sex., 2 de jan. às 09:30". */
fun scheduleLabel(at: Long): String {
    val date = localTime(at).date
    val today = localTime(nowMillis()).date
    val day = when (date) {
        today -> "Hoje"
        today.plus(1, DateTimeUnit.DAY) -> "Amanhã"
        else -> "${WEEK[date.dayOfWeek.isoDayNumber - 1]}, ${date.day} de ${MONTHS[date.month.number - 1]}"
    }
    return "$day às ${clockTime(at)}"
}

private fun suggestions(now: Long): List<Pair<String, Long>> {
    val today = localTime(now)
    fun at(days: Int, hour: Int) = today.date.plus(days, DateTimeUnit.DAY).atTime(hour, 0).toMillis()
    return buildList {
        add("Daqui a 1 hora" to (now + 60 * 60_000).let { it - it % 60_000 })
        if (today.hour < 17) add("Hoje à noite" to at(0, 19))
        add("Amanhã de manhã" to at(1, 8))
        add("Amanhã à noite" to at(1, 19))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleSheet(onDismiss: () -> Unit, onSchedule: (Long) -> Unit) {
    val platform = rememberPlatform()
    var picking by rememberSaveable { mutableStateOf(false) }
    if (picking) {
        MomentPicker(onDismiss, onSchedule)
        return
    }
    val options = remember { suggestions(nowMillis()) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color.White) {
        Text("Quando enviar?", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        Column(Modifier.navigationBarsPadding().padding(bottom = 8.dp)) {
            options.forEach { (label, time) ->
                Row(
                    Modifier.fillMaxWidth().clickable { onSchedule(time) }.padding(horizontal = 16.dp, vertical = 13.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(label, style = MaterialTheme.typography.titleMedium)
                    Text(clockTime(time), style = MaterialTheme.typography.bodyLarge, color = PhupColors.Muted)
                }
            }
            ActionRow(PhupIcons.Clock, "Escolher data e hora") { picking = true }
            Text(
                "Quem envia é este celular: ele precisa estar ligado e com internet na hora. Se não estiver, a mensagem sai assim que der.",
                style = MaterialTheme.typography.bodyMedium,
                color = PhupColors.Muted,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            if (!platform.exactAlarms) {
                Text(
                    "O Android pode atrasar alguns minutos. Para sair na hora certa, libere os alarmes para o Phup.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = PhupColors.Muted,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                TextButton({ platform.askForExactAlarms() }, Modifier.padding(horizontal = 4.dp)) { Text("Liberar alarmes") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MomentPicker(onDismiss: () -> Unit, onSchedule: (Long) -> Unit) {
    // O calendário trabalha com a meia-noite em UTC do dia escolhido.
    val today = remember { localTime(nowMillis()).date }
    val date = rememberDatePickerState(
        initialSelectedDateMillis = today.toEpochDays() * DAY_MS,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) =
                utcTimeMillis.floorDiv(DAY_MS) >= today.toEpochDays()

            override fun isSelectableYear(year: Int) = year >= today.year
        },
    )
    val soon = remember { localTime(nowMillis() + 60 * 60_000) }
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
    val day = LocalDate.fromEpochDays((date.selectedDateMillis ?: 0).floorDiv(DAY_MS))
    val chosen = day.atTime(time.hour, time.minute).toMillis()
    val past = chosen <= nowMillis()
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
