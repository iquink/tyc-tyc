package dev.tyctyc.layouts

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull

data class LayoutLoadResult(
    val layout: KeyboardLayout,
    val usedFallback: Boolean,
    val errors: List<String> = emptyList(),
)

/**
 * Strict validator & loader for JSON keyboard layouts (Schema v1).
 *
 * Supported fields:
 * - `schemaVersion` (must equal 1)
 * - `id` (`ru_jcuken`, `nordic`, `us_qwerty`)
 * - `locale`, `script`, `direction` (`LTR` | `RTL`)
 * - `extends` (optional parent layout id; cycle-checked)
 * - `layers`: `base`, `shift`, `symbols` (each containing `rows`: list of non-empty key rows)
 * - `splitBottomRow`: optional override for dual-Space split bottom row
 * - `hardwareOverride`: optional map of physical key/scanCode overrides (never hijacks modifiers)
 *
 * Guarantee: malformed JSON or invalid schema NEVER throws out to the IME;
 * safely falls back to [fallback] with diagnostic errors.
 */
object LayoutSchemaLoader {

    const val SCHEMA_VERSION_V1: Int = KeyboardLayout.LAYOUT_SCHEMA_VERSION_V1

    private val allowedTopLevelKeys = setOf(
        "schemaVersion",
        "id",
        "locale",
        "script",
        "direction",
        "extends",
        "layers",
        "splitBottomRow",
        "hardwareOverride",
    )

    private val allowedLayerNames = setOf("base", "shift", "symbols")
    private val allowedLayerFields = setOf("rows")
    private val allowedKeyFields = setOf("id", "kind", "output", "shiftedOutput", "splitSide", "weight")
    private val allowedSplitBottomFields = setOf("left", "right")
    private val allowedHardwareOverrideFields = setOf("scanCode", "normal", "shifted", "capsLockAffected")

    /**
     * System modifier keys that must never be overridden by layout `hardwareOverride`
     * so Ctrl / Alt / AltGr / Meta pass-through remains intact.
     */
    private val forbiddenHardwareOverrideKeys = setOf(
        "CTRL_LEFT",
        "CTRL_RIGHT",
        "ALT_LEFT",
        "ALT_RIGHT",
        "META_LEFT",
        "META_RIGHT",
        "SHIFT_LEFT",
        "SHIFT_RIGHT",
        "CAPS_LOCK",
    )

    private val forbiddenHardwareOverrideScanCodes = setOf(
        29,  // KEY_LEFTCTRL
        97,  // KEY_RIGHTCTRL
        56,  // KEY_LEFTALT
        100, // KEY_RIGHTALT (AltGr)
        125, // KEY_LEFTMETA
        126, // KEY_RIGHTMETA
        42,  // KEY_LEFTSHIFT
        54,  // KEY_RIGHTSHIFT
    )

    private data class RawKeySpec(
        val id: String,
        val kind: String,
        val output: String?,
        val shiftedOutput: String?,
        val splitSide: SplitSide,
        val weight: Float,
    )

    private data class ParsedDocument(
        val id: LayoutId,
        val locale: String?,
        val script: String?,
        val direction: LayoutDirection?,
        val extendsId: LayoutId?,
        val baseRows: List<List<RawKeySpec>>?,
        val shiftRows: List<List<RawKeySpec>>?,
        val symbolsRows: List<List<RawKeySpec>>?,
        val splitBottomRow: SplitKeyRow?,
        val hardwareOverride: Map<String, LayoutHardwareOverride>,
    )

    fun parseAndValidate(
        rawJson: String?,
        fallback: KeyboardLayout,
        parentResolver: (LayoutId) -> KeyboardLayout? = { null },
    ): LayoutLoadResult {
        if (rawJson.isNullOrBlank()) {
            return fallbackResult(fallback, "Layout JSON is empty or blank")
        }

        val root = try {
            Json.parseToJsonElement(rawJson) as? JsonObject
                ?: return fallbackResult(fallback, "Root layout JSON must be an object")
        } catch (ex: Exception) {
            return fallbackResult(fallback, "Malformed layout JSON: ${ex.message ?: ex::class.simpleName}")
        }

        val errors = mutableListOf<String>()
        val doc = parseDocument(root, errors)
        if (errors.isNotEmpty() || doc == null) {
            return LayoutLoadResult(layout = fallback, usedFallback = true, errors = errors)
        }

        val parent: KeyboardLayout? = if (doc.extendsId != null) {
            if (doc.extendsId == doc.id) {
                errors += "Layout '${doc.id.code}' cannot extend itself"
                null
            } else {
                val resolved = parentResolver(doc.extendsId)
                if (resolved == null) {
                    errors += "Parent layout '${doc.extendsId.code}' referenced by 'extends' was not found"
                } else if (hasInheritanceCycle(doc.id, resolved, parentResolver)) {
                    errors += "Inheritance cycle detected starting from '${doc.id.code}'"
                }
                resolved
            }
        } else {
            null
        }

        if (errors.isNotEmpty()) {
            return LayoutLoadResult(layout = fallback, usedFallback = true, errors = errors)
        }

        val finalLocale = doc.locale ?: parent?.locale
        val finalScript = doc.script ?: parent?.script
        val finalDirection = doc.direction ?: parent?.direction

        if (finalLocale.isNullOrBlank()) errors += "Missing required field 'locale'"
        if (finalScript.isNullOrBlank()) errors += "Missing required field 'script'"
        if (finalDirection == null) errors += "Missing required field 'direction'"

        val mergedRows: List<KeyRow>? = when {
            doc.baseRows != null && doc.shiftRows != null ->
                mergeBaseAndShiftRows(doc.baseRows, doc.shiftRows, errors)
            doc.baseRows != null && doc.shiftRows == null -> {
                if (parent != null) {
                    mergeBaseWithParentShift(doc.baseRows, parent.rows, errors)
                } else {
                    errors += "Layer 'shift' is required when 'base' is declared without a parent"
                    null
                }
            }
            doc.baseRows == null && doc.shiftRows != null -> {
                if (parent != null) {
                    mergeParentBaseWithShift(parent.rows, doc.shiftRows, errors)
                } else {
                    errors += "Layer 'base' is required when 'shift' is declared without a parent"
                    null
                }
            }
            parent != null -> parent.rows
            else -> {
                errors += "Missing required layers 'base' and 'shift'"
                null
            }
        }

        val finalSymbolsRows: List<KeyRow>? = when {
            doc.symbolsRows != null -> convertSymbolsLayer(doc.symbolsRows, errors)
            parent != null -> parent.symbolsRows
            else -> {
                errors += "Missing required layer 'symbols'"
                null
            }
        }

        val finalSplitBottom: SplitKeyRow? = doc.splitBottomRow ?: parent?.splitBottomRow
        if (finalSplitBottom == null) {
            errors += "Missing required field 'splitBottomRow'"
        }

        val mergedHardwareOverride = buildMap {
            parent?.hardwareOverride?.let { putAll(it) }
            putAll(doc.hardwareOverride)
        }
        validateNoDuplicateScanCodes(mergedHardwareOverride, errors)

        if (errors.isNotEmpty() || mergedRows == null || finalSymbolsRows == null || finalSplitBottom == null) {
            return LayoutLoadResult(layout = fallback, usedFallback = true, errors = errors)
        }

        return try {
            val layout = KeyboardLayout(
                id = doc.id,
                rows = mergedRows,
                symbolsRows = finalSymbolsRows,
                splitBottomRow = finalSplitBottom,
                schemaVersion = SCHEMA_VERSION_V1,
                locale = finalLocale!!,
                script = finalScript!!,
                direction = finalDirection!!,
                extendsId = doc.extendsId,
                hardwareOverride = mergedHardwareOverride,
            )
            LayoutLoadResult(layout = layout, usedFallback = false, errors = emptyList())
        } catch (ex: Exception) {
            fallbackResult(fallback, "Layout invariant failed: ${ex.message ?: ex::class.simpleName}")
        }
    }

    /**
     * Parses a bundle of raw schema v1 JSON documents that may reference each other via `extends`,
     * resolving inheritance in topological order with cycle detection.
     */
    fun parseBundle(
        rawById: Map<LayoutId, String>,
        fallbacks: Map<LayoutId, KeyboardLayout>,
    ): Map<LayoutId, LayoutLoadResult> {
        val results = mutableMapOf<LayoutId, LayoutLoadResult>()
        val visiting = mutableSetOf<LayoutId>()

        fun resolve(id: LayoutId): LayoutLoadResult {
            results[id]?.let { return it }
            val fallback = fallbacks[id] ?: error("Missing fallback for $id")
            if (!visiting.add(id)) {
                val cycleResult = fallbackResult(fallback, "Inheritance cycle detected at '${id.code}'")
                results[id] = cycleResult
                return cycleResult
            }
            val raw = rawById[id]
            val loaded = parseAndValidate(
                rawJson = raw,
                fallback = fallback,
                parentResolver = { parentId ->
                    if (parentId in visiting) {
                        null
                    } else if (parentId in rawById) {
                        val parentResult = resolve(parentId)
                        if (parentResult.usedFallback) null else parentResult.layout
                    } else {
                        fallbacks[parentId]
                    }
                },
            )
            visiting.remove(id)
            results[id] = loaded
            return loaded
        }

        rawById.keys.forEach { resolve(it) }
        return results
    }

    private fun hasInheritanceCycle(
        childId: LayoutId,
        parent: KeyboardLayout,
        parentResolver: (LayoutId) -> KeyboardLayout?,
    ): Boolean {
        val seen = mutableSetOf(childId)
        var cursor: KeyboardLayout? = parent
        while (cursor != null) {
            if (!seen.add(cursor.id)) return true
            val nextId = cursor.extendsId ?: return false
            if (nextId == childId) return true
            cursor = parentResolver(nextId)
        }
        return false
    }

    private fun parseDocument(
        root: JsonObject,
        errors: MutableList<String>,
    ): ParsedDocument? {
        for (key in root.keys) {
            if (key !in allowedTopLevelKeys) {
                errors += "Unknown top-level field '$key'"
            }
        }

        val versionPrim = root["schemaVersion"] as? JsonPrimitive
        val version = if (versionPrim != null && !versionPrim.isString) versionPrim.intOrNull else null
        if (version != SCHEMA_VERSION_V1) {
            errors += "Field 'schemaVersion' must equal $SCHEMA_VERSION_V1"
        }

        val idPrim = root["id"] as? JsonPrimitive
        val id = if (idPrim != null && idPrim.isString) LayoutId.fromCode(idPrim.content) else null
        if (id == null) {
            errors += "Field 'id' must be one of: ${LayoutId.entries.joinToString { it.code }}"
            return null
        }

        val locale = parseOptionalNonBlankString(root["locale"], "locale", errors)
        val script = parseOptionalNonBlankString(root["script"], "script", errors)
        val direction = parseOptionalDirection(root["direction"], errors)
        val extendsId = parseOptionalExtends(root["extends"], errors)

        var baseRows: List<List<RawKeySpec>>? = null
        var shiftRows: List<List<RawKeySpec>>? = null
        var symbolsRows: List<List<RawKeySpec>>? = null

        val layersElem = root["layers"]
        if (layersElem != null && layersElem !is JsonNull) {
            val layersObj = layersElem as? JsonObject
            if (layersObj == null) {
                errors += "Field 'layers' must be an object"
            } else {
                for (layerKey in layersObj.keys) {
                    if (layerKey !in allowedLayerNames) {
                        errors += "Unknown layer '$layerKey' in 'layers'"
                    }
                }
                layersObj["base"]?.let { baseRows = parseLayerRows(it, "layers.base", errors) }
                layersObj["shift"]?.let { shiftRows = parseLayerRows(it, "layers.shift", errors) }
                layersObj["symbols"]?.let { symbolsRows = parseLayerRows(it, "layers.symbols", errors) }
            }
        }

        val splitBottomRow = root["splitBottomRow"]?.let {
            if (it is JsonNull) null else parseSplitBottomRow(it, errors)
        }

        val hardwareOverride = parseHardwareOverride(root["hardwareOverride"], errors)

        return ParsedDocument(
            id = id,
            locale = locale,
            script = script,
            direction = direction,
            extendsId = extendsId,
            baseRows = baseRows,
            shiftRows = shiftRows,
            symbolsRows = symbolsRows,
            splitBottomRow = splitBottomRow,
            hardwareOverride = hardwareOverride,
        )
    }

    private fun parseOptionalNonBlankString(
        elem: JsonElement?,
        fieldName: String,
        errors: MutableList<String>,
    ): String? {
        if (elem == null || elem is JsonNull) return null
        val prim = elem as? JsonPrimitive
        if (prim == null || !prim.isString || prim.content.isBlank()) {
            errors += "Field '$fieldName' must be a non-blank string"
            return null
        }
        return prim.content.trim()
    }

    private fun parseOptionalDirection(
        elem: JsonElement?,
        errors: MutableList<String>,
    ): LayoutDirection? {
        if (elem == null || elem is JsonNull) return null
        val prim = elem as? JsonPrimitive
        if (prim == null || !prim.isString) {
            errors += "Field 'direction' must be 'LTR' or 'RTL'"
            return null
        }
        return when (prim.content.trim().uppercase()) {
            "LTR" -> LayoutDirection.LTR
            "RTL" -> LayoutDirection.RTL
            else -> {
                errors += "Field 'direction' has unsupported value '${prim.content}'"
                null
            }
        }
    }

    private fun parseOptionalExtends(
        elem: JsonElement?,
        errors: MutableList<String>,
    ): LayoutId? {
        if (elem == null || elem is JsonNull) return null
        val prim = elem as? JsonPrimitive
        if (prim == null || !prim.isString) {
            errors += "Field 'extends' must be a layout id string"
            return null
        }
        val parentId = LayoutId.fromCode(prim.content)
        if (parentId == null) {
            errors += "Field 'extends' references unknown layout '${prim.content}'"
        }
        return parentId
    }

    private fun parseLayerRows(
        elem: JsonElement,
        path: String,
        errors: MutableList<String>,
    ): List<List<RawKeySpec>>? {
        val obj = elem as? JsonObject
        if (obj == null) {
            errors += "$path must be an object containing 'rows'"
            return null
        }
        for (k in obj.keys) {
            if (k !in allowedLayerFields) {
                errors += "$path contains unknown field '$k'"
            }
        }
        val rowsArr = obj["rows"] as? JsonArray
        if (rowsArr == null || rowsArr.isEmpty()) {
            errors += "$path.rows must be a non-empty array"
            return null
        }
        val seenIds = mutableSetOf<String>()
        val rows = mutableListOf<List<RawKeySpec>>()
        for ((rowIdx, rowElem) in rowsArr.withIndex()) {
            val keyArr = rowElem as? JsonArray
            if (keyArr == null || keyArr.isEmpty()) {
                errors += "$path.rows[$rowIdx] must be a non-empty array of keys"
                continue
            }
            val parsedKeys = mutableListOf<RawKeySpec>()
            for ((keyIdx, keyElem) in keyArr.withIndex()) {
                val parsed = parseRawKey(keyElem, "$path.rows[$rowIdx][$keyIdx]", seenIds, errors)
                if (parsed != null) {
                    parsedKeys += parsed
                }
            }
            rows += parsedKeys
        }
        return rows
    }

    private fun parseSplitBottomRow(
        elem: JsonElement,
        errors: MutableList<String>,
    ): SplitKeyRow? {
        val obj = elem as? JsonObject
        if (obj == null) {
            errors += "splitBottomRow must be an object with 'left' and 'right'"
            return null
        }
        for (k in obj.keys) {
            if (k !in allowedSplitBottomFields) {
                errors += "splitBottomRow contains unknown field '$k'"
            }
        }
        val seenIds = mutableSetOf<String>()
        val leftArr = obj["left"] as? JsonArray
        val rightArr = obj["right"] as? JsonArray
        if (leftArr == null || leftArr.isEmpty()) {
            errors += "splitBottomRow.left must be a non-empty array"
            return null
        }
        if (rightArr == null || rightArr.isEmpty()) {
            errors += "splitBottomRow.right must be a non-empty array"
            return null
        }
        val leftKeys = leftArr.mapIndexedNotNull { idx, item ->
            parseRawKey(item, "splitBottomRow.left[$idx]", seenIds, errors)?.let {
                toKeySpec(it, it.shiftedOutput ?: it.output, "splitBottomRow.left[$idx]", errors)
            }
        }
        val rightKeys = rightArr.mapIndexedNotNull { idx, item ->
            parseRawKey(item, "splitBottomRow.right[$idx]", seenIds, errors)?.let {
                toKeySpec(it, it.shiftedOutput ?: it.output, "splitBottomRow.right[$idx]", errors)
            }
        }
        if (leftKeys.isEmpty() || rightKeys.isEmpty()) return null
        return SplitKeyRow(left = leftKeys, right = rightKeys)
    }

    private fun parseRawKey(
        elem: JsonElement,
        path: String,
        seenIds: MutableSet<String>,
        errors: MutableList<String>,
    ): RawKeySpec? {
        val obj = elem as? JsonObject
        if (obj == null) {
            errors += "$path must be a JSON object"
            return null
        }
        for (k in obj.keys) {
            if (k !in allowedKeyFields) {
                errors += "$path has unknown field '$k'"
            }
        }

        val idPrim = obj["id"] as? JsonPrimitive
        val id = if (idPrim != null && idPrim.isString) idPrim.content.trim() else ""
        if (id.isEmpty()) {
            errors += "$path.id must be a non-blank string"
            return null
        }
        if (!seenIds.add(id)) {
            errors += "Duplicate key id '$id' at $path"
            return null
        }

        val kindPrim = obj["kind"] as? JsonPrimitive
        val kind = if (kindPrim != null && kindPrim.isString) kindPrim.content.trim().lowercase() else ""
        if (kind !in setOf("char", "shift", "backspace", "enter", "space", "switch_layout", "toggle_symbols")) {
            errors += "$path.kind '$kind' is unsupported"
            return null
        }

        val outputPrim = obj["output"] as? JsonPrimitive
        val output = if (outputPrim != null && outputPrim.isString) outputPrim.content else null
        val shiftedOutPrim = obj["shiftedOutput"] as? JsonPrimitive
        val shiftedOutput = if (shiftedOutPrim != null && shiftedOutPrim.isString) shiftedOutPrim.content else null

        if (kind == "char") {
            if (output.isNullOrEmpty()) {
                errors += "$path.output must be a non-empty string for kind='char'"
                return null
            }
            if (containsEmojiOrSurrogate(output)) {
                errors += "$path.output contains surrogate/emoji character forbidden in MVP-0"
                return null
            }
            if (shiftedOutput != null) {
                if (shiftedOutput.isEmpty()) {
                    errors += "$path.shiftedOutput must not be empty"
                    return null
                }
                if (containsEmojiOrSurrogate(shiftedOutput)) {
                    errors += "$path.shiftedOutput contains surrogate/emoji character forbidden in MVP-0"
                    return null
                }
            }
        }

        val sidePrim = obj["splitSide"] as? JsonPrimitive
        val splitSide = when (if (sidePrim != null && sidePrim.isString) sidePrim.content.trim().uppercase() else "") {
            "LEFT" -> SplitSide.LEFT
            "RIGHT" -> SplitSide.RIGHT
            else -> {
                errors += "$path.splitSide must be 'LEFT' or 'RIGHT'"
                return null
            }
        }

        val weight = if (obj.containsKey("weight")) {
            val wPrim = obj["weight"] as? JsonPrimitive
            val parsedW = if (wPrim != null && !wPrim.isString) wPrim.floatOrNull else null
            if (parsedW == null || !parsedW.isFinite() || parsedW <= 0f) {
                errors += "$path.weight must be a finite number > 0"
                return null
            }
            parsedW
        } else {
            1f
        }

        return RawKeySpec(
            id = id,
            kind = kind,
            output = output,
            shiftedOutput = shiftedOutput,
            splitSide = splitSide,
            weight = weight,
        )
    }

    private fun mergeBaseAndShiftRows(
        baseRows: List<List<RawKeySpec>>,
        shiftRows: List<List<RawKeySpec>>,
        errors: MutableList<String>,
    ): List<KeyRow>? {
        if (baseRows.size != shiftRows.size) {
            errors += "Layer row count mismatch: base has ${baseRows.size}, shift has ${shiftRows.size}"
            return null
        }
        val rows = mutableListOf<KeyRow>()
        for (r in baseRows.indices) {
            val bRow = baseRows[r]
            val sRow = shiftRows[r]
            if (bRow.size != sRow.size) {
                errors += "Row $r key count mismatch: base has ${bRow.size}, shift has ${sRow.size}"
                return null
            }
            val keys = mutableListOf<KeySpec>()
            for (c in bRow.indices) {
                val b = bRow[c]
                val s = sRow[c]
                if (b.kind != s.kind) {
                    errors += "Row $r col $c kind mismatch between base ('${b.kind}') and shift ('${s.kind}')"
                    return null
                }
                val spec = toKeySpec(b, s.output, "layers.base/shift[$r][$c]", errors) ?: return null
                keys += spec
            }
            rows += KeyRow(keys)
        }
        return rows
    }

    private fun mergeBaseWithParentShift(
        baseRows: List<List<RawKeySpec>>,
        parentRows: List<KeyRow>,
        errors: MutableList<String>,
    ): List<KeyRow>? {
        if (baseRows.size != parentRows.size) {
            errors += "Inherited shift row count mismatch: base has ${baseRows.size}, parent has ${parentRows.size}"
            return null
        }
        val rows = mutableListOf<KeyRow>()
        for (r in baseRows.indices) {
            val bRow = baseRows[r]
            val pRow = parentRows[r].keys
            if (bRow.size != pRow.size) {
                errors += "Row $r key count mismatch with parent shift layer"
                return null
            }
            val keys = bRow.indices.map { c ->
                val b = bRow[c]
                val parentShifted = (pRow[c].action as? KeyAction.Character)?.shifted
                    ?: b.output?.uppercase()
                toKeySpec(b, parentShifted, "layers.base[$r][$c]", errors) ?: return null
            }
            rows += KeyRow(keys)
        }
        return rows
    }

    private fun mergeParentBaseWithShift(
        parentRows: List<KeyRow>,
        shiftRows: List<List<RawKeySpec>>,
        errors: MutableList<String>,
    ): List<KeyRow>? {
        if (parentRows.size != shiftRows.size) {
            errors += "Inherited base row count mismatch: parent has ${parentRows.size}, shift has ${shiftRows.size}"
            return null
        }
        val rows = mutableListOf<KeyRow>()
        for (r in parentRows.indices) {
            val pRow = parentRows[r].keys
            val sRow = shiftRows[r]
            if (pRow.size != sRow.size) {
                errors += "Row $r key count mismatch with parent base layer"
                return null
            }
            val keys = pRow.indices.map { c ->
                val p = pRow[c]
                val s = sRow[c]
                val newAction = when (val pa = p.action) {
                    is KeyAction.Character -> {
                        val shiftedVal = s.output ?: pa.shifted
                        KeyAction.Character(normal = pa.normal, shifted = shiftedVal)
                    }
                    else -> pa
                }
                p.copy(action = newAction)
            }
            rows += KeyRow(keys)
        }
        return rows
    }

    private fun convertSymbolsLayer(
        symbolsRows: List<List<RawKeySpec>>,
        errors: MutableList<String>,
    ): List<KeyRow>? {
        val rows = mutableListOf<KeyRow>()
        for ((r, row) in symbolsRows.withIndex()) {
            val keys = row.mapIndexed { c, k ->
                toKeySpec(k, k.shiftedOutput ?: k.output, "layers.symbols[$r][$c]", errors) ?: return null
            }
            rows += KeyRow(keys)
        }
        return rows
    }

    private fun toKeySpec(
        raw: RawKeySpec,
        shiftedOutput: String?,
        path: String,
        errors: MutableList<String>,
    ): KeySpec? {
        val action: KeyAction = when (raw.kind) {
            "char" -> {
                val normal = raw.output
                val shifted = shiftedOutput ?: normal
                if (normal.isNullOrEmpty() || shifted.isNullOrEmpty()) {
                    errors += "$path char key missing normal/shifted output"
                    return null
                }
                KeyAction.Character(normal = normal, shifted = shifted)
            }
            "shift" -> KeyAction.Shift
            "backspace" -> KeyAction.Backspace
            "enter" -> KeyAction.Enter
            "space" -> KeyAction.Space
            "switch_layout" -> KeyAction.SwitchLayout
            "toggle_symbols" -> KeyAction.ToggleSymbols
            else -> {
                errors += "$path unsupported kind '${raw.kind}'"
                return null
            }
        }
        return KeySpec(
            id = raw.id,
            action = action,
            splitSide = raw.splitSide,
            weight = raw.weight,
        )
    }

    private fun parseHardwareOverride(
        elem: JsonElement?,
        errors: MutableList<String>,
    ): Map<String, LayoutHardwareOverride> {
        if (elem == null || elem is JsonNull) return emptyMap()
        val obj = elem as? JsonObject
        if (obj == null) {
            errors += "Field 'hardwareOverride' must be an object"
            return emptyMap()
        }
        val result = linkedMapOf<String, LayoutHardwareOverride>()
        for ((rawKeyName, entryElem) in obj) {
            val normalizedKey = rawKeyName.trim().uppercase()
                .removePrefix("KEYCODE_")
                .removePrefix("KEY_")
            if (normalizedKey.isEmpty()) {
                errors += "hardwareOverride contains blank key name"
                continue
            }
            if (normalizedKey in forbiddenHardwareOverrideKeys) {
                errors += "hardwareOverride cannot override system modifier '$normalizedKey'"
                continue
            }
            if (normalizedKey in result) {
                errors += "hardwareOverride contains duplicate key '$normalizedKey'"
                continue
            }
            val entryObj = entryElem as? JsonObject
            if (entryObj == null) {
                errors += "hardwareOverride['$rawKeyName'] must be an object"
                continue
            }
            for (k in entryObj.keys) {
                if (k !in allowedHardwareOverrideFields) {
                    errors += "hardwareOverride['$rawKeyName'] contains unknown field '$k'"
                }
            }
            val normalPrim = entryObj["normal"] as? JsonPrimitive
            val shiftedPrim = entryObj["shifted"] as? JsonPrimitive
            if (normalPrim == null || !normalPrim.isString || normalPrim.content.isEmpty()) {
                errors += "hardwareOverride['$rawKeyName'].normal must be a non-empty string"
                continue
            }
            if (shiftedPrim == null || !shiftedPrim.isString || shiftedPrim.content.isEmpty()) {
                errors += "hardwareOverride['$rawKeyName'].shifted must be a non-empty string"
                continue
            }
            if (containsEmojiOrSurrogate(normalPrim.content) || containsEmojiOrSurrogate(shiftedPrim.content)) {
                errors += "hardwareOverride['$rawKeyName'] contains surrogate/emoji character forbidden in MVP-0"
                continue
            }
            val scanCode: Int? = if (entryObj.containsKey("scanCode") && entryObj["scanCode"] !is JsonNull) {
                val scPrim = entryObj["scanCode"] as? JsonPrimitive
                val scVal = if (scPrim != null && !scPrim.isString) scPrim.intOrNull else null
                if (scVal == null || scVal <= 0) {
                    errors += "hardwareOverride['$rawKeyName'].scanCode must be a positive integer"
                    continue
                }
                if (scVal in forbiddenHardwareOverrideScanCodes) {
                    errors += "hardwareOverride['$rawKeyName'].scanCode $scVal is a reserved system modifier scanCode"
                    continue
                }
                scVal
            } else {
                null
            }
            val capsAffected: Boolean = if (entryObj.containsKey("capsLockAffected")) {
                val capsPrim = entryObj["capsLockAffected"] as? JsonPrimitive
                val capsVal = if (capsPrim != null && !capsPrim.isString) capsPrim.booleanOrNull else null
                if (capsVal == null) {
                    errors += "hardwareOverride['$rawKeyName'].capsLockAffected must be a boolean"
                    continue
                }
                capsVal
            } else {
                true
            }
            result[normalizedKey] = LayoutHardwareOverride(
                keyCode = normalizedKey,
                scanCode = scanCode,
                normal = normalPrim.content,
                shifted = shiftedPrim.content,
                capsLockAffected = capsAffected,
            )
        }
        return result
    }

    private fun validateNoDuplicateScanCodes(
        overrides: Map<String, LayoutHardwareOverride>,
        errors: MutableList<String>,
    ) {
        val scanCodeToKey = mutableMapOf<Int, String>()
        overrides.forEach { (key, entry) ->
            val sc = entry.scanCode ?: return@forEach
            val existing = scanCodeToKey.putIfAbsent(sc, key)
            if (existing != null && existing != key) {
                errors += "hardwareOverride scanCode $sc is duplicated between '$existing' and '$key'"
            }
        }
    }

    private fun containsEmojiOrSurrogate(text: String): Boolean =
        text.any { Character.isSurrogate(it) }

    private fun fallbackResult(fallback: KeyboardLayout, error: String): LayoutLoadResult =
        LayoutLoadResult(layout = fallback, usedFallback = true, errors = listOf(error))
}
