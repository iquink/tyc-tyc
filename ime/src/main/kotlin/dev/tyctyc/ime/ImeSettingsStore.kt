package dev.tyctyc.ime

import android.content.Context
import android.content.SharedPreferences
import dev.tyctyc.hardware.HardwareProfile
import dev.tyctyc.hardware.HardwareProfileLoader
import dev.tyctyc.layouts.LayoutId
import dev.tyctyc.layouts.SplitDuplicatePlacement
import dev.tyctyc.layouts.SplitLayoutConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ImeSettings(
    val activeLayout: LayoutId = LayoutId.RU_JCUKEN,
    val autoHideOnHardwareKeyboard: Boolean = true,
    val landscapeSplitEnabled: Boolean = true,
    val fieldDuplicateEnabled: Boolean = true,
    val splitHalfWidthScale: Float = SplitLayoutConfig.DEFAULT_HALF_WIDTH_SCALE,
    val splitHeightScale: Float = SplitLayoutConfig.DEFAULT_HEIGHT_SCALE,
    val splitDuplicatePlacement: SplitDuplicatePlacement = SplitLayoutConfig.DEFAULT_PLACEMENT,
    val duplicateTextMode: DuplicateTextMode = DuplicateTextMode.WINDOWED,
    val duplicateWindowLimitChars: Int = FieldDuplicateSync.DEFAULT_WINDOW_LIMIT_CHARS,
    val duplicateVisibleCharsLimit: Int = FieldDuplicateSync.DEFAULT_VISIBLE_CHARS_LIMIT,
    val duplicateFontSizeSp: Float = FieldDuplicateSync.DEFAULT_FONT_SIZE_SP,
    val enableDirectDuplicateEdit: Boolean = false,
    val immediateAltGrTilde: Boolean = true,
    val hardwareProfileJson: String = HardwareProfileLoader.toJson(HardwareProfile.DEFAULT),
    val hostFlagSecureActive: Boolean = false,
) {
    val splitLayoutConfig: SplitLayoutConfig
        get() = SplitLayoutConfig.sanitized(
            halfWidthScale = splitHalfWidthScale,
            heightScale = splitHeightScale,
            duplicatePlacement = splitDuplicatePlacement,
        )

    val splitGapFraction: Float
        get() = splitLayoutConfig.centerGapFraction()

    fun sanitized(): ImeSettings = copy(
        splitHalfWidthScale = SplitLayoutConfig.clampHalfWidthScale(splitHalfWidthScale),
        splitHeightScale = SplitLayoutConfig.clampHeightScale(splitHeightScale),
        duplicateWindowLimitChars = FieldDuplicateSync.clampWindowLimitChars(duplicateWindowLimitChars),
        duplicateVisibleCharsLimit = FieldDuplicateSync.clampVisibleCharsLimit(duplicateVisibleCharsLimit),
        duplicateFontSizeSp = FieldDuplicateSync.clampFontSizeSp(duplicateFontSizeSp),
    )
}

/**
 * Lightweight SharedPreferences-backed settings shared across `:ime` and `:app`.
 */
object ImeSettingsStore {

    private const val PREFS_NAME = "tyc_tyc_ime_prefs"
    private const val KEY_ACTIVE_LAYOUT = "active_layout"
    private const val KEY_AUTO_HIDE_HW = "auto_hide_hw"
    private const val KEY_LANDSCAPE_SPLIT = "landscape_split"
    private const val KEY_FIELD_DUPLICATE = "field_duplicate"
    private const val KEY_SPLIT_HALF_WIDTH_SCALE = "split_half_width_scale"
    private const val KEY_SPLIT_HEIGHT_SCALE = "split_height_scale"
    private const val KEY_SPLIT_DUPLICATE_PLACEMENT = "split_duplicate_placement"
    private const val KEY_DUPLICATE_TEXT_MODE = "duplicate_text_mode"
    private const val KEY_DUPLICATE_WINDOW_LIMIT_CHARS = "duplicate_window_limit_chars"
    private const val KEY_DUPLICATE_VISIBLE_CHARS_LIMIT = "duplicate_visible_chars_limit"
    private const val KEY_DUPLICATE_FONT_SIZE_SP = "duplicate_font_size_sp"
    private const val KEY_ENABLE_DIRECT_DUPLICATE_EDIT = "enable_direct_duplicate_edit"
    private const val KEY_IMMEDIATE_ALTGR_TILDE = "immediate_altgr_tilde"
    private const val KEY_HW_PROFILE_JSON = "hw_profile_json"

    @Volatile
    private var prefs: SharedPreferences? = null

    private val _settings = MutableStateFlow(ImeSettings())
    val settings: StateFlow<ImeSettings> = _settings.asStateFlow()

    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = sp
            _settings.value = loadFrom(sp)
        }
    }

    fun update(transform: (ImeSettings) -> ImeSettings) {
        val next = transform(_settings.value).sanitized()
        _settings.value = next
        prefs?.edit()?.apply {
            putString(KEY_ACTIVE_LAYOUT, next.activeLayout.code)
            putBoolean(KEY_AUTO_HIDE_HW, next.autoHideOnHardwareKeyboard)
            putBoolean(KEY_LANDSCAPE_SPLIT, next.landscapeSplitEnabled)
            putBoolean(KEY_FIELD_DUPLICATE, next.fieldDuplicateEnabled)
            putFloat(KEY_SPLIT_HALF_WIDTH_SCALE, next.splitHalfWidthScale)
            putFloat(KEY_SPLIT_HEIGHT_SCALE, next.splitHeightScale)
            putString(KEY_SPLIT_DUPLICATE_PLACEMENT, next.splitDuplicatePlacement.code)
            putString(KEY_DUPLICATE_TEXT_MODE, next.duplicateTextMode.code)
            putInt(KEY_DUPLICATE_WINDOW_LIMIT_CHARS, next.duplicateWindowLimitChars)
            putInt(KEY_DUPLICATE_VISIBLE_CHARS_LIMIT, next.duplicateVisibleCharsLimit)
            putFloat(KEY_DUPLICATE_FONT_SIZE_SP, next.duplicateFontSizeSp)
            putBoolean(KEY_ENABLE_DIRECT_DUPLICATE_EDIT, next.enableDirectDuplicateEdit)
            putBoolean(KEY_IMMEDIATE_ALTGR_TILDE, next.immediateAltGrTilde)
            putString(KEY_HW_PROFILE_JSON, next.hardwareProfileJson)
            apply()
        }
    }

    fun setHostFlagSecure(active: Boolean) {
        _settings.value = _settings.value.copy(hostFlagSecureActive = active)
    }

    private fun loadFrom(sp: SharedPreferences): ImeSettings {
        val default = ImeSettings()
        val layout = sp.getString(KEY_ACTIVE_LAYOUT, null)
            ?.let { LayoutId.fromCode(it) }
            ?: default.activeLayout
        val placement = SplitDuplicatePlacement.fromCode(
            sp.getString(KEY_SPLIT_DUPLICATE_PLACEMENT, null),
        ) ?: default.splitDuplicatePlacement
        val textMode = DuplicateTextMode.fromCode(
            sp.getString(KEY_DUPLICATE_TEXT_MODE, null),
        ) ?: default.duplicateTextMode
        return ImeSettings(
            activeLayout = layout,
            autoHideOnHardwareKeyboard = sp.getBoolean(KEY_AUTO_HIDE_HW, default.autoHideOnHardwareKeyboard),
            landscapeSplitEnabled = sp.getBoolean(KEY_LANDSCAPE_SPLIT, default.landscapeSplitEnabled),
            fieldDuplicateEnabled = sp.getBoolean(KEY_FIELD_DUPLICATE, default.fieldDuplicateEnabled),
            splitHalfWidthScale = sp.getFloat(KEY_SPLIT_HALF_WIDTH_SCALE, default.splitHalfWidthScale),
            splitHeightScale = sp.getFloat(KEY_SPLIT_HEIGHT_SCALE, default.splitHeightScale),
            splitDuplicatePlacement = placement,
            duplicateTextMode = textMode,
            duplicateWindowLimitChars = sp.getInt(KEY_DUPLICATE_WINDOW_LIMIT_CHARS, default.duplicateWindowLimitChars),
            duplicateVisibleCharsLimit = sp.getInt(KEY_DUPLICATE_VISIBLE_CHARS_LIMIT, default.duplicateVisibleCharsLimit),
            duplicateFontSizeSp = sp.getFloat(KEY_DUPLICATE_FONT_SIZE_SP, default.duplicateFontSizeSp),
            enableDirectDuplicateEdit = sp.getBoolean(
                KEY_ENABLE_DIRECT_DUPLICATE_EDIT,
                default.enableDirectDuplicateEdit,
            ),
            immediateAltGrTilde = sp.getBoolean(KEY_IMMEDIATE_ALTGR_TILDE, default.immediateAltGrTilde),
            hardwareProfileJson = sp.getString(KEY_HW_PROFILE_JSON, null) ?: default.hardwareProfileJson,
            hostFlagSecureActive = _settings.value.hostFlagSecureActive,
        ).sanitized()
    }
}
