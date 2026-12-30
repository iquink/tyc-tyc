package dev.tyctyc.hardware

import dev.tyctyc.layouts.LayoutId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class ProfileLoadResult(
    val profile: HardwareProfile,
    val usedFallback: Boolean,
    val errors: List<String> = emptyList(),
)

/**
 * Parses and strictly validates JSON hardware profiles.
 * Guarantee: malformed or invalid JSON NEVER throws out to the IME;
 * any error safely falls back to [HardwareProfile.DEFAULT] with diagnostics.
 */
object HardwareProfileLoader {

    private val prettyJson = Json { prettyPrint = true }

    private val allowedTopLevelKeys = setOf(
        "name",
        "enabledLayouts",
        "switchBindings",
        "keyOverrides",
        "immediateAltGrTilde",
    )

    private val allowedBindingKeys = setOf(
        "keyCode",
        "ctrl",
        "alt",
        "altGr",
        "shift",
        "meta",
        "targetLayout",
    )

    private val allowedOverrideKeys = setOf(
        "normal",
        "shifted",
        "capsLockAffected",
    )

    fun parseAndValidate(rawJson: String?): ProfileLoadResult {
        if (rawJson.isNullOrBlank()) {
            return fallback("JSON profile is empty or blank")
        }

        val rootElement: JsonElement = try {
            Json.parseToJsonElement(rawJson)
        } catch (ex: Exception) {
            return fallback("Malformed JSON: ${ex.message ?: ex::class.simpleName}")
        }

        val root = rootElement as? JsonObject
            ?: return fallback("Root JSON element must be an object")

        val errors = mutableListOf<String>()

        for (key in root.keys) {
            if (key !in allowedTopLevelKeys) {
                errors += "Unknown top-level field '$key'"
            }
        }

        val name = parseName(root["name"], errors)
        val enabledLayouts = parseEnabledLayouts(root["enabledLayouts"], errors)
        val switchBindings = parseSwitchBindings(root["switchBindings"], enabledLayouts, errors)
        val keyOverrides = parseKeyOverrides(root["keyOverrides"], errors)
        val immediateAltGrTilde = parseOptionalBoolean(root["immediateAltGrTilde"], "immediateAltGrTilde", errors)

        if (errors.isNotEmpty()) {
            return ProfileLoadResult(
                profile = HardwareProfile.DEFAULT,
                usedFallback = true,
                errors = errors,
            )
        }

        return try {
            ProfileLoadResult(
                profile = HardwareProfile(
                    name = name,
                    enabledLayouts = enabledLayouts,
                    switchBindings = switchBindings,
                    keyOverrides = keyOverrides,
                    immediateAltGrTilde = immediateAltGrTilde,
                ),
                usedFallback = false,
                errors = emptyList(),
            )
        } catch (ex: Exception) {
            fallback("Profile invariant failed: ${ex.message ?: ex::class.simpleName}")
        }
    }

    fun toJson(profile: HardwareProfile): String {
        val obj = buildJsonObject {
            put("name", profile.name)
            put(
                "enabledLayouts",
                buildJsonArray {
                    profile.enabledLayouts.forEach { add(JsonPrimitive(it.code)) }
                }
            )
            put(
                "switchBindings",
                buildJsonArray {
                    profile.switchBindings.forEach { b ->
                        add(
                            buildJsonObject {
                                put("keyCode", b.keyCode.name)
                                if (b.ctrl) put("ctrl", true)
                                if (b.alt) put("alt", true)
                                if (b.altGr) put("altGr", true)
                                if (b.shift) put("shift", true)
                                if (b.meta) put("meta", true)
                                if (b.targetLayout != null) put("targetLayout", b.targetLayout.code)
                            }
                        )
                    }
                }
            )
            if (profile.immediateAltGrTilde) {
                put("immediateAltGrTilde", true)
            }
            if (profile.keyOverrides.isNotEmpty()) {
                put(
                    "keyOverrides",
                    buildJsonObject {
                        profile.keyOverrides.forEach { (layoutId, mapping) ->
                            put(
                                layoutId.code,
                                buildJsonObject {
                                    mapping.forEach { (keyCode, out) ->
                                        put(
                                            keyCode.name,
                                            buildJsonObject {
                                                put("normal", out.normal)
                                                put("shifted", out.shifted)
                                                put("capsLockAffected", out.capsLockAffected)
                                            }
                                        )
                                    }
                                }
                            )
                        }
                    }
                )
            }
        }
        return prettyJson.encodeToString(JsonObject.serializer(), obj)
    }

    private fun parseName(element: JsonElement?, errors: MutableList<String>): String {
        if (element == null) return "custom"
        val prim = element as? JsonPrimitive
        if (prim == null || !prim.isString || prim.content.isBlank()) {
            errors += "Field 'name' must be a non-blank string"
            return "invalid"
        }
        return prim.content.trim()
    }

    private fun parseEnabledLayouts(
        element: JsonElement?,
        errors: MutableList<String>,
    ): List<LayoutId> {
        if (element == null) return HardwareProfile.DEFAULT.enabledLayouts
        val arr = element as? JsonArray
        if (arr == null || arr.isEmpty()) {
            errors += "Field 'enabledLayouts' must be a non-empty array"
            return HardwareProfile.DEFAULT.enabledLayouts
        }
        val parsed = mutableListOf<LayoutId>()
        for ((index, item) in arr.withIndex()) {
            val prim = item as? JsonPrimitive
            if (prim == null || !prim.isString) {
                errors += "enabledLayouts[$index] must be a string"
                continue
            }
            val layoutId = LayoutId.fromCode(prim.content)
            if (layoutId == null) {
                errors += "enabledLayouts[$index] has unknown layout '${prim.content}'"
                continue
            }
            if (layoutId in parsed) {
                errors += "enabledLayouts[$index] duplicates layout '${layoutId.code}'"
                continue
            }
            parsed += layoutId
        }
        return if (parsed.isEmpty()) HardwareProfile.DEFAULT.enabledLayouts else parsed
    }

    private fun parseSwitchBindings(
        element: JsonElement?,
        enabledLayouts: List<LayoutId>,
        errors: MutableList<String>,
    ): List<LayoutSwitchBinding> {
        if (element == null) return HardwareProfile.DEFAULT.switchBindings
        val arr = element as? JsonArray
        if (arr == null) {
            errors += "Field 'switchBindings' must be an array"
            return emptyList()
        }
        val bindings = mutableListOf<LayoutSwitchBinding>()
        for ((index, item) in arr.withIndex()) {
            val obj = item as? JsonObject
            if (obj == null) {
                errors += "switchBindings[$index] must be an object"
                continue
            }
            for (k in obj.keys) {
                if (k !in allowedBindingKeys) {
                    errors += "switchBindings[$index] has unknown field '$k'"
                }
            }
            val keyCodePrim = obj["keyCode"] as? JsonPrimitive
            if (keyCodePrim == null || !keyCodePrim.isString) {
                errors += "switchBindings[$index].keyCode must be a string"
                continue
            }
            val keyCode = HardwareKeyCode.fromName(keyCodePrim.content)
            if (keyCode == null || keyCode == HardwareKeyCode.UNKNOWN) {
                errors += "switchBindings[$index].keyCode '${keyCodePrim.content}' is unknown"
                continue
            }

            val ctrl = parseOptionalBoolean(obj["ctrl"], "switchBindings[$index].ctrl", errors)
            val alt = parseOptionalBoolean(obj["alt"], "switchBindings[$index].alt", errors)
            val altGr = parseOptionalBoolean(obj["altGr"], "switchBindings[$index].altGr", errors)
            val shift = parseOptionalBoolean(obj["shift"], "switchBindings[$index].shift", errors)
            val meta = parseOptionalBoolean(obj["meta"], "switchBindings[$index].meta", errors)

            val targetLayout = parseOptionalLayout(
                obj["targetLayout"],
                "switchBindings[$index].targetLayout",
                enabledLayouts,
                errors,
            )

            bindings += LayoutSwitchBinding(
                keyCode = keyCode,
                ctrl = ctrl,
                alt = alt,
                altGr = altGr,
                shift = shift,
                meta = meta,
                targetLayout = targetLayout,
            )
        }
        return bindings
    }

    private fun parseKeyOverrides(
        element: JsonElement?,
        errors: MutableList<String>,
    ): Map<LayoutId, Map<HardwareKeyCode, HardwareKeyOutput>> {
        if (element == null || element is JsonNull) return emptyMap()
        val rootObj = element as? JsonObject
        if (rootObj == null) {
            errors += "Field 'keyOverrides' must be an object"
            return emptyMap()
        }
        val result = mutableMapOf<LayoutId, Map<HardwareKeyCode, HardwareKeyOutput>>()
        for ((layoutCode, mappingElem) in rootObj) {
            val layoutId = LayoutId.fromCode(layoutCode)
            if (layoutId == null) {
                errors += "keyOverrides contains unknown layout '$layoutCode'"
                continue
            }
            val mappingObj = mappingElem as? JsonObject
            if (mappingObj == null) {
                errors += "keyOverrides['$layoutCode'] must be an object"
                continue
            }
            val keyMap = mutableMapOf<HardwareKeyCode, HardwareKeyOutput>()
            for ((rawKey, outElem) in mappingObj) {
                val keyCode = HardwareKeyCode.fromName(rawKey)
                if (keyCode == null || keyCode == HardwareKeyCode.UNKNOWN) {
                    errors += "keyOverrides['$layoutCode'] contains unknown keyCode '$rawKey'"
                    continue
                }
                val outObj = outElem as? JsonObject
                if (outObj == null) {
                    errors += "keyOverrides['$layoutCode']['$rawKey'] must be an object"
                    continue
                }
                for (k in outObj.keys) {
                    if (k !in allowedOverrideKeys) {
                        errors += "keyOverrides['$layoutCode']['$rawKey'] has unknown field '$k'"
                    }
                }
                val normalPrim = outObj["normal"] as? JsonPrimitive
                val shiftedPrim = outObj["shifted"] as? JsonPrimitive
                if (normalPrim == null || !normalPrim.isString || normalPrim.content.isEmpty()) {
                    errors += "keyOverrides['$layoutCode']['$rawKey'].normal must be a non-empty string"
                    continue
                }
                if (shiftedPrim == null || !shiftedPrim.isString || shiftedPrim.content.isEmpty()) {
                    errors += "keyOverrides['$layoutCode']['$rawKey'].shifted must be a non-empty string"
                    continue
                }
                val capsAffected = if (outObj.containsKey("capsLockAffected")) {
                    parseOptionalBoolean(
                        outObj["capsLockAffected"],
                        "keyOverrides['$layoutCode']['$rawKey'].capsLockAffected",
                        errors,
                    )
                } else {
                    keyCode.isAlphabetic
                }
                keyMap[keyCode] = HardwareKeyOutput(
                    normal = normalPrim.content,
                    shifted = shiftedPrim.content,
                    capsLockAffected = capsAffected,
                )
            }
            result[layoutId] = keyMap
        }
        return result
    }

    private fun parseOptionalBoolean(
        element: JsonElement?,
        path: String,
        errors: MutableList<String>,
    ): Boolean {
        if (element == null) return false
        val prim = element as? JsonPrimitive
        val boolVal = if (prim != null && !prim.isString) prim.booleanOrNull else null
        if (boolVal == null) {
            errors += "$path must be a boolean"
            return false
        }
        return boolVal
    }

    private fun parseOptionalLayout(
        element: JsonElement?,
        path: String,
        enabledLayouts: List<LayoutId>,
        errors: MutableList<String>,
    ): LayoutId? {
        if (element == null || element is JsonNull) return null
        val prim = element as? JsonPrimitive
        if (prim == null || !prim.isString) {
            errors += "$path must be a string or null"
            return null
        }
        val layoutId = LayoutId.fromCode(prim.content)
        if (layoutId == null) {
            errors += "$path references unknown layout '${prim.content}'"
            return null
        }
        if (layoutId !in enabledLayouts) {
            errors += "$path references layout '${layoutId.code}' which is not in enabledLayouts"
            return null
        }
        return layoutId
    }

    private fun fallback(error: String): ProfileLoadResult = ProfileLoadResult(
        profile = HardwareProfile.DEFAULT,
        usedFallback = true,
        errors = listOf(error),
    )
}
