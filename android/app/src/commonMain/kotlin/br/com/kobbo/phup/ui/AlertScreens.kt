package br.com.kobbo.phup.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.data.ChatAlerts
import br.com.kobbo.phup.data.ChatRepository
import br.com.kobbo.phup.data.FOREVER
import br.com.kobbo.phup.data.Vibration
import br.com.kobbo.phup.data.clockTime
import br.com.kobbo.phup.data.nowMillis
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime

/** Quem pode avisar. Vale para todas as conversas. */
@Composable
fun AlertsScreen(repository: ChatRepository, onBack: () -> Unit, onChat: (String) -> Unit) {
    val all by repository.chats.collectAsStateWithLifecycle()
    val settings by repository.alertSettings.collectAsStateWithLifecycle()
    val chats = all.filterNot { it.contact.isSelf }
    val platform = rememberPlatform()
    // A ordem não muda enquanto a pessoa escolhe.
    val first = remember { chats.filter { it.favorite }.map { it.contact.id }.toSet() }
    val now = nowMillis()
    val special = chats.filter { it.alerts.isMuted(now) || it.alerts.isCustom }

    AlertsPage("Notificações", onBack) {
        Column {
            SectionTitle("Avisar sobre mensagens de")
            AlertsCard(Modifier.selectableGroup()) {
                Choice("Todas as conversas", selected = !settings.onlyFavorites) { repository.saveAlertSettings(settings.copy(onlyFavorites = false)) }
                Choice("Só favoritos", "As outras chegam sem avisar", settings.onlyFavorites) { repository.saveAlertSettings(settings.copy(onlyFavorites = true)) }
            }
        }
        if (settings.onlyFavorites) {
            AlertsCard {
                SwitchRow(PhupIcons.Phone, "Chamadas só de favoritos", "As dos outros aparecem sem tocar", settings.quietCalls) {
                    repository.saveAlertSettings(settings.copy(quietCalls = it))
                }
            }
            if (chats.none { it.favorite }) Hint("Você ainda não tem favoritos, então nenhuma mensagem vai avisar. Escolha abaixo.")
        }
        if (special.isNotEmpty()) {
            Column {
                SectionTitle("Silenciadas e personalizadas")
                AlertsCard {
                    special.forEach { chat ->
                        val muted = chat.alerts.isMuted(now)
                        Setting(
                            if (muted) PhupIcons.BellOff else PhupIcons.Bell, chat.contact.name,
                            if (muted) muteLabel(chat.alerts.mutedUntil, now) else "",
                        ) { onChat(chat.contact.id) }
                    }
                }
            }
        }
        if (chats.isNotEmpty()) {
            Column {
                SectionTitle("Favoritos")
                AlertsCard {
                    chats.sortedWith(compareBy({ it.contact.id !in first }, { it.contact.name.lowercase() })).forEach { chat ->
                        val contact = chat.contact
                        PersonChoice(contact, chat.favorite, if (contact.isGroup) "Grupo" else contact.username?.let { "@$it" }) {
                            repository.setFavorite(contact.id, it)
                        }
                    }
                }
            }
        }
        AlertsCard { Setting(PhupIcons.Bell, "Avisos do Phup no celular") { platform.openNotificationSettings() } }
        Hint("Só você sabe quem é favorito ou está em silêncio.")
    }
}

/** Como uma conversa avisa. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatAlertsScreen(repository: ChatRepository, chatId: String, onBack: () -> Unit) {
    val chats by repository.chats.collectAsStateWithLifecycle()
    val settings by repository.alertSettings.collectAsStateWithLifecycle()
    val chat = chats.find { it.contact.id == chatId } ?: return
    val alerts = chat.alerts
    val now = nowMillis()
    val muted = alerts.isMuted(now)
    var muting by rememberSaveable { mutableStateOf(false) }
    // A lista de sons fica em outra tela: ao voltar dela, parte do que está valendo.
    fun change(edit: (ChatAlerts) -> ChatAlerts) {
        repository.chats.value.find { it.contact.id == chatId }?.let { repository.setAlerts(chatId, edit(it.alerts)) }
    }
    val pickSound = rememberSoundPicker(ringtone = false) { sound -> change { it.copy(sound = sound) } }
    val pickRingtone = rememberSoundPicker(ringtone = true) { sound -> change { it.copy(ringtone = sound) } }

    AlertsPage(chat.contact.name, onBack) {
        AlertsCard {
            SwitchRow(if (chat.favorite) PhupIcons.StarFilled else PhupIcons.Star, "Favorito", null, chat.favorite) { repository.setFavorite(chatId, it) }
            SwitchRow(PhupIcons.BellOff, "Silenciar", if (muted) muteLabel(alerts.mutedUntil, now) else null, muted) { on ->
                if (on) muting = true else change { it.copy(mutedUntil = 0) }
            }
        }
        if (muted) {
            Hint(if (chat.contact.isGroup) "As mensagens chegam sem avisar, e as chamadas do grupo não tocam." else "As mensagens chegam sem avisar. As chamadas continuam tocando.")
        } else if (settings.onlyFavorites && !chat.favorite) {
            Hint("Você escolheu receber avisos só de favoritos, então esta conversa não avisa.")
        }
        AlertsCard {
            if (pickSound != null) Setting(PhupIcons.Speaker, "Som", alerts.sound?.name ?: "Padrão") { pickSound(alerts.sound) }
            if (pickRingtone != null && !chat.contact.isGroup) {
                Setting(PhupIcons.Phone, "Toque da chamada", alerts.ringtone?.name ?: "Padrão") { pickRingtone(alerts.ringtone) }
            }
            SwitchRow(PhupIcons.Chat, "Mostrar a mensagem", "Desligado, o aviso só diz que chegou algo", !alerts.hideText) { show -> change { it.copy(hideText = !show) } }
        }
        if (pickSound != null) {
            Column {
                SectionTitle("Vibração")
                AlertsCard(Modifier.selectableGroup()) {
                    Vibration.entries.forEach { vibration ->
                        Choice(vibration.label, selected = vibration == alerts.vibration) { change { it.copy(vibration = vibration) } }
                    }
                }
            }
        }
        Hint(if (chat.contact.isGroup) "O grupo não fica sabendo destas escolhas." else "${chat.contact.name} não fica sabendo destas escolhas.")
    }
    if (muting) {
        ModalBottomSheet(onDismissRequest = { muting = false }, containerColor = Color.White) {
            Text("Silenciar por quanto tempo?", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            Column(Modifier.navigationBarsPadding().padding(bottom = 8.dp)) {
                MuteChoices { until ->
                    change { it.copy(mutedUntil = until) }
                    muting = false
                }
            }
        }
    }
}

@Composable
fun MuteChoices(onChoose: (until: Long) -> Unit) {
    ActionRow(PhupIcons.Clock, "Por 8 horas") { onChoose(nowMillis() + 8.hours.inWholeMilliseconds) }
    ActionRow(PhupIcons.Clock, "Por 1 semana") { onChoose(nowMillis() + 7.days.inWholeMilliseconds) }
    ActionRow(PhupIcons.BellOff, "Sempre") { onChoose(FOREVER) }
}

/** Até quando uma conversa fica em silêncio. */
@OptIn(ExperimentalTime::class)
fun muteLabel(until: Long, now: Long): String {
    if (until == FOREVER) return "Sempre"
    if (until - now < 1.days.inWholeMilliseconds) return "Até ${clockTime(until)}"
    val date = Instant.fromEpochMilliseconds(until).toLocalDateTime(TimeZone.currentSystemDefault())
    return "Até ${date.day.toString().padStart(2, '0')}/${date.month.number.toString().padStart(2, '0')}"
}

@Composable
private fun AlertsPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) = GroupPage(title, onBack) {
    Column(
        Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 12.dp).padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun AlertsCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.clip(CardShape).background(Color.White).padding(vertical = 4.dp), content = content)

@Composable
private fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = PhupColors.OnHeaderMuted, modifier = Modifier.padding(horizontal = 8.dp))

@Composable
private fun Choice(label: String, detail: String? = null, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onSelect).heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Labels(label, detail, Modifier.weight(1f))
        RadioButton(selected, onClick = null)
    }
}

@Composable
private fun SwitchRow(icon: ImageVector, label: String, detail: String?, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = PhupColors.Accent, modifier = Modifier.size(20.dp))
        Labels(label, detail, Modifier.weight(1f))
        Switch(on, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = PhupColors.Accent))
    }
}

@Composable
private fun Labels(label: String, detail: String?, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.titleMedium)
        if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted)
    }
}
