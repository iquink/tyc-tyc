package dev.tyctyc.ime.ui

import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.tyctyc.ime.ActiveSelectionHandle
import dev.tyctyc.ime.DuplicateContextAction
import dev.tyctyc.ime.DuplicateTextMode
import dev.tyctyc.ime.FieldDuplicateState
import dev.tyctyc.ime.FieldDuplicateSync
import dev.tyctyc.ime.KeyGlyphSizing
import dev.tyctyc.ime.KeyboardInsetsBounds
import dev.tyctyc.ime.LocalEditBridge
import dev.tyctyc.ime.ResolvedSelectionHandles
import dev.tyctyc.ime.SelectionActionHelper
import dev.tyctyc.ime.SelectionHandleAnchor
import dev.tyctyc.ime.SelectionHandleGeometry
import dev.tyctyc.layouts.KeyAction
import dev.tyctyc.layouts.KeyRow
import dev.tyctyc.layouts.KeySpec
import dev.tyctyc.layouts.KeyboardLayout
import dev.tyctyc.layouts.LayoutId
import dev.tyctyc.layouts.LayoutsRegistry
import dev.tyctyc.layouts.ResolvedDuplicatePlacement
import dev.tyctyc.layouts.SplitKeyRow
import dev.tyctyc.layouts.SplitLayoutConfig
import dev.tyctyc.layouts.TouchFeelConfig
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private val KeyboardBg = Color(0xFF1A1C1E)
private val KeyBgNormal = Color(0xFF2D3136)
private val KeyBgAction = Color(0xFF3B4046)
private val KeyBgPressed = Color(0xFF56616E)
private val KeyBgActiveShift = Color(0xFF4C7EFF)
private val KeyTextColor = Color(0xFFF2F4F7)
private val DuplicateBarBg = Color(0xFF22262B)
private val DuplicateTextColor = Color(0xFFE3E7ED)
private val DuplicateSelectionBg = Color(0x664C7EFF)
private val DuplicateSelectionBadgeBg = Color(0xFF2E4A7D)
private val DuplicateActionDestructiveBg = Color(0xFF5A2E33)
private val DuplicateActionArmedBg = Color(0xFFB83B44)
private val DuplicateComposingBadgeBg = Color(0xFF39465E)
private val DuplicateCaretColor = Color(0xFF669DF6)
private val DuplicateAnchorColor = Color(0x998AB4F8)
private const val CLEAR_ARM_TIMEOUT_MS = 2500L
private const val CLEAR_LONG_PRESS_MS = 450L

/**
 * Reusable MVP-0 Compose keyboard used by both [dev.tyctyc.ime.TycInputMethodService]
 * and the `:app` sandbox landscape preview.
 */
@Composable
fun KeyboardView(
    layoutId: LayoutId,
    shifted: Boolean,
    symbolsActive: Boolean,
    isLandscape: Boolean,
    splitEnabled: Boolean,
    fieldDuplicateEnabled: Boolean,
    isSensitiveInput: Boolean,
    fieldPreviewText: String,
    fieldDuplicateState: FieldDuplicateState? = null,
    directDuplicateEditEnabled: Boolean = false,
    hasClipboardText: Boolean = false,
    splitLayoutConfig: SplitLayoutConfig = SplitLayoutConfig.DEFAULT,
    duplicateFontSizeSp: Float = FieldDuplicateSync.DEFAULT_FONT_SIZE_SP,
    duplicateTextMode: DuplicateTextMode = DuplicateTextMode.WINDOWED,
    duplicateVisibleCharsLimit: Int = FieldDuplicateSync.DEFAULT_VISIBLE_CHARS_LIMIT,
    splitGapFraction: Float? = null,
    bottomNavInsetPx: Int = 0,
    touchFeel: TouchFeelConfig = TouchFeelConfig.DEFAULT,
    onKeyAction: (KeyAction) -> Unit,
    onTapDuplicateOffset: (Int) -> Unit = {},
    onSelectRange: (Int, Int) -> Unit = { _, _ -> },
    onSelectAll: () -> Unit = {},
    onPasteClipboard: () -> Unit = {},
    onCopySelection: () -> Unit = {},
    onCutSelection: () -> Unit = {},
    onClearAll: () -> Unit = {},
    onInsetsBoundsChanged: (KeyboardInsetsBounds) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val layout: KeyboardLayout = remember(layoutId) { LayoutsRegistry.get(layoutId) }
    val showSplit = isLandscape && splitEnabled
    // Hard security rule (AGENTS.md): never render duplicate/preview bar or center window on passwords or FLAG_SECURE.
    val showDuplicateBar = showSplit && fieldDuplicateEnabled && !isSensitiveInput
    val baseDuplicateState = if (isSensitiveInput) {
        FieldDuplicateState.EMPTY
    } else {
        fieldDuplicateState ?: FieldDuplicateState(
            text = fieldPreviewText,
            selectionStart = fieldPreviewText.length,
            selectionEnd = fieldPreviewText.length,
        )
    }
    val resolvedDuplicateState = if (isSensitiveInput) {
        FieldDuplicateState.EMPTY
    } else if (duplicateTextMode == DuplicateTextMode.WINDOWED) {
        FieldDuplicateSync.trimStateToVisibleLimit(
            state = baseDuplicateState,
            visibleCharsLimit = duplicateVisibleCharsLimit,
            previousWindowOrigin = baseDuplicateState.windowOrigin,
            preserveWindowOrigin = directDuplicateEditEnabled,
        )
    } else {
        baseDuplicateState
    }
    val effectiveBottomNavInsetPx = if (!showSplit && !isLandscape) {
        bottomNavInsetPx.coerceAtLeast(0)
    } else {
        0
    }
    val density = LocalDensity.current
    val portraitBottomNavPadding = with(density) { effectiveBottomNavInsetPx.toDp() }

    var leftHalfRect by remember { mutableStateOf<Rect?>(null) }
    var rightHalfRect by remember { mutableStateOf<Rect?>(null) }
    var bottomBarRect by remember { mutableStateOf<Rect?>(null) }
    var duplicateRect by remember { mutableStateOf<Rect?>(null) }
    var contentTopPx by remember { mutableStateOf(0) }
    var contentBottomPx by remember { mutableStateOf(0) }
    var totalHeightPx by remember { mutableStateOf(0) }
    var windowWidthPx by remember { mutableStateOf(0) }

    fun publishBounds() {
        onInsetsBoundsChanged(
            KeyboardInsetsBounds(
                contentTopPx = contentTopPx,
                contentBottomPx = contentBottomPx,
                totalHeightPx = totalHeightPx,
                windowWidthPx = windowWidthPx,
                bottomNavInsetPx = effectiveBottomNavInsetPx,
                isSplitMode = showSplit,
                leftHalfRect = leftHalfRect,
                rightHalfRect = rightHalfRect,
                bottomBarRect = if (showSplit) bottomBarRect else null,
                duplicateBarRect = if (showDuplicateBar) duplicateRect else null,
            )
        )
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .background(if (showSplit) Color.Transparent else KeyboardBg)
            .onGloballyPositioned { coords ->
                val windowBounds = coords.boundsInWindow()
                contentTopPx = windowBounds.top.toInt().coerceAtLeast(0)
                contentBottomPx = windowBounds.bottom.toInt().coerceAtLeast(0)
                totalHeightPx = coords.size.height
                windowWidthPx = coords.size.width
                publishBounds()
            },
    ) {
        val splitGeometry = remember(splitLayoutConfig, maxWidth) {
            splitLayoutConfig.computeGeometry(containerWidthDp = maxWidth.value)
        }
        val effectiveGapFraction = splitGapFraction?.coerceIn(0.10f, 0.55f) ?: splitGeometry.centerGapFraction
        val effectiveHalfFraction = if (splitGapFraction != null) {
            (1f - effectiveGapFraction) / 2f
        } else {
            splitGeometry.halfFraction
        }
        val showTopDuplicate = showDuplicateBar && splitGeometry.resolvedPlacement == ResolvedDuplicatePlacement.TOP_BAR
        val showCenterDuplicate = showDuplicateBar && splitGeometry.resolvedPlacement == ResolvedDuplicatePlacement.CENTER_SLOT
        val keyHeight = when {
            showSplit -> splitGeometry.scaledKeyHeightDp.dp
            isLandscape -> SplitLayoutConfig.BASE_LANDSCAPE_KEY_HEIGHT_DP.dp
            else -> 48.dp
        }
        val bottomRowKeyHeight = when {
            showSplit -> splitGeometry.bottomRowKeyHeightDp.dp
            isLandscape -> splitGeometry.bottomRowKeyHeightDp.dp
            else -> 48.dp
        }
        val fixedSplitUpperHeight = splitGeometry.fixedSplitUpperRowsHeightDp.dp
        val fixedSplitBottomHeight = splitGeometry.fixedSplitBottomRowHeightDp.dp
        val fixedTopBarHeight = splitGeometry.fixedTopDuplicateBarHeightDp.dp

        Column(modifier = Modifier.fillMaxWidth()) {
            if (showTopDuplicate) {
                FieldDuplicateBar(
                    layoutId = layoutId,
                    state = resolvedDuplicateState,
                    isSensitiveInput = isSensitiveInput,
                    directDuplicateEditEnabled = !isSensitiveInput && directDuplicateEditEnabled,
                    hasClipboardText = !isSensitiveInput && hasClipboardText,
                    fontSizeSp = duplicateFontSizeSp,
                    touchFeel = touchFeel,
                    onTapTextOffset = { tappedOffset ->
                        if (!isSensitiveInput && (directDuplicateEditEnabled || resolvedDuplicateState.hasSelectionRange)) {
                            val originDelta = if (
                                resolvedDuplicateState.windowOrigin >= 0 &&
                                baseDuplicateState.windowOrigin >= 0
                            ) {
                                (resolvedDuplicateState.windowOrigin - baseDuplicateState.windowOrigin)
                                    .coerceAtLeast(0)
                            } else {
                                0
                            }
                            val mappedOffset = (tappedOffset + originDelta)
                                .coerceIn(0, baseDuplicateState.text.length)
                            onTapDuplicateOffset(mappedOffset)
                        }
                    },
                    onSelectRange = { selStart, selEnd ->
                        if (!isSensitiveInput) {
                            val originDelta = if (
                                resolvedDuplicateState.windowOrigin >= 0 &&
                                baseDuplicateState.windowOrigin >= 0
                            ) {
                                (resolvedDuplicateState.windowOrigin - baseDuplicateState.windowOrigin)
                                    .coerceAtLeast(0)
                            } else {
                                0
                            }
                            val mappedStart = (selStart + originDelta).coerceIn(0, baseDuplicateState.text.length)
                            val mappedEnd = (selEnd + originDelta).coerceIn(0, baseDuplicateState.text.length)
                            onSelectRange(mappedStart, mappedEnd)
                        }
                    },
                    onSelectAll = onSelectAll,
                    onPasteClipboard = onPasteClipboard,
                    onCopySelection = onCopySelection,
                    onCutSelection = onCutSelection,
                    onClearAll = onClearAll,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(fixedTopBarHeight)
                        .clipToBounds()
                        .onGloballyPositioned { coords ->
                            duplicateRect = coords.toAndroidRect()
                            publishBounds()
                        },
                )
            }

            if (showSplit) {
                val splitRows: List<SplitKeyRow> = remember(layout, symbolsActive) {
                    layout.splitRows(symbolsActive)
                }
                val upperSplitRows = remember(splitRows) { splitRows.dropLast(1) }
                val unifiedBottomKeys = remember(splitRows, layoutId) {
                    val bottom = splitRows.last()
                    val leftControls = bottom.left.filter { it.action != KeyAction.Space }
                    val rightControls = bottom.right.filter { it.action != KeyAction.Space }
                    val unifiedSpace = KeySpec(
                        id = "${layoutId.code}_split_unified_space",
                        action = KeyAction.Space,
                        splitSide = dev.tyctyc.layouts.SplitSide.LEFT,
                        weight = 4.6f,
                    )
                    leftControls + unifiedSpace + rightControls
                }

                // Upper 3 rows: fixed deterministic height from SplitGeometry so long text or
                // large font sizes NEVER expand the split container or center slot.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(fixedSplitUpperHeight)
                        .clipToBounds(),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    SplitKeyboardHalf(
                        rows = upperSplitRows.map { it.left },
                        layoutId = layoutId,
                        shifted = shifted,
                        symbolsActive = symbolsActive,
                        keyHeight = keyHeight,
                        touchFeel = touchFeel,
                        onKeyAction = onKeyAction,
                        modifier = Modifier
                            .weight(effectiveHalfFraction)
                            .height(fixedSplitUpperHeight)
                            .clip(RoundedCornerShape(topEnd = 12.dp))
                            .background(KeyboardBg)
                            .padding(
                                start = 4.dp,
                                end = 4.dp,
                                top = SplitLayoutConfig.SPLIT_HALF_VERTICAL_PADDING_DP.dp,
                                bottom = SplitLayoutConfig.SPLIT_ROW_SPACING_DP.dp,
                            )
                            .onGloballyPositioned { coords ->
                                leftHalfRect = coords.toAndroidRect()
                                publishBounds()
                            },
                    )

                    if (showCenterDuplicate) {
                        Box(
                            modifier = Modifier
                                .weight(effectiveGapFraction)
                                .height(fixedSplitUpperHeight)
                                .clipToBounds()
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        ) {
                            CenterFieldDuplicateSlot(
                                layoutId = layoutId,
                                state = resolvedDuplicateState,
                                isSensitiveInput = isSensitiveInput,
                                directDuplicateEditEnabled = !isSensitiveInput && directDuplicateEditEnabled,
                                hasClipboardText = !isSensitiveInput && hasClipboardText,
                                fontSizeSp = duplicateFontSizeSp,
                                touchFeel = touchFeel,
                                onTapTextOffset = { tappedOffset ->
                                    if (!isSensitiveInput && (directDuplicateEditEnabled || resolvedDuplicateState.hasSelectionRange)) {
                                        val originDelta = if (
                                            resolvedDuplicateState.windowOrigin >= 0 &&
                                            baseDuplicateState.windowOrigin >= 0
                                        ) {
                                            (resolvedDuplicateState.windowOrigin - baseDuplicateState.windowOrigin)
                                                .coerceAtLeast(0)
                                        } else {
                                            0
                                        }
                                        val mappedOffset = (tappedOffset + originDelta)
                                            .coerceIn(0, baseDuplicateState.text.length)
                                        onTapDuplicateOffset(mappedOffset)
                                    }
                                },
                                onSelectRange = { selStart, selEnd ->
                                    if (!isSensitiveInput) {
                                        val originDelta = if (
                                            resolvedDuplicateState.windowOrigin >= 0 &&
                                            baseDuplicateState.windowOrigin >= 0
                                        ) {
                                            (resolvedDuplicateState.windowOrigin - baseDuplicateState.windowOrigin)
                                                .coerceAtLeast(0)
                                        } else {
                                            0
                                        }
                                        val mappedStart = (selStart + originDelta).coerceIn(0, baseDuplicateState.text.length)
                                        val mappedEnd = (selEnd + originDelta).coerceIn(0, baseDuplicateState.text.length)
                                        onSelectRange(mappedStart, mappedEnd)
                                    }
                                },
                                onSelectAll = onSelectAll,
                                onPasteClipboard = onPasteClipboard,
                                onCopySelection = onCopySelection,
                                onCutSelection = onCutSelection,
                                onClearAll = onClearAll,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clipToBounds()
                                    .onGloballyPositioned { coords ->
                                        duplicateRect = coords.toAndroidRect()
                                        publishBounds()
                                    },
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.weight(effectiveGapFraction))
                    }

                    SplitKeyboardHalf(
                        rows = upperSplitRows.map { it.right },
                        layoutId = layoutId,
                        shifted = shifted,
                        symbolsActive = symbolsActive,
                        keyHeight = keyHeight,
                        touchFeel = touchFeel,
                        onKeyAction = onKeyAction,
                        modifier = Modifier
                            .weight(effectiveHalfFraction)
                            .height(fixedSplitUpperHeight)
                            .clip(RoundedCornerShape(topStart = 12.dp))
                            .background(KeyboardBg)
                            .padding(
                                start = 4.dp,
                                end = 4.dp,
                                top = SplitLayoutConfig.SPLIT_HALF_VERTICAL_PADDING_DP.dp,
                                bottom = SplitLayoutConfig.SPLIT_ROW_SPACING_DP.dp,
                            )
                            .onGloballyPositioned { coords ->
                                rightHalfRect = coords.toAndroidRect()
                                publishBounds()
                            },
                    )
                }

                // BUG-04: Unified bottom row with a single long Space bar and independent landscape
                // height cap, synchronized with bottomBarRect / touchableRegion.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(fixedSplitBottomHeight)
                        .clipToBounds()
                        .background(KeyboardBg)
                        .padding(
                            start = 4.dp,
                            end = 4.dp,
                            bottom = SplitLayoutConfig.SPLIT_HALF_VERTICAL_PADDING_DP.dp,
                        )
                        .onGloballyPositioned { coords ->
                            bottomBarRect = coords.toAndroidRect()
                            publishBounds()
                        },
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    unifiedBottomKeys.forEach { keySpec ->
                        KeyCapButton(
                            keySpec = keySpec,
                            layoutId = layoutId,
                            shifted = shifted,
                            symbolsActive = symbolsActive,
                            keyHeight = bottomRowKeyHeight,
                            touchFeel = touchFeel,
                            onKeyAction = onKeyAction,
                            modifier = Modifier.weight(keySpec.weight),
                        )
                    }
                }
            } else {
                val activeRows: List<KeyRow> = remember(layout, symbolsActive) {
                    layout.activeRows(symbolsActive)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(KeyboardBg)
                        .padding(
                            start = 4.dp,
                            end = 4.dp,
                            top = 6.dp,
                            bottom = 6.dp + portraitBottomNavPadding,
                        ),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    activeRows.forEachIndexed { rowIndex, row ->
                        val rowKeyHeight = if (isLandscape && rowIndex == activeRows.lastIndex) {
                            bottomRowKeyHeight
                        } else {
                            keyHeight
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            row.keys.forEach { keySpec ->
                                KeyCapButton(
                                    keySpec = keySpec,
                                    layoutId = layoutId,
                                    shifted = shifted,
                                    symbolsActive = symbolsActive,
                                    keyHeight = rowKeyHeight,
                                    touchFeel = touchFeel,
                                    onKeyAction = onKeyAction,
                                    modifier = Modifier.weight(keySpec.weight),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Multi-line vertically scrollable duplicate field rendered inside the center split slot
 * between the left and right keyboard halves.
 * Supports pure verticalScroll, tap-to-caret for [dev.tyctyc.ime.LocalEditBridge],
 * selection highlight, and contextual icon-only side rails (Select All, Paste, Copy, Cut, Clear)
 * with width-aware overflow so text is never squeezed.
 */
@Composable
private fun CenterFieldDuplicateSlot(
    layoutId: LayoutId,
    state: FieldDuplicateState,
    isSensitiveInput: Boolean,
    directDuplicateEditEnabled: Boolean,
    hasClipboardText: Boolean,
    fontSizeSp: Float,
    touchFeel: TouchFeelConfig,
    onTapTextOffset: (Int) -> Unit,
    onSelectRange: (Int, Int) -> Unit,
    onSelectAll: () -> Unit,
    onPasteClipboard: () -> Unit,
    onCopySelection: () -> Unit,
    onCutSelection: () -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (isSensitiveInput) return

    val safeFontSizeSp = FieldDuplicateSync.clampFontSizeSp(fontSizeSp)
    val scaledLineHeightSp = safeFontSizeSp * 1.32f
    val previewTextStyle = TextStyle(
        color = DuplicateTextColor,
        fontSize = safeFontSizeSp.sp,
        lineHeight = scaledLineHeightSp.sp,
    )

    val context = LocalContext.current
    val density = LocalDensity.current
    val gestureScope = rememberCoroutineScope()
    val verticalScrollState = rememberScrollState()
    val currentState by rememberUpdatedState(state)
    val currentTouchFeel by rememberUpdatedState(touchFeel)
    val currentDirectEditEnabled by rememberUpdatedState(directDuplicateEditEnabled)
    val currentIsSensitive by rememberUpdatedState(isSensitiveInput)
    val currentOnTapTextOffset by rememberUpdatedState(onTapTextOffset)
    val currentOnSelectRange by rememberUpdatedState(onSelectRange)

    var textLayoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    var viewportWidthPx by remember { mutableStateOf(0) }
    var viewportHeightPx by remember { mutableStateOf(0) }
    var caretVisible by remember { mutableStateOf(true) }
    var activeDraggingHandle by remember { mutableStateOf<ActiveSelectionHandle?>(null) }
    var lastAutoScrolledStateKey by remember { mutableStateOf<Triple<String, Int, Int>?>(null) }
    var clearArmed by remember { mutableStateOf(false) }
    var overflowExpanded by remember { mutableStateOf(false) }

    val availability = remember(state.text, state.selectionStart, state.selectionEnd, isSensitiveInput, hasClipboardText) {
        SelectionActionHelper.computeActionAvailability(
            state = state,
            isSensitive = isSensitiveInput,
            hasClipboardText = hasClipboardText,
        )
    }

    LaunchedEffect(clearArmed, state.text, isSensitiveInput) {
        if (isSensitiveInput || state.text.isEmpty()) {
            clearArmed = false
            return@LaunchedEffect
        }
        if (clearArmed) {
            delay(CLEAR_ARM_TIMEOUT_MS)
            clearArmed = false
        }
    }

    LaunchedEffect(state.text, state.selectionStart, state.selectionEnd) {
        caretVisible = true
        if (state.hasSelectionRange) return@LaunchedEffect
        while (true) {
            delay(530L)
            caretVisible = !caretVisible
        }
    }

    val multilineDisplayText = remember(state.text) {
        FieldDuplicateSync.toMultilineDisplayText(state.text)
    }
    val currentDisplayText by rememberUpdatedState(multilineDisplayText)

    // True TextArea vertical-only auto-scroll:
    // - Never triggers any InputConnection refresh on verticalScroll frames.
    // - Never snaps scroll back to the end of the field while user is scrolling, dragging a
    //   selection handle, or when only layout/viewport/revision updates without a text/caret change.
    LaunchedEffect(state.text, state.selectionStart, state.selectionEnd, textLayoutResult, viewportHeightPx) {
        val layout = textLayoutResult ?: return@LaunchedEffect
        if (layout.layoutInput.text.text != multilineDisplayText) return@LaunchedEffect
        if (viewportHeightPx <= 0 || verticalScrollState.isScrollInProgress || activeDraggingHandle != null) {
            return@LaunchedEffect
        }
        val currentKey = Triple(state.text, state.selectionStart, state.selectionEnd)
        if (lastAutoScrolledStateKey == currentKey) return@LaunchedEffect
        lastAutoScrolledStateKey = currentKey

        val safeIdx = state.caretIndex.coerceIn(0, state.text.length)
        val rect = layout.getCursorRect(safeIdx)
        val cursorTop = rect.top.toInt()
        val cursorBottom = rect.bottom.toInt()
        val currentScroll = verticalScrollState.value
        val margin = 8
        val targetScroll = when {
            cursorTop < currentScroll + margin -> (cursorTop - margin).coerceAtLeast(0)
            cursorBottom > currentScroll + viewportHeightPx - margin ->
                (cursorBottom - viewportHeightPx + margin).coerceIn(0, verticalScrollState.maxValue)
            else -> currentScroll
        }
        if (targetScroll != currentScroll) {
            verticalScrollState.scrollTo(targetScroll)
        }
    }

    val annotatedPreview = remember(
        multilineDisplayText,
        state.selectionStart,
        state.selectionEnd,
        state.hasComposing,
        state.composingStart,
        state.composingEnd,
    ) {
        buildAnnotatedString {
            append(multilineDisplayText)
            if (state.hasSelectionRange) {
                addStyle(
                    style = SpanStyle(background = DuplicateSelectionBg),
                    start = state.normalizedSelectionStart,
                    end = state.normalizedSelectionEnd,
                )
            }
            val compRange = state.validComposingRange
            if (compRange != null) {
                addStyle(
                    style = SpanStyle(textDecoration = TextDecoration.Underline),
                    start = compRange.first,
                    end = compRange.last + 1,
                )
            }
        }
    }

    fun dispatchContextAction(action: DuplicateContextAction, forceConfirmedClear: Boolean = false) {
        if (isSensitiveInput) return
        when (action) {
            DuplicateContextAction.SELECT_ALL -> {
                clearArmed = false
                overflowExpanded = false
                onSelectAll()
            }
            DuplicateContextAction.PASTE -> {
                clearArmed = false
                overflowExpanded = false
                onPasteClipboard()
            }
            DuplicateContextAction.COPY -> {
                clearArmed = false
                overflowExpanded = false
                onCopySelection()
            }
            DuplicateContextAction.CUT -> {
                clearArmed = false
                overflowExpanded = false
                onCutSelection()
            }
            DuplicateContextAction.CLEAR -> {
                if (forceConfirmedClear || clearArmed) {
                    clearArmed = false
                    overflowExpanded = false
                    onClearAll()
                } else {
                    clearArmed = true
                }
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(DuplicateBarBg)
            .border(
                width = 1.dp,
                color = if (clearArmed) DuplicateActionArmedBg else Color(0xFF333942),
                shape = RoundedCornerShape(12.dp),
            )
            .padding(5.dp),
    ) {
        val innerWidthDp = maxWidth.value
        val maxVerticalIcons = ((maxHeight.value - 26f) / 29f).toInt().coerceIn(1, 3)
        val slotPlan = remember(availability, innerWidthDp, maxVerticalIcons) {
            SelectionActionHelper.planActionSlots(
                availability = availability,
                availableWidthDp = innerWidthDp,
                maxPerRail = maxVerticalIcons,
            )
        }
        LaunchedEffect(slotPlan.hasOverflow) {
            if (!slotPlan.hasOverflow) {
                overflowExpanded = false
            }
        }

        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // Compact header badges + optional overflow toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = layoutId.shortLabel,
                    color = KeyBgActiveShift,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (directDuplicateEditEnabled) {
                    Text(
                        text = "EDIT",
                        color = Color(0xFF7CE38B),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFF1E3A2A))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
                if (state.hasSelectionRange) {
                    Text(
                        text = "${state.selectedCodePointCount}",
                        color = DuplicateTextColor,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(DuplicateSelectionBadgeBg)
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
                if (state.hasComposing) {
                    Text(
                        text = "CMP",
                        color = DuplicateTextColor,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(DuplicateComposingBadgeBg)
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                if (slotPlan.hasOverflow) {
                    DuplicateOverflowButton(
                        expanded = overflowExpanded,
                        touchFeel = touchFeel,
                        onToggle = { overflowExpanded = !overflowExpanded },
                    )
                }
            }

            // Compact overflow icon row (shown only when user opens overflow on narrow/short slots)
            if (overflowExpanded && slotPlan.hasOverflow) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    slotPlan.overflowActions.forEach { action ->
                        DuplicateIconActionButton(
                            action = action,
                            armed = action == DuplicateContextAction.CLEAR && clearArmed,
                            touchFeel = touchFeel,
                            onClick = { dispatchContextAction(action) },
                            onLongPressConfirm = if (action == DuplicateContextAction.CLEAR) {
                                { dispatchContextAction(action, forceConfirmedClear = true) }
                            } else {
                                null
                            },
                        )
                    }
                }
            }

            // Main content row: [Left icons] | [Vertically scrollable TextArea] | [Right icons]
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.Top,
            ) {
                if (slotPlan.leftActions.isNotEmpty()) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        slotPlan.leftActions.forEach { action ->
                            DuplicateIconActionButton(
                                action = action,
                                armed = action == DuplicateContextAction.CLEAR && clearArmed,
                                touchFeel = touchFeel,
                                onClick = { dispatchContextAction(action) },
                                onLongPressConfirm = if (action == DuplicateContextAction.CLEAR) {
                                    { dispatchContextAction(action, forceConfirmedClear = true) }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }

                // Pure verticalScroll multi-line TextArea + interactive tap/double/triple/long-press
                // selection + single-frame ghost-free selection handles drawn synchronously with
                // live TextLayoutResult and verticalScrollState.value (zero translationY lag).
                val textPaddingHPx = with(density) { 6.dp.toPx() }
                val textPaddingVPx = with(density) { 4.dp.toPx() }
                val handleKnobRadiusPx = with(density) { 4.8.dp.toPx() }
                val handleStemHeightPx = with(density) { 3.5.dp.toPx() }
                val handleHitRadiusPx = with(density) { 16.dp.toPx() }
                val handleLineOffsetPx = with(density) { 10.dp.toPx() }
                val edgeZonePx = with(density) { 18.dp.toPx() }
                val autoScrollStepPx = with(density) { 7.dp.toPx() }

                fun resolveLiveHandles(): ResolvedSelectionHandles? {
                    val liveState = currentState
                    val liveLayout = textLayoutResult ?: return null
                    val liveDisplay = currentDisplayText
                    val layoutText = liveLayout.layoutInput.text.text
                    if (!liveState.hasSelectionRange || currentIsSensitive || layoutText != liveDisplay) {
                        return null
                    }
                    val safeStart = liveState.normalizedSelectionStart.coerceIn(0, layoutText.length)
                    val safeEnd = liveState.normalizedSelectionEnd.coerceIn(0, layoutText.length)
                    val startRect = liveLayout.getCursorRect(safeStart)
                    val endRect = liveLayout.getCursorRect(safeEnd)
                    return SelectionHandleGeometry.resolveHandles(
                        hasSelectionRange = liveState.hasSelectionRange,
                        isSensitiveInput = currentIsSensitive,
                        expectedDisplayText = liveDisplay,
                        layoutText = layoutText,
                        startLeftPx = startRect.left,
                        startBottomPx = startRect.bottom,
                        endLeftPx = endRect.left,
                        endBottomPx = endRect.bottom,
                        textPaddingHPx = textPaddingHPx,
                        textPaddingVPx = textPaddingVPx,
                        verticalScrollYPx = verticalScrollState.value,
                        viewportWidthPx = viewportWidthPx,
                        viewportHeightPx = viewportHeightPx,
                        knobRadiusPx = handleKnobRadiusPx,
                        stemHeightPx = handleStemHeightPx,
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(6.dp))
                        .clipToBounds()
                        .onSizeChanged {
                            viewportWidthPx = it.width
                            viewportHeightPx = it.height
                        }
                        .background(Color(0xFF171A1E))
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(
                                    requireUnconsumed = false,
                                    pass = PointerEventPass.Initial,
                                )
                                if (currentIsSensitive) return@awaitEachGesture
                                val hitHandle = SelectionHandleGeometry.hitTestHandle(
                                    handles = resolveLiveHandles(),
                                    touchXPx = down.position.x,
                                    touchYPx = down.position.y,
                                    hitRadiusPx = handleHitRadiusPx,
                                ) ?: return@awaitEachGesture

                                down.consume()
                                val initialState = currentState
                                val fixedAnchor = if (hitHandle == ActiveSelectionHandle.START) {
                                    initialState.normalizedSelectionEnd
                                } else {
                                    initialState.normalizedSelectionStart
                                }
                                var fingerViewportX = down.position.x
                                var fingerViewportY = down.position.y
                                var lastEmittedStart = initialState.normalizedSelectionStart
                                var lastEmittedEnd = initialState.normalizedSelectionEnd

                                fun updateSelectionAtFinger() {
                                    if (currentIsSensitive) return
                                    val layout = textLayoutResult ?: return
                                    val curState = currentState
                                    val curDisplay = currentDisplayText
                                    if (curState.text.isEmpty() || layout.layoutInput.text.text != curDisplay) return
                                    val textLocalX = (fingerViewportX - textPaddingHPx).coerceAtLeast(0f)
                                    val textLocalY = (fingerViewportY - textPaddingVPx + verticalScrollState.value - handleLineOffsetPx)
                                        .coerceAtLeast(0f)
                                    val rawOffset = layout.getOffsetForPosition(Offset(textLocalX, textLocalY))
                                    val aligned = FieldDuplicateSync.alignToUtf16Boundary(
                                        text = curState.text,
                                        offset = rawOffset,
                                        preferForward = hitHandle == ActiveSelectionHandle.END,
                                    )
                                    val newStart = minOf(fixedAnchor, aligned)
                                    val newEnd = maxOf(fixedAnchor, aligned)
                                    if (newStart != lastEmittedStart || newEnd != lastEmittedEnd) {
                                        lastEmittedStart = newStart
                                        lastEmittedEnd = newEnd
                                        currentOnSelectRange(newStart, newEnd)
                                    }
                                }

                                activeDraggingHandle = hitHandle
                                val autoScrollJob: Job = gestureScope.launch {
                                    while (activeDraggingHandle != null) {
                                        val vh = viewportHeightPx
                                        if (vh > 0) {
                                            val deltaScroll = when {
                                                fingerViewportY < edgeZonePx && verticalScrollState.value > 0 ->
                                                    -autoScrollStepPx.roundToInt()
                                                fingerViewportY > vh - edgeZonePx &&
                                                    verticalScrollState.value < verticalScrollState.maxValue ->
                                                    autoScrollStepPx.roundToInt()
                                                else -> 0
                                            }
                                            if (deltaScroll != 0) {
                                                val nextScroll = (verticalScrollState.value + deltaScroll)
                                                    .coerceIn(0, verticalScrollState.maxValue)
                                                if (nextScroll != verticalScrollState.value) {
                                                    verticalScrollState.scrollTo(nextScroll)
                                                    updateSelectionAtFinger()
                                                }
                                            }
                                        }
                                        delay(16L)
                                    }
                                }

                                try {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) {
                                            change.consume()
                                            break
                                        }
                                        change.consume()
                                        fingerViewportX = change.position.x
                                        fingerViewportY = change.position.y
                                        updateSelectionAtFinger()
                                    }
                                } finally {
                                    autoScrollJob.cancel()
                                    activeDraggingHandle = null
                                }
                            }
                        }
                        .drawWithContent {
                            drawContent()
                            val handles = resolveLiveHandles() ?: return@drawWithContent
                            fun drawHandle(anchor: SelectionHandleAnchor, highlighted: Boolean) {
                                if (!anchor.isVisible) return
                                val knobColor = if (highlighted) Color(0xFF8AB4F8) else DuplicateCaretColor
                                drawLine(
                                    color = knobColor,
                                    start = Offset(anchor.xPx, anchor.stemTopYPx),
                                    end = Offset(anchor.xPx, anchor.stemTopYPx + handleStemHeightPx),
                                    strokeWidth = 2.dp.toPx(),
                                    cap = StrokeCap.Round,
                                )
                                drawCircle(
                                    color = knobColor,
                                    radius = handleKnobRadiusPx,
                                    center = Offset(anchor.xPx, anchor.knobCenterYPx),
                                )
                                drawCircle(
                                    color = Color(0xFF171A1E),
                                    radius = 1.6.dp.toPx(),
                                    center = Offset(anchor.xPx, anchor.knobCenterYPx),
                                )
                            }
                            drawHandle(
                                anchor = handles.startHandle,
                                highlighted = activeDraggingHandle == ActiveSelectionHandle.START,
                            )
                            drawHandle(
                                anchor = handles.endHandle,
                                highlighted = activeDraggingHandle == ActiveSelectionHandle.END,
                            )
                        },
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                val tapSlopPx = viewConfiguration.touchSlop
                                val doubleTapTimeoutMs = viewConfiguration.doubleTapTimeoutMillis
                                val longPressTimeoutMs = viewConfiguration.longPressTimeoutMillis
                                val doubleTapSlopPx = with(density) { 28.dp.toPx() }
                                var lastTapTimeMs = 0L
                                var lastTapPos = Offset.Zero
                                var consecutiveTapCount = 0

                                fun resolveAlignedOffset(viewportPos: Offset): Int? {
                                    val layout = textLayoutResult ?: return null
                                    if (layout.layoutInput.text.text != currentDisplayText) return null
                                    val textLocalX = (viewportPos.x - textPaddingHPx).coerceAtLeast(0f)
                                    val textLocalY = (viewportPos.y - textPaddingVPx + verticalScrollState.value)
                                        .coerceAtLeast(0f)
                                    val rawOffset = layout.getOffsetForPosition(Offset(textLocalX, textLocalY))
                                    return FieldDuplicateSync.alignToUtf16Boundary(
                                        text = currentState.text,
                                        offset = rawOffset,
                                        preferForward = false,
                                    )
                                }

                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = true)
                                    val wasScrollingOnDown = verticalScrollState.isScrollInProgress
                                    val tf = currentTouchFeel
                                    var lastPosition = down.position
                                    var movedBeyondTapSlop = false
                                    var releasedCleanly = false
                                    var longPressFired = false

                                    val longPressJob: Job? = if (
                                        !wasScrollingOnDown &&
                                        !currentIsSensitive &&
                                        currentState.text.isNotEmpty()
                                    ) {
                                        gestureScope.launch {
                                            delay(longPressTimeoutMs)
                                            if (!movedBeyondTapSlop && !verticalScrollState.isScrollInProgress && !currentIsSensitive) {
                                                val aligned = resolveAlignedOffset(down.position)
                                                if (aligned != null && currentState.text.isNotEmpty()) {
                                                    longPressFired = true
                                                    consecutiveTapCount = 0
                                                    val para = LocalEditBridge.paragraphRangeAt(currentState.text, aligned)
                                                    performKeyHaptic(context, tf)
                                                    currentOnSelectRange(para.start, para.end)
                                                }
                                            }
                                        }
                                    } else {
                                        null
                                    }

                                    try {
                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Main)
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            lastPosition = change.position
                                            val totalDx = change.position.x - down.position.x
                                            val totalDy = change.position.y - down.position.y
                                            if (abs(totalDx) >= tapSlopPx || abs(totalDy) >= tapSlopPx) {
                                                movedBeyondTapSlop = true
                                                longPressJob?.cancel()
                                            }
                                            if (!change.pressed) {
                                                releasedCleanly = true
                                                break
                                            }
                                        }
                                    } finally {
                                        longPressJob?.cancel()
                                    }

                                    if (
                                        !longPressFired &&
                                        releasedCleanly &&
                                        !movedBeyondTapSlop &&
                                        !wasScrollingOnDown &&
                                        !verticalScrollState.isScrollInProgress &&
                                        !currentIsSensitive
                                    ) {
                                        val aligned = resolveAlignedOffset(lastPosition)
                                        if (aligned != null) {
                                            val now = SystemClock.uptimeMillis()
                                            val dist = (lastPosition - lastTapPos).getDistance()
                                            consecutiveTapCount = if (
                                                now - lastTapTimeMs <= doubleTapTimeoutMs &&
                                                dist <= doubleTapSlopPx
                                            ) {
                                                (consecutiveTapCount + 1).coerceAtMost(3)
                                            } else {
                                                1
                                            }
                                            lastTapTimeMs = now
                                            lastTapPos = lastPosition

                                            when {
                                                consecutiveTapCount >= 3 && currentState.text.isNotEmpty() -> {
                                                    consecutiveTapCount = 0
                                                    val para = LocalEditBridge.paragraphRangeAt(currentState.text, aligned)
                                                    performKeyHaptic(context, tf)
                                                    currentOnSelectRange(para.start, para.end)
                                                }
                                                consecutiveTapCount == 2 && currentState.text.isNotEmpty() -> {
                                                    val word = LocalEditBridge.wordRangeAt(currentState.text, aligned)
                                                    performLightTapHaptic(context, tf)
                                                    currentOnSelectRange(word.start, word.end)
                                                }
                                                currentDirectEditEnabled || currentState.hasSelectionRange -> {
                                                    performLightTapHaptic(context, tf)
                                                    currentOnTapTextOffset(aligned)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            .verticalScroll(verticalScrollState)
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        contentAlignment = Alignment.TopStart,
                    ) {
                        Text(
                            text = annotatedPreview,
                            style = previewTextStyle,
                            softWrap = true,
                            maxLines = Int.MAX_VALUE,
                            overflow = TextOverflow.Clip,
                            onTextLayout = { textLayoutResult = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .drawWithContent {
                                    drawContent()
                                    val layout = textLayoutResult
                                    val layoutFresh = layout != null && layout.layoutInput.text.text == multilineDisplayText
                                    if (state.hasSelectionRange && layoutFresh) {
                                        val anchorStrokePx = 1.5.dp.toPx()
                                        val safeAnchor = state.anchorIndex.coerceIn(0, state.text.length)
                                        val anchorRect = layout!!.getCursorRect(safeAnchor)
                                        val anchorX = anchorRect.left.coerceIn(
                                            anchorStrokePx / 2f,
                                            size.width.coerceAtLeast(anchorStrokePx),
                                        )
                                        drawLine(
                                            color = DuplicateAnchorColor,
                                            start = Offset(anchorX, anchorRect.top + 1.dp.toPx()),
                                            end = Offset(
                                                anchorX,
                                                (anchorRect.bottom - 1.dp.toPx()).coerceAtLeast(anchorRect.top + 5.dp.toPx()),
                                            ),
                                            strokeWidth = anchorStrokePx,
                                        )
                                    }
                                    if (caretVisible) {
                                        val strokePx = if (state.hasSelectionRange || safeFontSizeSp >= 18f) {
                                            2.5.dp.toPx()
                                        } else {
                                            2.dp.toPx()
                                        }
                                        val caretX: Float
                                        val caretTop: Float
                                        val caretBottom: Float
                                        if (layoutFresh) {
                                            val safeIdx = state.caretIndex.coerceIn(0, state.text.length)
                                            val rect = layout!!.getCursorRect(safeIdx)
                                            caretX = rect.left.coerceIn(strokePx / 2f, size.width.coerceAtLeast(strokePx))
                                            caretTop = rect.top + 1.dp.toPx()
                                            caretBottom = (rect.bottom - 1.dp.toPx()).coerceAtLeast(caretTop + 4.dp.toPx())
                                        } else {
                                            caretX = strokePx / 2f
                                            caretTop = 1.dp.toPx()
                                            caretBottom = (safeFontSizeSp * 1.25f).dp.toPx().coerceAtLeast(caretTop + 6.dp.toPx())
                                        }
                                        drawLine(
                                            color = DuplicateCaretColor,
                                            start = Offset(caretX, caretTop),
                                            end = Offset(caretX, caretBottom),
                                            strokeWidth = strokePx,
                                        )
                                    }
                                },
                        )
                    }
                }

                if (slotPlan.rightActions.isNotEmpty()) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        slotPlan.rightActions.forEach { action ->
                            DuplicateIconActionButton(
                                action = action,
                                armed = action == DuplicateContextAction.CLEAR && clearArmed,
                                touchFeel = touchFeel,
                                onClick = { dispatchContextAction(action) },
                                onLongPressConfirm = if (action == DuplicateContextAction.CLEAR) {
                                    { dispatchContextAction(action, forceConfirmedClear = true) }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FieldDuplicateBar(
    layoutId: LayoutId,
    state: FieldDuplicateState,
    isSensitiveInput: Boolean,
    directDuplicateEditEnabled: Boolean,
    hasClipboardText: Boolean,
    fontSizeSp: Float,
    touchFeel: TouchFeelConfig,
    onTapTextOffset: (Int) -> Unit,
    onSelectRange: (Int, Int) -> Unit,
    onSelectAll: () -> Unit,
    onPasteClipboard: () -> Unit,
    onCopySelection: () -> Unit,
    onCutSelection: () -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (isSensitiveInput) return

    val safeFontSizeSp = FieldDuplicateSync.clampFontSizeSp(fontSizeSp)
    val scaledLineHeightSp = safeFontSizeSp * 1.30f
    val previewTextStyle = TextStyle(
        color = DuplicateTextColor,
        fontSize = safeFontSizeSp.sp,
        lineHeight = scaledLineHeightSp.sp,
    )
    val context = LocalContext.current
    val density = LocalDensity.current
    val gestureScope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    val currentState by rememberUpdatedState(state)
    val currentTouchFeel by rememberUpdatedState(touchFeel)
    val currentDirectEditEnabled by rememberUpdatedState(directDuplicateEditEnabled)
    val currentIsSensitive by rememberUpdatedState(isSensitiveInput)
    val currentOnTapTextOffset by rememberUpdatedState(onTapTextOffset)
    val currentOnSelectRange by rememberUpdatedState(onSelectRange)

    var textLayoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    var caretVisible by remember { mutableStateOf(true) }
    var clearArmed by remember { mutableStateOf(false) }
    var overflowExpanded by remember { mutableStateOf(false) }

    val availability = remember(state.text, state.selectionStart, state.selectionEnd, isSensitiveInput, hasClipboardText) {
        SelectionActionHelper.computeActionAvailability(
            state = state,
            isSensitive = isSensitiveInput,
            hasClipboardText = hasClipboardText,
        )
    }

    LaunchedEffect(clearArmed, state.text, isSensitiveInput) {
        if (isSensitiveInput || state.text.isEmpty()) {
            clearArmed = false
            return@LaunchedEffect
        }
        if (clearArmed) {
            delay(CLEAR_ARM_TIMEOUT_MS)
            clearArmed = false
        }
    }

    LaunchedEffect(state.text, state.selectionStart, state.selectionEnd) {
        caretVisible = true
        if (state.hasSelectionRange) return@LaunchedEffect
        while (true) {
            delay(530L)
            caretVisible = !caretVisible
        }
    }

    LaunchedEffect(state.text, state.selectionStart, state.selectionEnd, textLayoutResult) {
        val layout = textLayoutResult ?: return@LaunchedEffect
        val safeIdx = state.caretIndex.coerceIn(0, state.text.length)
        val cursorX = layout.getCursorRect(safeIdx).left.toInt()
        val targetScroll = (cursorX - 120).coerceAtLeast(0).coerceAtMost(scrollState.maxValue)
        scrollState.scrollTo(targetScroll)
    }

    val annotatedPreview = remember(
        state.text,
        state.selectionStart,
        state.selectionEnd,
        state.hasComposing,
        state.composingStart,
        state.composingEnd,
    ) {
        buildAnnotatedString {
            append(state.text)
            if (state.hasSelectionRange) {
                addStyle(
                    style = SpanStyle(background = DuplicateSelectionBg),
                    start = state.normalizedSelectionStart,
                    end = state.normalizedSelectionEnd,
                )
            }
            val compRange = state.validComposingRange
            if (compRange != null) {
                addStyle(
                    style = SpanStyle(textDecoration = TextDecoration.Underline),
                    start = compRange.first,
                    end = compRange.last + 1,
                )
            }
        }
    }

    fun dispatchContextAction(action: DuplicateContextAction, forceConfirmedClear: Boolean = false) {
        if (isSensitiveInput) return
        when (action) {
            DuplicateContextAction.SELECT_ALL -> {
                clearArmed = false
                overflowExpanded = false
                onSelectAll()
            }
            DuplicateContextAction.PASTE -> {
                clearArmed = false
                overflowExpanded = false
                onPasteClipboard()
            }
            DuplicateContextAction.COPY -> {
                clearArmed = false
                overflowExpanded = false
                onCopySelection()
            }
            DuplicateContextAction.CUT -> {
                clearArmed = false
                overflowExpanded = false
                onCutSelection()
            }
            DuplicateContextAction.CLEAR -> {
                if (forceConfirmedClear || clearArmed) {
                    clearArmed = false
                    overflowExpanded = false
                    onClearAll()
                } else {
                    clearArmed = true
                }
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .background(DuplicateBarBg)
            .padding(horizontal = 6.dp, vertical = 4.dp),
    ) {
        val barWidthDp = maxWidth.value
        val slotPlan = remember(availability, barWidthDp) {
            SelectionActionHelper.planActionSlots(
                availability = availability,
                availableWidthDp = barWidthDp,
                maxPerRail = 3,
                minTextWidthDp = 120f,
                railWidthDp = 64f,
            )
        }
        LaunchedEffect(slotPlan.hasOverflow) {
            if (!slotPlan.hasOverflow) overflowExpanded = false
        }

        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = layoutId.shortLabel,
                color = KeyBgActiveShift,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
            )

            // Left contextual icons (Select All, Paste)
            slotPlan.leftActions.forEach { action ->
                DuplicateIconActionButton(
                    action = action,
                    armed = action == DuplicateContextAction.CLEAR && clearArmed,
                    touchFeel = touchFeel,
                    onClick = { dispatchContextAction(action) },
                    onLongPressConfirm = if (action == DuplicateContextAction.CLEAR) {
                        { dispatchContextAction(action, forceConfirmedClear = true) }
                    } else {
                        null
                    },
                )
            }

            // Text preview viewport (tap-to-caret when direct edit enabled, zero horizontal scrub)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(6.dp))
                    .clipToBounds()
                    .background(Color(0xFF171A1E))
                    .pointerInput(Unit) {
                        val tapSlopPx = viewConfiguration.touchSlop
                        val doubleTapTimeoutMs = viewConfiguration.doubleTapTimeoutMillis
                        val longPressTimeoutMs = viewConfiguration.longPressTimeoutMillis
                        val doubleTapSlopPx = with(density) { 28.dp.toPx() }
                        val textPaddingHPx = with(density) { 6.dp.toPx() }
                        val textPaddingVPx = with(density) { 2.dp.toPx() }
                        var lastTapTimeMs = 0L
                        var lastTapPos = Offset.Zero
                        var consecutiveTapCount = 0

                        fun resolveAlignedOffset(pos: Offset): Int? {
                            val layout = textLayoutResult ?: return null
                            val textLocalX = (pos.x - textPaddingHPx + scrollState.value).coerceAtLeast(0f)
                            val textLocalY = (pos.y - textPaddingVPx).coerceAtLeast(0f)
                            val rawOffset = layout.getOffsetForPosition(Offset(textLocalX, textLocalY))
                            return FieldDuplicateSync.alignToUtf16Boundary(
                                text = currentState.text,
                                offset = rawOffset,
                                preferForward = false,
                            )
                        }

                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val tf = currentTouchFeel
                            var lastPosition = down.position
                            var movedBeyondTapSlop = false
                            var releasedCleanly = false
                            var longPressFired = false

                            val longPressJob: Job? = if (!currentIsSensitive && currentState.text.isNotEmpty()) {
                                gestureScope.launch {
                                    delay(longPressTimeoutMs)
                                    if (!movedBeyondTapSlop && !currentIsSensitive) {
                                        val aligned = resolveAlignedOffset(down.position)
                                        if (aligned != null && currentState.text.isNotEmpty()) {
                                            longPressFired = true
                                            consecutiveTapCount = 0
                                            val para = LocalEditBridge.paragraphRangeAt(currentState.text, aligned)
                                            performKeyHaptic(context, tf)
                                            currentOnSelectRange(para.start, para.end)
                                        }
                                    }
                                }
                            } else {
                                null
                            }

                            try {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    lastPosition = change.position
                                    val totalDx = change.position.x - down.position.x
                                    val totalDy = change.position.y - down.position.y
                                    if (abs(totalDx) >= tapSlopPx || abs(totalDy) >= tapSlopPx) {
                                        movedBeyondTapSlop = true
                                        longPressJob?.cancel()
                                    }
                                    if (!change.pressed) {
                                        releasedCleanly = true
                                        break
                                    }
                                }
                            } finally {
                                longPressJob?.cancel()
                            }

                            if (!longPressFired && releasedCleanly && !movedBeyondTapSlop && !currentIsSensitive) {
                                val aligned = resolveAlignedOffset(lastPosition)
                                if (aligned != null) {
                                    val now = SystemClock.uptimeMillis()
                                    val dist = (lastPosition - lastTapPos).getDistance()
                                    consecutiveTapCount = if (
                                        now - lastTapTimeMs <= doubleTapTimeoutMs &&
                                        dist <= doubleTapSlopPx
                                    ) {
                                        (consecutiveTapCount + 1).coerceAtMost(3)
                                    } else {
                                        1
                                    }
                                    lastTapTimeMs = now
                                    lastTapPos = lastPosition

                                    when {
                                        consecutiveTapCount >= 3 && currentState.text.isNotEmpty() -> {
                                            consecutiveTapCount = 0
                                            val para = LocalEditBridge.paragraphRangeAt(currentState.text, aligned)
                                            performKeyHaptic(context, tf)
                                            currentOnSelectRange(para.start, para.end)
                                        }
                                        consecutiveTapCount == 2 && currentState.text.isNotEmpty() -> {
                                            val word = LocalEditBridge.wordRangeAt(currentState.text, aligned)
                                            performLightTapHaptic(context, tf)
                                            currentOnSelectRange(word.start, word.end)
                                        }
                                        currentDirectEditEnabled || currentState.hasSelectionRange -> {
                                            performLightTapHaptic(context, tf)
                                            currentOnTapTextOffset(aligned)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    .horizontalScroll(scrollState, enabled = false)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = annotatedPreview,
                    style = previewTextStyle,
                    maxLines = 1,
                    softWrap = false,
                    onTextLayout = { textLayoutResult = it },
                    modifier = Modifier
                        .padding(horizontal = 2.dp, vertical = 1.dp)
                        .drawWithContent {
                            drawContent()
                            val layout = textLayoutResult
                            if (state.hasSelectionRange && layout != null) {
                                val anchorStrokePx = 1.5.dp.toPx()
                                val safeAnchor = state.anchorIndex.coerceIn(0, state.text.length)
                                val anchorRect = layout.getCursorRect(safeAnchor)
                                val anchorX = anchorRect.left.coerceIn(
                                    anchorStrokePx / 2f,
                                    size.width.coerceAtLeast(anchorStrokePx),
                                )
                                drawLine(
                                    color = DuplicateAnchorColor,
                                    start = Offset(anchorX, anchorRect.top + 1.dp.toPx()),
                                    end = Offset(
                                        anchorX,
                                        (anchorRect.bottom - 1.dp.toPx()).coerceAtLeast(anchorRect.top + 5.dp.toPx()),
                                    ),
                                    strokeWidth = anchorStrokePx,
                                )
                            }
                            if (caretVisible) {
                                val strokePx = if (state.hasSelectionRange || safeFontSizeSp >= 18f) {
                                    2.5.dp.toPx()
                                } else {
                                    2.dp.toPx()
                                }
                                val caretX: Float
                                val caretTop: Float
                                val caretBottom: Float
                                if (layout != null) {
                                    val safeIdx = state.caretIndex.coerceIn(0, state.text.length)
                                    val rect = layout.getCursorRect(safeIdx)
                                    caretX = rect.left.coerceIn(strokePx / 2f, size.width.coerceAtLeast(strokePx))
                                    caretTop = rect.top + 1.dp.toPx()
                                    caretBottom = (rect.bottom - 1.dp.toPx()).coerceAtLeast(caretTop + 4.dp.toPx())
                                } else {
                                    caretX = strokePx / 2f
                                    caretTop = 1.dp.toPx()
                                    caretBottom = (safeFontSizeSp * 1.25f).dp.toPx()
                                        .coerceAtMost(size.height.coerceAtLeast(6.dp.toPx()))
                                        .coerceAtLeast(caretTop + 4.dp.toPx())
                                }
                                drawLine(
                                    color = DuplicateCaretColor,
                                    start = Offset(caretX, caretTop),
                                    end = Offset(caretX, caretBottom),
                                    strokeWidth = strokePx,
                                )
                            }
                        },
                )
            }

            // Right contextual icons (Copy, Cut, Clear) or compact overflow strip
            if (overflowExpanded && slotPlan.hasOverflow) {
                slotPlan.overflowActions.forEach { action ->
                    DuplicateIconActionButton(
                        action = action,
                        armed = action == DuplicateContextAction.CLEAR && clearArmed,
                        touchFeel = touchFeel,
                        onClick = { dispatchContextAction(action) },
                        onLongPressConfirm = if (action == DuplicateContextAction.CLEAR) {
                            { dispatchContextAction(action, forceConfirmedClear = true) }
                        } else {
                            null
                        },
                    )
                }
            } else {
                slotPlan.rightActions.forEach { action ->
                    DuplicateIconActionButton(
                        action = action,
                        armed = action == DuplicateContextAction.CLEAR && clearArmed,
                        touchFeel = touchFeel,
                        onClick = { dispatchContextAction(action) },
                        onLongPressConfirm = if (action == DuplicateContextAction.CLEAR) {
                            { dispatchContextAction(action, forceConfirmedClear = true) }
                        } else {
                            null
                        },
                    )
                }
            }

            if (slotPlan.hasOverflow) {
                DuplicateOverflowButton(
                    expanded = overflowExpanded,
                    touchFeel = touchFeel,
                    onToggle = { overflowExpanded = !overflowExpanded },
                )
            }
        }
    }
}

@Composable
private fun DuplicateIconActionButton(
    action: DuplicateContextAction,
    armed: Boolean,
    touchFeel: TouchFeelConfig,
    onClick: () -> Unit,
    onLongPressConfirm: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnLongPress by rememberUpdatedState(onLongPressConfirm)
    val currentTouchFeel by rememberUpdatedState(touchFeel)

    var pressed by remember(action) { mutableStateOf(false) }
    val lastTriggerMs = remember(action) { LongArray(1) { -1L } }

    val baseBg = when {
        action == DuplicateContextAction.CLEAR && armed -> DuplicateActionArmedBg
        action == DuplicateContextAction.CLEAR -> DuplicateActionDestructiveBg
        else -> KeyBgAction
    }
    val accessibilityLabel = when (action) {
        DuplicateContextAction.SELECT_ALL -> "Select all"
        DuplicateContextAction.PASTE -> "Paste"
        DuplicateContextAction.COPY -> "Copy"
        DuplicateContextAction.CUT -> "Cut"
        DuplicateContextAction.CLEAR -> if (armed) "Confirm clear" else "Clear"
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(26.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (pressed) KeyBgPressed else baseBg)
            .semantics { contentDescription = accessibilityLabel }
            .pointerInput(action) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downPos = down.position
                    val tf = currentTouchFeel
                    val hitSlopPx = with(density) { tf.hitSlopDp.dp.toPx() }
                    var cancelled = false
                    var longPressTriggered = false
                    pressed = true

                    val longPressJob: Job? = if (currentOnLongPress != null) {
                        scope.launch {
                            delay(CLEAR_LONG_PRESS_MS)
                            if (!cancelled) {
                                longPressTriggered = true
                                performKeyHaptic(context, tf)
                                currentOnLongPress?.invoke()
                            }
                        }
                    } else {
                        null
                    }

                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val dxDp = with(density) { (change.position.x - downPos.x).toDp().value }
                            val dyDp = with(density) { (change.position.y - downPos.y).toDp().value }
                            val outOfHitBox = change.position.x < -hitSlopPx ||
                                change.position.y < -hitSlopPx ||
                                change.position.x > size.width + hitSlopPx ||
                                change.position.y > size.height + hitSlopPx
                            if (tf.isCancelledByDrift(dxDp, dyDp) || outOfHitBox) {
                                cancelled = true
                                pressed = false
                                longPressJob?.cancel()
                            }
                        }
                    } finally {
                        longPressJob?.cancel()
                        pressed = false
                    }

                    if (!cancelled && !longPressTriggered) {
                        val now = SystemClock.uptimeMillis()
                        if (!tf.isWithinDebounceWindow(lastTriggerMs[0], now)) {
                            lastTriggerMs[0] = now
                            performKeyHaptic(context, tf)
                            currentOnClick()
                        }
                    }
                }
            },
    ) {
        DuplicateActionGlyph(
            action = action,
            armed = armed,
            tint = KeyTextColor,
        )
    }
}

@Composable
private fun DuplicateOverflowButton(
    expanded: Boolean,
    touchFeel: TouchFeelConfig,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val currentOnToggle by rememberUpdatedState(onToggle)
    val currentTouchFeel by rememberUpdatedState(touchFeel)

    var pressed by remember { mutableStateOf(false) }
    val lastTriggerMs = remember { LongArray(1) { -1L } }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(width = 24.dp, height = 20.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(
                when {
                    pressed -> KeyBgPressed
                    expanded -> KeyBgActiveShift
                    else -> KeyBgAction
                }
            )
            .semantics { contentDescription = "More actions" }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downPos = down.position
                    val tf = currentTouchFeel
                    val hitSlopPx = with(density) { tf.hitSlopDp.dp.toPx() }
                    var cancelled = false
                    pressed = true

                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val dxDp = with(density) { (change.position.x - downPos.x).toDp().value }
                            val dyDp = with(density) { (change.position.y - downPos.y).toDp().value }
                            val outOfHitBox = change.position.x < -hitSlopPx ||
                                change.position.y < -hitSlopPx ||
                                change.position.x > size.width + hitSlopPx ||
                                change.position.y > size.height + hitSlopPx
                            if (tf.isCancelledByDrift(dxDp, dyDp) || outOfHitBox) {
                                cancelled = true
                                pressed = false
                            }
                        }
                    } finally {
                        pressed = false
                    }

                    if (!cancelled) {
                        val now = SystemClock.uptimeMillis()
                        if (!tf.isWithinDebounceWindow(lastTriggerMs[0], now)) {
                            lastTriggerMs[0] = now
                            performKeyHaptic(context, tf)
                            currentOnToggle()
                        }
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.size(14.dp)) {
            val cy = size.height / 2f
            val r = 1.4.dp.toPx()
            drawCircle(color = KeyTextColor, radius = r, center = Offset(size.width * 0.2f, cy))
            drawCircle(color = KeyTextColor, radius = r, center = Offset(size.width * 0.5f, cy))
            drawCircle(color = KeyTextColor, radius = r, center = Offset(size.width * 0.8f, cy))
        }
    }
}

/**
 * Crisp dependency-free vector glyphs drawn directly on Compose [Canvas].
 */
@Composable
private fun DuplicateActionGlyph(
    action: DuplicateContextAction,
    armed: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(14.dp)) {
        val sw = 1.35.dp.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height

        when (action) {
            DuplicateContextAction.SELECT_ALL -> {
                val c = w * 0.26f
                // Four corner brackets
                drawLine(tint, Offset(0f, c), Offset(0f, 0f), sw, StrokeCap.Round)
                drawLine(tint, Offset(0f, 0f), Offset(c, 0f), sw, StrokeCap.Round)

                drawLine(tint, Offset(w - c, 0f), Offset(w, 0f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w, 0f), Offset(w, c), sw, StrokeCap.Round)

                drawLine(tint, Offset(0f, h - c), Offset(0f, h), sw, StrokeCap.Round)
                drawLine(tint, Offset(0f, h), Offset(c, h), sw, StrokeCap.Round)

                drawLine(tint, Offset(w - c, h), Offset(w, h), sw, StrokeCap.Round)
                drawLine(tint, Offset(w, h - c), Offset(w, h), sw, StrokeCap.Round)

                // Inner selected block
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.28f, h * 0.28f),
                    size = Size(w * 0.44f, h * 0.44f),
                    cornerRadius = CornerRadius(1.5.dp.toPx()),
                    style = stroke,
                )
            }

            DuplicateContextAction.PASTE -> {
                // Clipboard body
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.14f, h * 0.20f),
                    size = Size(w * 0.72f, h * 0.76f),
                    cornerRadius = CornerRadius(1.8.dp.toPx()),
                    style = stroke,
                )
                // Top clip tab
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.34f, h * 0.04f),
                    size = Size(w * 0.32f, h * 0.22f),
                    cornerRadius = CornerRadius(1.dp.toPx()),
                    style = stroke,
                )
            }

            DuplicateContextAction.COPY -> {
                // Back sheet
                drawRoundRect(
                    color = tint.copy(alpha = 0.75f),
                    topLeft = Offset(w * 0.08f, h * 0.08f),
                    size = Size(w * 0.58f, h * 0.66f),
                    cornerRadius = CornerRadius(1.5.dp.toPx()),
                    style = stroke,
                )
                // Front sheet
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.34f, h * 0.28f),
                    size = Size(w * 0.58f, h * 0.66f),
                    cornerRadius = CornerRadius(1.5.dp.toPx()),
                    style = stroke,
                )
            }

            DuplicateContextAction.CUT -> {
                val r = w * 0.16f
                // Two finger rings
                drawCircle(
                    color = tint,
                    radius = r,
                    center = Offset(w * 0.26f, h * 0.78f),
                    style = stroke,
                )
                drawCircle(
                    color = tint,
                    radius = r,
                    center = Offset(w * 0.74f, h * 0.78f),
                    style = stroke,
                )
                // Crossed blades
                drawLine(tint, Offset(w * 0.36f, h * 0.66f), Offset(w * 0.80f, h * 0.12f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.64f, h * 0.66f), Offset(w * 0.20f, h * 0.12f), sw, StrokeCap.Round)
            }

            DuplicateContextAction.CLEAR -> {
                if (armed) {
                    // Bold checkmark confirming clear on second tap
                    drawLine(tint, Offset(w * 0.14f, h * 0.54f), Offset(w * 0.42f, h * 0.82f), sw * 1.25f, StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.42f, h * 0.82f), Offset(w * 0.88f, h * 0.22f), sw * 1.25f, StrokeCap.Round)
                } else {
                    // Lid + handle
                    drawLine(tint, Offset(w * 0.14f, h * 0.22f), Offset(w * 0.86f, h * 0.22f), sw, StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.36f, h * 0.08f), Offset(w * 0.64f, h * 0.08f), sw, StrokeCap.Round)
                    // Bin body
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(w * 0.22f, h * 0.24f),
                        size = Size(w * 0.56f, h * 0.68f),
                        cornerRadius = CornerRadius(1.5.dp.toPx()),
                        style = stroke,
                    )
                    // Vertical ribs
                    drawLine(tint, Offset(w * 0.41f, h * 0.40f), Offset(w * 0.41f, h * 0.76f), sw * 0.85f, StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.59f, h * 0.40f), Offset(w * 0.59f, h * 0.76f), sw * 0.85f, StrokeCap.Round)
                }
            }
        }
    }
}

@Composable
private fun SplitKeyboardHalf(
    rows: List<List<KeySpec>>,
    layoutId: LayoutId,
    shifted: Boolean,
    symbolsActive: Boolean,
    keyHeight: Dp,
    touchFeel: TouchFeelConfig,
    onKeyAction: (KeyAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        rows.forEach { rowKeys ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                rowKeys.forEach { keySpec ->
                    KeyCapButton(
                        keySpec = keySpec,
                        layoutId = layoutId,
                        shifted = shifted,
                        symbolsActive = symbolsActive,
                        keyHeight = keyHeight,
                        touchFeel = touchFeel,
                        onKeyAction = onKeyAction,
                        modifier = Modifier.weight(keySpec.weight),
                    )
                }
            }
        }
    }
}

@Composable
private fun KeyCapButton(
    keySpec: KeySpec,
    layoutId: LayoutId,
    shifted: Boolean,
    symbolsActive: Boolean,
    keyHeight: Dp,
    touchFeel: TouchFeelConfig,
    onKeyAction: (KeyAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val currentOnAction by rememberUpdatedState(onKeyAction)
    val currentTouchFeel by rememberUpdatedState(touchFeel)

    var pressed by remember(keySpec.id) { mutableStateOf(false) }
    val lastTriggerMs = remember(keySpec.id) { LongArray(1) { -1L } }

    val isActionKey = keySpec.action !is KeyAction.Character && keySpec.action != KeyAction.Space
    val bgColor = when {
        pressed -> KeyBgPressed
        keySpec.action == KeyAction.Shift && shifted -> KeyBgActiveShift
        isActionKey -> KeyBgAction
        else -> KeyBgNormal
    }

    val visualInset = (touchFeel.hitSlopDp / 3f).coerceAtMost(3f).dp
    val label = keySpec.displayLabel(shifted = shifted, symbolsActive = symbolsActive, layoutId = layoutId)

    BoxWithConstraints(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(keyHeight)
            .pointerInput(keySpec.id, keySpec.action) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downPos = down.position
                    val tf = currentTouchFeel
                    val hitSlopPx = with(density) { tf.hitSlopDp.dp.toPx() }
                    var cancelled = false
                    var repeated = false
                    pressed = true

                    val repeatJob: Job? = if (keySpec.action == KeyAction.Backspace) {
                        scope.launch {
                            delay(tf.repeatInitialDelayMs)
                            while (!cancelled) {
                                repeated = true
                                performKeyHaptic(context, tf)
                                currentOnAction(KeyAction.Backspace)
                                delay(tf.repeatIntervalMs)
                            }
                        }
                    } else {
                        null
                    }

                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                break
                            }
                            val dxDp = with(density) { (change.position.x - downPos.x).toDp().value }
                            val dyDp = with(density) { (change.position.y - downPos.y).toDp().value }
                            val outOfHitBox = change.position.x < -hitSlopPx ||
                                change.position.y < -hitSlopPx ||
                                change.position.x > size.width + hitSlopPx ||
                                change.position.y > size.height + hitSlopPx

                            if (tf.isCancelledByDrift(dxDp, dyDp) || outOfHitBox) {
                                cancelled = true
                                pressed = false
                                repeatJob?.cancel()
                            }
                        }
                    } finally {
                        repeatJob?.cancel()
                        pressed = false
                    }

                    if (!cancelled && !repeated) {
                        val now = SystemClock.uptimeMillis()
                        if (!tf.isWithinDebounceWindow(lastTriggerMs[0], now)) {
                            lastTriggerMs[0] = now
                            performKeyHaptic(context, tf)
                            currentOnAction(keySpec.action)
                        }
                    }
                }
            }
            .padding(visualInset)
            .clip(RoundedCornerShape(7.dp))
            .clipToBounds()
            .background(bgColor)
            .padding(
                horizontal = KeyGlyphSizing.HORIZONTAL_SAFE_PADDING_DP.dp,
                vertical = KeyGlyphSizing.VERTICAL_SAFE_PADDING_DP.dp,
            ),
    ) {
        val glyphSp = KeyGlyphSizing.computeFontSizeSp(
            keyWidthDp = maxWidth.value + (visualInset.value + KeyGlyphSizing.HORIZONTAL_SAFE_PADDING_DP) * 2f,
            keyHeightDp = keyHeight.value,
            visualInsetDp = visualInset.value,
            label = label,
            isActionKey = isActionKey,
        )
        Text(
            text = label,
            color = KeyTextColor,
            style = TextStyle(
                fontSize = glyphSp.sp,
                lineHeight = (glyphSp * 1.12f).sp,
                fontWeight = if (isActionKey) FontWeight.Medium else FontWeight.Normal,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
    }
}

private fun LayoutCoordinates.toAndroidRect(): Rect {
    val b = boundsInWindow()
    return Rect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt())
}

private fun performLightTapHaptic(context: Context, config: TouchFeelConfig) {
    if (!config.hapticEnabled || config.hapticDurationMs <= 0L) return
    val lightDuration = (config.hapticDurationMs / 2L).coerceAtLeast(4L)
    val lightAmplitude = if (config.hapticAmplitude == TouchFeelConfig.DEFAULT_AMPLITUDE) {
        TouchFeelConfig.DEFAULT_AMPLITUDE
    } else {
        (config.hapticAmplitude / 2).coerceIn(1, 255)
    }
    performKeyHaptic(
        context = context,
        config = config.copy(hapticDurationMs = lightDuration, hapticAmplitude = lightAmplitude),
    )
}

private fun performKeyHaptic(context: Context, config: TouchFeelConfig) {
    if (!config.hapticEnabled || config.hapticDurationMs <= 0L) return
    try {
        val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        if (vibrator?.hasVibrator() == true) {
            val amplitude = if (config.hapticAmplitude == TouchFeelConfig.DEFAULT_AMPLITUDE) {
                VibrationEffect.DEFAULT_AMPLITUDE
            } else {
                config.hapticAmplitude
            }
            vibrator.vibrate(VibrationEffect.createOneShot(config.hapticDurationMs, amplitude))
        }
    } catch (_: Throwable) {
        // Ignore missing VIBRATE permission or emulator without vibrator.
    }
}
