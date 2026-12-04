package me.zerot2.talaria.ui.management

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.zerot2.talaria.R
import me.zerot2.talaria.management.QuestionTimeout
import me.zerot2.talaria.ui.errorText

@Composable
internal fun QuestionTimeoutField(service: QuestionTimeout) = key(service) {
    var value by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf<Int?>(null) }
    var error by remember { mutableStateOf<Exception?>(null) }
    var busy by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(reload) {
        error = null
        try {
            saved = service.read()
            value = saved?.toString().orEmpty()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e }
    }
    Column {
        if (saved != null) {
            val seconds = value.toIntOrNull()?.takeIf { it >= 0 }
            OutlinedTextField(value, { value = it }, enabled = !busy, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                label = { Text(stringResource(R.string.question_timeout)) },
                supportingText = { Text(stringResource(R.string.question_timeout_help)) }, isError = seconds == null)
            TextButton(enabled = !busy && seconds != null && seconds != saved, onClick = {
                if (seconds != null) scope.launch {
                    busy = true
                    error = null
                    try { service.save(seconds); saved = seconds }
                    catch (e: CancellationException) { throw e } catch (e: Exception) { error = e }
                    finally { busy = false }
                }
            }) { Text(stringResource(R.string.action_save)) }
        }
        error?.let {
            Text(errorText(it), color = MaterialTheme.colorScheme.error)
            if (saved == null) TextButton(onClick = { reload++ }) { Text(stringResource(R.string.action_retry)) }
        }
    }
}
