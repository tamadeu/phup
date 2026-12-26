package br.com.kobbo.phup.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.R
import br.com.kobbo.phup.data.Accounts
import br.com.kobbo.phup.data.ApiException
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Um pedido ao servidor por vez, com o erro pronto para mostrar. */
class RequestState(private val scope: CoroutineScope) {
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun clearError() {
        error = null
    }

    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                block()
            } catch (e: ApiException) {
                error = e.message
            } catch (_: IOException) {
                error = "Sem conexão. Confira a internet e tente de novo."
            } finally {
                busy = false
            }
        }
    }
}

@Composable
fun rememberRequest(): RequestState {
    val scope = rememberCoroutineScope()
    return remember { RequestState(scope) }
}

@Composable
fun LoginScreen(accounts: Accounts, notice: String?) {
    var email by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var codeSent by rememberSaveable { mutableStateOf(false) }
    var agreed by rememberSaveable { mutableStateOf(false) }
    val request = rememberRequest()
    val verify = { request.run { accounts.verify(email, code) } }

    fun changeEmail() {
        codeSent = false
        code = ""
        request.clearError()
    }
    BackHandler(enabled = codeSent) { changeEmail() }

    if (!codeSent) {
        EntryPage("Oi! Qual é o seu e-mail?", notice ?: "Vamos mandar um código para você entrar. Não precisa de senha.") {
            PhupField(email, { email = it }, "E-mail", keyboard = KeyboardType.Email, error = request.error)
            Agreement(agreed) { agreed = it }
            PhupButton("Receber código", enabled = email.isNotBlank() && agreed, busy = request.busy) {
                request.run {
                    accounts.requestCode(email)
                    codeSent = true
                }
            }
        }
    } else {
        EntryPage("Digite o código", "Enviamos 6 números para ${email.trim()}. Eles valem por 10 minutos. Se a sua conta estiver aberta em outro aparelho, ela sai de lá.") {
            PhupField(
                value = code,
                onChange = { typed ->
                    code = typed.filter(Char::isDigit).take(6)
                    if (code.length == 6) verify()
                },
                label = "Código",
                keyboard = KeyboardType.NumberPassword,
                error = request.error,
            )
            PhupButton("Entrar", enabled = code.length == 6, busy = request.busy, onClick = verify)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(::changeEmail) { Text("Trocar e-mail") }
                TextButton(
                    onClick = {
                        code = ""
                        request.run { accounts.requestCode(email) }
                    },
                    enabled = !request.busy,
                ) { Text("Reenviar código") }
            }
        }
    }
}

@Composable
private fun Agreement(agreed: Boolean, onChange: (Boolean) -> Unit) {
    val link = TextLinkStyles(SpanStyle(color = PhupColors.Accent, fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline))
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            agreed, onChange,
            Modifier.semantics { contentDescription = "Tenho 13 anos ou mais e aceito os termos de uso e a política de privacidade" },
        )
        Text(
            buildAnnotatedString {
                append("Tenho 13 anos ou mais e aceito os ")
                withLink(LinkAnnotation.Url("$SITE/termos", link)) { append("termos de uso") }
                append(" e a ")
                withLink(LinkAnnotation.Url("$SITE/privacidade", link)) { append("política de privacidade") }
                append(".")
            },
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** Conta nova: a idade, quando o servidor sabe lê-la de um documento, e depois o perfil. */
@Composable
fun SignUpScreen(accounts: Accounts) {
    val guardianship = remember { accounts.guardianship() } ?: return
    val state by guardianship.state.collectAsStateWithLifecycle()
    val request = rememberRequest()
    var later by rememberSaveable { mutableStateOf(false) }
    val photos = rememberDocumentPhotos()
    val load = { request.run { guardianship.refresh() } }
    LaunchedEffect(Unit) { load() }
    val current = state
    when {
        current == null -> EntryPage("Só um instante", request.error ?: "Estamos preparando a sua conta.") {
            PhupButton("Tentar de novo", enabled = true, busy = request.busy, onClick = load)
            TextButton(accounts::logout, Modifier.align(Alignment.CenterHorizontally)) { Text("Entrar com outro e-mail") }
        }
        current.needsDocument && !later -> EntryPage("Confirme a sua idade", AGE_REASON) {
            DocumentForm(guardianship, onLater = { later = true }, onDone = {})
            TextButton(
                {
                    photos.clear()
                    accounts.logout()
                },
                Modifier.align(Alignment.CenterHorizontally),
            ) { Text("Entrar com outro e-mail") }
        }
        else -> ProfileScreen(accounts)
    }
}

@Composable
private fun ProfileScreen(accounts: Accounts) {
    var name by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    val request = rememberRequest()
    EntryPage("Como você se chama?", "As pessoas encontram você pelo nome de usuário.") {
        PhupField(name, { name = it }, "Nome", capitalization = KeyboardCapitalization.Words)
        PhupField(username, { username = it.trim().lowercase() }, "Usuário", placeholder = "ex.: maria_silva", error = request.error)
        PhupButton("Começar a conversar", enabled = name.isNotBlank() && username.isNotBlank(), busy = request.busy) {
            request.run { accounts.updateProfile(name, username) }
        }
        TextButton(accounts::logout, Modifier.align(Alignment.CenterHorizontally)) { Text("Entrar com outro e-mail") }
    }
}

@Composable
fun EntryPage(title: String, detail: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(PhupColors.Header)
            .statusBarsPadding()
            .imePadding(),
    ) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_notification), "Phup", Modifier.size(110.dp), tint = PhupColors.HeaderIcon)
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(SheetShape)
                .background(Color.White)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineLarge)
            Text(detail, style = MaterialTheme.typography.bodyLarge, color = PhupColors.Muted)
            content()
            Spacer(Modifier.size(4.dp))
        }
    }
}

@Composable
fun PhupField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    placeholder: String? = null,
    keyboard: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
    error: String? = null,
    secret: Boolean = false,
) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        supportingText = error?.let { { Text(it, style = MaterialTheme.typography.bodyMedium) } },
        isError = error != null,
        singleLine = true,
        visualTransformation = if (secret && !visible) PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon = if (secret) ({ TextButton({ visible = !visible }) { Text(if (visible) "Ocultar" else "Mostrar") } }) else null,
        shape = MaterialTheme.shapes.large,
        keyboardOptions = KeyboardOptions(
            capitalization = capitalization,
            autoCorrectEnabled = false,
            keyboardType = keyboard,
            imeAction = ImeAction.Done,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
fun PhupButton(label: String, enabled: Boolean, busy: Boolean, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(if (enabled) PhupColors.Action else PhupColors.Soft)
            .clickable(enabled = enabled && !busy, role = Role.Button, onClick = onClick),
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(26.dp), color = PhupColors.OnAction, strokeWidth = 3.dp)
        } else {
            Text(label, style = MaterialTheme.typography.titleMedium, color = if (enabled) PhupColors.OnAction else PhupColors.Muted)
        }
    }
}
