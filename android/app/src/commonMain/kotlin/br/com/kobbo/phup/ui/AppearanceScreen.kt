package br.com.kobbo.phup.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun AppearanceScreen(settings: ThemeSettings, onBack: () -> Unit) {
    val current by settings.scheme.collectAsStateWithLifecycle()
    Column(
        Modifier.fillMaxSize().background(PhupColors.Header).statusBarsPadding(),
    ) {
        Row(Modifier.padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(PhupIcons.Back, "Voltar", onBack)
            PageTitle("Aparência")
        }
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 12.dp),
        ) {
            Preview()
            SectionTitle("Cores", Modifier.padding(top = 12.dp))
            Column(Modifier.clip(CardShape).background(Color.White).selectableGroup().padding(vertical = 4.dp)) {
                Scheme.entries.forEach { scheme ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(scheme == current, role = Role.RadioButton) { settings.choose(scheme) }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Swatch(scheme.palette)
                        Column(Modifier.weight(1f)) {
                            Text(scheme.label, style = MaterialTheme.typography.titleMedium)
                            Text(scheme.detail, style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted)
                        }
                        RadioButton(selected = scheme == current, onClick = null)
                    }
                }
            }
        }
    }
}

@Composable
private fun Swatch(palette: Palette) {
    val shape = RoundedCornerShape(11.dp)
    Row(Modifier.size(44.dp, 34.dp).clip(shape).border(1.dp, Color.Black.copy(alpha = 0.14f), shape)) {
        for (color in listOf(palette.header, palette.mine, palette.action)) {
            Box(Modifier.weight(1f).fillMaxHeight().background(color))
        }
    }
}

/** Uma conversa em miniatura, só para ver as cores. */
@Composable
private fun Preview() {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(PhupColors.ChatBackground)
            .border(1.dp, Color.Black.copy(alpha = 0.08f), CardShape)
            .padding(12.dp)
            .clearAndSetSemantics {},
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            "Que tal essas cores?",
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.clip(TheirShape).background(Color.White).padding(horizontal = 11.dp, vertical = 7.dp),
        )
        Text(
            "Gostei!",
            style = MaterialTheme.typography.bodyLarge,
            color = PhupColors.OnMine,
            modifier = Modifier
                .align(Alignment.End)
                .clip(MineShape)
                .background(PhupColors.Mine)
                .padding(horizontal = 11.dp, vertical = 7.dp),
        )
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(
                Modifier.weight(1f).height(40.dp).clip(CircleShape).background(Color.White).padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text("Mensagem", style = MaterialTheme.typography.bodyLarge, color = PhupColors.Muted)
            }
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(PhupColors.Action),
                contentAlignment = Alignment.Center,
            ) {
                Icon(PhupIcons.Send, contentDescription = null, tint = PhupColors.OnAction, modifier = Modifier.size(19.dp))
            }
        }
    }
}
