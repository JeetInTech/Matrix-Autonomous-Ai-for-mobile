package com.opendroid.ai.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opendroid.ai.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpCenterScreen(
    onNavigateBack: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "HELP CENTER",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        fontSize = 20.sp,
                        letterSpacing = 2.sp
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = "Back",
                            tint = TextPrimary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = DarkBackground)
            )
        },
        containerColor = DarkBackground
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(bottom = 32.dp)
        ) {
            // Header card
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, AccentCyan.copy(alpha = 0.3f), RoundedCornerShape(12.dp)),
                    colors = CardDefaults.cardColors(containerColor = CardBackground)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.HelpOutline,
                            contentDescription = "Help",
                            tint = AccentCyan,
                            modifier = Modifier.size(32.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "How can we help?",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary
                            )
                            Text(
                                text = "Quick answers to common questions",
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                        }
                    }
                }
            }

            item {
                PolicySection(
                    title = "GETTING STARTED",
                    content = "1. Launch Matrix and complete the onboarding setup\n" +
                            "2. Toggle the requested permissions (microphone, accessibility, etc.)\n" +
                            "3. Start talking immediately — Matrix handles voice & automatic AI failover!"
                )
            }

            item {
                PolicySection(
                    title = "VOICE COMMANDS",
                    content = "Matrix listens for the wake word \"Hey Matrix\" or \"Mat\".\n\n" +
                            "Examples of what you can say:\n\n" +
                            "• \"Matrix shut up\" / \"Mat shut\" (mutes & deafens)\n" +
                            "• \"Mat shutdown\" (turns off background voice)\n" +
                            "• \"Lock phone\"\n" +
                            "• \"Send a WhatsApp message to Mom saying I'll be late\"\n" +
                            "• \"Set an alarm for 7 AM tomorrow\"\n" +
                            "• \"Turn on the flashlight\"\n" +
                            "• \"Call John\""
                )
            }

            item {
                PolicySection(
                    title = "AI & AUTO-FAILOVER",
                    content = "Matrix automatically switches between configured cloud providers (Google Gemini, Groq, OpenRouter, DeepSeek, Mistral) and on-device LiteRT-LM when rate limits or outages occur.\n\n" +
                            "Voice runs Gemini Live first with Kokoro ONNX offline TTS as backup."
                )
            }

            item {
                PolicySection(
                    title = "ACCESSIBILITY SERVICE",
                    content = "The Accessibility Service lets Matrix tap buttons, type in other apps, and lock your screen.\n\n" +
                            "To enable it:\n" +
                            "1. Go to Android Settings → Accessibility\n" +
                            "2. Find \"Matrix\" in Installed Services\n" +
                            "3. Toggle it ON\n\n" +
                            "Note: This is optional. Without it, Matrix will still open apps and reply by voice."
                )
            }

            item {
                PolicySection(
                    title = "MACROS & AUTOMATION",
                    content = "You can create macros to run multiple actions in sequence:\n\n" +
                            "• Go to the Macros tab\n" +
                            "• Create a new macro with a name and list of steps\n" +
                            "• Schedule macros with cron expressions for timed automation\n\n" +
                            "Example: Create a \"Good Morning\" macro that turns on lights, reads the weather, and plays your favorite playlist."
                )
            }

            item {
                PolicySection(
                    title = "MEMORY SYSTEM",
                    content = "Matrix has 4 types of memory:\n\n" +
                            "• Working Memory — Current session context (auto-cleared)\n" +
                            "• Episodic Memory — Conversation history\n" +
                            "• Semantic Memory — Facts about you (name, preferences)\n" +
                            "• Procedural Memory — Learned task patterns\n\n" +
                            "You can view and clear any memory type from the Memory screen."
                )
            }

            item {
                PolicySection(
                    title = "TROUBLESHOOTING",
                    content = "\"Matrix isn't responding\"\n" +
                            "→ Check that your internet connection is active or an on-device LiteRT-LM model is downloaded.\n\n" +
                            "\"Voice commands don't work\"\n" +
                            "→ Make sure microphone permission is toggled ON and not muted.\n\n" +
                            "\"WhatsApp messages aren't sending automatically\"\n" +
                            "→ Enable the Accessibility Service in Android Settings.\n\n" +
                            "\"App crashes on startup\"\n" +
                            "→ Clear app data and re-open Matrix."
                )
            }

            item {
                PolicySection(
                    title = "CONTACT & SUPPORT",
                    content = "Report bugs or feature requests on the Matrix GitHub repository."
                )
            }
        }
    }
}
