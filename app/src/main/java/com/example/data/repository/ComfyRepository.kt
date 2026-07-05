package com.example.data.repository

import android.content.Context
import android.util.Log
import com.example.data.api.ComfyEvent
import com.example.data.api.ComfyHttpClient
import com.example.data.api.ComfyWebSocketClient
import com.example.data.database.*
import com.example.data.model.ComfySchemaParser
import com.example.data.model.NodeDefinition
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

class ComfyRepository(
    private val db: AppDatabase,
    private val httpClient: ComfyHttpClient,
    private val wsClient: ComfyWebSocketClient
) {
    private val serverProfileDao = db.serverProfileDao()
    private val savedWorkflowDao = db.savedWorkflowDao()
    private val cachedObjectInfoDao = db.cachedObjectInfoDao()
    private val recentNodeDao = db.recentNodeDao()

    val allProfiles: Flow<List<ServerProfile>> = serverProfileDao.getAllProfiles()
    val allWorkflows: Flow<List<SavedWorkflow>> = savedWorkflowDao.getAllWorkflows()

    private val _activeProfile = MutableStateFlow<ServerProfile?>(null)
    val activeProfile: StateFlow<ServerProfile?> = _activeProfile.asStateFlow()

    val wsEvents: Flow<ComfyEvent> = wsClient.events

    init {
        // We will configure active profile dynamically or on start
    }

    suspend fun loadDefaultProfile() {
        val default = serverProfileDao.getDefaultProfile()
        if (default != null) {
            setActiveProfile(default)
        }
    }

    fun setActiveProfile(profile: ServerProfile) {
        _activeProfile.value = profile
        httpClient.setProfile(profile)
    }

    suspend fun testConnection(profile: ServerProfile): Boolean {
        return httpClient.testConnection(profile)
    }

    suspend fun testConnectionDetailed(profile: ServerProfile): com.example.data.api.ConnectionResult {
        return httpClient.testConnectionDetailed(profile)
    }

    // --- Profile DB Actions ---
    suspend fun saveProfile(profile: ServerProfile): Long {
        val id = serverProfileDao.insertProfile(profile)
        // If this is set as default, clear others
        if (profile.isDefault) {
            serverProfileDao.setDefaultProfile(id)
        }
        return id
    }

    suspend fun deleteProfile(profile: ServerProfile) {
        serverProfileDao.deleteProfile(profile)
        if (activeProfile.value?.id == profile.id) {
            _activeProfile.value = null
            wsClient.disconnect()
        }
    }

    suspend fun setDefaultProfile(profileId: Long) {
        serverProfileDao.setDefaultProfile(profileId)
        val profile = serverProfileDao.getDefaultProfile()
        if (profile != null) {
            setActiveProfile(profile)
        }
    }

    // --- Workflows DB Actions ---
    suspend fun saveWorkflow(workflow: SavedWorkflow): Long {
        return savedWorkflowDao.insertWorkflow(workflow)
    }

    suspend fun deleteWorkflow(workflow: SavedWorkflow) {
        savedWorkflowDao.deleteWorkflow(workflow)
    }

    suspend fun getWorkflowById(id: Long): SavedWorkflow? {
        return savedWorkflowDao.getWorkflowById(id)
    }

    // --- Object Schema Caching ---
    fun getCachedInfo(profileId: Long): Flow<List<CachedObjectInfo>> {
        return cachedObjectInfoDao.getCachedInfoForServer(profileId)
    }

    suspend fun fetchAndCacheObjectInfo(profileId: Long): List<NodeDefinition>? {
        val profile = activeProfile.value ?: return null
        if (profile.id != profileId) return null

        Log.d("ComfyRepository", "Fetching object_info from server for profile: ${profile.name}")
        val rawJson = httpClient.fetchObjectInfo() ?: return null

        try {
            val root = JSONObject(rawJson)
            val keys = root.keys()
            val cachedInfos = mutableListOf<CachedObjectInfo>()
            while (keys.hasNext()) {
                val className = keys.next()
                val singleNodeObj = root.getJSONObject(className)
                cachedInfos.add(
                    CachedObjectInfo(
                        serverProfileId = profileId,
                        nodeClassName = className,
                        schemaJson = singleNodeObj.toString()
                    )
                )
            }

            // Clear old cache and insert fresh
            cachedObjectInfoDao.clearCacheForServer(profileId)
            cachedObjectInfoDao.insertCachedInfos(cachedInfos)
            Log.d("ComfyRepository", "Cached ${cachedInfos.size} node schemas in Room")
        } catch (e: Exception) {
            Log.e("ComfyRepository", "Failed parsing and caching object_info: ${e.message}")
        }

        return ComfySchemaParser.parseObjectInfo(rawJson)
    }

    // --- Recent Nodes DB Actions ---
    fun getRecentNodes(profileId: Long): Flow<List<RecentNode>> {
        return recentNodeDao.getRecentNodes(profileId)
    }

    suspend fun addRecentNode(profileId: Long, className: String) {
        recentNodeDao.insertRecentNode(RecentNode(profileId, className, System.currentTimeMillis()))
    }

    // --- API Interactions ---
    suspend fun queuePrompt(promptJson: String, clientId: String): String? {
        return httpClient.queuePrompt(promptJson, clientId)
    }

    suspend fun getSystemStats(): String? {
        return httpClient.fetchSystemStats()
    }

    suspend fun interruptExecution(): Boolean {
        return httpClient.interruptExecution()
    }

    suspend fun freeMemory(): Boolean {
        return httpClient.freeMemory()
    }

    suspend fun getHistory(promptId: String? = null): String? {
        return httpClient.fetchHistory(promptId)
    }

    suspend fun getQueue(): String? {
        return httpClient.fetchQueue()
    }

    suspend fun uploadImage(bytes: ByteArray, fileName: String, isMask: Boolean = false): String? {
        return httpClient.uploadImage(bytes, fileName, isMask)
    }

    fun buildViewUrl(filename: String, subfolder: String, type: String): String {
        return httpClient.buildViewUrl(filename, subfolder, type)
    }

    // --- ComfyUI-Manager Support ---
    suspend fun checkManagerCapability(): Boolean {
        return httpClient.checkManagerCapability()
    }

    suspend fun managerGetCustomNodes(): String? {
        return httpClient.managerGetCustomNodes()
    }

    suspend fun managerInstallNode(repoUrl: String): Boolean {
        return httpClient.managerInstallNode(repoUrl)
    }

    suspend fun managerUninstallNode(repoUrl: String): Boolean {
        return httpClient.managerUninstallNode(repoUrl)
    }

    suspend fun managerGetInstallStatus(): String? {
        return httpClient.managerGetInstallStatus()
    }

    suspend fun managerReboot(): Boolean {
        return httpClient.managerReboot()
    }

    // --- WebSocket Controls ---
    fun connectWebSocket(clientId: String) {
        val profile = activeProfile.value ?: return
        wsClient.connect(profile, clientId)
    }

    fun disconnectWebSocket() {
        wsClient.disconnect()
    }
}
