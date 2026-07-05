package com.example.data.api

import android.util.Log
import com.example.data.database.ServerProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import okhttp3.*
import org.json.JSONObject
import java.util.concurrent.TimeUnit

sealed interface ComfyEvent {
    data class Status(val queueRemaining: Int) : ComfyEvent
    data class ExecutionStart(val promptId: String) : ComfyEvent
    data class Executing(val nodeId: String?, val promptId: String) : ComfyEvent
    data class Progress(val value: Int, val max: Int, val nodeId: String) : ComfyEvent
    data class Executed(val nodeId: String, val outputJson: String, val promptId: String) : ComfyEvent
    data class ExecutionCached(val nodes: List<String>, val promptId: String) : ComfyEvent
    data class ExecutionError(val nodeId: String, val message: String, val type: String, val traceback: String) : ComfyEvent
    data class ExecutionInterrupted(val promptId: String) : ComfyEvent
    data class ConnectionState(val isConnected: Boolean, val message: String? = null) : ComfyEvent
}

class ComfyWebSocketClient {
    private var client: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(10, TimeUnit.SECONDS)
        .build()

    private var webSocket: WebSocket? = null
    private val _events = MutableSharedFlow<ComfyEvent>(extraBufferCapacity = 100)
    val events: SharedFlow<ComfyEvent> = _events

    private val scope = CoroutineScope(Dispatchers.IO)

    fun connect(profile: ServerProfile, clientId: String) {
        disconnect()

        var base = profile.baseUrl.trim()
        if (!base.startsWith("http://", ignoreCase = true) && !base.startsWith("https://", ignoreCase = true)) {
            base = "http://$base"
        }
        while (base.endsWith("/")) {
            base = base.substring(0, base.length - 1)
        }

        // Map HTTP(S) to WS(S)
        val wsUrl = when {
            base.startsWith("https://", ignoreCase = true) -> {
                base.replaceFirst("https://", "wss://", ignoreCase = true) + "/ws?clientId=$clientId"
            }
            base.startsWith("http://", ignoreCase = true) -> {
                base.replaceFirst("http://", "ws://", ignoreCase = true) + "/ws?clientId=$clientId"
            }
            else -> {
                "ws://$base/ws?clientId=$clientId"
            }
        }

        val requestBuilder = Request.Builder().url(wsUrl)

        // Inject auth headers if present (same as HTTP)
        if (profile.apiKey.isNotEmpty()) {
            requestBuilder.header("Authorization", "Bearer ${profile.apiKey}")
            requestBuilder.header("api-key", profile.apiKey)
        }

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
            Log.e("ComfyWebSocketClient", "Error parsing custom headers: ${e.message}")
        }

        val request = requestBuilder.build()
        Log.d("ComfyWebSocketClient", "Connecting to WebSocket: $wsUrl")

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                scope.launch {
                    _events.emit(ComfyEvent.ConnectionState(true, "Connected"))
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                scope.launch {
                    try {
                        val obj = JSONObject(text)
                        val type = obj.optString("type")
                        val data = obj.optJSONObject("data") ?: return@launch

                        when (type) {
                            "status" -> {
                                val execInfo = data.optJSONObject("status")?.optJSONObject("exec_info")
                                val queueRemaining = execInfo?.optInt("queue_remaining", 0) ?: 0
                                _events.emit(ComfyEvent.Status(queueRemaining))
                            }
                            "execution_start" -> {
                                val promptId = data.optString("prompt_id")
                                _events.emit(ComfyEvent.ExecutionStart(promptId))
                            }
                            "executing" -> {
                                val nodeId = if (data.isNull("node")) null else data.optString("node")
                                val promptId = data.optString("prompt_id")
                                _events.emit(ComfyEvent.Executing(nodeId, promptId))
                            }
                            "progress" -> {
                                val value = data.optInt("value")
                                val max = data.optInt("max")
                                val node = data.optString("node")
                                _events.emit(ComfyEvent.Progress(value, max, node))
                            }
                            "executed" -> {
                                val node = data.optString("node")
                                val output = data.optJSONObject("output")?.toString() ?: "{}"
                                val promptId = data.optString("prompt_id")
                                _events.emit(ComfyEvent.Executed(node, output, promptId))
                            }
                            "execution_cached" -> {
                                val promptId = data.optString("prompt_id")
                                val nodesArr = data.optJSONArray("nodes")
                                val nodes = mutableListOf<String>()
                                if (nodesArr != null) {
                                    for (i in 0 until nodesArr.length()) {
                                        nodes.add(nodesArr.getString(i))
                                    }
                                }
                                _events.emit(ComfyEvent.ExecutionCached(nodes, promptId))
                            }
                            "execution_error" -> {
                                val nodeId = data.optString("node_id")
                                val msg = data.optString("exception_message")
                                val errType = data.optString("exception_type")
                                val tbArr = data.optJSONArray("traceback")
                                val tb = StringBuilder()
                                if (tbArr != null) {
                                    for (i in 0 until tbArr.length()) {
                                        tb.append(tbArr.getString(i)).append("\n")
                                    }
                                }
                                _events.emit(ComfyEvent.ExecutionError(nodeId, msg, errType, tb.toString()))
                            }
                            "execution_interrupted" -> {
                                val promptId = data.optString("prompt_id")
                                _events.emit(ComfyEvent.ExecutionInterrupted(promptId))
                            }
                        }
                    } catch (e: Exception) {
                        Log.e("ComfyWebSocketClient", "Error parsing WebSocket message: ${e.message}")
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                scope.launch {
                    _events.emit(ComfyEvent.ConnectionState(false, "Closing: $reason"))
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                scope.launch {
                    _events.emit(ComfyEvent.ConnectionState(false, "Closed"))
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                scope.launch {
                    _events.emit(ComfyEvent.ConnectionState(false, "Error: ${t.message}"))
                }
            }
        })
    }

    fun disconnect() {
        webSocket?.close(1000, "Normal closure")
        webSocket = null
    }
}
