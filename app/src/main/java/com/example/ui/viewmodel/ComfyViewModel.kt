package com.example.ui.viewmodel

import android.app.Application
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.api.ComfyEvent
import com.example.data.api.ComfyHttpClient
import com.example.data.api.ComfyWebSocketClient
import com.example.data.database.AppDatabase
import com.example.data.database.SavedWorkflow
import com.example.data.database.ServerProfile
import com.example.data.model.*
import com.example.data.repository.ComfyRepository
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class CategoryNode(
    val name: String,
    val childCategories: MutableMap<String, CategoryNode> = mutableMapOf(),
    val nodeDefinitions: MutableList<NodeDefinition> = mutableListOf()
)

data class ConnectionPath(
    val fromNodeId: String,
    val fromOutputIndex: Int,
    val toNodeId: String,
    val toInputName: String,
    val type: String
)

class ComfyViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AppDatabase.getDatabase(application)
    private val httpClient = ComfyHttpClient()
    private val wsClient = ComfyWebSocketClient()
    val repository = ComfyRepository(database, httpClient, wsClient)

    val clientId: String = UUID.randomUUID().toString()

    // --- Active Server & Profiles State ---
    val allProfiles: StateFlow<List<ServerProfile>> = repository.allProfiles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeProfile: StateFlow<ServerProfile?> = repository.activeProfile

    private val _isServerConnected = MutableStateFlow(false)
    val isServerConnected: StateFlow<Boolean> = _isServerConnected.asStateFlow()

    // --- Saved Workflows ---
    val allWorkflows: StateFlow<List<SavedWorkflow>> = repository.allWorkflows
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // --- Node Schemas / Category Tree ---
    private val _nodeDefinitions = MutableStateFlow<List<NodeDefinition>>(emptyList())
    val nodeDefinitions: StateFlow<List<NodeDefinition>> = _nodeDefinitions.asStateFlow()

    private val _categoryTreeRoot = MutableStateFlow<CategoryNode>(CategoryNode("Root"))
    val categoryTreeRoot: StateFlow<CategoryNode> = _categoryTreeRoot.asStateFlow()

    private val _isLoadingSchema = MutableStateFlow(false)
    val isLoadingSchema: StateFlow<Boolean> = _isLoadingSchema.asStateFlow()

    private val _schemaLoadError = MutableStateFlow<String?>(null)
    val schemaLoadError: StateFlow<String?> = _schemaLoadError.asStateFlow()

    private val _recentlyUsedNodes = MutableStateFlow<List<String>>(emptyList())
    val recentlyUsedNodes: StateFlow<List<String>> = _recentlyUsedNodes.asStateFlow()

    // --- Graph Canvas State ---
    private val _nodes = MutableStateFlow<Map<String, NodeState>>(emptyMap())
    val nodes: StateFlow<Map<String, NodeState>> = _nodes.asStateFlow()

    private val _scale = MutableStateFlow(1.0f)
    val scale: StateFlow<Float> = _scale.asStateFlow()

    private val _panOffset = MutableStateFlow(Offset.Zero)
    val panOffset: StateFlow<Offset> = _panOffset.asStateFlow()

    private val _selectedNodeIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedNodeIds: StateFlow<Set<String>> = _selectedNodeIds.asStateFlow()

    // Drag-wire active preview
    private val _draggingWireStart = MutableStateFlow<Pair<String, Int>?>(null) // nodeId, outputIndex
    val draggingWireStart: StateFlow<Pair<String, Int>?> = _draggingWireStart.asStateFlow()

    private val _draggingWirePosition = MutableStateFlow<Offset?>(null)
    val draggingWirePosition: StateFlow<Offset?> = _draggingWirePosition.asStateFlow()

    // --- Undo/Redo Stacks ---
    private val undoStack = mutableListOf<Map<String, NodeState>>()
    private val redoStack = mutableListOf<Map<String, NodeState>>()

    // --- Execution Tracking State ---
    private val _activePromptId = MutableStateFlow<String?>(null)
    val activePromptId: StateFlow<String?> = _activePromptId.asStateFlow()

    private val _queueRemaining = MutableStateFlow(0)
    val queueRemaining: StateFlow<Int> = _queueRemaining.asStateFlow()

    private val _isExecuting = MutableStateFlow(false)
    val isExecuting: StateFlow<Boolean> = _isExecuting.asStateFlow()

    private val _executionErrorDetails = MutableStateFlow<Pair<String, String>?>(null) // nodeId, errorTrace
    val executionErrorDetails: StateFlow<Pair<String, String>?> = _executionErrorDetails.asStateFlow()

    private val _managerInstalledNodes = MutableStateFlow<List<JSONObject>>(emptyList())
    val managerInstalledNodes: StateFlow<List<JSONObject>> = _managerInstalledNodes.asStateFlow()

    private val _managerCapability = MutableStateFlow(false)
    val managerCapability: StateFlow<Boolean> = _managerCapability.asStateFlow()

    // Server Stats
    private val _serverStats = MutableStateFlow<String?>(null)
    val serverStats: StateFlow<String?> = _serverStats.asStateFlow()

    // Image/Video Outputs Map (nodeId -> List of URLs)
    private val _generatedOutputs = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val generatedOutputs: StateFlow<Map<String, List<String>>> = _generatedOutputs.asStateFlow()

    init {
        viewModelScope.launch {
            repository.loadDefaultProfile()
            activeProfile.collect { profile ->
                if (profile != null) {
                    _nodeDefinitions.value = emptyList()
                    loadSchemaAndCache(profile.id)
                    repository.connectWebSocket(clientId)
                    probeManager()
                    fetchServerStats()
                    checkServerHealth(profile)
                } else {
                    repository.disconnectWebSocket()
                    _isServerConnected.value = false
                }
            }
        }

        // Listen to WebSocket events
        viewModelScope.launch {
            repository.wsEvents.collect { event ->
                handleWebSocketEvent(event)
            }
        }
    }

    private fun handleWebSocketEvent(event: ComfyEvent) {
        when (event) {
            is ComfyEvent.ConnectionState -> {
                Log.d("ComfyViewModel", "WS Connection State: ${event.isConnected}, ${event.message}")
            }
            is ComfyEvent.Status -> {
                _queueRemaining.value = event.queueRemaining
                if (event.queueRemaining == 0 && !_isExecuting.value) {
                    // done
                }
            }
            is ComfyEvent.ExecutionStart -> {
                _activePromptId.value = event.promptId
                _isExecuting.value = true
                _executionErrorDetails.value = null
                // Reset states
                updateAllNodesExecutionState(NodeExecutionState.QUEUED)
            }
            is ComfyEvent.Executing -> {
                val nodeId = event.nodeId
                _isExecuting.value = nodeId != null
                if (nodeId == null) {
                    _activePromptId.value = null
                    updateAllNodesExecutionState(NodeExecutionState.DONE)
                    fetchExecutionHistory(event.promptId)
                } else {
                    updateNodeExecutionState(nodeId, NodeExecutionState.RUNNING)
                    autoPanToNode(nodeId)
                }
            }
            is ComfyEvent.Progress -> {
                val progress = event.value.toFloat() / event.max.toFloat()
                _nodes.value = _nodes.value.mapValues { (id, node) ->
                    if (id == event.nodeId) {
                        node.copy(progress = progress, executionState = NodeExecutionState.RUNNING)
                    } else {
                        node
                    }
                }
            }
            is ComfyEvent.Executed -> {
                updateNodeExecutionState(event.nodeId, NodeExecutionState.DONE)
                // Parse outputs (images, videos)
                try {
                    val outObj = JSONObject(event.outputJson)
                    val imagesArr = outObj.optJSONArray("images")
                    val fileUrls = mutableListOf<String>()
                    if (imagesArr != null) {
                        for (i in 0 until imagesArr.length()) {
                            val imgObj = imagesArr.getJSONObject(i)
                            val filename = imgObj.getString("filename")
                            val subfolder = imgObj.optString("subfolder", "")
                            val type = imgObj.optString("type", "output")
                            val url = repository.buildViewUrl(filename, subfolder, type)
                            fileUrls.add(url)
                        }
                    }
                    if (fileUrls.isNotEmpty()) {
                        _generatedOutputs.value = _generatedOutputs.value.toMutableMap().apply {
                            put(event.nodeId, fileUrls)
                        }
                    }
                } catch (e: Exception) {
                    Log.e("ComfyViewModel", "Error parsing output: ${e.message}")
                }
            }
            is ComfyEvent.ExecutionCached -> {
                event.nodes.forEach { nodeId ->
                    updateNodeExecutionState(nodeId, NodeExecutionState.CACHED)
                }
            }
            is ComfyEvent.ExecutionError -> {
                _isExecuting.value = false
                _activePromptId.value = null
                _executionErrorDetails.value = Pair(event.nodeId, "${event.type}: ${event.message}\n\n${event.traceback}")
                updateNodeExecutionState(event.nodeId, NodeExecutionState.ERROR, event.message)
            }
            is ComfyEvent.ExecutionInterrupted -> {
                _isExecuting.value = false
                _activePromptId.value = null
                updateAllNodesExecutionState(NodeExecutionState.IDLE)
            }
        }
    }

    private fun updateAllNodesExecutionState(state: NodeExecutionState) {
        _nodes.value = _nodes.value.mapValues { (_, node) ->
            node.copy(executionState = state, progress = 0f, errorMessage = null)
        }
    }

    private fun updateNodeExecutionState(nodeId: String, state: NodeExecutionState, error: String? = null) {
        _nodes.value = _nodes.value.mapValues { (id, node) ->
            if (id == nodeId) {
                node.copy(executionState = state, progress = if (state == NodeExecutionState.DONE) 1f else node.progress, errorMessage = error)
            } else {
                node
            }
        }
    }

    private fun autoPanToNode(nodeId: String) {
        val node = _nodes.value[nodeId] ?: return
        // Center viewport on node
        viewModelScope.launch {
            _panOffset.value = Offset(-node.posX * _scale.value + 300f, -node.posY * _scale.value + 300f)
        }
    }

    // --- Profile Controls ---
    fun selectProfile(profile: ServerProfile) {
        viewModelScope.launch {
            repository.saveProfile(profile.copy(isDefault = true))
            repository.setActiveProfile(profile)
            val result = repository.testConnectionDetailed(profile)
            _isServerConnected.value = result is com.example.data.api.ConnectionResult.Success
        }
    }

    fun addProfile(name: String, url: String, apiKey: String = "", customHeaders: String = "{}") {
        viewModelScope.launch {
            val p = ServerProfile(name = name, baseUrl = url, apiKey = apiKey, authHeadersJson = customHeaders, isDefault = _nodes.value.isEmpty())
            repository.saveProfile(p)
        }
    }

    fun deleteProfile(profile: ServerProfile) {
        viewModelScope.launch {
            repository.deleteProfile(profile)
        }
    }

    fun setServerConnected(connected: Boolean) {
        _isServerConnected.value = connected
    }

    fun refreshSchema(profileId: Long) {
        loadSchemaAndCache(profileId)
    }

    fun checkServerHealth(profile: ServerProfile) {
        viewModelScope.launch {
            val result = repository.testConnectionDetailed(profile)
            _isServerConnected.value = result is com.example.data.api.ConnectionResult.Success
        }
    }

    // --- Server Actions ---
    fun fetchServerStats() {
        viewModelScope.launch {
            val stats = repository.getSystemStats()
            if (stats != null) {
                _serverStats.value = stats
            }
        }
    }

    fun freeVram() {
        viewModelScope.launch {
            repository.freeMemory()
            fetchServerStats()
        }
    }

    fun interrupt() {
        viewModelScope.launch {
            repository.interruptExecution()
        }
    }

    // --- Schema Loader & Category Compiler ---
    private fun loadSchemaAndCache(profileId: Long) {
        _isLoadingSchema.value = true
        _schemaLoadError.value = null
        viewModelScope.launch {
            // First load from cached info in db for super-fast offline startup
            try {
                repository.getCachedInfo(profileId).firstOrNull()?.let { list ->
                    if (list.isNotEmpty()) {
                        val cachedJson = JSONObject().apply {
                            list.forEach { item ->
                                put(item.nodeClassName, JSONObject(item.schemaJson))
                            }
                        }
                        val cachedDefs = ComfySchemaParser.parseObjectInfo(cachedJson.toString())
                        if (cachedDefs.isNotEmpty() && _nodeDefinitions.value.isEmpty()) {
                            _nodeDefinitions.value = cachedDefs
                            compileCategoryTree(cachedDefs)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e("ComfyViewModel", "Error loading cached schema: ${e.message}")
            }

            // Then fetch live
            try {
                val liveDefs = repository.fetchAndCacheObjectInfo(profileId)
                if (liveDefs != null && liveDefs.isNotEmpty()) {
                    _nodeDefinitions.value = liveDefs
                    compileCategoryTree(liveDefs)
                    _schemaLoadError.value = null
                } else {
                    if (_nodeDefinitions.value.isEmpty()) {
                        _schemaLoadError.value = "Failed to fetch nodes from ComfyUI server. The server returned an empty or invalid response."
                    }
                }
            } catch (e: Exception) {
                if (_nodeDefinitions.value.isEmpty()) {
                    _schemaLoadError.value = e.localizedMessage ?: e.message ?: "An unexpected error occurred while fetching node schema."
                }
            } finally {
                _isLoadingSchema.value = false
            }
        }
    }

    private fun compileCategoryTree(definitions: List<NodeDefinition>) {
        val root = CategoryNode("Root")
        definitions.forEach { def ->
            val path = def.category.split("/")
            var current = root
            path.forEach { segment ->
                val trimmed = segment.trim()
                if (trimmed.isNotEmpty()) {
                    current = current.childCategories.getOrPut(trimmed) { CategoryNode(trimmed) }
                }
            }
            current.nodeDefinitions.add(def)
        }
        _categoryTreeRoot.value = root
    }

    // --- Graph Canvas State Mutators (with Undo/Redo) ---

    private fun saveSnapshot() {
        undoStack.add(_nodes.value.toMap())
        redoStack.clear()
        if (undoStack.size > 30) {
            undoStack.removeAt(0)
        }
    }

    fun undo() {
        if (undoStack.isNotEmpty()) {
            val current = _nodes.value.toMap()
            redoStack.add(current)
            val previous = undoStack.removeAt(undoStack.size - 1)
            _nodes.value = previous
        }
    }

    fun redo() {
        if (redoStack.isNotEmpty()) {
            val current = _nodes.value.toMap()
            undoStack.add(current)
            val next = redoStack.removeAt(redoStack.size - 1)
            _nodes.value = next
        }
    }

    fun addNode(def: NodeDefinition, initialPos: Offset) {
        saveSnapshot()
        val nextId = getNextNodeId()

        // Build default widgets
        val widgets = mutableListOf<WidgetState>()
        val inputs = mutableListOf<InputSocketState>()

        def.inputsRequired.forEach { (name, inputDef) ->
            if (isPrimitiveType(inputDef.type)) {
                widgets.add(
                    WidgetState(
                        name = name,
                        type = inputDef.type,
                        value = inputDef.config.defaultVal?.toString() ?: "",
                        config = inputDef.config
                    )
                )
            } else {
                inputs.add(
                    InputSocketState(
                        name = name,
                        type = inputDef.type,
                        isOptional = false
                    )
                )
            }
        }

        def.inputsOptional.forEach { (name, inputDef) ->
            if (isPrimitiveType(inputDef.type)) {
                widgets.add(
                    WidgetState(
                        name = name,
                        type = inputDef.type,
                        value = inputDef.config.defaultVal?.toString() ?: "",
                        config = inputDef.config
                    )
                )
            } else {
                inputs.add(
                    InputSocketState(
                        name = name,
                        type = inputDef.type,
                        isOptional = true
                    )
                )
            }
        }

        val outputs = def.outputs.mapIndexed { index, outDef ->
            OutputSocketState(
                name = outDef.name,
                type = outDef.type,
                index = index,
                isList = outDef.isList
            )
        }

        val state = NodeState(
            id = nextId,
            className = def.className,
            displayName = def.displayName,
            category = def.category,
            posX = initialPos.x,
            posY = initialPos.y,
            isOutputNode = def.isOutputNode,
            widgets = widgets,
            inputs = inputs,
            outputs = outputs
        )

        _nodes.value = _nodes.value + (nextId to state)

        // Log recent node usage
        activeProfile.value?.id?.let { profileId ->
            viewModelScope.launch {
                repository.addRecentNode(profileId, def.className)
            }
        }
    }

    fun deleteNode(nodeId: String) {
        saveSnapshot()
        val currentNodes = _nodes.value.toMutableMap()
        currentNodes.remove(nodeId)

        // Clean up connections pointing to this node
        val cleanedNodes = currentNodes.mapValues { (_, node) ->
            val cleanedInputs = node.inputs.map { input ->
                if (input.connectedNodeId == nodeId) {
                    input.copy(connectedNodeId = null, connectedOutputIndex = null)
                } else {
                    input
                }
            }
            val cleanedWidgets = node.widgets.map { widget ->
                if (widget.isConvertedToInput && widget.config.defaultVal == null) {
                    // Reset if connected to deleted node
                }
                widget
            }
            node.copy(inputs = cleanedInputs)
        }

        _nodes.value = cleanedNodes
        _selectedNodeIds.value = _selectedNodeIds.value - nodeId
    }

    fun duplicateNode(nodeId: String) {
        val srcNode = _nodes.value[nodeId] ?: return
        saveSnapshot()
        val nextId = getNextNodeId()
        val dupNode = srcNode.copy(
            id = nextId,
            posX = srcNode.posX + 40f,
            posY = srcNode.posY + 40f,
            executionState = NodeExecutionState.IDLE,
            progress = 0f,
            errorMessage = null,
            inputs = srcNode.inputs.map { it.copy(connectedNodeId = null, connectedOutputIndex = null) } // disconnect links
        )
        _nodes.value = _nodes.value + (nextId to dupNode)
    }

    fun toggleCollapse(nodeId: String) {
        _nodes.value = _nodes.value.mapValues { (id, node) ->
            if (id == nodeId) node.copy(collapsed = !node.collapsed) else node
        }
    }

    fun toggleBypass(nodeId: String) {
        saveSnapshot()
        _nodes.value = _nodes.value.mapValues { (id, node) ->
            if (id == nodeId) node.copy(bypassed = !node.bypassed) else node
        }
    }

    fun convertWidgetToInput(nodeId: String, widgetName: String) {
        saveSnapshot()
        _nodes.value = _nodes.value.mapValues { (id, node) ->
            if (id == nodeId) {
                val updatedWidgets = node.widgets.map { widget ->
                    if (widget.name == widgetName) {
                        widget.copy(isConvertedToInput = !widget.isConvertedToInput)
                    } else {
                        widget
                    }
                }
                // If converted to input, add a socket input row
                val widget = node.widgets.find { it.name == widgetName } ?: return@mapValues node
                val alreadyHasSocket = node.inputs.any { it.name == widgetName }
                val updatedInputs = if (!widget.isConvertedToInput && !alreadyHasSocket) {
                    node.inputs + InputSocketState(name = widgetName, type = widget.type, isOptional = true)
                } else if (widget.isConvertedToInput && alreadyHasSocket) {
                    node.inputs.filter { it.name != widgetName }
                } else {
                    node.inputs
                }

                node.copy(widgets = updatedWidgets, inputs = updatedInputs)
            } else {
                node
            }
        }
    }

    fun updateWidgetValue(nodeId: String, widgetName: String, value: String) {
        _nodes.value = _nodes.value.mapValues { (id, node) ->
            if (id == nodeId) {
                val updatedWidgets = node.widgets.map { widget ->
                    if (widget.name == widgetName) widget.copy(value = value) else widget
                }
                node.copy(widgets = updatedWidgets)
            } else {
                node
            }
        }
    }

    fun updateNodePosition(nodeId: String, deltaX: Float, deltaY: Float) {
        _nodes.value = _nodes.value.mapValues { (id, node) ->
            if (id == nodeId || _selectedNodeIds.value.contains(id) && _selectedNodeIds.value.contains(nodeId)) {
                node.copy(posX = node.posX + deltaX, posY = node.posY + deltaY)
            } else {
                node
            }
        }
    }

    fun selectAll() {
        _selectedNodeIds.value = _nodes.value.keys
    }

    fun clearSelection() {
        _selectedNodeIds.value = emptySet()
    }

    fun toggleSelectNode(nodeId: String) {
        _selectedNodeIds.value = if (_selectedNodeIds.value.contains(nodeId)) {
            _selectedNodeIds.value - nodeId
        } else {
            _selectedNodeIds.value + nodeId
        }
    }

    fun dragWireStart(nodeId: String, outputIndex: Int) {
        _draggingWireStart.value = Pair(nodeId, outputIndex)
    }

    fun dragWireMove(pos: Offset) {
        _draggingWirePosition.value = pos
    }

    fun dragWireRelease(targetNodeId: String?, targetInputName: String?) {
        val start = _draggingWireStart.value
        _draggingWireStart.value = null
        _draggingWirePosition.value = null

        if (start != null && targetNodeId != null && targetInputName != null) {
            connectSockets(
                sourceNodeId = start.first,
                sourceOutputIndex = start.second,
                targetNodeId = targetNodeId,
                targetInputName = targetInputName
            )
        }
    }

    fun connectSockets(sourceNodeId: String, sourceOutputIndex: Int, targetNodeId: String, targetInputName: String) {
        val srcNode = _nodes.value[sourceNodeId] ?: return
        val destNode = _nodes.value[targetNodeId] ?: return
        val outSocket = srcNode.outputs.find { it.index == sourceOutputIndex } ?: return
        val inSocket = destNode.inputs.find { it.name == targetInputName } ?: return

        // Verify type compatibility
        if (!isTypeCompatible(outSocket.type, inSocket.type)) {
            Log.d("ComfyViewModel", "Incompatible types: ${outSocket.type} -> ${inSocket.type}")
            return
        }

        saveSnapshot()

        // Set the input link on target node (Input accepts only 1 connection)
        _nodes.value = _nodes.value.mapValues { (id, node) ->
            if (id == targetNodeId) {
                val updatedInputs = node.inputs.map { input ->
                    if (input.name == targetInputName) {
                        input.copy(connectedNodeId = sourceNodeId, connectedOutputIndex = sourceOutputIndex)
                    } else {
                        input
                    }
                }
                node.copy(inputs = updatedInputs)
            } else {
                node
            }
        }
    }

    fun disconnectSocket(nodeId: String, inputName: String) {
        saveSnapshot()
        _nodes.value = _nodes.value.mapValues { (id, node) ->
            if (id == nodeId) {
                val updatedInputs = node.inputs.map { input ->
                    if (input.name == inputName) {
                        input.copy(connectedNodeId = null, connectedOutputIndex = null)
                    } else {
                        input
                    }
                }
                node.copy(inputs = updatedInputs)
            } else {
                node
            }
        }
    }

    // Bulk Canvas Edits
    fun deleteSelected() {
        saveSnapshot()
        _selectedNodeIds.value.forEach { id ->
            deleteNode(id)
        }
        _selectedNodeIds.value = emptySet()
    }

    fun duplicateSelected() {
        saveSnapshot()
        val selected = _selectedNodeIds.value.toList()
        val idMapping = mutableMapOf<String, String>()

        // 1. Duplicate nodes
        selected.forEach { id ->
            val srcNode = _nodes.value[id] ?: return@forEach
            val nextId = getNextNodeId()
            idMapping[id] = nextId

            val dupNode = srcNode.copy(
                id = nextId,
                posX = srcNode.posX + 80f,
                posY = srcNode.posY + 80f,
                executionState = NodeExecutionState.IDLE,
                progress = 0f,
                errorMessage = null,
                inputs = srcNode.inputs.map { it.copy(connectedNodeId = null, connectedOutputIndex = null) }
            )
            _nodes.value = _nodes.value + (nextId to dupNode)
        }

        // 2. Re-wire connections between duplicated nodes
        selected.forEach { srcId ->
            val srcNode = _nodes.value[srcId] ?: return@forEach
            val dupId = idMapping[srcId] ?: return@forEach

            _nodes.value = _nodes.value.mapValues { (id, node) ->
                if (id == dupId) {
                    val updatedInputs = node.inputs.map { input ->
                        val originalSourceId = srcNode.inputs.find { it.name == input.name }?.connectedNodeId
                        val originalSourceIndex = srcNode.inputs.find { it.name == input.name }?.connectedOutputIndex
                        if (originalSourceId != null && originalSourceIndex != null && idMapping.containsKey(originalSourceId)) {
                            input.copy(connectedNodeId = idMapping[originalSourceId], connectedOutputIndex = originalSourceIndex)
                        } else {
                            input
                        }
                    }
                    node.copy(inputs = updatedInputs)
                } else {
                    node
                }
            }
        }
    }

    // --- Reroute Nodes Support ---
    fun addRerouteNode(pos: Offset) {
        saveSnapshot()
        val nextId = getNextNodeId()
        val state = NodeState(
            id = nextId,
            className = "Reroute",
            displayName = "Reroute",
            category = "utility",
            posX = pos.x,
            posY = pos.y,
            inputs = listOf(InputSocketState(name = "input", type = "*", isOptional = false)),
            outputs = listOf(OutputSocketState(name = "output", type = "*", index = 0, isList = false))
        )
        _nodes.value = _nodes.value + (nextId to state)
    }

    // --- Helpers ---
    private fun getNextNodeId(): String {
        val existingIds = _nodes.value.keys.mapNotNull { it.toIntOrNull() }
        val maxId = existingIds.maxOrNull() ?: 0
        return (maxId + 1).toString()
    }

    private fun isPrimitiveType(type: String): Boolean {
        return when (type.uppercase()) {
            "INT", "FLOAT", "STRING", "BOOLEAN", "COMBO" -> true
            else -> false
        }
    }

    fun isTypeCompatible(outType: String, inType: String): Boolean {
        if (outType == "*" || inType == "*") return true
        return outType.uppercase() == inType.uppercase()
    }

    // --- Workflow Save / Load Database Functions ---
    fun saveWorkflowToDb(name: String) {
        viewModelScope.launch {
            val graphJson = serializeWorkflowToExportJson()
            val sw = SavedWorkflow(name = name, graphJson = graphJson)
            repository.saveWorkflow(sw)
        }
    }

    fun loadWorkflowFromDb(id: Long) {
        viewModelScope.launch {
            val sw = repository.getWorkflowById(id)
            if (sw != null) {
                deserializeWorkflowFromJson(sw.graphJson)
            }
        }
    }

    fun deleteWorkflow(workflow: SavedWorkflow) {
        viewModelScope.launch {
            repository.deleteWorkflow(workflow)
        }
    }

    // --- Workflow Serializer (Canvas state -> Prompt Execution API JSON) ---
    fun serializeWorkflowToPromptApiJson(): String {
        val promptObj = JSONObject()

        _nodes.value.forEach { (nodeId, node) ->
            if (node.bypassed) return@forEach // Skip bypassed nodes

            val nodeJson = JSONObject()
            nodeJson.put("class_type", node.className)

            val inputsJson = JSONObject()

            // Serialize widgets (values or connections if converted)
            node.widgets.forEach { widget ->
                if (widget.isConvertedToInput) {
                    val socket = node.inputs.find { it.name == widget.name }
                    if (socket?.connectedNodeId != null) {
                        val source = resolveConnectionSource(socket.connectedNodeId, socket.connectedOutputIndex!!)
                        if (source != null) {
                            val connArr = JSONArray().apply {
                                put(source.first)
                                put(source.second)
                            }
                            inputsJson.put(widget.name, connArr)
                        }
                    } else {
                        // fallback to default val
                        inputsJson.put(widget.name, parsePrimitiveValue(widget.value, widget.type))
                    }
                } else {
                    inputsJson.put(widget.name, parsePrimitiveValue(widget.value, widget.type))
                }
            }

            // Serialize input sockets
            node.inputs.forEach { input ->
                if (node.widgets.any { it.name == input.name }) return@forEach // already handled in widget

                if (input.connectedNodeId != null) {
                    val source = resolveConnectionSource(input.connectedNodeId, input.connectedOutputIndex!!)
                    if (source != null) {
                        val connArr = JSONArray().apply {
                            put(source.first)
                            put(source.second)
                        }
                        inputsJson.put(input.name, connArr)
                    }
                }
            }

            nodeJson.put("inputs", inputsJson)
            promptObj.put(nodeId, nodeJson)
        }

        return promptObj.toString()
    }

    // Recursively bypass nodes to find actual non-bypassed source socket
    private fun resolveConnectionSource(nodeId: String, outputIndex: Int): Pair<String, Int>? {
        val node = _nodes.value[nodeId] ?: return null
        if (!node.bypassed) {
            return Pair(nodeId, outputIndex)
        }
        // If bypassed, forward its first connected input socket (standard ComfyUI bypass behavior)
        val firstConnectedInput = node.inputs.firstOrNull { it.connectedNodeId != null } ?: return null
        return resolveConnectionSource(firstConnectedInput.connectedNodeId!!, firstConnectedInput.connectedOutputIndex!!)
    }

    private fun parsePrimitiveValue(value: String, type: String): Any {
        return when (type.uppercase()) {
            "INT" -> value.toLongOrNull() ?: 0L
            "FLOAT" -> value.toDoubleOrNull() ?: 0.0
            "BOOLEAN" -> value.lowercase() == "true" || value == "1"
            else -> value
        }
    }

    // --- UI-Export Workflow Serializer/Deserializer ---
    fun serializeWorkflowToExportJson(): String {
        val root = JSONObject()
        val nodesArr = JSONArray()
        _nodes.value.forEach { (id, node) ->
            val n = JSONObject().apply {
                put("id", id)
                put("class_type", node.className)
                put("display_name", node.displayName)
                put("category", node.category)
                put("posX", node.posX)
                put("posY", node.posY)
                put("collapsed", node.collapsed)
                put("bypassed", node.bypassed)
                put("isOutputNode", node.isOutputNode)

                // Save widget states
                val ws = JSONArray()
                node.widgets.forEach { w ->
                    ws.put(JSONObject().apply {
                        put("name", w.name)
                        put("type", w.type)
                        put("value", w.value)
                        put("isConvertedToInput", w.isConvertedToInput)
                    })
                }
                put("widgets", ws)

                // Save input connection states
                val ins = JSONArray()
                node.inputs.forEach { input ->
                    ins.put(JSONObject().apply {
                        put("name", input.name)
                        put("type", input.type)
                        put("isOptional", input.isOptional)
                        if (input.connectedNodeId != null) {
                            put("connectedNodeId", input.connectedNodeId)
                            put("connectedOutputIndex", input.connectedOutputIndex)
                        }
                    })
                }
                put("inputs", ins)

                // Save output structures
                val outs = JSONArray()
                node.outputs.forEach { out ->
                    outs.put(JSONObject().apply {
                        put("name", out.name)
                        put("type", out.type)
                        put("index", out.index)
                        put("isList", out.isList)
                    })
                }
                put("outputs", outs)
            }
            nodesArr.put(n)
        }
        root.put("nodes", nodesArr)
        root.put("scale", _scale.value)
        root.put("panX", _panOffset.value.x)
        root.put("panY", _panOffset.value.y)
        return root.toString()
    }

    fun deserializeWorkflowFromJson(jsonString: String) {
        try {
            val root = JSONObject(jsonString)
            _scale.value = root.optDouble("scale", 1.0).toFloat()
            _panOffset.value = Offset(
                root.optDouble("panX", 0.0).toFloat(),
                root.optDouble("panY", 0.0).toFloat()
            )

            val nodesMap = mutableMapOf<String, NodeState>()
            val nodesArr = root.optJSONArray("nodes") ?: return

            for (i in 0 until nodesArr.length()) {
                val nObj = nodesArr.getJSONObject(i)
                val id = nObj.getString("id")
                val className = nObj.getString("class_type")
                val displayName = nObj.optString("display_name", className)
                val category = nObj.optString("category", "")
                val posX = nObj.optDouble("posX", 0.0).toFloat()
                val posY = nObj.optDouble("posY", 0.0).toFloat()
                val collapsed = nObj.optBoolean("collapsed", false)
                val bypassed = nObj.optBoolean("bypassed", false)
                val isOutputNode = nObj.optBoolean("isOutputNode", false)

                // Widgets
                val widgets = mutableListOf<WidgetState>()
                val wArr = nObj.optJSONArray("widgets")
                if (wArr != null) {
                    for (j in 0 until wArr.length()) {
                        val wObj = wArr.getJSONObject(j)
                        widgets.add(
                            WidgetState(
                                name = wObj.getString("name"),
                                type = wObj.getString("type"),
                                value = wObj.optString("value", ""),
                                isConvertedToInput = wObj.optBoolean("isConvertedToInput", false)
                            )
                        )
                    }
                }

                // Inputs
                val inputs = mutableListOf<InputSocketState>()
                val inArr = nObj.optJSONArray("inputs")
                if (inArr != null) {
                    for (j in 0 until inArr.length()) {
                        val inObj = inArr.getJSONObject(j)
                        val connectedNodeId = if (inObj.has("connectedNodeId")) inObj.getString("connectedNodeId") else null
                        val connectedOutputIndex = if (inObj.has("connectedOutputIndex")) inObj.getInt("connectedOutputIndex") else null
                        inputs.add(
                            InputSocketState(
                                name = inObj.getString("name"),
                                type = inObj.getString("type"),
                                isOptional = inObj.optBoolean("isOptional", false),
                                connectedNodeId = connectedNodeId,
                                connectedOutputIndex = connectedOutputIndex
                            )
                        )
                    }
                }

                // Outputs
                val outputs = mutableListOf<OutputSocketState>()
                val outArr = nObj.optJSONArray("outputs")
                if (outArr != null) {
                    for (j in 0 until outArr.length()) {
                        val oObj = outArr.getJSONObject(j)
                        outputs.add(
                            OutputSocketState(
                                name = oObj.getString("name"),
                                type = oObj.getString("type"),
                                index = oObj.getInt("index"),
                                isList = oObj.optBoolean("isList", false)
                            )
                        )
                    }
                }

                nodesMap[id] = NodeState(
                    id = id,
                    className = className,
                    displayName = displayName,
                    category = category,
                    posX = posX,
                    posY = posY,
                    collapsed = collapsed,
                    bypassed = bypassed,
                    isOutputNode = isOutputNode,
                    widgets = widgets,
                    inputs = inputs,
                    outputs = outputs
                )
            }
            _nodes.value = nodesMap
            _selectedNodeIds.value = emptySet()
            undoStack.clear()
            redoStack.clear()
        } catch (e: Exception) {
            Log.e("ComfyViewModel", "Error deserializing workflow export: ${e.message}")
            // Fallback to try API prompt format deserialization
            deserializeApiPromptJson(jsonString)
        }
    }

    private fun deserializeApiPromptJson(jsonString: String) {
        try {
            val root = JSONObject(jsonString)
            val keys = root.keys()
            val nodesMap = mutableMapOf<String, NodeState>()

            var index = 0
            while (keys.hasNext()) {
                val id = keys.next()
                val nObj = root.getJSONObject(id)
                val className = nObj.getString("class_type")
                val inputsObj = nObj.optJSONObject("inputs") ?: JSONObject()

                // Try to find schema definition
                val def = _nodeDefinitions.value.find { it.className == className }

                val widgets = mutableListOf<WidgetState>()
                val inputs = mutableListOf<InputSocketState>()
                val outputs = mutableListOf<OutputSocketState>()

                // Populate based on template schema
                if (def != null) {
                    def.inputsRequired.forEach { (name, inputDef) ->
                        val hasValue = inputsObj.has(name)
                        if (isPrimitiveType(inputDef.type)) {
                            val vStr = if (hasValue) inputsObj.get(name).toString() else (inputDef.config.defaultVal?.toString() ?: "")
                            widgets.add(WidgetState(name = name, type = inputDef.type, value = vStr, config = inputDef.config))
                        } else {
                            val hasLink = hasValue && inputsObj.get(name) is JSONArray
                            val connectedNodeId = if (hasLink) inputsObj.getJSONArray(name).getString(0) else null
                            val connectedOutputIndex = if (hasLink) inputsObj.getJSONArray(name).getInt(1) else null
                            inputs.add(InputSocketState(name = name, type = inputDef.type, isOptional = false, connectedNodeId = connectedNodeId, connectedOutputIndex = connectedOutputIndex))
                        }
                    }
                    def.inputsOptional.forEach { (name, inputDef) ->
                        val hasValue = inputsObj.has(name)
                        if (isPrimitiveType(inputDef.type)) {
                            val vStr = if (hasValue) inputsObj.get(name).toString() else (inputDef.config.defaultVal?.toString() ?: "")
                            widgets.add(WidgetState(name = name, type = inputDef.type, value = vStr, config = inputDef.config))
                        } else {
                            val hasLink = hasValue && inputsObj.get(name) is JSONArray
                            val connectedNodeId = if (hasLink) inputsObj.getJSONArray(name).getString(0) else null
                            val connectedOutputIndex = if (hasLink) inputsObj.getJSONArray(name).getInt(1) else null
                            inputs.add(InputSocketState(name = name, type = inputDef.type, isOptional = true, connectedNodeId = connectedNodeId, connectedOutputIndex = connectedOutputIndex))
                        }
                    }
                    def.outputs.forEachIndexed { i, oDef ->
                        outputs.add(OutputSocketState(name = oDef.name, type = oDef.type, index = i, isList = oDef.isList))
                    }
                } else {
                    // Fallback parse without schema: assume everything that's a JSONArray in inputs is a link, others are widgets
                    val inKeys = inputsObj.keys()
                    while (inKeys.hasNext()) {
                        val paramName = inKeys.next()
                        val value = inputsObj.get(paramName)
                        if (value is JSONArray && value.length() == 2 && value.get(0) is String) {
                            inputs.add(InputSocketState(name = paramName, type = "*", isOptional = false, connectedNodeId = value.getString(0), connectedOutputIndex = value.getInt(1)))
                        } else {
                            widgets.add(WidgetState(name = paramName, type = "STRING", value = value.toString()))
                        }
                    }
                    outputs.add(OutputSocketState("output", "*", 0, false))
                }

                // Grid auto-layout
                val cols = 4
                val row = index / cols
                val col = index % cols
                val posX = col * 320f + 100f
                val posY = row * 400f + 100f

                nodesMap[id] = NodeState(
                    id = id,
                    className = className,
                    displayName = def?.displayName ?: className,
                    category = def?.category ?: "imported",
                    posX = posX,
                    posY = posY,
                    widgets = widgets,
                    inputs = inputs,
                    outputs = outputs,
                    isOutputNode = def?.isOutputNode ?: false
                )
                index++
            }

            _nodes.value = nodesMap
            _selectedNodeIds.value = emptySet()
            undoStack.clear()
            redoStack.clear()
        } catch (e: Exception) {
            Log.e("ComfyViewModel", "Error deserializing raw API prompt: ${e.message}")
        }
    }

    // --- Execution Triggers ---
    fun runWorkflow() {
        if (_nodes.value.isEmpty()) return
        viewModelScope.launch {
            _isExecuting.value = true
            val promptJson = serializeWorkflowToPromptApiJson()
            Log.d("ComfyViewModel", "Queuing prompt: $promptJson")
            val pId = repository.queuePrompt(promptJson, clientId)
            if (pId != null) {
                _activePromptId.value = pId
                _executionErrorDetails.value = null
            } else {
                _isExecuting.value = false
            }
        }
    }

    private fun fetchExecutionHistory(promptId: String) {
        viewModelScope.launch {
            val historyStr = repository.getHistory(promptId) ?: return@launch
            try {
                val root = JSONObject(historyStr)
                val taskObj = root.optJSONObject(promptId) ?: return@launch
                val outputsObj = taskObj.optJSONObject("outputs") ?: return@launch

                val keys = outputsObj.keys()
                val urlsMap = mutableMapOf<String, List<String>>()
                while (keys.hasNext()) {
                    val nodeId = keys.next()
                    val nodeOutput = outputsObj.getJSONObject(nodeId)
                    val imagesArr = nodeOutput.optJSONArray("images")
                    val urls = mutableListOf<String>()
                    if (imagesArr != null) {
                        for (i in 0 until imagesArr.length()) {
                            val imgObj = imagesArr.getJSONObject(i)
                            val filename = imgObj.getString("filename")
                            val subfolder = imgObj.optString("subfolder", "")
                            val type = imgObj.optString("type", "output")
                            urls.add(repository.buildViewUrl(filename, subfolder, type))
                        }
                    }
                    if (urls.isNotEmpty()) {
                        urlsMap[nodeId] = urls
                    }
                }
                _generatedOutputs.value = _generatedOutputs.value.toMutableMap().apply {
                    putAll(urlsMap)
                }
            } catch (e: Exception) {
                Log.e("ComfyViewModel", "Error fetching execution history: ${e.message}")
            }
        }
    }

    // --- Upload Handlers ---
    fun uploadUserImage(bytes: ByteArray, name: String, onSuccess: (filename: String) -> Unit) {
        viewModelScope.launch {
            val respStr = repository.uploadImage(bytes, name, isMask = false)
            if (respStr != null) {
                try {
                    val obj = JSONObject(respStr)
                    val filename = obj.getString("name")
                    onSuccess(filename)
                } catch (e: Exception) {
                    Log.e("ComfyViewModel", "Failed parsing upload response: ${e.message}")
                }
            }
        }
    }

    // --- ComfyUI Manager Screen Specifics ---
    private fun probeManager() {
        viewModelScope.launch {
            val isCapable = repository.checkManagerCapability()
            _managerCapability.value = isCapable
            if (isCapable) {
                loadManagerCustomNodes()
            }
        }
    }

    fun loadManagerCustomNodes() {
        viewModelScope.launch {
            val mappings = repository.managerGetCustomNodes()
            if (mappings != null) {
                // Parse mapping rows
                try {
                    val root = JSONObject(mappings)
                    // Themappings can be complex, typically contains registry files.
                    // We can format it nicely into JSONObjects representing packages.
                    val list = mutableListOf<JSONObject>()
                    val keys = root.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val item = root.optJSONArray(key) ?: continue
                        val obj = JSONObject().apply {
                            put("name", key)
                            put("repo", if (item.length() > 0) item.getString(0) else "")
                            put("description", if (item.length() > 1) item.getString(1) else "No description available.")
                        }
                        list.add(obj)
                    }
                    _managerInstalledNodes.value = list
                } catch (e: Exception) {
                    Log.e("ComfyViewModel", "Error loading manager nodes: ${e.message}")
                }
            }
        }
    }

    fun installCustomNode(gitUrl: String, onLog: (String) -> Unit) {
        viewModelScope.launch {
            onLog("Starting installation of: $gitUrl...")
            val success = repository.managerInstallNode(gitUrl)
            if (success) {
                onLog("Installation triggered! Running reboot...")
                rebootServerAndPoll(onLog)
            } else {
                onLog("Installation failed to start. Ensure ComfyUI-Manager is installed.")
            }
        }
    }

    fun rebootServerAndPoll(onLog: (String) -> Unit) {
        viewModelScope.launch {
            onLog("Sending reboot command to ComfyUI...")
            val success = repository.managerReboot()
            if (success) {
                onLog("Reboot requested. Polling server to resume...")
                // Poll server stats with delays
                var backUp = false
                var attempts = 0
                while (!backUp && attempts < 20) {
                    onLog("Checking connection (Attempt ${attempts + 1}/20)...")
                    val isConnected = activeProfile.value?.let { repository.testConnection(it) } ?: false
                    if (isConnected) {
                        backUp = true
                        onLog("Server is BACK UP! Refreshing cached node templates...")
                        activeProfile.value?.id?.let { loadSchemaAndCache(it) }
                    } else {
                        attempts++
                        kotlinx.coroutines.delay(3000)
                    }
                }
                if (!backUp) {
                    onLog("Server took too long to reboot. Please check server logs manually.")
                }
            } else {
                onLog("Reboot request failed.")
            }
        }
    }

    fun zoomIn() {
        _scale.value = (_scale.value * 1.15f).coerceIn(0.15f, 4.0f)
    }

    fun zoomOut() {
        _scale.value = (_scale.value / 1.15f).coerceIn(0.15f, 4.0f)
    }

    fun resetView() {
        _scale.value = 1.0f
        _panOffset.value = Offset.Zero
    }

    override fun onCleared() {
        super.onCleared()
        repository.disconnectWebSocket()
    }
}
