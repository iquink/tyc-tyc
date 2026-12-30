package dev.tyctyc.ime.ui

import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import dev.tyctyc.ime.CursorScrubAccumulator
import dev.tyctyc.ime.DuplicateTextMode
import dev.tyctyc.ime.FieldDuplicateState
import dev.tyctyc.ime.FieldDuplicateSync
import dev.tyctyc.ime.KeyboardInsetsBounds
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

private val KeyboardBg = Color(0xFF1A1C1E)
private val KeyBgNormal = Color(0xFF2D3136)
private val KeyBgAction = Color(0xFF3B4046)
private val KeyBgPressed = Color(0xFF56616E)
private val KeyBgActiveShift = Color(0xFF4C7EFF)
private val KeyTextColor = Color(0xFFF2F4F7)
private val DuplicateBarBg = Color(0xFF22262B)
private val DuplicateBarScrubBg = Color(0xFF273447)
private val DuplicateTextColor = Color(0xFFE3E7ED)
private val DuplicateSelectionBg = Color(0x664C7EFF)
private val DuplicateSelectionBadgeBg = Color(0xFF2E4A7D)
private val DuplicateActionDestructiveBg = Color(0xFF5A2E33)
private val DuplicateComposingBadgeBg = Color(0xFF39465E)
private val DuplicateCaretColor = Color(0xFF669DF6)
private val DuplicateAnchorColor = Color(0x998AB4F8)
private val DuplicateScrubBorderColor = Color(0xAA669DF6)
private val DuplicateScrubStepDp = 10.dp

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
    selectionModeActive: Boolean = false,
    directDuplicateEditEnabled: Boolean = false,
    splitLayoutConfig: SplitLayoutConfig = SplitLayoutConfig.DEFAULT,
    duplicateFontSizeSp: Float = FieldDuplicateSync.DEFAULT_FONT_SIZE_SP,
    duplicateTextMode: DuplicateTextMode = DuplicateTextMode.WINDOWED,
    duplicateVisibleCharsLimit: Int = FieldDuplicateSync.DEFAULT_VISIBLE_CHARS_LIMIT,
    splitGapFraction: Float? = null,
    bottomNavInsetPx: Int = 0,
    touchFeel: TouchFeelConfig = TouchFeelConfig.DEFAULT,
    onKeyAction: (KeyAction) -> Unit,
    onMoveCursorLeft: () -> Unit = {},
    onMoveCursorRight: () -> Unit = {},
    onScrubCursorSteps: (Int) -> Unit = { steps ->
        if (steps > 0) repeat(steps) { onMoveCursorRight() }
        else if (steps < 0) repeat(-steps) { onMoveCursorLeft() }
    },
    onScrubStateChanged: (Boolean) -> Unit = {},
    onTapDuplicateOffset: (Int) -> Unit = {},
    onToggleSelectionMode: () -> Unit = {},
    onCopySelection: () -> Unit = {},
    onCutSelection: () -> Unit = {},
    onDeleteSelection: () -> Unit = {},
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
        val fixedSplitUpperHeight = splitGeometry.fixedSplitUpperRowsHeightDp.dp
        val fixedSplitBottomHeight = splitGeometry.fixedSplitBottomRowHeightDp.dp
        val fixedTopBarHeight = splitGeometry.fixedTopDuplicateBarHeightDp.dp

        Column(modifier = Modifier.fillMaxWidth()) {
            if (showTopDuplicate) {
                FieldDuplicateBar(
                    layoutId = layoutId,
                    state = resolvedDuplicateState,
                    isSensitiveInput = isSensitiveInput,
                    selectionModeActive = selectionModeActive || shifted,
                    selectionToggleLit = selectionModeActive,
                    fontSizeSp = duplicateFontSizeSp,
                    touchFeel = touchFeel,
                    onMoveCursorLeft = onMoveCursorLeft,
                    onMoveCursorRight = onMoveCursorRight,
                    onScrubCursorSteps = onScrubCursorSteps,
                    onScrubStateChanged = onScrubStateChanged,
                    onToggleSelectionMode = onToggleSelectionMode,
                    onCopySelection = onCopySelection,
                    onCutSelection = onCutSelection,
                    onDeleteSelection = onDeleteSelection,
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
                                selectionModeActive = selectionModeActive || shifted,
                                selectionToggleLit = selectionModeActive,
                                directDuplicateEditEnabled = !isSensitiveInput && directDuplicateEditEnabled,
                                fontSizeSp = duplicateFontSizeSp,
                                touchFeel = touchFeel,
                                onMoveCursorLeft = onMoveCursorLeft,
                                onMoveCursorRight = onMoveCursorRight,
                                onScrubCursorSteps = onScrubCursorSteps,
                                onScrubStateChanged = onScrubStateChanged,
                                onTapTextOffset = { tappedOffset ->
                                    if (!isSensitiveInput && directDuplicateEditEnabled) {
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
                                onToggleSelectionMode = onToggleSelectionMode,
                                onCopySelection = onCopySelection,
                                onCutSelection = onCutSelection,
                                onDeleteSelection = onDeleteSelection,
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

                // BUG-04: Unified bottom row with a single long Space bar aligned with touchableRegion.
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
                            keyHeight = keyHeight,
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
                    activeRows.forEach { row ->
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
        }
    }
}

/**
 * Multi-line vertically scrollable duplicate field rendered inside the center split slot
 * between the left and right keyboard halves.
 * Supports caret display, selection highlight, horizontal scrubbing (yielding to vertical scroll),
 * SEL anchor toggle, ←/→ navigation, and COPY/CUT/DEL actions when selection is active.
 */
@Composable
private fun CenterFieldDuplicateSlot(
    layoutId: LayoutId,
    state: FieldDuplicateState,
    isSensitiveInput: Boolean,
    selectionModeActive: Boolean,
    selectionToggleLit: Boolean,
    directDuplicateEditEnabled: Boolean,
    fontSizeSp: Float,
    touchFeel: TouchFeelConfig,
    onMoveCursorLeft: () -> Unit,
    onMoveCursorRight: () -> Unit,
    onScrubCursorSteps: (Int) -> Unit,
    onScrubStateChanged: (Boolean) -> Unit,
    onTapTextOffset: (Int) -> Unit,
    onToggleSelectionMode: () -> Unit,
    onCopySelection: () -> Unit,
    onCutSelection: () -> Unit,
    onDeleteSelection: () -> Unit,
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
    val verticalScrollState = rememberScrollState()
    val currentState by rememberUpdatedState(state)
    val currentTouchFeel by rememberUpdatedState(touchFeel)
    val currentOnScrubSteps by rememberUpdatedState(onScrubCursorSteps)
    val currentOnScrubStateChanged by rememberUpdatedState(onScrubStateChanged)
    val currentDirectEditEnabled by rememberUpdatedState(directDuplicateEditEnabled)
    val currentIsSensitive by rememberUpdatedState(isSensitiveInput)
    val currentOnTapTextOffset by rememberUpdatedState(onTapTextOffset)

    var textLayoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    var viewportHeightPx by remember { mutableStateOf(0) }
    var caretVisible by remember { mutableStateOf(true) }
    var isScrubbing by remember { mutableStateOf(false) }
    var lastAutoScrolledStateKey by remember { mutableStateOf<Triple<String, Int, Int>?>(null) }

    LaunchedEffect(state.text, state.selectionStart, state.selectionEnd, isScrubbing, selectionModeActive) {
        caretVisible = true
        if (isScrubbing || state.hasSelectionRange) return@LaunchedEffect
        while (true) {
            delay(530L)
            caretVisible = !caretVisible
        }
    }

    // True TextArea vertical-only auto-scroll:
    // - Never triggers any InputConnection refresh on verticalScroll frames.
    // - Never snaps scroll back to the end of the field while user is scrolling or when only
    //   layout/viewport/revision updates without an actual text or caret change.
    LaunchedEffect(state.text, state.selectionStart, state.selectionEnd, textLayoutResult, viewportHeightPx) {
        val layout = textLayoutResult ?: return@LaunchedEffect
        if (viewportHeightPx <= 0 || verticalScrollState.isScrollInProgress) return@LaunchedEffect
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

    val multilineDisplayText = remember(state.text) {
        FieldDuplicateSync.toMultilineDisplayText(state.text)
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

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (isScrubbing) DuplicateBarScrubBg else DuplicateBarBg)
            .border(
                width = 1.dp,
                color = if (isScrubbing || selectionModeActive) DuplicateScrubBorderColor else Color(0xFF333942),
                shape = RoundedCornerShape(12.dp),
            )
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // Compact header badges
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
            if (isScrubbing) {
                Text(
                    text = "↔",
                    color = DuplicateCaretColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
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
        }

        // Vertically scrollable multi-line TextArea preview with strict clipToBounds (no horizontal scroll)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .clipToBounds()
                .onSizeChanged { viewportHeightPx = it.height }
                .background(if (isScrubbing) Color(0x22669DF6) else Color(0xFF171A1E))
                .pointerInput(Unit) {
                    val stepPx = with(density) { DuplicateScrubStepDp.toPx() }
                    val activationSlopPx = viewConfiguration.touchSlop.coerceAtMost(stepPx)
                    val textPaddingHPx = with(density) { 6.dp.toPx() }
                    val textPaddingVPx = with(density) { 4.dp.toPx() }
                    val accumulator = CursorScrubAccumulator(stepPx = stepPx)

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val wasScrollingOnDown = verticalScrollState.isScrollInProgress
                        val tf = currentTouchFeel
                        val verticalCancelPx = with(density) { tf.cancelSlopDp.dp.toPx() }
                        var prevX = down.position.x
                        var lastPosition = down.position
                        var totalDx = 0f
                        var totalDy = 0f
                        var active = false
                        var movedBeyondTapSlop = false
                        var releasedCleanly = false
                        var pendingSteps = 0
                        var lastFlushMs = 0L
                        accumulator.reset()

                        fun flushStepsIfNeeded(force: Boolean) {
                            if (pendingSteps == 0) return
                            val now = SystemClock.uptimeMillis()
                            if (force || !tf.isWithinDebounceWindow(lastFlushMs, now)) {
                                val batch = pendingSteps
                                pendingSteps = 0
                                lastFlushMs = now
                                performScrubStepHaptic(context, tf)
                                currentOnScrubSteps(batch)
                            }
                        }

                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                lastPosition = change.position
                                totalDx = change.position.x - down.position.x
                                totalDy = change.position.y - down.position.y
                                if (abs(totalDx) >= activationSlopPx || abs(totalDy) >= activationSlopPx) {
                                    movedBeyondTapSlop = true
                                }
                                if (!change.pressed) {
                                    releasedCleanly = true
                                    break
                                }

                                val dx = change.position.x - prevX
                                prevX = change.position.x

                                if (!active) {
                                    // Yield cleanly to verticalScroll when user drags vertically.
                                    if (abs(totalDy) > activationSlopPx && abs(totalDy) > abs(totalDx)) {
                                        break
                                    }
                                    if (abs(totalDx) >= activationSlopPx && abs(totalDx) > abs(totalDy)) {
                                        active = true
                                        isScrubbing = true
                                        currentOnScrubStateChanged(true)
                                        change.consume()
                                        pendingSteps += accumulator.feedDelta(totalDx)
                                        flushStepsIfNeeded(force = true)
                                    }
                                } else {
                                    if (abs(totalDy) > verticalCancelPx) {
                                        break
                                    }
                                    change.consume()
                                    pendingSteps += accumulator.feedDelta(dx)
                                    flushStepsIfNeeded(force = false)
                                }
                            }
                            if (
                                !active &&
                                releasedCleanly &&
                                !movedBeyondTapSlop &&
                                !wasScrollingOnDown &&
                                !verticalScrollState.isScrollInProgress &&
                                currentDirectEditEnabled &&
                                !currentIsSensitive
                            ) {
                                val layout = textLayoutResult
                                if (layout != null) {
                                    val textLocalX = (lastPosition.x - textPaddingHPx).coerceAtLeast(0f)
                                    val textLocalY = (lastPosition.y - textPaddingVPx + verticalScrollState.value)
                                        .coerceAtLeast(0f)
                                    val rawOffset = layout.getOffsetForPosition(Offset(textLocalX, textLocalY))
                                    val aligned = FieldDuplicateSync.alignToUtf16Boundary(
                                        text = currentState.text,
                                        offset = rawOffset,
                                        preferForward = false,
                                    )
                                    performScrubStepHaptic(context, tf)
                                    currentOnTapTextOffset(aligned)
                                }
                            }
                        } finally {
                            if (active) {
                                flushStepsIfNeeded(force = true)
                                isScrubbing = false
                                currentOnScrubStateChanged(false)
                            }
                            accumulator.reset()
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
                        if (state.hasSelectionRange && layout != null) {
                            val anchorStrokePx = 1.5.dp.toPx()
                            val safeAnchor = state.anchorIndex.coerceIn(0, state.text.length)
                            val anchorRect = layout.getCursorRect(safeAnchor)
                            val anchorX = anchorRect.left.coerceIn(anchorStrokePx / 2f, size.width.coerceAtLeast(anchorStrokePx))
                            drawLine(
                                color = DuplicateAnchorColor,
                                start = Offset(anchorX, anchorRect.top + 1.dp.toPx()),
                                end = Offset(anchorX, (anchorRect.bottom - 1.dp.toPx()).coerceAtLeast(anchorRect.top + 5.dp.toPx())),
                                strokeWidth = anchorStrokePx,
                            )
                        }
                        if (caretVisible) {
                            val strokePx = if (isScrubbing || state.hasSelectionRange || safeFontSizeSp >= 18f) {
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

        // Selection actions (strictly visible only when selection active and non-sensitive)
        if (state.hasSelectionRange && !isSensitiveInput) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                DuplicateActionButton(
                    label = "COPY",
                    width = 0.dp,
                    baseBg = KeyBgAction,
                    touchFeel = touchFeel,
                    onClick = onCopySelection,
                    modifier = Modifier.weight(1f),
                )
                DuplicateActionButton(
                    label = "CUT",
                    width = 0.dp,
                    baseBg = KeyBgAction,
                    touchFeel = touchFeel,
                    onClick = onCutSelection,
                    modifier = Modifier.weight(1f),
                )
                DuplicateActionButton(
                    label = "DEL",
                    width = 0.dp,
                    baseBg = DuplicateActionDestructiveBg,
                    touchFeel = touchFeel,
                    onClick = onDeleteSelection,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Compact navigation row: SEL | ← | →
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            SelectionModeToggleButton(
                active = selectionToggleLit,
                width = 0.dp,
                touchFeel = touchFeel,
                onToggle = onToggleSelectionMode,
                modifier = Modifier.weight(1f),
            )
            CursorNavButton(
                label = "←",
                width = 0.dp,
                touchFeel = touchFeel,
                onStep = onMoveCursorLeft,
                modifier = Modifier.weight(1f),
            )
            CursorNavButton(
                label = "→",
                width = 0.dp,
                touchFeel = touchFeel,
                onStep = onMoveCursorRight,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun FieldDuplicateBar(
    layoutId: LayoutId,
    state: FieldDuplicateState,
    isSensitiveInput: Boolean,
    selectionModeActive: Boolean,
    selectionToggleLit: Boolean,
    fontSizeSp: Float,
    touchFeel: TouchFeelConfig,
    onMoveCursorLeft: () -> Unit,
    onMoveCursorRight: () -> Unit,
    onScrubCursorSteps: (Int) -> Unit,
    onScrubStateChanged: (Boolean) -> Unit,
    onToggleSelectionMode: () -> Unit,
    onCopySelection: () -> Unit,
    onCutSelection: () -> Unit,
    onDeleteSelection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeFontSizeSp = FieldDuplicateSync.clampFontSizeSp(fontSizeSp)
    val scaledLineHeightSp = safeFontSizeSp * 1.30f
    val previewTextStyle = TextStyle(
        color = DuplicateTextColor,
        fontSize = safeFontSizeSp.sp,
        lineHeight = scaledLineHeightSp.sp,
    )
    val context = LocalContext.current
    val density = LocalDensity.current
    val scrollState = rememberScrollState()
    val currentTouchFeel by rememberUpdatedState(touchFeel)
    val currentOnScrubSteps by rememberUpdatedState(onScrubCursorSteps)
    val currentOnScrubStateChanged by rememberUpdatedState(onScrubStateChanged)

    var textLayoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    var caretVisible by remember { mutableStateOf(true) }
    var isScrubbing by remember { mutableStateOf(false) }

    // Keep active edge solid while scrubbing or selecting, otherwise blink steadily after updates.
    LaunchedEffect(state.text, state.selectionStart, state.selectionEnd, isScrubbing, selectionModeActive) {
        caretVisible = true
        if (isScrubbing || state.hasSelectionRange) return@LaunchedEffect
        while (true) {
            delay(530L)
            caretVisible = !caretVisible
        }
    }

    // Keep the active caret / selection edge scrolled into view horizontally inside the preview bar.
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

    Row(
        modifier = modifier
            .background(if (isScrubbing) DuplicateBarScrubBg else DuplicateBarBg)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = layoutId.shortLabel,
            color = KeyBgActiveShift,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )

        if (isScrubbing) {
            Text(
                text = "↔",
                color = DuplicateCaretColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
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

        // Dedicated horizontal scrub surface — kept separate from SEL / ← / → buttons and yields on vertical scroll.
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(6.dp))
                .clipToBounds()
                .then(
                    if (isScrubbing || selectionModeActive) {
                        Modifier
                            .border(1.dp, DuplicateScrubBorderColor, RoundedCornerShape(6.dp))
                            .background(if (isScrubbing) Color(0x22669DF6) else Color(0x14669DF6))
                    } else {
                        Modifier
                    }
                )
                .pointerInput(Unit) {
                    val stepPx = with(density) { DuplicateScrubStepDp.toPx() }
                    val activationSlopPx = viewConfiguration.touchSlop.coerceAtMost(stepPx)
                    val accumulator = CursorScrubAccumulator(stepPx = stepPx)

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val tf = currentTouchFeel
                        val verticalCancelPx = with(density) { tf.cancelSlopDp.dp.toPx() }
                        var prevX = down.position.x
                        var totalDx = 0f
                        var totalDy = 0f
                        var active = false
                        var pendingSteps = 0
                        var lastFlushMs = 0L
                        accumulator.reset()

                        fun flushStepsIfNeeded(force: Boolean) {
                            if (pendingSteps == 0) return
                            val now = SystemClock.uptimeMillis()
                            if (force || !tf.isWithinDebounceWindow(lastFlushMs, now)) {
                                val batch = pendingSteps
                                pendingSteps = 0
                                lastFlushMs = now
                                performScrubStepHaptic(context, tf)
                                currentOnScrubSteps(batch)
                            }
                        }

                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break

                                val dx = change.position.x - prevX
                                prevX = change.position.x
                                totalDx = change.position.x - down.position.x
                                totalDy = change.position.y - down.position.y

                                if (!active) {
                                    // Yield to vertical scrolling if user drags vertically.
                                    if (abs(totalDy) > activationSlopPx && abs(totalDy) > abs(totalDx)) {
                                        break
                                    }
                                    if (abs(totalDx) >= activationSlopPx && abs(totalDx) > abs(totalDy)) {
                                        active = true
                                        isScrubbing = true
                                        currentOnScrubStateChanged(true)
                                        change.consume()
                                        pendingSteps += accumulator.feedDelta(totalDx)
                                        flushStepsIfNeeded(force = true)
                                    }
                                } else {
                                    if (abs(totalDy) > verticalCancelPx) {
                                        break
                                    }
                                    change.consume()
                                    pendingSteps += accumulator.feedDelta(dx)
                                    flushStepsIfNeeded(force = false)
                                }
                            }
                        } finally {
                            if (active) {
                                flushStepsIfNeeded(force = true)
                                isScrubbing = false
                                currentOnScrubStateChanged(false)
                            }
                            accumulator.reset()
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
                        // Draw subtle anchor marker when a range is selected so both boundaries are clear.
                        if (state.hasSelectionRange && layout != null) {
                            val anchorStrokePx = 1.5.dp.toPx()
                            val safeAnchor = state.anchorIndex.coerceIn(0, state.text.length)
                            val anchorRect = layout.getCursorRect(safeAnchor)
                            val anchorX = anchorRect.left.coerceIn(anchorStrokePx / 2f, size.width.coerceAtLeast(anchorStrokePx))
                            drawLine(
                                color = DuplicateAnchorColor,
                                start = Offset(anchorX, anchorRect.top + 1.dp.toPx()),
                                end = Offset(anchorX, (anchorRect.bottom - 1.dp.toPx()).coerceAtLeast(anchorRect.top + 5.dp.toPx())),
                                strokeWidth = anchorStrokePx,
                            )
                        }
                        if (caretVisible) {
                            val strokePx = if (isScrubbing || state.hasSelectionRange || safeFontSizeSp >= 18f) {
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

        if (state.hasSelectionRange && !isSensitiveInput) {
            DuplicateActionButton(
                label = "COPY",
                width = 36.dp,
                baseBg = KeyBgAction,
                touchFeel = touchFeel,
                onClick = onCopySelection,
            )
            DuplicateActionButton(
                label = "CUT",
                width = 30.dp,
                baseBg = KeyBgAction,
                touchFeel = touchFeel,
                onClick = onCutSelection,
            )
            DuplicateActionButton(
                label = "DEL",
                width = 30.dp,
                baseBg = DuplicateActionDestructiveBg,
                touchFeel = touchFeel,
                onClick = onDeleteSelection,
            )
        }

        SelectionModeToggleButton(
            active = selectionToggleLit,
            touchFeel = touchFeel,
            onToggle = onToggleSelectionMode,
        )
        CursorNavButton(
            label = "←",
            touchFeel = touchFeel,
            onStep = onMoveCursorLeft,
        )
        CursorNavButton(
            label = "→",
            touchFeel = touchFeel,
            onStep = onMoveCursorRight,
        )
    }
}

@Composable
private fun DuplicateActionButton(
    label: String,
    width: Dp,
    baseBg: Color,
    touchFeel: TouchFeelConfig,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val currentOnClick by rememberUpdatedState(onClick)
    val currentTouchFeel by rememberUpdatedState(touchFeel)

    var pressed by remember(label) { mutableStateOf(false) }
    val lastTriggerMs = remember(label) { LongArray(1) { -1L } }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .then(if (width > 0.dp) Modifier.width(width) else Modifier)
            .height(26.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (pressed) KeyBgPressed else baseBg)
            .pointerInput(label) {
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
                            currentOnClick()
                        }
                    }
                }
            },
    ) {
        Text(
            text = label,
            color = KeyTextColor,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun SelectionModeToggleButton(
    active: Boolean,
    touchFeel: TouchFeelConfig,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 34.dp,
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
            .then(if (width > 0.dp) Modifier.width(width) else Modifier)
            .height(26.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(
                when {
                    pressed -> KeyBgPressed
                    active -> KeyBgActiveShift
                    else -> KeyBgAction
                }
            )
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
        Text(
            text = "SEL",
            color = KeyTextColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun CursorNavButton(
    label: String,
    touchFeel: TouchFeelConfig,
    onStep: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 34.dp,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val currentOnStep by rememberUpdatedState(onStep)
    val currentTouchFeel by rememberUpdatedState(touchFeel)

    var pressed by remember(label) { mutableStateOf(false) }
    val lastTriggerMs = remember(label) { LongArray(1) { -1L } }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .then(if (width > 0.dp) Modifier.width(width) else Modifier)
            .height(26.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (pressed) KeyBgPressed else KeyBgAction)
            .pointerInput(label) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downPos = down.position
                    val tf = currentTouchFeel
                    val hitSlopPx = with(density) { tf.hitSlopDp.dp.toPx() }
                    var cancelled = false
                    var repeated = false
                    pressed = true

                    val repeatJob: Job = scope.launch {
                        delay(tf.repeatInitialDelayMs)
                        while (!cancelled) {
                            repeated = true
                            performKeyHaptic(context, tf)
                            currentOnStep()
                            delay(tf.repeatIntervalMs)
                        }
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
                                repeatJob.cancel()
                            }
                        }
                    } finally {
                        repeatJob.cancel()
                        pressed = false
                    }

                    if (!cancelled && !repeated) {
                        val now = SystemClock.uptimeMillis()
                        if (!tf.isWithinDebounceWindow(lastTriggerMs[0], now)) {
                            lastTriggerMs[0] = now
                            performKeyHaptic(context, tf)
                            currentOnStep()
                        }
                    }
                }
            },
    ) {
        Text(
            text = label,
            color = KeyTextColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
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

    Box(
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
            .background(bgColor),
    ) {
        Text(
            text = keySpec.displayLabel(shifted = shifted, symbolsActive = symbolsActive, layoutId = layoutId),
            color = KeyTextColor,
            fontSize = if (isActionKey) 13.sp else 17.sp,
            fontWeight = if (isActionKey) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

private fun LayoutCoordinates.toAndroidRect(): Rect {
    val b = boundsInWindow()
    return Rect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt())
}

private fun performScrubStepHaptic(context: Context, config: TouchFeelConfig) {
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
