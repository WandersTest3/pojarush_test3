package com.wanderstest3.pojarush.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.controls.ControlSettings

@Composable
fun MemorySettings(settings: ControlSettings) {
    val context = LocalContext.current
    val totalMb = remember {
        val info = android.app.ActivityManager.MemoryInfo()
        (context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(info)
        (info.totalMem / (1024L * 1024L)).toInt()
    }
    val maxMb = (totalMb - 1024).coerceAtLeast(1024)
    var auto by remember { mutableStateOf(settings.javaHeapMb <= 0) }
    var heapText by remember { mutableStateOf(settings.javaHeapMb.coerceIn(512, maxMb).toString()) }
    fun applyHeap(mb: Int) {
        val v = mb.coerceIn(512, maxMb)
        settings.javaHeapMb = v
        heapText = v.toString()
    }
    PojarushCard {
        CardTitle(stringResource(R.string.memory_title))
        Hint(stringResource(R.string.memory_desc))
        Hint(stringResource(R.string.memory_total, totalMb))
        SettingSwitch(stringResource(R.string.memory_auto), auto, stringResource(R.string.memory_auto_desc)) {
            auto = it
            settings.javaHeapMb = if (it) 0 else 2048.coerceAtMost(maxMb)
            heapText = settings.javaHeapMb.coerceIn(512, maxMb).toString()
        }
        if (!auto) {
            SettingSlider(
                stringResource(R.string.memory_heap),
                settings.javaHeapMb.coerceIn(512, maxMb).toFloat(),
                512f..maxMb.toFloat(),
                256f,
                { context.getString(R.string.memory_value, it.toInt()) },
                default = 2048f.coerceIn(512f, maxMb.toFloat()),
            ) { applyHeap(Math.round(it)) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = heapText,
                    onValueChange = { t ->
                        heapText = t.filter(Char::isDigit).take(5)
                        heapText.toIntOrNull()?.takeIf { it in 512..maxMb }?.let { settings.javaHeapMb = it }
                    },
                    modifier = Modifier.width(150.dp),
                    singleLine = true,
                    label = { Text(stringResource(R.string.memory_exact)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { heapText.toIntOrNull()?.let(::applyHeap) })
                )
                Text("MB")
            }
            Hint(stringResource(R.string.memory_range, 512, maxMb))
        }
    }
}
