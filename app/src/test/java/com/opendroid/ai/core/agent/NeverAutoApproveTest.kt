package com.opendroid.ai.core.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * neverAutoApprove flag: actions that move money or have irreversible
 * consequences must always hit the approval modal in Auto mode.
 */
class NeverAutoApproveTest {

    @Test
    fun `exactly the remaining irreversible actions are flagged`() {
        val flagged = ActionSchema.ALL_ACTIONS.filter { it.neverAutoApprove }.map { it.name }.toSet()
        assertEquals(
            setOf(
                "INSTALL_APP", "RESTART_DEVICE", "DELETE_FILE", "CLEAR_BROWSER_DATA", "DISMISS_NOTIFICATION"
            ),
            flagged
        )
    }

    @Test
    fun `communication sends stay grantable`() {
        assertFalse(ActionSchema.isNeverAutoApprove("SEND_SMS"))
        assertFalse(ActionSchema.isNeverAutoApprove("SEND_TELEGRAM"))
        assertFalse(ActionSchema.isNeverAutoApprove("SEND_WHATSAPP"))
    }

    @Test
    fun `lookup helper matches the flag and tolerates unknown actions`() {
        assertTrue(ActionSchema.isNeverAutoApprove("DELETE_FILE"))
        assertFalse(ActionSchema.isNeverAutoApprove("WEB_SEARCH"))
        assertFalse(ActionSchema.isNeverAutoApprove("NOT_A_REAL_ACTION"))
    }
}
