package com.opendroid.ai

import com.opendroid.ai.core.agent.FastOfflineCommandRouter
import com.opendroid.ai.core.voice.GeminiLiveVoiceClient
import com.opendroid.ai.core.voice.KokoroTtsEngine
import com.opendroid.ai.core.voice.WakeWordDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MatrixIntegrationTest {

    @Test
    fun `wake word matches Matrix and Mat without false positives`() {
        assertTrue(WakeWordDetector.matchesWakeWord("Hey Matrix"))
        assertTrue(WakeWordDetector.matchesWakeWord("Matrix open WhatsApp"))
        assertTrue(WakeWordDetector.matchesWakeWord("Mat"))
        assertTrue(WakeWordDetector.matchesWakeWord("Hey Mat call dad"))

        assertFalse(WakeWordDetector.matchesWakeWord("What does it matter"))
        assertFalse(WakeWordDetector.matchesWakeWord("Change the format"))
        assertFalse(WakeWordDetector.matchesWakeWord("Automatic mode"))
    }

    @Test
    fun `offline fast path handles core commands and addresses user as Sir`() {
        val openRes = FastOfflineCommandRouter.resolve("Hey Matrix, open WhatsApp")
            as FastOfflineCommandRouter.FastResult.DirectAction
        assertEquals("OPEN_APP", openRes.action)
        assertEquals("WhatsApp", openRes.params["appName"])
        assertTrue(openRes.spokenAck.contains("Sir"))

        val closeRes = FastOfflineCommandRouter.resolve("Mat, close Instagram")
            as FastOfflineCommandRouter.FastResult.DirectAction
        assertEquals("CLOSE_APP", closeRes.action)
        assertEquals("Instagram", closeRes.params["appName"])
        assertTrue(closeRes.spokenAck.contains("Sir"))

        val callRes = FastOfflineCommandRouter.resolve("Call Dad")
            as FastOfflineCommandRouter.FastResult.DirectAction
        assertEquals("MAKE_CALL", callRes.action)
        assertEquals("Dad", callRes.params["contact"])
        assertTrue(callRes.spokenAck.contains("Sir"))

        val searchRes = FastOfflineCommandRouter.resolve("search SpaceX launch")
            as FastOfflineCommandRouter.FastResult.DirectAction
        assertEquals("WEB_SEARCH", searchRes.action)
        assertEquals("SpaceX launch", searchRes.params["query"])
        assertTrue(searchRes.spokenAck.contains("Sir"))

        val timeRes = FastOfflineCommandRouter.resolve("What is the time?", now = Date(1700000000000L))
            as FastOfflineCommandRouter.FastResult.InstantReply
        assertTrue(timeRes.replyText.endsWith("Sir."))

        assertNull(FastOfflineCommandRouter.resolve("open whatsapp and tell mom hi"))
        assertNull(FastOfflineCommandRouter.resolve("open clipboard"))
    }

    @Test
    fun `gemini live setup frame includes Matrix Sir persona and device action tool`() {
        val setup = GeminiLiveVoiceClient.buildSetupMessage()
        assertTrue(setup.contains("Matrix"))
        assertTrue(setup.contains("Sir"))
        assertTrue(setup.contains("execute_device_action"))
        assertTrue(setup.contains("AUDIO"))
        assertTrue(setup.contains("OPEN_APP"))
        assertTrue(setup.contains("MAKE_CALL"))
    }

    @Test
    fun `kokoro offline phonemizer encodes Kokoro v1 vocabulary tokens`() {
        val phonemes = KokoroTtsEngine.textToPhonemes("Yes, Sir. Matrix ready.")
        assertTrue(phonemes.isNotEmpty())
        val tokens = KokoroTtsEngine.encodePhonemes(phonemes)
        assertNotNull(tokens)
        assertTrue(tokens.size >= 4)
        assertEquals(0L, tokens.first())
        assertEquals(0L, tokens.last())
    }
}
