package com.opendroid.ai.core.agent

import com.opendroid.ai.data.models.AutoMode
import com.opendroid.ai.data.models.Plan
import com.opendroid.ai.data.models.PlanStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutonomousAutonomyTest {

    private fun planFor(vararg actions: String) = Plan(
        planId = "p-auto",
        goal = "test",
        estimatedDuration = "5s",
        estimatedSteps = actions.size,
        steps = actions.mapIndexed { idx, action ->
            PlanStep(
                stepId = "s${idx + 1}",
                order = idx + 1,
                description = action,
                action = action,
                params = emptyMap()
            )
        }
    )

    @Test
    fun `ordinary reversible and explicit comms commands run autonomously by default without prompt`() {
        listOf(
            "GET_WEATHER", "WEB_SEARCH", "OPEN_APP", "CLOSE_APP",
            "TOGGLE_FLASHLIGHT", "TOGGLE_BLUETOOTH", "TOGGLE_WIFI",
            "TAKE_SCREENSHOT", "SET_BRIGHTNESS", "SET_VOLUME", "MAKE_CALL",
            "ANSWER_INCOMING_CALL", "SEND_SMS", "SEND_WHATSAPP", "SEND_TELEGRAM",
            "SET_REMINDER", "CREATE_CALENDAR_EVENT",
            "LIST_CALENDAR_TODAY", "UPDATE_PREFERENCE", "RECALL_MEMORY", "FORGET_MEMORY"
        ).forEach { action ->
            assertTrue(
                "Expected $action to execute autonomously",
                AutoApprovalPolicy.shouldExecuteAutonomously(
                    explicitMode = null,
                    legacyAutoConfirm = false,
                    explicitGrantedActions = null,
                    plan = planFor(action)
                )
            )
        }
    }

    @Test
    fun `destructive or money actions still ask confirmation by default`() {
        listOf(
            "PAY_UPI", "DELETE_FILE", "DELETE_MACRO", "INSTALL_APP", "RESTART_DEVICE"
        ).forEach { action ->
            assertFalse(
                "Expected $action to require explicit confirmation",
                AutoApprovalPolicy.shouldExecuteAutonomously(
                    explicitMode = null,
                    legacyAutoConfirm = false,
                    explicitGrantedActions = null,
                    plan = planFor(action)
                )
            )
        }
    }

    @Test
    fun `explicit AutoMode OFF still prompts for plans`() {
        assertFalse(
            AutoApprovalPolicy.shouldExecuteAutonomously(
                explicitMode = AutoMode.OFF,
                legacyAutoConfirm = false,
                explicitGrantedActions = null,
                plan = planFor("GET_WEATHER")
            )
        )
    }

    @Test
    fun `fast router matches new autonomous voice commands in zero ms`() {
        assertEquals(
            "GET_WEATHER",
            (FastOfflineCommandRouter.resolve("How is the weather today?") as FastOfflineCommandRouter.FastResult.DirectAction).action
        )
        assertEquals(
            "ANSWER_INCOMING_CALL",
            (FastOfflineCommandRouter.resolve("Matrix, answer the call") as FastOfflineCommandRouter.FastResult.DirectAction).action
        )
        assertEquals(
            "GO_BACK",
            (FastOfflineCommandRouter.resolve("go back") as FastOfflineCommandRouter.FastResult.DirectAction).action
        )
        assertEquals(
            "UPDATE_PREFERENCE",
            (FastOfflineCommandRouter.resolve("Remember that I prefer working at night") as FastOfflineCommandRouter.FastResult.DirectAction).action
        )
        assertEquals(
            "FORGET_MEMORY",
            (FastOfflineCommandRouter.resolve("Forget that preference") as FastOfflineCommandRouter.FastResult.DirectAction).action
        )
        assertEquals(
            "LIST_CALENDAR_TODAY",
            (FastOfflineCommandRouter.resolve("What's on my calendar today?") as FastOfflineCommandRouter.FastResult.DirectAction).action
        )
        val defaultMusic = FastOfflineCommandRouter.resolve("Play Kesariya") as FastOfflineCommandRouter.FastResult.DirectAction
        assertEquals("PLAY_MUSIC", defaultMusic.action)
        assertEquals("brave_youtube", defaultMusic.params["app"])
        assertEquals("Kesariya", defaultMusic.params["query"])

        val explicitSpotify = FastOfflineCommandRouter.resolve("Open Spotify and play Daft Punk") as FastOfflineCommandRouter.FastResult.DirectAction
        assertEquals("PLAY_MUSIC", explicitSpotify.action)
        assertEquals("spotify", explicitSpotify.params["app"])
        assertEquals("Daft Punk", explicitSpotify.params["query"])
    }
}
