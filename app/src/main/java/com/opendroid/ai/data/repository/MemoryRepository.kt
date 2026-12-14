package com.opendroid.ai.data.repository

import com.opendroid.ai.data.db.dao.MemoryDao
import com.opendroid.ai.data.db.dao.TaskHistoryDao
import com.opendroid.ai.data.db.entities.MemoryEntity
import com.opendroid.ai.data.db.entities.TaskHistoryEntity
import com.opendroid.ai.data.models.Memory
import com.opendroid.ai.data.models.MemoryType
import com.opendroid.ai.core.memory.ExecutionHistoryPrivacy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MemoryRepository @Inject constructor(
    private val memoryDao: MemoryDao,
    private val taskHistoryDao: TaskHistoryDao
) {
    private val json = Json { ignoreUnknownKeys = true }

    // Memory operations
    val allMemories: Flow<List<Memory>> = memoryDao.getAllMemoriesFlow().map { entities ->
        entities.map { entity ->
            Memory(
                key = entity.key,
                value = entity.value,
                type = MemoryType.valueOf(entity.type),
                timestamp = entity.timestamp
            )
        }
    }

    suspend fun getMemoriesByType(type: MemoryType): List<Memory> {
        return memoryDao.getMemoriesByType(type.name).map { entity ->
            Memory(
                key = entity.key,
                value = entity.value,
                type = MemoryType.valueOf(entity.type),
                timestamp = entity.timestamp
            )
        }
    }

    suspend fun getValidMemoriesByType(type: MemoryType): List<Memory> {
        return memoryDao.getValidMemoriesByType(type.name).map { entity ->
            Memory(
                key = entity.key,
                value = entity.value,
                type = MemoryType.valueOf(entity.type),
                timestamp = entity.timestamp
            )
        }
    }

    suspend fun saveMemory(memory: Memory) {
        memoryDao.insertOrUpdateMemory(
            MemoryEntity(
                key = memory.key,
                value = memory.value,
                type = memory.type.name,
                timestamp = memory.timestamp
            )
        )
    }

    suspend fun getMemory(key: String): Memory? {
        val entity = memoryDao.getMemoryByKey(key) ?: return null
        return Memory(
            key = entity.key,
            value = entity.value,
            type = MemoryType.valueOf(entity.type),
            timestamp = entity.timestamp
        )
    }

    suspend fun deleteMemory(key: String) {
        memoryDao.deleteMemory(key)
    }

    suspend fun clearMemoryByType(type: MemoryType) {
        memoryDao.clearMemoryByType(type.name)
    }

    suspend fun getMemoriesByKeyPrefix(prefix: String): List<Memory> {
        return memoryDao.getMemoriesByKeyPrefix(prefix).map { entity ->
            Memory(
                key = entity.key,
                value = entity.value,
                type = MemoryType.valueOf(entity.type),
                timestamp = entity.timestamp
            )
        }
    }

    suspend fun deleteExpiredMemories() {
        memoryDao.deleteExpiredMemories()
    }

    // Task History operations
    val taskHistory: Flow<List<TaskHistoryEntity>> = taskHistoryDao.getTaskHistoryFlow()

    suspend fun logTaskExecution(
        stepId: String,
        planId: String,
        description: String,
        actionType: String,
        params: Map<String, String>,
        success: Boolean,
        resultData: String?,
        errorMessage: String?
    ) {
        val safeParams = ExecutionHistoryPrivacy.sanitizeParams(actionType, params)
        val paramsJson = json.encodeToString(safeParams)
        taskHistoryDao.insertHistory(
            TaskHistoryEntity(
                stepId = stepId,
                planId = planId,
                description = ExecutionHistoryPrivacy.sanitizeDescription(actionType, description),
                actionType = actionType,
                paramsJson = paramsJson,
                success = success,
                resultData = resultData?.let(com.opendroid.ai.core.crash.CrashLogRedactor::redact),
                errorMessage = errorMessage?.let(com.opendroid.ai.core.crash.CrashLogRedactor::redact)
            )
        )
    }
}
