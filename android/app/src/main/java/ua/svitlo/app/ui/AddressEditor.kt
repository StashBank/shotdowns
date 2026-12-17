package ua.svitlo.app.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
fun AddressEditor(state: UiState, vm: ScheduleViewModel) {
    val editor = state.editor ?: return
    val cityKey = state.streets.keys.firstOrNull { it.equals(editor.city.trim(), ignoreCase = true) }
    val streetOptions = cityKey?.let { state.streets[it] }.orEmpty()
    Column(
        Modifier
            .fillMaxSize()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (editor.id == null) "Нова адреса" else "Змінити адресу",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = vm::closeEditor) { Text("Скасувати") }
        }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(top = 8.dp),
        ) {
            SuggestField(
                label = "Назва",
                value = editor.name,
                placeholder = "Дім",
                suggestions = emptyList(),
                onValue = vm::onName,
                onPick = {},
            )
            SuggestField(
                label = "Населений пункт",
                value = editor.city,
                suggestions = state.streets.keys.toList(),
                onValue = vm::onCity,
                onPick = vm::pickCity,
                modifier = Modifier.padding(top = 10.dp),
            )
            SuggestField(
                label = "Вулиця",
                value = editor.street,
                suggestions = streetOptions,
                onValue = vm::onStreet,
                onPick = vm::pickStreet,
                modifier = Modifier.padding(top = 10.dp),
            )
            SuggestField(
                label = "Будинок",
                value = editor.house,
                suggestions = state.houseOptions,
                suggestWhenBlank = false,
                onValue = vm::onHouse,
                onPick = vm::pickHouse,
                onFocus = vm::onHouseFocus,
                trailing = if (state.housesLoading) {
                    {
                        CircularProgressIndicator(
                            Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                } else {
                    null
                },
                modifier = Modifier.padding(top = 10.dp),
            )
            if (!editor.error.isNullOrBlank()) {
                Text(
                    editor.error,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
        Button(
            onClick = vm::saveEditor,
            enabled = !editor.busy,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
        ) {
            if (editor.busy) {
                CircularProgressIndicator(
                    Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            } else {
                Text("Зберегти")
            }
        }
    }
}

@Composable
private fun SuggestField(
    label: String,
    value: String,
    suggestions: List<String>,
    onValue: (String) -> Unit,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    suggestWhenBlank: Boolean = true,
    onFocus: () -> Unit = {},
    trailing: (@Composable () -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val matches = if (!focused) {
        emptyList()
    } else {
        visibleSuggestions(suggestions, value, suggestWhenBlank)
    }
    Column(modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = onValue,
            label = { Text(label) },
            placeholder = placeholder?.let { hint -> { Text(hint) } },
            singleLine = true,
            trailingIcon = trailing,
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) onFocus()
                },
        )
        if (matches.isNotEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)),
            ) {
                matches.forEach { item ->
                    TextButton(
                        onClick = { onPick(item) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(item, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Start)
                    }
                }
            }
        }
    }
}
