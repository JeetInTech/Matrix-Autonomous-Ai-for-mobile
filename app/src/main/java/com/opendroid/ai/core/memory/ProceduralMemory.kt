package com.opendroid.ai.core.memory

import com.opendroid.ai.data.repository.MemoryRepository
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ProceduralMemory @Inject constructor(
    @Suppress("UNUSED_PARAMETER") private val memoryRepository: MemoryRepository
)
