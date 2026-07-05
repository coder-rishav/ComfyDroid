package com.example.data.model

import org.json.JSONArray
import org.json.JSONObject

// --- Template Schema Definitions (Parsed from /object_info) ---

data class NodeDefinition(
    val className: String,
    val displayName: String,
    val category: String,
    val description: String,
    val inputsRequired: Map<String, InputDefinition>,
    val inputsOptional: Map<String, InputDefinition>,
    val outputs: List<OutputDefinition>,
    val isOutputNode: Boolean
)

data class InputDefinition(
    val name: String,
    val type: String, // "INT", "FLOAT", "STRING", "BOOLEAN", custom socket type, etc.
    val isCombo: Boolean,
    val comboOptions: List<String> = emptyList(),
    val config: InputConfig = InputConfig()
)

data class InputConfig(
    val defaultVal: Any? = null,
    val min: Double? = null,
    val max: Double? = null,
    val step: Double? = null,
    val round: Double? = null,
    val multiline: Boolean = false,
    val dynamicPrompts: Boolean = false,
    val labelOn: String? = null,
    val labelOff: String? = null,
    val comboOptions: List<String> = emptyList()
)

data class OutputDefinition(
    val name: String,
    val type: String,
    val isList: Boolean
)

// --- Runtime Node Graph States ---

enum class NodeExecutionState {
    IDLE,
    QUEUED,
    RUNNING,
    DONE,
    ERROR,
    CACHED
}

data class NodeState(
    val id: String,
    val className: String,
    val displayName: String,
    val category: String,
    val posX: Float,
    val posY: Float,
    val collapsed: Boolean = false,
    val bypassed: Boolean = false,
    val isOutputNode: Boolean = false,
    val widgets: List<WidgetState> = emptyList(),
    val inputs: List<InputSocketState> = emptyList(),
    val outputs: List<OutputSocketState> = emptyList(),
    val executionState: NodeExecutionState = NodeExecutionState.IDLE,
    val progress: Float = 0f,
    val errorMessage: String? = null
)

data class WidgetState(
    val name: String,
    val type: String,
    val value: String, // Stringified value for unified handling
    val config: InputConfig = InputConfig(),
    val isConvertedToInput: Boolean = false
)

data class InputSocketState(
    val name: String,
    val type: String,
    val isOptional: Boolean,
    val connectedNodeId: String? = null,
    val connectedOutputIndex: Int? = null
)

data class OutputSocketState(
    val name: String,
    val type: String,
    val index: Int,
    val isList: Boolean
)

// --- Helper Parser from /object_info JSON ---

object ComfySchemaParser {
    fun parseObjectInfo(jsonString: String): List<NodeDefinition> {
        val result = mutableListOf<NodeDefinition>()
        try {
            val root = JSONObject(jsonString)
            val keys = root.keys()
            while (keys.hasNext()) {
                val className = keys.next()
                val nodeJson = root.getJSONObject(className)

                val displayName = nodeJson.optString("display_name", className)
                val category = nodeJson.optString("category", "unassigned")
                val description = nodeJson.optString("description", "")
                val isOutputNode = nodeJson.optBoolean("output_node", false)

                val inputJson = nodeJson.optJSONObject("input")
                val requiredInputs = mutableMapOf<String, InputDefinition>()
                val optionalInputs = mutableMapOf<String, InputDefinition>()

                if (inputJson != null) {
                    val reqJson = inputJson.optJSONObject("required")
                    if (reqJson != null) {
                        val reqKeys = reqJson.keys()
                        while (reqKeys.hasNext()) {
                            val paramName = reqKeys.next()
                            val paramArray = reqJson.getJSONArray(paramName)
                            val inputDef = parseInputDef(paramName, paramArray)
                            requiredInputs[paramName] = inputDef
                        }
                    }

                    val optJson = inputJson.optJSONObject("optional")
                    if (optJson != null) {
                        val optKeys = optJson.keys()
                        while (optKeys.hasNext()) {
                            val paramName = optKeys.next()
                            val paramArray = optJson.getJSONArray(paramName)
                            val inputDef = parseInputDef(paramName, paramArray)
                            optionalInputs[paramName] = inputDef
                        }
                    }
                }

                // Parse outputs
                val outputsList = mutableListOf<OutputDefinition>()
                val outputTypes = nodeJson.optJSONArray("output")
                val outputNames = nodeJson.optJSONArray("output_name")
                val outputIsList = nodeJson.optJSONArray("output_is_list")

                if (outputTypes != null) {
                    for (i in 0 until outputTypes.length()) {
                        val outType = outputTypes.optString(i, "UNKNOWN")
                        val outName = outputNames?.optString(i, outType) ?: outType
                        val isList = outputIsList?.optBoolean(i, false) ?: false
                        outputsList.add(OutputDefinition(outName, outType, isList))
                    }
                }

                result.add(
                    NodeDefinition(
                        className = className,
                        displayName = displayName,
                        category = category,
                        description = description,
                        inputsRequired = requiredInputs,
                        inputsOptional = optionalInputs,
                        outputs = outputsList,
                        isOutputNode = isOutputNode
                    )
                )
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return result
    }

    private fun parseInputDef(paramName: String, array: JSONArray): InputDefinition {
        // Element 0: Either String (like "INT", "FLOAT") or JSONArray (combo dropdown options)
        val firstVal = array.get(0)
        val isCombo = firstVal is JSONArray
        val comboOptions = mutableListOf<String>()
        var type = ""

        if (isCombo) {
            type = "COMBO"
            val comboArr = firstVal as JSONArray
            for (i in 0 until comboArr.length()) {
                comboOptions.add(comboArr.get(i).toString())
            }
        } else {
            type = firstVal.toString()
        }

        // Element 1: Config Dict (optional)
        var config = InputConfig(comboOptions = comboOptions)
        if (array.length() > 1) {
            val configObj = array.optJSONObject(1)
            if (configObj != null) {
                val defaultVal = configObj.opt("default")
                val min = if (configObj.has("min")) configObj.optDouble("min") else null
                val max = if (configObj.has("max")) configObj.optDouble("max") else null
                val step = if (configObj.has("step")) configObj.optDouble("step") else null
                val round = if (configObj.has("round")) configObj.optDouble("round") else null
                val multiline = configObj.optBoolean("multiline", false)
                val dynamicPrompts = configObj.optBoolean("dynamicPrompts", false)
                val labelOn = if (configObj.has("label_on")) configObj.optString("label_on") else null
                val labelOff = if (configObj.has("label_off")) configObj.optString("label_off") else null

                config = InputConfig(
                    defaultVal = defaultVal ?: comboOptions.firstOrNull(),
                    min = min,
                    max = max,
                    step = step,
                    round = round,
                    multiline = multiline,
                    dynamicPrompts = dynamicPrompts,
                    labelOn = labelOn,
                    labelOff = labelOff,
                    comboOptions = comboOptions
                )
            }
        } else if (isCombo) {
            config = InputConfig(
                defaultVal = comboOptions.firstOrNull(),
                comboOptions = comboOptions
            )
        }

        return InputDefinition(
            name = paramName,
            type = type,
            isCombo = isCombo,
            comboOptions = comboOptions,
            config = config
        )
    }
}

typealias JsonElement = Any

sealed class WidgetType {
    data class IntSlider(val default: Long, val min: Long, val max: Long, val step: Long, val isSeed: Boolean) : WidgetType()
    data class FloatSlider(val default: Double, val min: Double, val max: Double, val step: Double) : WidgetType()
    data class ComboDropdown(val options: List<String>, val default: String) : WidgetType()
    data class TextInput(val default: String, val multiline: Boolean) : WidgetType()
    data class BooleanToggle(val default: Boolean) : WidgetType()
    object ConnectionSocket : WidgetType()
    data class FallbackRaw(val rawJson: String) : WidgetType()
}

object WidgetParser {
    fun resolveWidgetType(inputName: String, typeInfo: JsonElement): WidgetType {
        try {
            if (typeInfo is String) {
                return WidgetType.ConnectionSocket
            }
            if (typeInfo is org.json.JSONArray) {
                if (typeInfo.length() == 0) {
                    return WidgetType.ConnectionSocket
                }
                val first = typeInfo.get(0)
                
                // Rule 3: Literal array of strings nested or as options
                if (first is org.json.JSONArray) {
                    val options = mutableListOf<String>()
                    for (i in 0 until first.length()) {
                        options.add(first.get(i).toString())
                    }
                    val configObj = if (typeInfo.length() > 1) typeInfo.optJSONObject(1) else null
                    val defaultVal = configObj?.optString("default") ?: options.firstOrNull() ?: ""
                    return WidgetType.ComboDropdown(options, defaultVal)
                }
                
                val typeStr = first.toString().uppercase()
                val configObj = if (typeInfo.length() > 1) typeInfo.optJSONObject(1) else null
                
                // Rule 6: Connection socket if not matching rules 1-5 with no config dict
                if (configObj == null && typeStr != "INT" && typeStr != "FLOAT" && typeStr != "STRING" && typeStr != "BOOLEAN" && typeStr != "COMBO") {
                    return WidgetType.ConnectionSocket
                }
                
                when (typeStr) {
                    "INT" -> {
                        val defaultVal = configObj?.optLong("default") ?: 0L
                        val min = configObj?.optLong("min") ?: 0L
                        val max = configObj?.optLong("max") ?: 100L
                        val step = configObj?.optLong("step") ?: 1L
                        val isSeed = inputName.contains("seed", ignoreCase = true)
                        return WidgetType.IntSlider(defaultVal, min, max, step, isSeed)
                    }
                    "FLOAT" -> {
                        val defaultVal = configObj?.optDouble("default") ?: 0.0
                        val min = configObj?.optDouble("min") ?: 0.0
                        val max = configObj?.optDouble("max") ?: 1.0
                        val step = configObj?.optDouble("step") ?: 0.01
                        return WidgetType.FloatSlider(defaultVal, min, max, step)
                    }
                    "STRING" -> {
                        val defaultVal = configObj?.optString("default") ?: ""
                        val multiline = configObj?.optBoolean("multiline", false) ?: false
                        return WidgetType.TextInput(defaultVal, multiline)
                    }
                    "BOOLEAN" -> {
                        val defaultVal = configObj?.optBoolean("default", false) ?: false
                        return WidgetType.BooleanToggle(defaultVal)
                    }
                    "COMBO" -> {
                        val options = mutableListOf<String>()
                        val comboArr = configObj?.optJSONArray("values") ?: configObj?.optJSONArray("comboOptions")
                        if (comboArr != null) {
                            for (i in 0 until comboArr.length()) {
                                options.add(comboArr.get(i).toString())
                            }
                        } else {
                            // Fallback using comboOptions inside Config if populated
                            if (configObj != null && configObj.has("comboOptions")) {
                                val opts = configObj.optJSONArray("comboOptions")
                                if (opts != null) {
                                    for (i in 0 until opts.length()) {
                                        options.add(opts.get(i).toString())
                                    }
                                }
                            }
                        }
                        val defaultVal = configObj?.optString("default") ?: options.firstOrNull() ?: ""
                        return WidgetType.ComboDropdown(options, defaultVal)
                    }
                    else -> {
                        if (configObj == null) {
                            return WidgetType.ConnectionSocket
                        }
                    }
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("WidgetParser", "Error parsing widget schema: ${e.message}", e)
        }
        
        android.util.Log.w("WidgetParser", "Input shape didn't match rules 1-6. Raw input: $typeInfo")
        return WidgetType.FallbackRaw(typeInfo.toString())
    }
}
