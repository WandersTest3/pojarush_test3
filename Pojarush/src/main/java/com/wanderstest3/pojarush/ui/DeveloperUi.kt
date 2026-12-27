package com.wanderstest3.pojarush.ui

import androidx.compose.foundation.layout.Arrangement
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
    PojarushCard {
        if (!signedIn) {
            CardTitle(say("Entrar", "Sign in"))
            Hint(say("O servidor manda um código para o fórum de reportes do Discord. Ele vale 10 minutos, e só é pedido uma vez neste celular.", "The server sends a code to the report forum on Discord. It lasts 10 minutes and is only asked for once on this phone."))
            AreaButton(say("Enviar código", "Send the code"), enabled = !busy) { run({ Developer.askCode(context) }) { asked = true } }
            if (asked) {
                OutlinedTextField(code, { code = it.filter(Char::isDigit).take(9) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(say("Código", "Code")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Button(enabled = !busy && code.length == 9, onClick = { run({ Developer.signIn(context, code) }) { signedIn = true } }) { Text(say("Entrar", "Sign in")) }
            }
        } else {
            CardTitle(say("Liberar janela de doação", "Give the donor's window"))
            Hint(say("Cole o ID do launcher de quem doou. Na próxima vez que ele abrir o launcher, aparece o agradecimento e a tela para fazer o cartão.", "Paste the launcher ID of who donated. The next time they open the launcher it thanks them and opens the card's form."))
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
        done?.let { Text(it, color = AccentText) }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
