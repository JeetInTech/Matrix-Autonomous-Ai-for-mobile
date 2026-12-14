package com.opendroid.ai

import com.opendroid.ai.core.agent.FastOfflineCommandRouter
import com.opendroid.ai.core.voice.KokoroTtsEngine
import org.junit.Assert.assertEquals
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
    fun `offline fast path handles core commands and addresses user as Sir`() {
        val openRes = FastOfflineCommandRouter.resolve("Hey Matrix, open WhatsApp")
            as FastOfflineCommandRouter.FastResult.DirectAction
        assertEquals("OPEN_APP", openRes.action)
        assertEquals("WhatsApp", openRes.params["appName"])
        assertTrue(openRes.spokenAck.contains("Sir"))

        val closeRes = FastOfflineCommandRouter.resolve("Mat, close Instagram")
            as FastOfflineCommandRouter.FastResult.DirectAction
        assertEquals("CLOSE_APP", closeRes.action)
        assertEquals("Instagram", openRes.let { closeRes.params["appName"] })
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

        val locationRes = FastOfflineCommandRouter.resolve("what's my current location")
            as FastOfflineCommandRouter.FastResult.DirectAction
        assertEquals("GET_LOCATION", locationRes.action)

        val newsRes = FastOfflineCommandRouter.resolve("latest news about AI")
            as FastOfflineCommandRouter.FastResult.DirectAction
        assertEquals("GET_NEWS", newsRes.action)
        assertEquals("AI", newsRes.params["topic"])

        val timeRes = FastOfflineCommandRouter.resolve("What is the time?", now = Date(1700000000000L))
            as FastOfflineCommandRouter.FastResult.InstantReply
        assertTrue(timeRes.replyText.endsWith("Sir."))

        // Bare "turn off" must NOT accidentally trigger shutdown mid-sentence
        assertNull(FastOfflineCommandRouter.resolve("turn off"))
        val shutRes = FastOfflineCommandRouter.resolve("mat shutdown")
            as FastOfflineCommandRouter.FastResult.DirectAction
        assertEquals("MATRIX_SHUTDOWN", shutRes.action)

        assertNull(FastOfflineCommandRouter.resolve("open whatsapp and tell mom hi"))
        assertNull(FastOfflineCommandRouter.resolve("open clipboard"))
    }

    @Test
    fun `kokoro offline phonemizer normalizes units and encodes Kokoro v1 tokens`() {
        val phonemes = KokoroTtsEngine.textToPhonemes("Yes, Sir. 24°C and 50% humidity.")
        assertTrue(phonemes.isNotEmpty())
        val tokens = KokoroTtsEngine.encodePhonemes(phonemes)
        assertNotNull(tokens)
        assertTrue(tokens.size >= 4)
        assertEquals(0L, tokens.first())
        assertEquals(0L, tokens.last())
    }
}
