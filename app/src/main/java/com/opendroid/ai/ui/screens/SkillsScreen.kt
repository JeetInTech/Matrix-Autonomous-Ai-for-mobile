package com.opendroid.ai.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opendroid.ai.core.agent.MatrixSkillRegistry
import com.opendroid.ai.ui.theme.*

@Composable
fun SkillsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { MatrixSkillRegistry.ensureLoaded(context) }

    val builtIns by MatrixSkillRegistry.builtInSkills.collectAsState()
    val customs by MatrixSkillRegistry.customSkills.collectAsState()

    var showAssignDialog by remember { mutableStateOf(false) }
    var triggerInput by remember { mutableStateOf("") }
    var selectedAction by remember { mutableStateOf("OPEN_APP") }
    var targetInput by remember { mutableStateOf("") }
    var replyInput by remember { mutableStateOf("") }

    val availableActions = listOf(
        "OPEN_APP" to "Open App",
        "MAKE_CALL" to "Call Contact",
        "WEB_SEARCH" to "Web Search",
        "LOCK_SCREEN" to "Lock Phone",
        "TOGGLE_FLASHLIGHT" to "Flashlight",
        "QUICK_REPLY" to "Instant Reply"
    )

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(DarkBackground)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(CardBackground)
                    .border(1.dp, BorderColor, RoundedCornerShape(16.dp))
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Fast Skills Router (0 ms)",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary
                    )
                    Text(
                        text = "Assign voice triggers directly to actions & replies",
                        fontSize = 12.sp,
                        color = TextSecondary
                    )
                }
                Button(
                    onClick = { showAssignDialog = true },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TextPrimary,
                        contentColor = DarkBackground
                    ),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Assign", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (customs.isNotEmpty()) {
            item {
                Text(
                    text = "ASSIGNED SKILLS",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextSecondary,
                    letterSpacing = 1.sp,
                    modifier = Modifier.padding(top = 4.dp, start = 4.dp)
                )
            }
            items(customs, key = { it.id }) { skill ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(CardBackground)
                        .border(1.dp, BorderColor, RoundedCornerShape(16.dp))
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "\"${skill.triggerPhrase}\" → ${skill.action}",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = TextPrimary
                        )
                        val detail = listOfNotNull(
                            skill.paramValue.takeIf { it.isNotBlank() }?.let { "Target: $it" },
                            skill.spokenAck.takeIf { it.isNotBlank() }?.let { "Say: $it" }
                        ).joinToString(" • ")
                        if (detail.isNotBlank()) {
                            Text(text = detail, fontSize = 12.sp, color = TextSecondary)
                        }
                    }
                    Switch(
                        checked = skill.enabled,
                        onCheckedChange = { MatrixSkillRegistry.toggleCustomSkill(context, skill.id, it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = DarkBackground,
                            checkedTrackColor = TextPrimary,
                            uncheckedThumbColor = TextSecondary,
                            uncheckedTrackColor = BorderColor
                        )
                    )
                    IconButton(onClick = { MatrixSkillRegistry.deleteCustomSkill(context, skill.id) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = AccentRed)
                    }
                }
            }
        }

        item {
            Text(
                text = "BUILT-IN SKILLS",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextSecondary,
                letterSpacing = 1.sp,
                modifier = Modifier.padding(top = 4.dp, start = 4.dp)
            )
        }

        items(builtIns, key = { it.id }) { skill ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(CardBackground)
                    .border(1.dp, BorderColor, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = skill.title,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextPrimary
                    )
                    Text(
                        text = "${skill.triggerSummary} → ${skill.targetAction}",
                        fontSize = 12.sp,
                        color = TextSecondary
                    )
                }
                Switch(
                    checked = skill.enabled,
                    onCheckedChange = { MatrixSkillRegistry.setBuiltInEnabled(context, skill.id, it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = DarkBackground,
                        checkedTrackColor = TextPrimary,
                        uncheckedThumbColor = TextSecondary,
                        uncheckedTrackColor = BorderColor
                    )
                )
            }
        }
    }

    if (showAssignDialog) {
        AlertDialog(
            onDismissRequest = { showAssignDialog = false },
            containerColor = CardBackground,
            title = { Text("Assign Skill", color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = triggerInput,
                        onValueChange = { triggerInput = it },
                        label = { Text("When I say (e.g. open insta)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Allot to action:", fontSize = 12.sp, color = TextSecondary)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        availableActions.chunked(2).forEach { pair ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                pair.forEach { (code, label) ->
                                    val selected = selectedAction == code
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (selected) TextPrimary else DarkBackground)
                                            .border(1.dp, BorderColor, RoundedCornerShape(10.dp))
                                            .clickable { selectedAction = code }
                                            .padding(vertical = 8.dp, horizontal = 10.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = label,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (selected) DarkBackground else TextPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (selectedAction !in setOf("LOCK_SCREEN", "TOGGLE_FLASHLIGHT")) {
                        OutlinedTextField(
                            value = targetInput,
                            onValueChange = { targetInput = it },
                            label = {
                                Text(
                                    when (selectedAction) {
                                        "OPEN_APP" -> "App name (e.g. Instagram)"
                                        "MAKE_CALL" -> "Contact name or number"
                                        "WEB_SEARCH" -> "Search query"
                                        else -> "Reply text"
                                    }
                                )
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    OutlinedTextField(
                        value = replyInput,
                        onValueChange = { replyInput = it },
                        label = { Text("Spoken confirmation (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        MatrixSkillRegistry.addCustomSkill(
                            context = context,
                            triggerPhrase = triggerInput,
                            action = selectedAction,
                            paramValue = targetInput,
                            spokenAck = replyInput
                        )
                        triggerInput = ""
                        targetInput = ""
                        replyInput = ""
                        showAssignDialog = false
                    },
                    enabled = triggerInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = TextPrimary, contentColor = DarkBackground)
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAssignDialog = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }
}
