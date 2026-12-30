package dev.tyctyc.app

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.tyctyc.hardware.HardwareProfile
import dev.tyctyc.hardware.HardwareProfileLoader
import dev.tyctyc.ime.DuplicateRevisionCoordinator
import dev.tyctyc.ime.DuplicateSyncSource
import dev.tyctyc.ime.DuplicateTextMode
import dev.tyctyc.ime.FieldDuplicateState
import dev.tyctyc.ime.FieldDuplicateSync
import dev.tyctyc.ime.ImeSettingsStore
import dev.tyctyc.ime.KeyEventLogBuffer
import dev.tyctyc.ime.SelectionActionHelper
import dev.tyctyc.ime.Utf16TextUtils
import dev.tyctyc.ime.ui.KeyboardView
import dev.tyctyc.layouts.KeyAction
import dev.tyctyc.layouts.SplitDuplicatePlacement
import dev.tyctyc.layouts.SplitLayoutConfig
import dev.tyctyc.layouts.TouchFeelConfig
import kotlin.math.roundToInt

@Composable
fun SandboxScreen(
    imeEnabled: Boolean,
    imeSelected: Boolean,
    onRefreshImeStatus: () -> Unit,
    onOpenImeSettings: () -> Unit,
    onShowImePicker: () -> Unit,
    onToggleFlagSecure: (Boolean) -> Unit,
    onPasswordFocusChanged: (Boolean) -> Unit,
) {
    val settings by ImeSettingsStore.settings.collectAsState()
    val keyEvents by KeyEventLogBuffer.entries.collectAsState()
    val context = LocalContext.current

    var normalField by remember { mutableStateOf(TextFieldValue("")) }
    var passwordText by remember { mutableStateOf("") }
    var passwordFocused by remember { mutableStateOf(false) }

    // Landscape simulator state
    var simulateLandscape by remember { mutableStateOf(true) }
    var simShifted by remember { mutableStateOf(false) }
    var simSymbols by remember { mutableStateOf(false) }
    var simHasClipboardText by remember { mutableStateOf(false) }
    var simSelectionActionStatus by remember { mutableStateOf<String?>(null) }
    val simRevisionCoordinator = remember { DuplicateRevisionCoordinator() }
    var simSyncRevision by remember { mutableStateOf(0L) }
    var simSyncSource by remember { mutableStateOf(DuplicateSyncSource.RESET) }

    fun markSimSync(source: DuplicateSyncSource) {
        simSyncRevision = if (source == DuplicateSyncSource.RESET) {
            simRevisionCoordinator.resetForFieldChange()
        } else {
            simRevisionCoordinator.nextRevision(source)
        }
        simSyncSource = source
    }

    // Hardware profile JSON editor state
    var profileDraft by remember(settings.hardwareProfileJson) {
        mutableStateOf(settings.hardwareProfileJson)
    }
    var profileStatus by remember { mutableStateOf("Активен валидный профиль (default)") }

    val sensitiveNow = passwordFocused || settings.hostFlagSecureActive

    fun refreshSimClipboardState() {
        if (sensitiveNow) {
            simHasClipboardText = false
            return
        }
        simHasClipboardText = try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val desc = cm?.primaryClipDescription
            cm != null && cm.hasPrimaryClip() && desc != null && (
                desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) ||
                    desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)
                )
        } catch (_: Throwable) {
            false
        }
    }

    LaunchedEffect(sensitiveNow) {
        if (sensitiveNow) {
            simHasClipboardText = false
            markSimSync(DuplicateSyncSource.RESET)
        } else {
            refreshSimClipboardState()
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "tyc-tyc — Песочница IME (MVP-0)",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )

            // 1. IME Activation Card
            SectionCard(title = "1. Активация IME") {
                Text(
                    text = "Включена в системе: ${if (imeEnabled) "ДА" else "НЕТ"}   •   Выбрана по умолчанию: ${if (imeSelected) "ДА" else "НЕТ"}",
                    fontSize = 13.sp,
                    color = if (imeEnabled && imeSelected) Color(0xFF7CE38B) else Color(0xFFFFC266),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(onClick = onOpenImeSettings, modifier = Modifier.weight(1f)) {
                        Text("Настройки IME")
                    }
                    Button(onClick = onShowImePicker, modifier = Modifier.weight(1f)) {
                        Text("Выбрать IME")
                    }
                }
                OutlinedButton(onClick = onRefreshImeStatus, modifier = Modifier.fillMaxWidth()) {
                    Text("Обновить статус")
                }
            }

            // 2. Test input fields
            SectionCard(title = "2. Тестовые поля") {
                OutlinedTextField(
                    value = normalField,
                    onValueChange = {
                        normalField = it
                        markSimSync(DuplicateSyncSource.SELECTION_ECHO)
                    },
                    label = { Text("Обычное поле (ЙЦУКЕН / Nordic / US)") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { state ->
                            if (state.isFocused) {
                                passwordFocused = false
                                onPasswordFocusChanged(false)
                            }
                        },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            val sample = "Привет, мир! Åäö testing long scrub text " +
                                "🚀🧪 проверка UTF-16 суррогатных пар и прокрутки каретки в дубликате поля — 1234567890."
                            passwordFocused = false
                            onPasswordFocusChanged(false)
                            normalField = TextFieldValue(sample, TextRange(sample.length))
                            markSimSync(DuplicateSyncSource.PREVIEW_REFRESH)
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Длинный UTF-16", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            val sample = "Привет, мир! Åäö 🚀🧪 проверка выделения UTF-16 — 1234567890."
                            val start = sample.indexOf("Åäö")
                            val end = sample.indexOf("проверка") + "проверка".length
                            passwordFocused = false
                            onPasswordFocusChanged(false)
                            normalField = TextFieldValue(sample, TextRange(start, end))
                            markSimSync(DuplicateSyncSource.PREVIEW_REFRESH)
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Выделение UTF-16", maxLines = 1)
                    }
                }
                OutlinedButton(
                    onClick = {
                        val paragraph = "Абзац %02d: Привет, мир! Åäö Nordic & US QWERTY проверка длинного текста " +
                            "в дубликате поля ввода со скроллом и UTF-16 🚀🧪 — 0123456789.\n"
                        val longSample = buildString {
                            for (i in 1..15) {
                                append(paragraph.format(i))
                            }
                        }
                        passwordFocused = false
                        onPasswordFocusChanged(false)
                        val midCaret = FieldDuplicateSync.alignToUtf16Boundary(longSample, longSample.length / 2)
                        normalField = TextFieldValue(longSample, TextRange(midCaret))
                        markSimSync(DuplicateSyncSource.PREVIEW_REFRESH)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Длинный текст (1600+ симв.) — сравнить Окно / Весь текст")
                }
                OutlinedTextField(
                    value = passwordText,
                    onValueChange = { passwordText = it },
                    label = { Text("Пароль (дубликат и логи жёстко отключены)") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { state ->
                            passwordFocused = state.isFocused
                            onPasswordFocusChanged(state.isFocused)
                        },
                )
                if (sensitiveNow) {
                    Text(
                        text = "SECURE MODE: дубликат поля и запись KeyEvent жёстко отключены",
                        color = Color(0xFFFF7B72),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            // 3. Settings & Landscape Simulation
            SectionCard(title = "3. Режимы и симуляция Landscape") {
                ToggleRow(
                    label = "Симулировать Landscape (превью ниже)",
                    checked = simulateLandscape,
                    onCheckedChange = { simulateLandscape = it },
                )
                ToggleRow(
                    label = "Ландшафтный сплит (2 половины по краям)",
                    checked = settings.landscapeSplitEnabled,
                    onCheckedChange = { enabled ->
                        ImeSettingsStore.update { it.copy(landscapeSplitEnabled = enabled) }
                    },
                )
                ToggleRow(
                    label = "Полоса дубликата поля (best-effort)",
                    checked = settings.fieldDuplicateEnabled,
                    onCheckedChange = { enabled ->
                        ImeSettingsStore.update { it.copy(fieldDuplicateEnabled = enabled) }
                    },
                )
                ToggleRow(
                    label = "Прямое редактирование в дубликате (LocalEditBridge)",
                    checked = settings.enableDirectDuplicateEdit,
                    onCheckedChange = { enabled ->
                        ImeSettingsStore.update { it.copy(enableDirectDuplicateEdit = enabled) }
                    },
                )
                ToggleRow(
                    label = "Автоскрытие при внешней клавиатуре",
                    checked = settings.autoHideOnHardwareKeyboard,
                    onCheckedChange = { enabled ->
                        ImeSettingsStore.update { it.copy(autoHideOnHardwareKeyboard = enabled) }
                    },
                )
                ToggleRow(
                    label = "Тильда ~ сразу по AltGr + ¨ (Nordic)",
                    checked = settings.immediateAltGrTilde,
                    onCheckedChange = { enabled ->
                        ImeSettingsStore.update { it.copy(immediateAltGrTilde = enabled) }
                    },
                )
                ToggleRow(
                    label = "FLAG_SECURE на окне песочницы",
                    checked = settings.hostFlagSecureActive,
                    onCheckedChange = onToggleFlagSecure,
                )

                Spacer(Modifier.height(4.dp))

                // Live split scaling sliders & duplicate placement switcher directly above the preview
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF14181D))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Масштаб сплита и дубликат",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFD0D7DE),
                        )
                        OutlinedButton(
                            onClick = {
                                ImeSettingsStore.update {
                                    it.copy(
                                        splitHalfWidthScale = SplitLayoutConfig.DEFAULT_HALF_WIDTH_SCALE,
                                        splitHeightScale = SplitLayoutConfig.DEFAULT_HEIGHT_SCALE,
                                        splitDuplicatePlacement = SplitLayoutConfig.DEFAULT_PLACEMENT,
                                        duplicateTextMode = DuplicateTextMode.WINDOWED,
                                        duplicateWindowLimitChars = FieldDuplicateSync.DEFAULT_WINDOW_LIMIT_CHARS,
                                        duplicateVisibleCharsLimit = FieldDuplicateSync.DEFAULT_VISIBLE_CHARS_LIMIT,
                                        duplicateFontSizeSp = FieldDuplicateSync.DEFAULT_FONT_SIZE_SP,
                                    )
                                }
                            },
                        ) {
                            Text("Сброс", fontSize = 11.sp)
                        }
                    }

                    Text(
                        text = "Ширина половин: ${(settings.splitHalfWidthScale * 100).roundToInt()}%  •  центр: ${(settings.splitGapFraction * 100).roundToInt()}%",
                        fontSize = 11.sp,
                        color = Color(0xFFAEB6C2),
                    )
                    Slider(
                        value = settings.splitHalfWidthScale,
                        onValueChange = { scale ->
                            ImeSettingsStore.update { it.copy(splitHalfWidthScale = scale) }
                        },
                        valueRange = SplitLayoutConfig.MIN_HALF_WIDTH_SCALE..SplitLayoutConfig.MAX_HALF_WIDTH_SCALE,
                    )

                    Text(
                        text = "Высота сплита: ${(settings.splitHeightScale * 100).roundToInt()}%",
                        fontSize = 11.sp,
                        color = Color(0xFFAEB6C2),
                    )
                    Slider(
                        value = settings.splitHeightScale,
                        onValueChange = { scale ->
                            ImeSettingsStore.update { it.copy(splitHeightScale = scale) }
                        },
                        valueRange = SplitLayoutConfig.MIN_HEIGHT_SCALE..SplitLayoutConfig.MAX_HEIGHT_SCALE,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SplitDuplicatePlacement.entries.forEach { placement ->
                            val selected = settings.splitDuplicatePlacement == placement
                            if (selected) {
                                Button(
                                    onClick = {},
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(placement.shortLabel, fontSize = 11.sp, maxLines = 1)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = {
                                        ImeSettingsStore.update {
                                            it.copy(splitDuplicatePlacement = placement)
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(placement.shortLabel, fontSize = 11.sp, maxLines = 1)
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = Color(0xFF242A32))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        DuplicateTextMode.entries.forEach { mode ->
                            val selected = settings.duplicateTextMode == mode
                            if (selected) {
                                Button(
                                    onClick = {},
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(mode.displayLabel, fontSize = 11.sp, maxLines = 1)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = {
                                        ImeSettingsStore.update { it.copy(duplicateTextMode = mode) }
                                    },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(mode.displayLabel, fontSize = 11.sp, maxLines = 1)
                                }
                            }
                        }
                    }

                    Text(
                        text = "Размер текста дубликата: ${"%.1f".format(settings.duplicateFontSizeSp)} sp",
                        fontSize = 11.sp,
                        color = Color(0xFFAEB6C2),
                    )
                    Slider(
                        value = settings.duplicateFontSizeSp,
                        onValueChange = { raw ->
                            val stepped = (raw * 2f).roundToInt() / 2f
                            ImeSettingsStore.update { it.copy(duplicateFontSizeSp = stepped) }
                        },
                        valueRange = FieldDuplicateSync.MIN_FONT_SIZE_SP..FieldDuplicateSync.MAX_FONT_SIZE_SP,
                    )

                    val isWindowedMode = settings.duplicateTextMode == DuplicateTextMode.WINDOWED
                    Text(
                        text = if (isWindowedMode) {
                            "Видимых символов (окно): ${settings.duplicateVisibleCharsLimit} симв."
                        } else {
                            "Режим «Весь текст» (безопасный потолок ${FieldDuplicateSync.FULL_TEXT_MAX_CHARS} симв.)"
                        },
                        fontSize = 11.sp,
                        color = if (isWindowedMode) Color(0xFFAEB6C2) else Color(0xFF7CE38B),
                    )
                    if (isWindowedMode) {
                        Slider(
                            value = settings.duplicateVisibleCharsLimit.toFloat(),
                            onValueChange = { raw ->
                                val stepped = ((raw / 10f).roundToInt() * 10)
                                ImeSettingsStore.update { it.copy(duplicateVisibleCharsLimit = stepped) }
                            },
                            valueRange = FieldDuplicateSync.MIN_VISIBLE_CHARS_LIMIT.toFloat()..
                                FieldDuplicateSync.MAX_VISIBLE_CHARS_LIMIT.toFloat(),
                        )
                    }
                }

                val lastSimWindowOrigin = remember { IntArray(1) { -1 } }
                val simDuplicateState = if (sensitiveNow) {
                    lastSimWindowOrigin[0] = -1
                    FieldDuplicateState.reset(simSyncRevision)
                } else {
                    val comp = normalField.composition
                    FieldDuplicateSync.buildForModeFromText(
                        fullText = normalField.text,
                        mode = settings.duplicateTextMode,
                        windowLimitChars = settings.duplicateWindowLimitChars,
                        rawSelStart = normalField.selection.start,
                        rawSelEnd = normalField.selection.end,
                        composingStart = comp?.start ?: -1,
                        composingEnd = comp?.end ?: -1,
                        isSensitive = false,
                        visibleCharsLimit = settings.duplicateVisibleCharsLimit,
                        previousWindowOrigin = lastSimWindowOrigin[0],
                    ).also { state ->
                        lastSimWindowOrigin[0] = state.windowOrigin
                    }.copy(
                        revision = simSyncRevision,
                        syncSource = simSyncSource,
                    )
                }

                Text(
                    text = if (sensitiveNow) {
                        "Предпросмотр клавиатуры (${if (simulateLandscape) "Landscape" else "Portrait"}, раскладка ${settings.activeLayout.shortLabel}, SECURE):"
                    } else {
                        "Предпросмотр (${if (simulateLandscape) "Landscape" else "Portrait"}, ${settings.activeLayout.shortLabel}, ${settings.splitDuplicatePlacement.shortLabel}, ${settings.duplicateTextMode.displayLabel}: ${simDuplicateState.text.length}/${normalField.text.length} симв.):"
                    },
                    fontSize = 12.sp,
                    color = Color(0xFFAEB6C2),
                )
                Text(
                    text = "sync: rev=#${simDuplicateState.revision} • source=${simDuplicateState.syncSource.name} • gen=${simRevisionCoordinator.fieldGeneration}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    color = Color(0xFF8B949E),
                )
                val actionStatus = simSelectionActionStatus
                if (!sensitiveNow && actionStatus != null) {
                    Text(
                        text = actionStatus,
                        fontSize = 11.sp,
                        color = Color(0xFF7CE38B),
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, Color(0xFF394048), RoundedCornerShape(10.dp))
                        .background(Color(0xFF121417))
                        .padding(top = 6.dp),
                ) {

                    fun insertIntoNormalField(chunk: String) {
                        val t = normalField.text
                        val s = normalField.selection.min.coerceIn(0, t.length)
                        val e = normalField.selection.max.coerceIn(0, t.length)
                        val updated = t.substring(0, s) + chunk + t.substring(e)
                        val caret = s + chunk.length
                        normalField = TextFieldValue(updated, TextRange(caret))
                        markSimSync(
                            if (settings.enableDirectDuplicateEdit) {
                                DuplicateSyncSource.LOCAL_EDIT
                            } else {
                                DuplicateSyncSource.PREVIEW_REFRESH
                            },
                        )
                    }

                    fun backspaceNormalField() {
                        val t = normalField.text
                        val s = normalField.selection.min.coerceIn(0, t.length)
                        val e = normalField.selection.max.coerceIn(0, t.length)
                        if (s != e) {
                            normalField = TextFieldValue(t.substring(0, s) + t.substring(e), TextRange(s))
                            markSimSync(
                                if (settings.enableDirectDuplicateEdit) {
                                    DuplicateSyncSource.LOCAL_EDIT
                                } else {
                                    DuplicateSyncSource.PREVIEW_REFRESH
                                },
                            )
                        } else if (s > 0) {
                            val del = Utf16TextUtils.backwardDeleteCodeUnits(t.substring(0, s))
                            val newPos = (s - del).coerceAtLeast(0)
                            normalField = TextFieldValue(t.substring(0, newPos) + t.substring(s), TextRange(newPos))
                            markSimSync(
                                if (settings.enableDirectDuplicateEdit) {
                                    DuplicateSyncSource.LOCAL_EDIT
                                } else {
                                    DuplicateSyncSource.PREVIEW_REFRESH
                                },
                            )
                        }
                    }

                    fun readSimClipboard(): String? {
                        if (sensitiveNow) return null
                        return try {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                ?: return null
                            if (!cm.hasPrimaryClip()) return null
                            cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                        } catch (_: Throwable) {
                            null
                        }
                    }

                    fun writeSimClipboard(text: String): Boolean {
                        if (sensitiveNow || text.isEmpty()) return false
                        return try {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                ?: return false
                            cm.setPrimaryClip(ClipData.newPlainText("tyc-tyc-sandbox", text))
                            simHasClipboardText = true
                            true
                        } catch (_: Throwable) {
                            false
                        }
                    }

                    fun deleteSimSelectionRange() {
                        val (updatedText, newCaret) = SelectionActionHelper.deleteSelectedRangeInText(
                            text = normalField.text,
                            selectionStart = normalField.selection.start,
                            selectionEnd = normalField.selection.end,
                        )
                        normalField = TextFieldValue(updatedText, TextRange(newCaret))
                    }

                    KeyboardView(
                        layoutId = settings.activeLayout,
                        shifted = simShifted,
                        symbolsActive = simSymbols,
                        isLandscape = simulateLandscape,
                        splitEnabled = settings.landscapeSplitEnabled,
                        fieldDuplicateEnabled = settings.fieldDuplicateEnabled,
                        isSensitiveInput = sensitiveNow,
                        fieldPreviewText = simDuplicateState.text,
                        fieldDuplicateState = simDuplicateState,
                        directDuplicateEditEnabled = !sensitiveNow && settings.enableDirectDuplicateEdit,
                        hasClipboardText = !sensitiveNow && simHasClipboardText,
                        splitLayoutConfig = settings.splitLayoutConfig,
                        duplicateFontSizeSp = settings.duplicateFontSizeSp,
                        duplicateTextMode = settings.duplicateTextMode,
                        duplicateVisibleCharsLimit = settings.duplicateVisibleCharsLimit,
                        touchFeel = TouchFeelConfig.DEFAULT,
                        onTapDuplicateOffset = { localOffset ->
                            if (!sensitiveNow && (settings.enableDirectDuplicateEdit || normalField.selection.start != normalField.selection.end)) {
                                val docOffset = if (simDuplicateState.windowOrigin >= 0) {
                                    simDuplicateState.windowOrigin + localOffset
                                } else {
                                    localOffset
                                }.coerceIn(0, normalField.text.length)
                                val aligned = FieldDuplicateSync.alignToUtf16Boundary(
                                    text = normalField.text,
                                    offset = docOffset,
                                    preferForward = false,
                                )
                                normalField = normalField.copy(selection = TextRange(aligned))
                                markSimSync(DuplicateSyncSource.LOCAL_EDIT)
                            }
                        },
                        onSelectRange = { localStart, localEnd ->
                            if (!sensitiveNow) {
                                val origin = if (simDuplicateState.windowOrigin >= 0) simDuplicateState.windowOrigin else 0
                                val rawStart = (origin + localStart).coerceIn(0, normalField.text.length)
                                val rawEnd = (origin + localEnd).coerceIn(0, normalField.text.length)
                                val alignedStart = FieldDuplicateSync.alignToUtf16Boundary(
                                    text = normalField.text,
                                    offset = rawStart,
                                    preferForward = rawStart > rawEnd,
                                )
                                val alignedEnd = FieldDuplicateSync.alignToUtf16Boundary(
                                    text = normalField.text,
                                    offset = rawEnd,
                                    preferForward = rawEnd >= rawStart,
                                )
                                normalField = normalField.copy(selection = TextRange(alignedStart, alignedEnd))
                                markSimSync(DuplicateSyncSource.LOCAL_EDIT)
                            }
                        },
                        onSelectAll = {
                            val ok = SelectionActionHelper.performSelectAll(
                                state = simDuplicateState,
                                isSensitive = sensitiveNow,
                                selectAll = {
                                    normalField = normalField.copy(selection = TextRange(0, normalField.text.length))
                                    markSimSync(DuplicateSyncSource.LOCAL_EDIT)
                                },
                            )
                            if (ok) {
                                simSelectionActionStatus = "SELECT ALL: выделено ${normalField.text.length} UTF-16"
                            }
                        },
                        onPasteClipboard = {
                            val ok = SelectionActionHelper.performPaste(
                                isSensitive = sensitiveNow,
                                readClipboardText = ::readSimClipboard,
                                commitText = { clip ->
                                    insertIntoNormalField(clip)
                                    simSelectionActionStatus = "PASTE: вставлено ${clip.length} UTF-16"
                                },
                            )
                            if (!ok) {
                                refreshSimClipboardState()
                            }
                        },
                        onCopySelection = {
                            val copiedCount = simDuplicateState.selectedCodePointCount
                            val ok = SelectionActionHelper.performCopy(
                                state = simDuplicateState,
                                isSensitive = sensitiveNow,
                                writeToClipboard = ::writeSimClipboard,
                            )
                            if (ok) {
                                simSelectionActionStatus = "COPY: скопировано $copiedCount code points"
                            }
                        },
                        onCutSelection = {
                            val cutCount = simDuplicateState.selectedCodePointCount
                            val ok = SelectionActionHelper.performCut(
                                state = simDuplicateState,
                                isSensitive = sensitiveNow,
                                writeToClipboard = ::writeSimClipboard,
                                deleteSelection = ::deleteSimSelectionRange,
                            )
                            if (ok) {
                                simSelectionActionStatus = "CUT: вырезано $cutCount code points"
                            }
                        },
                        onClearAll = {
                            val ok = SelectionActionHelper.performClear(
                                state = simDuplicateState,
                                isSensitive = sensitiveNow,
                                confirmed = true,
                                clearAll = {
                                    normalField = TextFieldValue("", TextRange(0))
                                    markSimSync(DuplicateSyncSource.LOCAL_EDIT)
                                },
                            )
                            if (ok) {
                                simSelectionActionStatus = "CLEAR: поле очищено"
                            }
                        },
                        onKeyAction = { action ->
                            when (action) {
                                is KeyAction.Character -> {
                                    val out = action.output(simShifted)
                                    if (passwordFocused) passwordText += out else insertIntoNormalField(out)
                                    if (simShifted && !simSymbols) simShifted = false
                                }

                                KeyAction.Shift -> simShifted = !simShifted
                                KeyAction.Backspace -> {
                                    if (passwordFocused) {
                                        val del = Utf16TextUtils.backwardDeleteCodeUnits(passwordText)
                                        if (passwordText.isNotEmpty()) {
                                            passwordText = passwordText.dropLast(del.coerceAtMost(passwordText.length))
                                        }
                                    } else {
                                        backspaceNormalField()
                                    }
                                }

                                KeyAction.Enter -> {
                                    if (!passwordFocused) insertIntoNormalField("\n")
                                }

                                KeyAction.Space -> {
                                    if (passwordFocused) passwordText += " " else insertIntoNormalField(" ")
                                }

                                KeyAction.SwitchLayout -> {
                                    ImeSettingsStore.update { it.copy(activeLayout = it.activeLayout.next()) }
                                    simShifted = false
                                }

                                KeyAction.ToggleSymbols -> {
                                    simSymbols = !simSymbols
                                    simShifted = false
                                }
                            }
                        },
                    )
                }
            }

            // 4. Hardware JSON Profile Tester
            SectionCard(title = "4. JSON-профиль аппаратной клавиатуры") {
                Text(
                    text = profileStatus,
                    fontSize = 12.sp,
                    color = if (profileStatus.startsWith("FALLBACK")) Color(0xFFFFA657) else Color(0xFF7CE38B),
                )
                OutlinedTextField(
                    value = profileDraft,
                    onValueChange = { profileDraft = it },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            val result = HardwareProfileLoader.parseAndValidate(profileDraft)
                            ImeSettingsStore.update { it.copy(hardwareProfileJson = profileDraft) }
                            profileStatus = if (result.usedFallback) {
                                "FALLBACK на DEFAULT: ${result.errors.joinToString("; ")}"
                            } else {
                                "OK: применён профиль '${result.profile.name}' (${result.profile.switchBindings.size} биндингов)"
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Применить")
                    }
                    OutlinedButton(
                        onClick = {
                            profileDraft = "{ \"enabledLayouts\": [\"broken_layout\" "
                            val result = HardwareProfileLoader.parseAndValidate(profileDraft)
                            ImeSettingsStore.update { it.copy(hardwareProfileJson = profileDraft) }
                            profileStatus = "FALLBACK на DEFAULT: ${result.errors.joinToString("; ")}"
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Битый JSON")
                    }
                }
                OutlinedButton(
                    onClick = {
                        val defaultJson = HardwareProfileLoader.toJson(HardwareProfile.DEFAULT)
                        profileDraft = defaultJson
                        ImeSettingsStore.update { it.copy(hardwareProfileJson = defaultJson) }
                        profileStatus = "OK: сброшено на DEFAULT"
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Сбросить на дефолт")
                }
            }

            // 5. Recent KeyEvents viewer (reduces adb logcat usage)
            SectionCard(title = "5. Последние KeyEvent (${keyEvents.size})") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (sensitiveNow) {
                            "Запись приостановлена (пароль / FLAG_SECURE)"
                        } else {
                            "Живой лог аппаратных событий (IME + Activity)"
                        },
                        fontSize = 12.sp,
                        color = if (sensitiveNow) Color(0xFFFF7B72) else Color(0xFFAEB6C2),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(onClick = { KeyEventLogBuffer.clear() }) {
                        Text("Очистить")
                    }
                }

                if (keyEvents.isEmpty()) {
                    Text(
                        text = "Событий пока нет. Подключите физическую клавиатуру или нажмите аппаратную клавишу.",
                        fontSize = 12.sp,
                        color = Color(0xFF8B949E),
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF101316))
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        keyEvents.take(20).forEach { ev ->
                            Text(
                                text = "[${ev.source}] ${ev.action} ${ev.keyName}(${ev.rawKeyCode}) mod=${ev.modifiersSummary} -> ${ev.outcome}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = Color(0xFFD0D7DE),
                            )
                            HorizontalDivider(color = Color(0xFF21262D))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF1B1F24))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        content()
    }
}

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp),
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
