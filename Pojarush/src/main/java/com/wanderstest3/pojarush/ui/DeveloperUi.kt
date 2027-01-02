package com.wanderstest3.pojarush.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.Developer
import com.wanderstest3.pojarush.LauncherId
import com.wanderstest3.pojarush.Messages
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Only the owner sees this window, so its texts are in the two languages the owner uses. */
private fun say(portuguese: String, english: String) = if (Locale.getDefault().language == "pt") portuguese else english

val DeveloperTitle: String get() = say("Desenvolvedor", "Developer")

@Composable
fun DeveloperPage() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var signedIn by remember { mutableStateOf(Developer.signedIn(context)) }
    var asked by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    var reais by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("") }
    var recipient by remember { mutableStateOf("") }
    var everyone by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    fun run(work: () -> Unit, then: () -> Unit) {
        busy = true
        done = null
        error = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { work() } }.onSuccess { then() }.onFailure {
                if (it is Developer.SignIn) signedIn = false
                error = it.message ?: it.toString()
            }
            busy = false
        }
    }
    done?.let { Text(it, color = AccentText) }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (!signedIn) PojarushCard {
        CardTitle(say("Entrar", "Sign in"))
        Hint(say("O servidor manda um código para o fórum de reportes do Discord. Ele vale 10 minutos, e só é pedido uma vez neste celular.", "The server sends a code to the report forum on Discord. It lasts 10 minutes and is only asked for once on this phone."))
        AreaButton(say("Enviar código", "Send the code"), enabled = !busy) { run({ Developer.askCode(context) }) { asked = true } }
        if (asked) {
            OutlinedTextField(code, { code = it.filter(Char::isDigit).take(9) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(say("Código", "Code")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            Button(enabled = !busy && code.length == 9, onClick = { run({ Developer.signIn(context, code) }) { signedIn = true } }) { Text(say("Entrar", "Sign in")) }
        }
    } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Side by side, for neither to be scrolled to.
        Box(Modifier.weight(1f)) {
            PojarushCard {
                CardTitle(say("Liberar janela de doação", "Give the donor's window"))
                OutlinedTextField(target, { target = it.trim().take(32) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("PJ-XXXX-XXXX-XXXX-XXXX") })
                OutlinedTextField(value, { value = it.filter { c -> c.isDigit() || c == ',' || c == '.' }.take(9) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(say("Valor", "Amount")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = reais, onClick = { reais = true }, label = { Text("R$") })
                    FilterChip(selected = !reais, onClick = { reais = false }, label = { Text("US$") })
                }
                val amount = value.replace(',', '.').toDoubleOrNull()
                Button(enabled = !busy && amount != null && amount > 0 && LauncherId.normalize(target).length == 18, onClick = {
                    var given = ""
                    run({ given = Developer.grant(context, target, amount!!, reais) }) {
                        done = say("Liberado: $given para $target", "Given: $given to $target")
                        target = ""
                        value = ""
                    }
                }) { Text(say("Liberar", "Give")) }
            }
        }
        Box(Modifier.weight(1f)) {
            PojarushCard {
                CardTitle(say("Enviar mensagem", "Send a message"))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !everyone, onClick = { everyone = false; confirming = false }, label = { Text(say("Um launcher", "One launcher")) })
                    FilterChip(selected = everyone, onClick = { everyone = true; confirming = false }, label = { Text(say("Todos", "Everyone")) })
                }
                if (!everyone) OutlinedTextField(recipient, { recipient = it.trim().take(32) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("PJ-XXXX-XXXX-XXXX-XXXX") })
                OutlinedTextField(message, { message = it.take(Messages.MAX_TEXT); confirming = false }, Modifier.fillMaxWidth(), maxLines = 3, label = { Text(say("Mensagem", "Message")) })
                Button(enabled = !busy && message.isNotBlank() && (everyone || LauncherId.normalize(recipient).length == 18), onClick = {
                    if (everyone && !confirming) {
                        confirming = true
                    } else {
                        val to = if (everyone) null else recipient
                        run({ Developer.message(context, to, message) }) {
                            done = say("Mensagem enviada", "Message sent")
                            message = ""
                            confirming = false
                        }
                    }
                }) { Text(if (confirming) say("Toque de novo para enviar a todos", "Tap again to send to everyone") else say("Enviar", "Send")) }
            }
        }
    }
}
