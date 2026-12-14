package com.opendroid.ai.core.voice

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.opendroid.ai.core.security.CredentialStoreResult
import com.opendroid.ai.core.security.ProviderCredentialId
import com.opendroid.ai.core.security.ProviderCredentialRecoveryState
import com.opendroid.ai.core.security.ProviderCredentialStore
import com.opendroid.ai.data.repository.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files
import java.util.concurrent.Executors

class TtsTestApplication : Application()

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TtsTestApplication::class)
class TextToSpeechEngineTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val speechThread = Executors.newSingleThreadExecutor()

    @After
    fun tearDown() {
        speechThread.shutdownNow()
    }

    @Test
    fun `kokoro only tts engine speaks and stops cleanly without elevenlabs or system tts`() {
        val storeFile = Files.createTempFile("tts-settings", ".preferences_pb").toFile()
        val repo = SettingsRepository(
            dataStore = PreferenceDataStoreFactory.create(
                scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
                produceFile = { storeFile }
            ),
            providerCredentialStore = object : ProviderCredentialStore {
                override val recoveryState: StateFlow<ProviderCredentialRecoveryState> =
                    MutableStateFlow(ProviderCredentialRecoveryState.Ready)
                override fun readProviderApiKeys(): CredentialStoreResult<Map<String, String>> =
                    CredentialStoreResult.Success(emptyMap())
                override fun read(credential: ProviderCredentialId): CredentialStoreResult<String?> =
                    CredentialStoreResult.Success(null)
                override fun write(credential: ProviderCredentialId, value: String): CredentialStoreResult<Unit> =
                    CredentialStoreResult.Success(Unit)
                override fun remove(credential: ProviderCredentialId): CredentialStoreResult<Unit> =
                    CredentialStoreResult.Success(Unit)
                override fun migrateLegacyCredentials(): CredentialStoreResult<Unit> =
                    CredentialStoreResult.Success(Unit)
                override fun resetForReentry(): CredentialStoreResult<Unit> =
                    CredentialStoreResult.Success(Unit)
            },
            runStartupMigration = false
        )
        val engine = TextToSpeechEngine(
            context = context,
            settingsRepository = repo,
            dispatcher = speechThread.asCoroutineDispatcher()
        )
        val id = engine.speak("Hello Sir.")
        assertTrue(id.isNotBlank())
        engine.stop()
        engine.destroy()
    }
}
