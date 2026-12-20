package com.example.comeback.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

// Fixed slot heights so controls never jump between states.
private val ChipSlotHeight = 32.dp
private val PrimaryButtonHeight = 54.dp
private val SecondaryLinkHeight = 44.dp

private val LightColors = lightColorScheme(
    primary = Color(0xFF2F6F5E),
    onPrimary = Color.White,
    background = Color(0xFFF7F5F0),
    surface = Color(0xFFF7F5F0),
    surfaceVariant = Color(0xFFE4EBE7),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFF7CC4AE),
    onPrimary = Color(0xFF0B2B22),
    background = Color(0xFF121614),
    surface = Color(0xFF121614),
    surfaceVariant = Color(0xFF26302C),
)

@Composable
fun ComebackTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content,
    )
}

@Composable
fun ComebackRoute(viewModel: ComebackViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    ComebackTheme {
        ComebackScreen(
            state = state,
            onSave = viewModel::saveGoal,
            onStart = viewModel::startTimer,
            onShrinkMore = viewModel::shrinkMore,
            onFinishEarly = viewModel::finishEarly,
            onFullSizeTomorrow = viewModel::doFullSizeTomorrow,
        )
    }
}

@Composable
fun ComebackScreen(
    state: ComebackUiState,
    onSave: (String) -> Unit,
    onStart: () -> Unit,
    onShrinkMore: () -> Unit,
    onFinishEarly: () -> Unit,
    onFullSizeTomorrow: () -> Unit,
) {
    var goalInput by rememberSaveable { mutableStateOf("") }

    var chip: String? = null
    val title: String
    var primaryLabel: String? = null
    var primaryEnabled = true
    var onPrimary: () -> Unit = {}
    var secondaryLabel: String? = null
    var onSecondary: () -> Unit = {}
    var bodyText: String? = null
    var noteText: String? = null
    var showInput = false

    when (state) {
        is ComebackUiState.Setup -> {
            title = "What do you keep restarting?"
            showInput = true
            primaryLabel = "Save"
            primaryEnabled = !state.isSaving && goalInput.isNotBlank()
            onPrimary = { onSave(goalInput) }
        }

        is ComebackUiState.Comeback -> {
            chip = comebackChip(state.lastComebackDays, state.fastestReturnDays)
            title = if (state.gapDays >= 2) "Good to see you." else "Today"
            bodyText = state.actionText
            noteText = when {
                state.isMedicalBypass -> "Follow your prescribed schedule."
                state.shrinkLevel == 1 -> "The 2-minute version."
                state.shrinkLevel == 2 -> "The 30-second version."
                else -> null
            }
            primaryLabel = "Start"
            onPrimary = onStart
            if (state.canShrinkMore) {
                secondaryLabel = "Too big — shrink more"
                onSecondary = onShrinkMore
            }
        }

        is ComebackUiState.ActiveTimer -> {
            title = "Now"
            bodyText = state.actionText
            noteText = formatTime(state.secondsRemaining)
            primaryLabel = "Finish early"
            onPrimary = onFinishEarly
        }

        is ComebackUiState.Closed -> {
            title = closedMessage(state.returnedInDays)
            bodyText = "Done for today."
            if (!state.isMedicalBypass) {
                if (state.fullSizeTomorrow) {
                    noteText = "Full size tomorrow."
                } else {
                    secondaryLabel = "Do full size tomorrow"
                    onSecondary = onFullSizeTomorrow
                }
            }
        }
    }

    // Immutable copies so Kotlin can smart-cast them inside the composable lambdas below.
    val chipText: String? = chip
    val bodyContent: String? = bodyText
    val noteContent: String? = noteText
    val primaryText: String? = primaryLabel
    val secondaryText: String? = secondaryLabel

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            // Top chip slot (32.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ChipSlotHeight),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (chipText != null) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Text(
                            text = chipText,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            // Message area fills the remaining space.
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineMedium,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(20.dp))
                if (showInput) {
                    OutlinedTextField(
                        value = goalInput,
                        onValueChange = { goalInput = it },
                        singleLine = true,
                        placeholder = { Text("e.g. study, workout, write") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (bodyContent != null) {
                    Text(
                        text = bodyContent,
                        style = MaterialTheme.typography.titleLarge,
                        textAlign = TextAlign.Center,
                    )
                }
                if (noteContent != null) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = noteContent,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            // Primary button slot (54.dp)
            if (primaryText != null) {
                Button(
                    onClick = onPrimary,
                    enabled = primaryEnabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(PrimaryButtonHeight),
                ) {
                    Text(primaryText)
                }
            } else {
                Spacer(
                    Modifier
                        .fillMaxWidth()
                        .height(PrimaryButtonHeight),
                )
            }

            // Secondary link slot (44.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(SecondaryLinkHeight),
                contentAlignment = Alignment.Center,
            ) {
                if (secondaryText != null) {
                    TextButton(onClick = onSecondary) { Text(secondaryText) }
                }
            }
        }
    }
}

private fun daysLabel(days: Int): String = if (days == 1) "1 day" else "$days days"

private fun comebackChip(lastComebackDays: Int?, fastestReturnDays: Int?): String? {
    val parts = mutableListOf<String>()
    if (lastComebackDays != null) parts += "Last comeback: ${daysLabel(lastComebackDays)}"
    if (fastestReturnDays != null) parts += "Fastest: ${daysLabel(fastestReturnDays)}"
    return if (parts.isEmpty()) null else parts.joinToString(" · ")
}

internal fun closedMessage(returnedInDays: Int): String =
    if (returnedInDays == 0) "Checked in." else "Back in ${daysLabel(returnedInDays)}."

private fun formatTime(totalSeconds: Int): String {
    val m = totalSeconds / 60
    val s = totalSeconds % 60
    return "%d:%02d".format(m, s)
}
