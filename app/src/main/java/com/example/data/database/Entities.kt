package com.example.data.database

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "server_profiles")
data class ServerProfile(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val baseUrl: String,
    val apiKey: String = "",
    val authHeadersJson: String = "{}", // JSON of custom headers
    val isDefault: Boolean = false
)

@Entity(tableName = "saved_workflows")
data class SavedWorkflow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val graphJson: String, // Full serialization of graph
    val thumbnailPath: String? = null
)

@Entity(tableName = "cached_object_info", primaryKeys = ["serverProfileId", "nodeClassName"])
data class CachedObjectInfo(
    val serverProfileId: Long,
    val nodeClassName: String,
    val schemaJson: String, // Individual node schema
    val lastFetchedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "recent_nodes", primaryKeys = ["serverProfileId", "nodeClassName"])
data class RecentNode(
    val serverProfileId: Long,
    val nodeClassName: String,
    val lastUsedAt: Long = System.currentTimeMillis()
)
