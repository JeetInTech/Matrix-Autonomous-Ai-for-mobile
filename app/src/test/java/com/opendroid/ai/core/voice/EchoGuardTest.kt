package com.opendroid.ai.core.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EchoGuardTest {

    @Test
    fun `identical or near-verbatim recent assistant speech is flagged as echo`() {
        val guard = EchoGuard()
        val now = 100_000L
        guard.recordSpoken("Hello, Sir. How can I help?", nowMs = now)

        assertTrue(guard.isSelfTranscription("Hello Sir, how can I help", nowMs = now + 1200L))
        assertFalse(guard.isSelfTranscription("Open LinkedIn", nowMs = now + 1200L))
    }

    @Test
    fun `expired echo outside window is accepted`() {
        val guard = EchoGuard(windowMs = 25_000L)
        val now = 10_000L
        guard.recordSpoken("Hello, Sir. How can I help?", nowMs = now)

        assertFalse(guard.isSelfTranscription("Hello, Sir. How can I help?", nowMs = now + 30_000L))
    }

    @Test
    fun `short assistant reply does not swallow longer user question`() {
        val guard = EchoGuard()
        val now = 50_000L
        guard.recordSpoken("Four", nowMs = now)

        assertFalse(guard.isSelfTranscription("What is four times five billion?", nowMs = now + 500L))
    }
}
