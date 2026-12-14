package com.opendroid.ai.core.agent

import com.opendroid.ai.data.models.AutoMode
import com.opendroid.ai.data.models.Plan
import com.opendroid.ai.data.models.PlanStep

/**
 * Pure decision logic for Auto mode (upstream issue 18 spec, YOLO semantics
 * revised per #52 discussion). Mixed plans are all-or-nothing in AUTO: a plan
 * auto-runs only when EVERY step's action is granted and none is
 * neverAutoApprove. YOLO is all-in by owner decision — the user opted out of
 * every approval gate, including the neverAutoApprove guard. No mid-plan pause
 * states — a blocked plan falls back to the normal PlanProposed gate whole.
 */
object AutoApprovalPolicy {

    /**
     * [userText] is the request the plan answers. In AUTO, a conditional request
     * ("if it rains, text my wife …") whose plan acts before any step checks the
     * condition is proposed instead: re-evaluation only runs after a step, so
     * nothing could stop that first action.
     */
    fun shouldAutoApprove(mode: AutoMode, granted: Set<String>, plan: Plan, userText: String = ""): Boolean = when (mode) {
        AutoMode.OFF -> false
        AutoMode.YOLO -> true
        AutoMode.AUTO -> plan.steps
            .flatMap {
                step -> listOfNotNull(step.action.takeIf { it.isNotBlank() }, step.fallback.takeIf { it.isNotBlank() })
            }
            .none { ActionSchema.isNeverAutoApprove(it) || it !in granted } &&
            !(IntentClassifier.hasConditionalMarker(userText) && actsBeforeChecking(plan.steps))
    }

    /** True when the plan's first step is an action rather than a step that reads data. */
    internal fun actsBeforeChecking(steps: List<PlanStep>): Boolean {
        val first = steps.sortedBy { it.order }.firstOrNull { it.action.isNotBlank() } ?: return false
        return first.action.uppercase() !in CONDITION_CHECK_ACTIONS
    }

    /** Steps that can check a condition: data producers, plus the notification read rule 5 of the planning prompt names. */
    private val CONDITION_CHECK_ACTIONS = PlanValidator.DATA_PRODUCING_ACTIONS + "READ_NOTIFICATIONS"

    /**
     * Distinct actions (in step order) that keep this plan from auto-running.
     * Includes each step's non-blank [PlanStep.fallback] — AgentLoop executes
     * fallbacks on primary failure, so they must pass the same allowlist gate.
     */
    fun blockedActions(granted: Set<String>, steps: List<PlanStep>): List<String> =
        steps.flatMap { step ->
            listOfNotNull(step.action.takeIf { it.isNotBlank() }, step.fallback.takeIf { it.isNotBlank() })
        }
            .distinct()
            .filter { it !in granted || ActionSchema.isNeverAutoApprove(it) }

    /** Only known, non-neverAutoApprove actions may ever be granted. */
    fun isGrantable(actionName: String): Boolean =
        ActionSchema.ALL_ACTIONS.any { it.name == actionName } && !ActionSchema.isNeverAutoApprove(actionName)

    /**
     * Sensitive or externally consequential actions that still ask for explicit confirmation
     * in default autonomous mode unless the user explicitly enables YOLO.
     */
    val SENSITIVE_APPROVAL_ACTIONS: Set<String> = setOf(
        "WRITE_FILE", "COPY_FILE", "MOVE_FILE", "SAVE_SENSITIVE_INFO",
        "DISMISS_NOTIFICATION", "INSTALL_APP"
    )

    /**
     * Safe, reversible, explicitly requested mobile capabilities allowed to execute
     * autonomously by default (without nagging "Say approve to run").
     * Includes explicit CALL / SMS / WhatsApp / Telegram when directly asked by the owner,
     * while conditional background triggers still require confirmation.
     */
    val AUTONOMOUS_DEFAULT_GRANTS: Set<String> = com.opendroid.ai.data.models.AutoMode.DEFAULT_GRANTS + setOf(
        "OPEN_APP", "CLOSE_APP", "GO_BACK", "GO_HOME", "SWITCH_APP", "GET_ACTIVE_APP",
        "LOCK_SCREEN", "TAKE_SCREENSHOT",
        "TOGGLE_WIFI", "TOGGLE_BLUETOOTH", "TOGGLE_MOBILE_DATA", "TOGGLE_HOTSPOT",
        "TOGGLE_AUTO_BRIGHTNESS",
        "MAKE_CALL", "ANSWER_INCOMING_CALL", "END_ACTIVE_CALL",
        "SEND_SMS", "SEND_WHATSAPP", "SEND_WHATSAPP_GROUP", "SEND_TELEGRAM", "OPEN_TELEGRAM",
        "SET_ALARM", "SET_TIMER",
        "CREATE_CALENDAR_EVENT", "SET_REMINDER", "CREATE_TASK",
        "LIST_CALENDAR_TODAY", "LIST_CALENDAR_WEEK",
        "ADD_NOTE", "READ_NOTES", "READ_AND_REMEMBER_SCREEN",
        "RECALL_MEMORY", "QUERY_KNOWLEDGE_GRAPH", "UPDATE_PREFERENCE", "FORGET_MEMORY",
        "PLAY_MUSIC", "PAUSE_MUSIC", "RESUME_MUSIC", "NEXT_TRACK", "PREV_TRACK",
        "SET_VOLUME_MUSIC", "PLAY_YOUTUBE",
        "GET_DIRECTIONS", "CHECK_TRAFFIC", "CHECK_FLIGHT", "TRACK_DELIVERY",
        "GET_LOCATION", "GET_NEWS", "SUMMARIZE_URL", "FACT_CHECK",
        "OPEN_BROWSER", "OPEN_URL", "CHECK_APP", "CHECK_HARDWARE", "CHECK_PERMISSION",
        "DISPLAY_INFO", "ASK_USER", "VERIFY_CONTACT", "READ_NOTIFICATIONS"
    )

    /**
     * Default autonomous-execution decision for AgentLoop:
     * - Explicit AutoMode.OFF: always ask approval for LLM-planned actions.
     * - Explicit AutoMode.YOLO or legacy autoConfirmPlans: always execute.
     * - Explicit AutoMode.AUTO or unset (null): execute all ordinary reversible actions in
     *   [AUTONOMOUS_DEFAULT_GRANTS] automatically; still require approval for sensitive sends,
     *   writes, payments, deletes, and neverAutoApprove actions.
     */
    fun shouldExecuteAutonomously(
        explicitMode: AutoMode?,
        legacyAutoConfirm: Boolean,
        explicitGrantedActions: Set<String>?,
        plan: Plan,
        userText: String = ""
    ): Boolean {
        val effectiveMode = when {
            explicitMode != null -> explicitMode
            legacyAutoConfirm -> AutoMode.YOLO
            else -> AutoMode.AUTO
        }
        if (effectiveMode == AutoMode.OFF) return false
        if (effectiveMode == AutoMode.YOLO) return true

        val effectiveGrants = explicitGrantedActions ?: AUTONOMOUS_DEFAULT_GRANTS
        val allSteps = plan.steps.flatMap { step ->
            listOfNotNull(step.action.takeIf { it.isNotBlank() }, step.fallback.takeIf { it.isNotBlank() })
        }
        val allowSet = effectiveGrants + if (explicitGrantedActions == null) emptySet() else AUTONOMOUS_DEFAULT_GRANTS.filter {
            it !in SENSITIVE_APPROVAL_ACTIONS && !ActionSchema.isNeverAutoApprove(it)
        }
        val permitted = allSteps.none { ActionSchema.isNeverAutoApprove(it) || it !in allowSet }
        return permitted && !(IntentClassifier.hasConditionalMarker(userText) && actsBeforeChecking(plan.steps))
    }
}
