package ua.svitlo.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.TileMode
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.ZonedDateTime
import kotlinx.coroutines.delay
import ua.svitlo.app.background.ChangeNotifier
import ua.svitlo.app.data.APK_URL
import ua.svitlo.app.data.DaySchedule
import ua.svitlo.app.data.Schedule
import ua.svitlo.app.dtek.KYIV
import ua.svitlo.app.dtek.Power
import ua.svitlo.app.dtek.Status
import ua.svitlo.app.dtek.StatusKind
import ua.svitlo.app.dtek.dayLabel
import ua.svitlo.app.dtek.hourDescription
import ua.svitlo.app.dtek.infoNote
import ua.svitlo.app.dtek.scheduleNote
import ua.svitlo.app.dtek.slotHalves
import ua.svitlo.app.dtek.statusOf

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleScreen(vm: ScheduleViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val webView by vm.webView.collectAsStateWithLifecycle()
    val now by produceState(initialValue = ZonedDateTime.now(KYIV)) {
        while (true) {
            value = ZonedDateTime.now(KYIV)
            delay(30_000)
        }
    }
    val context = LocalContext.current
    var canNotify by remember { mutableStateOf(ChangeNotifier.allowed(context)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canNotify = ChangeNotifier.allowed(context)
                vm.refreshIfStale()
                vm.checkForUpdate()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(lifecycle) {
        // Згорнутий застосунок оновлює RefreshWorker.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(5 * 60 * 1000)
                vm.refreshIfStale()
            }
        }
    }
    AskNotifications(hasAddresses = state.cards.isNotEmpty())
    val overlay = state.editor != null || state.auth != null || state.cabinet != null
    BackHandler(enabled = overlay) {
        when {
            state.editor != null -> vm.closeEditor()
            state.auth != null -> vm.closeAuth()
            else -> vm.closeAccount()
        }
    }

    var pendingDelete by remember { mutableStateOf<String?>(null) }
    pendingDelete?.let { id ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Видалити цю адресу?") },
            confirmButton = {
                TextButton(onClick = {
                    vm.delete(id)
                    pendingDelete = null
                }) { Text("Видалити") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Скасувати") }
            },
        )
    }

    if (state.askUpdate && !overlay && !state.showBrowser && pendingDelete == null) {
        AlertDialog(
            onDismissRequest = vm::closeUpdate,
            title = { Text("Є нова версія ${state.newVersion}") },
            text = { Text("У вас встановлено версію ${state.appVersion}. Завантажте APK і відкрийте його, щоб оновити застосунок.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.closeUpdate()
                    openApk(context)
                }) { Text("Завантажити") }
            },
            dismissButton = {
                TextButton(onClick = vm::closeUpdate) { Text("Пізніше") }
            },
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            if (!overlay) {
                TopAppBar(
                    title = { Text("Світло", fontWeight = FontWeight.SemiBold) },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground,
                    ),
                    actions = {
                        TextButton(
                            onClick = vm::openAccount,
                            modifier = Modifier.widthIn(max = 140.dp),
                        ) {
                            Text(
                                state.user?.nickname ?: "Увійти",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (state.refreshing) {
                            CircularProgressIndicator(
                                Modifier
                                    .padding(end = 8.dp)
                                    .size(22.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            IconButton(onClick = vm::refresh) {
                                Icon(Icons.Filled.Refresh, contentDescription = "Оновити")
                            }
                        }
                        Button(
                            onClick = { vm.openEditor(null) },
                            modifier = Modifier.padding(end = 8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) { Text("Додати") }
                    },
                )
            }
        },
    ) { padding ->
        Box(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .clipToBounds(),
        ) {
            Box(
                Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter,
            ) {
                when {
                    state.editor != null -> AddressEditor(state, vm)
                    state.auth != null -> AuthScreen(state, vm)
                    state.cabinet != null -> AccountScreen(state, vm)
                    else -> Box(
                        Modifier
                            .widthIn(max = 640.dp)
                            .fillMaxSize(),
                    ) {
                        ScheduleList(
                            state = state,
                            now = now,
                            canNotify = canNotify,
                            onNotify = vm::setNotify,
                            onRefresh = vm::refresh,
                            onEdit = vm::openEditor,
                            onDelete = { pendingDelete = it },
                        )
                        if (!state.showBrowser) {
                            UpdateLink(state.appVersion, state.newVersion, Modifier.align(Alignment.BottomCenter))
                        }
                    }
                }
            }
            // Після збою WebView створюється заново, тож і в екран його треба вставити заново.
            key(webView) {
                AndroidView(
                    factory = {
                        val web = webView
                        (web.parent as? ViewGroup)?.removeView(web)
                        web.post { vm.markAttached(web) }
                        web
                    },
                    update = { web ->
                        vm.markAttached(web)
                        val show = state.showBrowser
                        web.isFocusable = show
                        web.isFocusableInTouchMode = show
                        web.importantForAccessibility = if (show) {
                            View.IMPORTANT_FOR_ACCESSIBILITY_YES
                        } else {
                            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                        }
                    },
                    modifier = if (state.showBrowser) {
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(300.dp)
                    } else {
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(640.dp)
                            .offset(y = 4000.dp)
                            // Самого зсуву замало: WebView малює повз обрізання Compose і заливає білим увесь екран.
                            .drawWithContent {}
                    },
                )
            }
            if (state.showBrowser) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 300.dp)
                        .fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 8.dp,
                ) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(
                            "ДТЕК перевіряє з’єднання. Якщо з’явиться перевірка, пройдіть її у вікні нижче.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        TextButton(onClick = vm::retry) { Text("Спробувати ще раз") }
                    }
                }
            }
        }
    }
}

/** Питаємо один раз, коли вже є адреса, про яку сповіщати. Далі це вмикають у налаштуваннях Android. */
@Composable
private fun AskNotifications(hasAddresses: Boolean) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(hasAddresses) {
        if (!hasAddresses || ChangeNotifier.allowed(context)) return@LaunchedEffect
        val prefs = context.getSharedPreferences("notifications", Context.MODE_PRIVATE)
        if (prefs.getBoolean("asked", false)) return@LaunchedEffect
        prefs.edit().putBoolean("asked", true).apply()
        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScheduleList(
    state: UiState,
    now: ZonedDateTime,
    canNotify: Boolean,
    onNotify: (String, Boolean) -> Unit,
    onRefresh: () -> Unit,
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val palette = LocalSchedulePalette.current
    val warning = staleWarning(state.cards, state.offline, now.toLocalDate())
    val footer = footerText(state, now, warned = warning != null)
    PullToRefreshBox(
        isRefreshing = state.refreshing,
        onRefresh = onRefresh,
        modifier = Modifier
            .widthIn(max = 640.dp)
            .fillMaxWidth()
            .fillMaxHeight(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = if (state.showBrowser) 400.dp else 56.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (warning != null) {
                item { StaleWarning(warning) }
            }
            if (footer != null) {
                item {
                    Text(footer, color = palette.mute, fontSize = 13.sp)
                }
            }
            if (state.loaded && state.cards.isEmpty()) {
                item {
                    Text(
                        "Додайте адресу, і графік буде тут одним дотиком.",
                        color = palette.mute,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                    )
                }
            }
            items(state.cards, key = { it.address.id }) { card ->
                ScheduleCard(
                    card = card,
                    now = now,
                    canNotify = canNotify,
                    onNotify = { onNotify(card.address.id, it) },
                    onEdit = { onEdit(card.address.id) },
                    onDelete = { onDelete(card.address.id) },
                )
            }
        }
    }
}

@Composable
private fun StaleWarning(text: String) {
    Text(
        text,
        color = MaterialTheme.colorScheme.onSurface,
        fontSize = 15.sp,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .border(2.dp, LocalSchedulePalette.current.now, RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
            .padding(12.dp),
    )
}

@Composable
private fun ScheduleCard(
    card: CardUi,
    now: ZonedDateTime,
    canNotify: Boolean,
    onNotify: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalSchedulePalette.current
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, palette.line),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(card.address.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "${card.address.city}, ${card.address.street}, ${card.address.house}",
                color = palette.mute,
                fontSize = 14.sp,
                modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
            )
            val schedule = card.schedule
            when {
                schedule != null -> ScheduleBody(schedule, now)
                card.loading -> Text("Завантаження…", color = palette.mute)
                !card.error.isNullOrBlank() -> Text(card.error, color = MaterialTheme.colorScheme.error)
                else -> Text("Завантаження…", color = palette.mute)
            }
            NotifyCheckbox(card.address.notify, canNotify, onNotify)
            Row {
                TextButton(onClick = onEdit) { Text("Змінити") }
                TextButton(onClick = onDelete) { Text("Видалити") }
            }
        }
    }
}

@Composable
private fun NotifyCheckbox(checked: Boolean, canNotify: Boolean, onChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange)
            .padding(vertical = 12.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text("Сповіщення про оновлення", modifier = Modifier.padding(start = 12.dp))
    }
    if (checked && !canNotify) {
        TextButton(onClick = { openNotificationSettings(context) }) {
            Text("Android блокує сповіщення. Дозволити")
        }
    }
}

private fun openNotificationSettings(context: Context) {
    val settings = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    runCatching { context.startActivity(settings) }
}

@Composable
private fun ScheduleBody(schedule: Schedule, now: ZonedDateTime) {
    val palette = LocalSchedulePalette.current
    val today = now.toLocalDate()
    infoNote(schedule)?.let { note ->
        Text(note, color = palette.mute, fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp))
    }
    schedule.lines.forEachIndexed { index, line ->
        if (index > 0) {
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = palette.line)
        }
        if (schedule.lines.size > 1) {
            Text(line.name, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
        }
        StatusLine(statusOf(line.days, now))
        line.days.filter { it.date >= today.toString() }.take(2).forEach { day ->
            Text(
                dayLabel(day.date, today),
                color = palette.mute,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 8.dp, bottom = 3.dp),
            )
            HourGrid(day, if (day.date == today.toString()) now.hour * 60 + now.minute else null)
        }
    }
    val note = scheduleNote(schedule)
    if (note.isNotBlank()) {
        Text(note, color = palette.mute, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun StatusLine(status: Status) {
    if (status.kind == StatusKind.UNKNOWN) {
        Text(status.text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        PowerDot(if (status.kind == StatusKind.OFF) Power.OFF else if (status.kind == StatusKind.MAYBE) Power.MAYBE else Power.ON)
        Text(status.text, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun PowerDot(power: Power) {
    Box(
        Modifier
            .size(12.dp)
            .border(2.dp, MaterialTheme.colorScheme.onBackground, CircleShape)
            .padding(2.dp)
            .clip(CircleShape)
            .powerFill(power),
    )
}

@Composable
private fun HourGrid(day: DaySchedule, nowMinute: Int?) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (row in 0 until 2) {
            Row(Modifier.fillMaxWidth()) {
                for (col in 0 until 12) {
                    val hour = row * 12 + col
                    HourCell(
                        hour = hour,
                        slot = day.slots.getOrElse(hour) { "yes" },
                        now = nowMinute != null && nowMinute / 60 == hour,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 1.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun HourCell(hour: Int, slot: String, now: Boolean, modifier: Modifier) {
    val palette = LocalSchedulePalette.current
    val (first, second) = slotHalves(slot)
    Column(
        modifier.clearAndSetSemantics { contentDescription = hourDescription(hour, slot) },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(18.dp)
                .clip(RoundedCornerShape(4.dp))
                .border(if (now) 2.dp else 1.dp, if (now) palette.now else palette.line),
        ) {
            Box(Modifier.weight(1f).fillMaxHeight().powerFill(first))
            Box(Modifier.weight(1f).fillMaxHeight().powerFill(second))
        }
        Text(
            "%02d".format(hour),
            fontSize = 10.sp,
            color = if (now) MaterialTheme.colorScheme.onBackground else palette.mute,
            fontWeight = if (now) FontWeight.Bold else FontWeight.Normal,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun Modifier.powerFill(power: Power): Modifier {
    val palette = LocalSchedulePalette.current
    return when (power) {
        Power.ON -> background(palette.powerOn)
        Power.OFF -> background(palette.powerOff)
        Power.MAYBE -> background(
            Brush.linearGradient(
                colors = listOf(palette.powerOff, palette.powerOff, palette.powerOn, palette.powerOn),
                start = androidx.compose.ui.geometry.Offset.Zero,
                end = androidx.compose.ui.geometry.Offset(10f, 10f),
                tileMode = TileMode.Repeated,
            ),
        )
    }
}

private fun openApk(context: Context) {
    val view = Intent(Intent.ACTION_VIEW, Uri.parse(APK_URL)).addCategory(Intent.CATEGORY_BROWSABLE)
    // Застосунок GitHub перехоплює посилання на github.com і не завантажує файл, тож просимо саме браузер.
    val browser = Intent(view).apply {
        selector = Intent(Intent.ACTION_VIEW, Uri.fromParts("https", "", null)).addCategory(Intent.CATEGORY_BROWSABLE)
    }
    runCatching { context.startActivity(browser) }
        .recoverCatching { context.startActivity(view) }
        .onFailure { Toast.makeText(context, "Не вдалося відкрити браузер", Toast.LENGTH_LONG).show() }
}

@Composable
private fun UpdateLink(version: String?, newVersion: String?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val palette = LocalSchedulePalette.current
    Text(
        when {
            newVersion != null -> "Завантажити нову версію $newVersion"
            version != null -> "Оновити застосунок (версія $version)"
            else -> "Оновити застосунок"
        },
        color = palette.mute,
        fontSize = 13.sp,
        textDecoration = TextDecoration.Underline,
        textAlign = TextAlign.Center,
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .clickable(role = Role.Button) { openApk(context) }
            .padding(vertical = 12.dp),
    )
}

private fun footerText(state: UiState, now: ZonedDateTime, warned: Boolean): String? {
    if (state.cards.isEmpty() && state.banner == null) return null
    val savedAt = oldestSavedAt(state.cards)
    val at = savedTime(savedAt, now.toLocalDate())
    val time = when {
        savedAt == 0L -> null
        state.updating -> "Збережений графік, $at. Оновлюю…"
        warned -> null
        else -> "Оновлено $at"
    }
    return listOfNotNull(state.banner, time).joinToString(" ").ifBlank { null }
}
