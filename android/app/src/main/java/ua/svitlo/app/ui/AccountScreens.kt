package ua.svitlo.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun AuthScreen(state: UiState, vm: ScheduleViewModel) {
    val auth = state.auth ?: return
    val palette = LocalSchedulePalette.current
    Column(
        Modifier
            .fillMaxSize()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        TextButton(onClick = vm::closeAuth) { Text("До графіка") }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                "Без входу адреси лишаються лише на цьому пристрої. Після входу вони зберігаються в акаунті і тут.",
                color = palette.mute,
                fontSize = 13.sp,
                modifier = Modifier.padding(bottom = 12.dp),
            )
            if (auth.askAppToken) {
                OutlinedTextField(
                    value = auth.appToken,
                    onValueChange = vm::onAppToken,
                    label = { Text("Код доступу") },
                    singleLine = true,
                    enabled = !auth.busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                )
            }
            Text("Увійти", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(
                value = auth.loginNick,
                onValueChange = vm::onLoginNick,
                label = { Text("Нік") },
                singleLine = true,
                enabled = !auth.busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            )
            SecretField(
                label = "Пароль",
                value = auth.loginPassword,
                onValue = vm::onLoginPassword,
                enabled = !auth.busy,
                modifier = Modifier.padding(top = 10.dp),
            )
            auth.loginError?.let { message ->
                Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
            }
            Button(
                onClick = vm::submitLogin,
                enabled = !auth.busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
            ) {
                if (auth.pending == "login") {
                    CircularProgressIndicator(
                        Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    Text("Увійти")
                }
            }

            Text(
                "Реєстрація",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 28.dp),
            )
            OutlinedTextField(
                value = auth.registerNick,
                onValueChange = vm::onRegisterNick,
                label = { Text("Нік") },
                singleLine = true,
                enabled = !auth.busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            )
            SecretField(
                label = "Пароль",
                value = auth.registerPassword,
                onValue = vm::onRegisterPassword,
                enabled = !auth.busy,
                modifier = Modifier.padding(top = 10.dp),
            )
            auth.registerError?.let { message ->
                Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
            }
            Button(
                onClick = vm::submitRegister,
                enabled = !auth.busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 12.dp),
            ) {
                if (auth.pending == "register") {
                    CircularProgressIndicator(
                        Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    Text("Створити акаунт")
                }
            }
        }
    }
}

@Composable
fun AccountScreen(state: UiState, vm: ScheduleViewModel) {
    val cabinet = state.cabinet ?: return
    val palette = LocalSchedulePalette.current
    var confirmLogout by remember { mutableStateOf(false) }
    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("Вийти з акаунта?") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogout = false
                    vm.logout()
                }) { Text("Вийти") }
            },
            dismissButton = {
                TextButton(onClick = { confirmLogout = false }) { Text("Скасувати") }
            },
        )
    }
    Column(
        Modifier
            .fillMaxSize()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        TextButton(onClick = vm::closeAccount) { Text("До графіка") }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                state.user?.nickname ?: "Особистий кабінет",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "Нік змінити не можна. Після зміни пароля інші сесії цього акаунта закриються.",
                color = palette.mute,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            SecretField(
                label = "Поточний пароль",
                value = cabinet.currentPassword,
                onValue = vm::onCurrentPassword,
                enabled = !cabinet.busy,
            )
            SecretField(
                label = "Новий пароль",
                value = cabinet.newPassword,
                onValue = vm::onNewPassword,
                enabled = !cabinet.busy,
                modifier = Modifier.padding(top = 10.dp),
            )
            SecretField(
                label = "Новий пароль ще раз",
                value = cabinet.confirmPassword,
                onValue = vm::onConfirmPassword,
                enabled = !cabinet.busy,
                modifier = Modifier.padding(top = 10.dp),
            )
            cabinet.error?.let { message ->
                Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
            }
            cabinet.ok?.let { message ->
                Text(message, color = palette.mute, modifier = Modifier.padding(top = 8.dp))
            }
            Button(
                onClick = vm::changePassword,
                enabled = !cabinet.busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
            ) {
                if (cabinet.busy) {
                    CircularProgressIndicator(
                        Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    Text("Змінити пароль")
                }
            }
            TextButton(
                onClick = { confirmLogout = true },
                enabled = !cabinet.busy,
                modifier = Modifier.padding(top = 4.dp),
            ) { Text("Вийти") }
        }
    }
}

@Composable
private fun SecretField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = modifier.fillMaxWidth(),
    )
}
