package com.example.data.database

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface ServerProfileDao {
    @Query("SELECT * FROM server_profiles ORDER BY name ASC")
    fun getAllProfiles(): Flow<List<ServerProfile>>

    @Query("SELECT * FROM server_profiles WHERE isDefault = 1 LIMIT 1")
    suspend fun getDefaultProfile(): ServerProfile?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProfile(profile: ServerProfile): Long

    @Update
    suspend fun updateProfile(profile: ServerProfile)

    @Delete
    suspend fun deleteProfile(profile: ServerProfile)

    @Query("UPDATE server_profiles SET isDefault = 0")
    suspend fun clearDefaultProfiles()

    @Transaction
    suspend fun setDefaultProfile(profileId: Long) {
        clearDefaultProfiles()
        QuerySetDefault(profileId)
    }

    @Query("UPDATE server_profiles SET isDefault = 1 WHERE id = :profileId")
    suspend fun QuerySetDefault(profileId: Long)
}

@Dao
interface SavedWorkflowDao {
    @Query("SELECT * FROM saved_workflows ORDER BY updatedAt DESC")
    fun getAllWorkflows(): Flow<List<SavedWorkflow>>

    @Query("SELECT * FROM saved_workflows WHERE id = :id")
    suspend fun getWorkflowById(id: Long): SavedWorkflow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWorkflow(workflow: SavedWorkflow): Long

    @Delete
    suspend fun deleteWorkflow(workflow: SavedWorkflow)
}

@Dao
interface CachedObjectInfoDao {
    @Query("SELECT * FROM cached_object_info WHERE serverProfileId = :serverProfileId")
    fun getCachedInfoForServer(serverProfileId: Long): Flow<List<CachedObjectInfo>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCachedInfos(infos: List<CachedObjectInfo>)

    @Query("DELETE FROM cached_object_info WHERE serverProfileId = :serverProfileId")
    suspend fun clearCacheForServer(serverProfileId: Long)
}

@Dao
interface RecentNodeDao {
    @Query("SELECT * FROM recent_nodes WHERE serverProfileId = :serverProfileId ORDER BY lastUsedAt DESC LIMIT 15")
    fun getRecentNodes(serverProfileId: Long): Flow<List<RecentNode>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRecentNode(recentNode: RecentNode)
}
