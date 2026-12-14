package com.opendroid.ai.core.agent

import com.opendroid.ai.actions.base.ActionResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MatrixResponseControllerTest {

    @Test
    fun `only one final response is authorized per turn`() {
        val spoken = mutableListOf<String>()
        var stops = 0
        val controller = MatrixResponseController(
            speak = { spoken.add(it) },
            stopSpeaking = { stops++ }
        )

        val turnId = controller.beginTurn()
        assertEquals(1, stops)

        assertTrue(controller.speakFinal(turnId, "LinkedIn is open, Sir."))
        assertFalse(controller.speakFinal(turnId, "Done, Sir."))
        assertTrue(controller.hasSpokenFinal(turnId))
        assertEquals(listOf("LinkedIn is open, Sir."), spoken)
    }

    @Test
    fun `starting a new turn invalidates older turn speech`() {
        val spoken = mutableListOf<String>()
        val controller = MatrixResponseController(
            speak = { spoken.add(it) },
            stopSpeaking = {}
        )

        val oldTurn = controller.beginTurn()
        val newTurn = controller.beginTurn()

        assertFalse(controller.speakFinal(oldTurn, "Stale reply"))
        assertTrue(controller.speakFinal(newTurn, "LinkedIn is closed, Sir."))
        assertEquals(listOf("LinkedIn is closed, Sir."), spoken)
    }

    @Test
    fun `interim prompt does not consume final turn response slot`() {
        val spoken = mutableListOf<String>()
        val controller = MatrixResponseController(
            speak = { spoken.add(it) },
            stopSpeaking = {}
        )

        val turnId = controller.beginTurn()
        assertTrue(controller.speakPrompt(turnId, "Which contact did you mean, Sir?"))
        assertFalse(controller.hasSpokenFinal(turnId))
        assertTrue(controller.speakFinal(turnId, "Calling Maa, Sir."))
        assertEquals(
            listOf("Which contact did you mean, Sir?", "Calling Maa, Sir."),
            spoken
        )
    }

    @Test
    fun `formatDirectOutcome yields consistent single Jarvis replies`() {
        assertEquals(
            "LinkedIn is open, Sir.",
            MatrixResponseController.formatDirectOutcome(
                "OPEN_APP",
                mapOf("appName" to "LinkedIn"),
                ActionResult(true, "Opened LinkedIn", null)
            )
        )
        assertEquals(
            "I couldn't close LinkedIn, Sir. Accessibility permission may be required.",
            MatrixResponseController.formatDirectOutcome(
                "CLOSE_APP",
                mapOf("appName" to "LinkedIn"),
                ActionResult(false, null, "Accessibility permission may be required to close apps.")
            )
        )
        assertEquals(
            "The dialer is open for Maa, Sir. Tap Call, or enable Phone permission in Settings.",
            MatrixResponseController.formatDirectOutcome(
                "MAKE_CALL",
                mapOf("contact" to "Maa"),
                ActionResult.PendingUserAction("The dialer is open. Tap Call to place the call.")
            )
        )
    }
}
