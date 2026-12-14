package com.opendroid.ai.core.memory.graph

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.opendroid.ai.core.agent.DeviceStateProvider
import com.opendroid.ai.core.memory.NotificationIntelligence
import com.opendroid.ai.core.memory.WorkingMemory
import com.opendroid.ai.core.security.SensitiveMemoryStore
import com.opendroid.ai.data.db.MigrationTestApplication
import com.opendroid.ai.data.db.OpenDroidDatabase
import com.opendroid.ai.data.repository.MemoryRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = MigrationTestApplication::class)
class PersonalGrowthEngineClearTierTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val database = Room.inMemoryDatabaseBuilder(context, OpenDroidDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    private val memoryDao = database.memoryDao()
    private val sensitiveStore = object : SensitiveMemoryStore {
        private val store = mutableMapOf<String, String>()
        override fun read(key: String) = store[key]
        override fun write(key: String, value: String) = true.also { store[key] = value }
        override fun remove(key: String) = store.remove(key) != null
        override fun listKeys() = store.keys.toSet()
        override fun getAllDecrypted() = store.toMap()
        override fun clearAll() = true.also { store.clear() }
    }
    private val memoryRepository = MemoryRepository(
        memoryDao = memoryDao,
        taskHistoryDao = database.taskHistoryDao()
    )
    private val engine = PersonalGrowthEngine(
        memoryRepository = memoryRepository,
        sensitiveMemoryStore = sensitiveStore,
        workingMemory = WorkingMemory(context, DeviceStateProvider(context)),
        notificationIntelligence = NotificationIntelligence(database.notificationDao(), memoryRepository)
    )

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `clearing the sensitive tier also removes the plaintext label nodes`() = runBlocking {
        engine.recordSensitiveSecret("bank_pin", "1234", "Bank PIN")
        engine.recordSensitiveSecret("door_code", "9876", "Door code")
        engine.recordExplicitMemory("Favourite colour", "Blue")

        engine.clearTier(MemoryTier.SENSITIVE)

        val snapshot = engine.getSnapshot()
        assertTrue(snapshot.getNodesByTier(MemoryTier.SENSITIVE).isEmpty())
        assertTrue(memoryDao.getMemoriesByKeyPrefix("pkg_node_sensitive_").isEmpty())
        assertTrue(sensitiveStore.listKeys().isEmpty())
        assertEquals(1, snapshot.getNodesByTier(MemoryTier.LONG_TERM).size)
    }
}
