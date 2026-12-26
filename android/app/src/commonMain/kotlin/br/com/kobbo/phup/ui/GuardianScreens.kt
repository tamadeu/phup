package br.com.kobbo.phup.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.data.ApiException
import br.com.kobbo.phup.data.ApprovalDto
import br.com.kobbo.phup.data.GuardianCodeDto
import br.com.kobbo.phup.data.GuardianState
import br.com.kobbo.phup.data.Guardianship
import br.com.kobbo.phup.data.WardDto
import br.com.kobbo.phup.data.asGuardianCode
import br.com.kobbo.phup.data.origin
import br.com.kobbo.phup.data.shownName
import br.com.kobbo.phup.data.title
import br.com.kobbo.phup.media.rememberPhoto
import kotlinx.coroutines.delay

const val AGE_REASON = "Fotografe o seu RG ou a sua CNH. As fotos servem só para ler a data de nascimento, e o Phup não as guarda."

/** Sem o serviço de leitura, ou depois de muitas tentativas, a pessoa não fica presa aqui. */
private val CAN_WAIT = setOf("documents_failed", "documents_limit", "documents_off")

@Composable
private fun GuardianPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    GroupPage(title, onBack) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 12.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
private fun GuardianCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(CardShape).background(PhupColors.Card).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
private fun Problem(text: String?) {
    if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = PhupColors.Missed)
}

// Idade

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun AgeScreen(guardianship: Guardianship, onBack: () -> Unit) {
    val photos = rememberDocumentPhotos()
    val leave = {
        photos.clear()
        onBack()
    }
    BackHandler(onBack = leave)
    GuardianPage("Confirmar idade", leave) {
        GuardianCard {
            Text(AGE_REASON, style = MaterialTheme.typography.bodyLarge)
            DocumentForm(guardianship, onLater = null, onDone = onBack)
        }
    }
}

/** As fotos do documento e o envio. Com [onLater], oferece seguir sem isso se a leitura falhar do nosso lado. */
@Composable
fun DocumentForm(guardianship: Guardianship, onLater: (() -> Unit)?, onDone: () -> Unit) {
    val photos = rememberDocumentPhotos()
    val request = rememberRequest()
    var front by rememberSaveable { mutableStateOf<String?>(null) }
    var back by rememberSaveable { mutableStateOf<String?>(null) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var choosingBack by rememberSaveable { mutableStateOf(false) }
    var canWait by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        // O Android pode ter limpado a pasta temporária; e uma foto esquecida aqui não deve ficar.
        front = front?.takeIf(photos::exists)
        back = back?.takeIf(photos::exists)
        if (front == null && back == null) photos.clear()
    }
    DocumentPhotoSheet(choosing, photos, onDismiss = { choosing = false }) { path ->
        request.clearError()
        if (choosingBack) {
            back?.let(photos::delete)
            back = path
        } else {
            front?.let(photos::delete)
            front = path
        }
    }
    fun choose(isBack: Boolean) {
        choosingBack = isBack
        choosing = true
    }

    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        DocumentSide("Frente", front, Modifier.weight(1f), enabled = !request.busy) { choose(isBack = false) }
        DocumentSide("Verso", back, Modifier.weight(1f), enabled = !request.busy) { choose(isBack = true) }
    }
    Text(
        "No RG, mande os dois lados. Use o documento original, em um lugar claro, sem reflexo e com todas as letras legíveis.",
        style = MaterialTheme.typography.bodyMedium,
        color = PhupColors.Muted,
    )
    Problem(request.error)
    PhupButton("Enviar para conferir", enabled = front != null, busy = request.busy) {
        request.run {
            try {
                guardianship.sendDocument(photos.read(front ?: return@run), back?.let { photos.read(it) })
            } catch (e: ApiException) {
                canWait = e.code in CAN_WAIT
                throw e
            }
            photos.clear()
            onDone()
        }
    }
    if (request.busy) Text("A conferência pode levar até um minuto.", style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted)
    if (canWait && onLater != null && !request.busy) {
        TextButton({
            photos.clear()
            onLater()
        }) { Text("Confirmar depois") }
    }
}

@Composable
private fun DocumentSide(label: String, path: String?, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1.5f)
                .clip(MaterialTheme.shapes.large)
                .background(PhupColors.Field)
                .clickable(enabled, onClickLabel = if (path == null) "Fotografar" else "Trocar a foto", role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (path == null) {
                Icon(PhupIcons.Camera, contentDescription = null, tint = PhupColors.Accent, modifier = Modifier.size(28.dp))
            } else {
                val image by rememberPhoto(path, 600)
                image?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            }
        }
        Text(if (path == null) label else "$label: trocar", style = MaterialTheme.typography.titleSmall)
    }
}

// Guardião

@Composable
fun GuardianScreen(guardianship: Guardianship, onBack: () -> Unit, onAge: () -> Unit, onWard: (String) -> Unit) {
    val state by guardianship.state.collectAsStateWithLifecycle()
    val request = rememberRequest()
    LaunchedEffect(Unit) { request.run { guardianship.refresh() } }
    GuardianPage("Idade e guardião", onBack) {
        val current = state
        when {
            current == null -> GuardianCard {
                Text(request.error ?: "Carregando…", style = MaterialTheme.typography.bodyLarge)
                if (request.error != null) TextButton({ request.run { guardianship.refresh() } }) { Text("Tentar de novo") }
            }
            !current.status.verified -> GuardianCard {
                Text(
                    "Confirme a sua idade com um documento. Com 18 anos ou mais, você também pode ser guardião de um adolescente e aprovar com quem ele conversa.",
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (current.needsDocument) {
                    PhupButton("Confirmar idade", enabled = true, busy = false, onClick = onAge)
                } else {
                    Text("A conferência de documentos está fora do ar agora.", style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted)
                }
            }
            current.status.adult -> Wards(guardianship, current, onWard)
            current.status.guardian != null -> MyGuardian(guardianship, current)
            else -> FindGuardian(guardianship, current)
        }
    }
}

@Composable
private fun MyGuardian(guardianship: Guardianship, state: GuardianState) {
    var leaving by rememberSaveable { mutableStateOf(false) }
    val guardian = state.status.guardian ?: return
    GuardianCard {
        Text("${guardian.shownName} é seu guardião", style = MaterialTheme.typography.titleMedium)
        guardian.username?.let { Text("@$it", style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted) }
        Text(
            "Seu guardião aprova com quem você conversa e em que grupos você entra. Ele não lê as suas mensagens.",
            style = MaterialTheme.typography.bodyLarge,
        )
        if (state.status.required) {
            Text("Você pode desfazer o vínculo a partir dos 16 anos.", style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted)
        }
    }
    if (!state.status.required) {
        Column(Modifier.clip(CardShape).background(PhupColors.Card).padding(vertical = 4.dp)) {
            ActionRow(PhupIcons.Exit, "Desfazer o vínculo", danger = true) { leaving = true }
        }
    }
    if (leaving) {
        ConfirmDialog(
            title = "Desfazer o vínculo?",
            text = "${guardian.shownName} deixa de aprovar os seus contatos e grupos.",
            action = "Desfazer",
            onDismiss = { leaving = false },
            onConfirm = guardianship::leave,
        )
    }
}

@Composable
private fun FindGuardian(guardianship: Guardianship, state: GuardianState) {
    val request = rememberRequest()
    var code by remember { mutableStateOf<GuardianCodeDto?>(null) }
    LaunchedEffect(code) {
        val current = code ?: return@LaunchedEffect
        delay(current.seconds * 1_000)
        code = null
    }
    GuardianCard {
        Text(if (state.status.required) "Falta vincular o seu guardião" else "Guardião", style = MaterialTheme.typography.titleMedium)
        Text(
            if (state.status.required) {
                "Antes dos 16 anos, você precisa de um guardião para conversar no Phup: seu pai, sua mãe ou outro responsável legal. " +
                    "Ele aprova os seus contatos e grupos, mas não lê as suas mensagens."
            } else {
                "Se quiser, vincule seu pai, sua mãe ou outro responsável legal. Ele passa a aprovar os seus contatos e grupos, mas não lê as suas mensagens."
            },
            style = MaterialTheme.typography.bodyLarge,
        )
        val current = code
        if (current != null) {
            Text(
                current.code.asGuardianCode(),
                style = MaterialTheme.typography.headlineLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            )
            Text(
                "Peça para o seu responsável abrir o Phup dele, tocar em Você, em Idade e guardião, e digitar este código. " +
                    "Ele vale por ${current.seconds / 60} minutos. Passe só para ele.",
                style = MaterialTheme.typography.bodyMedium,
                color = PhupColors.Muted,
            )
        }
        Problem(request.error)
        PhupButton(if (current == null) "Gerar código" else "Gerar outro código", enabled = true, busy = request.busy) {
            request.run { code = guardianship.newCode() }
        }
    }
}

@Composable
private fun Wards(guardianship: Guardianship, state: GuardianState, onWard: (String) -> Unit) {
    val request = rememberRequest()
    var code by rememberSaveable { mutableStateOf("") }
    var responsible by rememberSaveable { mutableStateOf(false) }
    if (state.wards.isNotEmpty()) {
        Column {
            SectionTitle("Você é guardião de")
            Column(Modifier.clip(CardShape).background(PhupColors.Card).padding(vertical = 4.dp)) {
                state.wards.forEach { ward -> WardRow(ward) { onWard(ward.id) } }
            }
        }
    }
    Column {
        SectionTitle("Vincular um adolescente")
        GuardianCard {
            Text(
                "Você aprova com quem ele conversa e em que grupos ele entra. As mensagens continuam só dele. " +
                    "No Phup dele, em Você, Idade e guardião, gere um código e digite aqui.",
                style = MaterialTheme.typography.bodyLarge,
            )
            PhupField(
                code, { typed -> code = typed.filter(Char::isLetterOrDigit).uppercase().take(8) }, "Código",
                capitalization = KeyboardCapitalization.Characters, error = request.error,
            )
        }
        Column(Modifier.padding(top = 12.dp).clip(CardShape).background(PhupColors.Card).padding(vertical = 4.dp)) {
            CheckRow("Sou responsável legal por este adolescente", responsible) { responsible = it }
        }
        Box(Modifier.padding(top = 12.dp)) {
            PhupButton("Vincular", enabled = code.length == 8 && responsible, busy = request.busy) {
                request.run {
                    guardianship.addWard(code)
                    code = ""
                    responsible = false
                }
            }
        }
    }
}

@Composable
private fun WardRow(ward: WardDto, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(ward.shownName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val waiting = when (ward.pending) {
                0 -> "Nada esperando você"
                1 -> "1 pedido esperando você"
                else -> "${ward.pending} pedidos esperando você"
            }
            Text(waiting, style = MaterialTheme.typography.bodyMedium, color = if (ward.pending > 0) PhupColors.Accent else PhupColors.Muted)
        }
        Icon(PhupIcons.Chevron, contentDescription = null, tint = PhupColors.Muted, modifier = Modifier.size(15.dp))
    }
}

/** Os contatos e grupos de um adolescente, com o que espera resposta primeiro. */
@Composable
fun WardScreen(guardianship: Guardianship, wardId: String, onBack: () -> Unit) {
    val state by guardianship.state.collectAsStateWithLifecycle()
    val ward = state?.wards?.find { it.id == wardId }
    val loading = rememberRequest()
    val deciding = rememberRequest()
    var approvals by remember { mutableStateOf<List<ApprovalDto>?>(null) }
    var releasing by rememberSaveable { mutableStateOf(false) }

    val load = {
        loading.run {
            // Depois de o app ser encerrado pelo Android, esta tela volta antes de a lista chegar.
            if (guardianship.state.value == null) guardianship.refresh()
            do {
                val version = guardianship.state.value?.version
                approvals = guardianship.approvals(wardId)
            } while (guardianship.state.value?.version != version) // chegou outro pedido no meio
        }
    }
    LaunchedEffect(state?.version) { load() }
    // O vínculo acabou, daqui ou do outro lado.
    val gone = state != null && ward == null
    LaunchedEffect(gone) { if (gone) onBack() }

    val decide = { approval: ApprovalDto, approved: Boolean ->
        deciding.run { guardianship.decide(wardId, approval.id, approved) }
    }
    GuardianPage(ward?.shownName.orEmpty(), onBack) {
        val all = approvals
        Problem(deciding.error)
        if (ward == null || all == null) {
            GuardianCard {
                Text(loading.error ?: "Carregando…", style = MaterialTheme.typography.bodyLarge)
                if (loading.error != null) {
                    TextButton(load) { Text("Tentar de novo") }
                }
            }
        } else {
            val waiting = all.filter { it.pending }
            val approved = all.filter { it.approved }
            val refused = all.filter { !it.pending && !it.approved }
            if (all.isEmpty()) {
                GuardianCard { Text("Quando alguém quiser conversar com ${ward.shownName}, o pedido aparece aqui.", style = MaterialTheme.typography.bodyLarge) }
            }
            Approvals("Esperando você", waiting, ward, enabled = !deciding.busy, decide)
            Approvals("Aprovados", approved, ward, enabled = !deciding.busy, decide)
            Approvals("Recusados", refused, ward, enabled = !deciding.busy, decide)
            Column(Modifier.clip(CardShape).background(PhupColors.Card).padding(vertical = 4.dp)) {
                ActionRow(PhupIcons.Exit, "Deixar de ser guardião", danger = true) { releasing = true }
            }
        }
    }
    if (releasing && ward != null) {
        ConfirmDialog(
            title = "Deixar de ser guardião?",
            text = "Você não aprova mais os contatos e grupos de ${ward.shownName}. Antes dos 16 anos, ele só volta a conversar com outro guardião.",
            action = "Deixar",
            onDismiss = { releasing = false },
            onConfirm = { guardianship.removeWard(wardId) },
        )
    }
}

@Composable
private fun Approvals(title: String, approvals: List<ApprovalDto>, ward: WardDto, enabled: Boolean, onDecide: (ApprovalDto, Boolean) -> Unit) {
    if (approvals.isEmpty()) return
    Column {
        SectionTitle(title)
        Column(Modifier.clip(CardShape).background(PhupColors.Card).padding(vertical = 4.dp)) {
            approvals.forEach { ApprovalRow(it, ward, enabled) { approved -> onDecide(it, approved) } }
        }
    }
}

@Composable
private fun ApprovalRow(approval: ApprovalDto, ward: WardDto, enabled: Boolean, onDecide: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(approval.title(), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val username = approval.people.singleOrNull()?.username?.takeIf { !approval.group }?.let { "@$it" }
            val detail = listOfNotNull(username, approval.origin(ward).takeIf { approval.pending }).joinToString(" · ")
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = PhupColors.Muted)
        }
        if (approval.pending || approval.approved) {
            TextButton({ onDecide(false) }, enabled = enabled) { Text(if (approval.pending) "Recusar" else "Retirar", color = PhupColors.Missed) }
        }
        if (!approval.approved) TextButton({ onDecide(true) }, enabled = enabled) { Text("Aprovar") }
    }
}
