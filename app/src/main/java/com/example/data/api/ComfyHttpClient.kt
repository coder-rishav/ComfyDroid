package com.example.data.api

import android.util.Log
import com.example.data.database.ServerProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed class ConnectionResult {
    object Success : ConnectionResult()
    data class Failure(val type: String, val message: String, val error: Throwable) : ConnectionResult()
}

class ComfyHttpClient {
    private var client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private var activeProfile: ServerProfile? = null

    fun setProfile(profile: ServerProfile) {
        this.activeProfile = profile
        // Create custom client with 10s connect timeout (great for LAN)
        client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private fun buildRequest(urlPath: String, method: String, body: RequestBody? = null): Request {
        val profile = activeProfile ?: throw IllegalStateException("No active server profile configured")
        var cleanBaseUrl = profile.baseUrl.trim()
        
        // Ensure scheme is prepended if missing
        if (!cleanBaseUrl.startsWith("http://", ignoreCase = true) && !cleanBaseUrl.startsWith("https://", ignoreCase = true)) {
            cleanBaseUrl = "http://$cleanBaseUrl"
        }
        
        while (cleanBaseUrl.endsWith("/")) {
            cleanBaseUrl = cleanBaseUrl.substring(0, cleanBaseUrl.length - 1)
        }

        val fullUrl = "$cleanBaseUrl$urlPath"
        val requestBuilder = Request.Builder().url(fullUrl)

        // Inject API Key / Authorization Header if present
        if (profile.apiKey.isNotEmpty()) {
            requestBuilder.header("Authorization", "Bearer ${profile.apiKey}")
            // Some cloud environments (e.g. RunPod) expect Bearer token or api_key header
            requestBuilder.header("api-key", profile.apiKey)
        }

        // Inject custom reverse-proxy headers from JSON
        try {
            if (profile.authHeadersJson.isNotEmpty() && profile.authHeadersJson != "{}") {
                val headersObj = JSONObject(profile.authHeadersJson)
                val keys = headersObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = headersObj.getString(key)
                    requestBuilder.header(key, value)
                }
            }
        } catch (e: Exception) {
            Log.e("ComfyHttpClient", "Error parsing custom headers: ${e.message}")
        }

        return when (method.uppercase()) {
            "GET" -> requestBuilder.get().build()
            "POST" -> requestBuilder.post(body ?: "".toRequestBody("application/json".toMediaTypeOrNull())).build()
            else -> requestBuilder.build()
        }
    }

    suspend fun testConnectionDetailed(profile: ServerProfile): ConnectionResult = withContext(Dispatchers.IO) {
        val originalProfile = activeProfile
        try {
            setProfile(profile)
            val request = buildRequest("/system_stats", "GET")
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    ConnectionResult.Success
                } else {
                    val msg = "HTTP ${response.code}: ${response.message}"
                    val exception = IOException(msg)
                    Log.e("ComfyUIConnectionTest", "Connection test failed: $msg", exception)
                    ConnectionResult.Failure("HTTP_${response.code}", msg, exception)
                }
            }
        } catch (e: Exception) {
            Log.e("ComfyUIConnectionTest", "Connection test failed with exception", e)
            val type = e.javaClass.simpleName
            val message = e.localizedMessage ?: e.message ?: "Unknown connection error"
            ConnectionResult.Failure(type, message, e)
        } finally {
            originalProfile?.let { setProfile(it) }
        }
    }

    suspend fun testConnection(profile: ServerProfile): Boolean {
        return testConnectionDetailed(profile) is ConnectionResult.Success
    }

    suspend fun fetchObjectInfo(): String? = withContext(Dispatchers.IO) {
        try {
            val request = buildRequest("/object_info", "GET")
            Log.d("ComfyUIDebug", "GET Request: ${request.url}")
            client.newCall(request).execute().use { response ->
                val code = response.code
                val bodyStr = if (response.isSuccessful) response.body?.string() else null
                val bodyLen = bodyStr?.length ?: 0
                val preview = if (bodyLen > 0) bodyStr!!.take(500) else "null"
                Log.d("ComfyUIDebug", "GET Response /object_info: Code $code, Body Length $bodyLen, Preview: $preview")
                bodyStr
            }
        } catch (e: Exception) {
            Log.e("ComfyUIDebug", "GET Response /object_info exception: ${e.message}", e)
            Log.e("ComfyHttpClient", "Error fetching object_info: ${e.message}")
            null
        }
    }

    suspend fun queuePrompt(promptJson: String, clientId: String): String? = withContext(Dispatchers.IO) {
        try {
            val payload = JSONObject().apply {
                put("prompt", JSONObject(promptJson))
                put("client_id", clientId)
            }
            val body = payload.toString().toRequestBody("application/json".toMediaTypeOrNull())
            val request = buildRequest("/prompt", "POST", body)
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val respStr = response.body?.string() ?: return@use null
                    val respObj = JSONObject(respStr)
                    respObj.optString("prompt_id")
                } else {
                    Log.e("ComfyHttpClient", "Queue prompt failed: Code ${response.code}, ${response.body?.string()}")
                    null
                }
            }
        } catch (e: Exception) {
            Log.e("ComfyHttpClient", "Error queuing prompt: ${e.message}")
            null
        }
    }

    suspend fun fetchSystemStats(): String? = withContext(Dispatchers.IO) {
        try {
            val request = buildRequest("/system_stats", "GET")
            Log.d("ComfyUIDebug", "GET Request: ${request.url}")
            client.newCall(request).execute().use { response ->
                val code = response.code
                val bodyStr = if (response.isSuccessful) response.body?.string() else null
                val bodyLen = bodyStr?.length ?: 0
                val preview = if (bodyLen > 0) bodyStr!!.take(500) else "null"
                Log.d("ComfyUIDebug", "GET Response /system_stats: Code $code, Body Length $bodyLen, Preview: $preview")
                bodyStr
            }
        } catch (e: Exception) {
            Log.e("ComfyUIDebug", "GET Response /system_stats exception: ${e.message}", e)
            Log.e("ComfyHttpClient", "Error fetching system_stats: ${e.message}")
            null
        }
    }

    suspend fun interruptExecution(): Boolean = withContext(Dispatchers.IO) {
        try {
            val request = buildRequest("/interrupt", "POST")
            client.newCall(request).execute().use { response ->
                response.isSuccessful
            }
        } catch (e: Exception) {
            false
        }
    }

    suspend fun freeMemory(): Boolean = withContext(Dispatchers.IO) {
        try {
            val payload = JSONObject().apply {
                put("unload_models", true)
                put("free_memory", true)
            }
            val body = payload.toString().toRequestBody("application/json".toMediaTypeOrNull())
            val request = buildRequest("/free", "POST", body)
            client.newCall(request).execute().use { response ->
                response.isSuccessful
            }
        } catch (e: Exception) {
            false
        }
    }

    suspend fun fetchHistory(promptId: String? = null): String? = withContext(Dispatchers.IO) {
        try {
            val path = if (promptId != null) "/history/$promptId" else "/history"
            val request = buildRequest(path, "GET")
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else null
            }
        } catch (e: Exception) {
            null
        }
    }

    suspend fun fetchQueue(): String? = withContext(Dispatchers.IO) {
        try {
            // ComfyUI usually exposes GET /queue
            val request = buildRequest("/queue", "GET")
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else null
            }
        } catch (e: Exception) {
            null
        }
    }

    suspend fun uploadImage(bytes: ByteArray, fileName: String, isMask: Boolean = false): String? = withContext(Dispatchers.IO) {
        try {
            val mediaType = "image/png".toMediaTypeOrNull()
            val fileBody = bytes.toRequestBody(mediaType)
            val requestBody = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("image", fileName, fileBody)
                .addFormDataPart("overwrite", "true")
                .build()

            val endpoint = if (isMask) "/upload/mask" else "/upload/image"
            val request = buildRequest(endpoint, "POST", requestBody)
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else null
            }
        } catch (e: Exception) {
            Log.e("ComfyHttpClient", "Error uploading image: ${e.message}")
            null
        }
    }

    // --- ComfyUI Manager Support ---

    suspend fun checkManagerCapability(): Boolean = withContext(Dispatchers.IO) {
        val endpoints = listOf("/customnode/getmappings", "/manager/queue/list")
        for (endpoint in endpoints) {
            try {
                val request = buildRequest(endpoint, "GET")
                Log.d("ComfyUIDebug", "Probing ComfyUI-Manager Request: ${request.url}")
                client.newCall(request).execute().use { response ->
                    val code = response.code
                    val bodyStr = if (response.isSuccessful) response.body?.string() else null
                    val bodyLen = bodyStr?.length ?: 0
                    val preview = if (bodyLen > 0) bodyStr!!.take(500) else "null"
                    Log.d("ComfyUIDebug", "Probing ComfyUI-Manager Response $endpoint: Code $code, Body Length $bodyLen, Preview: $preview")
                    if (response.isSuccessful) {
                        return@withContext true
                    }
                }
            } catch (e: Exception) {
                Log.e("ComfyUIDebug", "Probing ComfyUI-Manager Exception for $endpoint: ${e.message}", e)
            }
        }
        false
    }

    suspend fun managerGetCustomNodes(): String? = withContext(Dispatchers.IO) {
        try {
            val request = buildRequest("/customnode/getmappings", "GET")
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else null
            }
        } catch (e: Exception) {
            null
        }
    }

    suspend fun managerInstallNode(repoUrl: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val payload = JSONObject().apply {
                put("url", repoUrl)
            }
            val body = payload.toString().toRequestBody("application/json".toMediaTypeOrNull())
            val request = buildRequest("/manager/queue/install", "POST", body)
            client.newCall(request).execute().use { response ->
                response.isSuccessful
            }
        } catch (e: Exception) {
            false
        }
    }

    suspend fun managerUninstallNode(repoUrl: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val payload = JSONObject().apply {
                put("url", repoUrl)
            }
            val body = payload.toString().toRequestBody("application/json".toMediaTypeOrNull())
            val request = buildRequest("/manager/queue/uninstall", "POST", body)
            client.newCall(request).execute().use { response ->
                response.isSuccessful
            }
        } catch (e: Exception) {
            false
        }
    }

    suspend fun managerGetInstallStatus(): String? = withContext(Dispatchers.IO) {
        try {
            val request = buildRequest("/manager/queue/status", "GET")
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else null
            }
        } catch (e: Exception) {
            null
        }
    }

    suspend fun managerReboot(): Boolean = withContext(Dispatchers.IO) {
        try {
            val request = buildRequest("/manager/reboot", "POST")
            client.newCall(request).execute().use { response ->
                response.isSuccessful
            }
        } catch (e: Exception) {
            false
        }
    }

    fun buildViewUrl(filename: String, subfolder: String, type: String): String {
        val profile = activeProfile ?: return ""
        var cleanBaseUrl = profile.baseUrl.trim()
        if (!cleanBaseUrl.startsWith("http://", ignoreCase = true) && !cleanBaseUrl.startsWith("https://", ignoreCase = true)) {
            cleanBaseUrl = "http://$cleanBaseUrl"
        }
        while (cleanBaseUrl.endsWith("/")) {
            cleanBaseUrl = cleanBaseUrl.substring(0, cleanBaseUrl.length - 1)
        }
        val viewUrl = "$cleanBaseUrl/view?filename=$filename&subfolder=$subfolder&type=$type"
        // If profile has apiKey or headers, standard Image loaders (like Coil) need an custom Request,
        // we can handle headers in our Coil loader, but returning the basic URL is the standard base.
        return viewUrl
    }
}
