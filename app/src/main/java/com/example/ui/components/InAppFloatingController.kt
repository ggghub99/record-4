package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.RecordingState
import com.example.data.model.RecordingStatus
import kotlin.math.roundToInt

@Composable
fun InAppFloatingController(
    recordingState: RecordingState,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onPauseRecording: () -> Unit,
    onResumeRecording: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isRecording = recordingState.status == RecordingStatus.RECORDING
    val isPaused = recordingState.status == RecordingStatus.PAUSED
    val isCountdown = recordingState.status == RecordingStatus.COUNTDOWN
    val isIdle = !recordingState.isRecordingOrPaused && !isCountdown

    val density = LocalDensity.current
    val defaultInitialX = with(density) { 16.dp.toPx() }
    val defaultInitialY = with(density) { 130.dp.toPx() }

    var offsetX by remember { mutableFloatStateOf(defaultInitialX) }
    var offsetY by remember { mutableFloatStateOf(defaultInitialY) }
    var isExpanded by remember { mutableStateOf(true) }

    val infiniteTransition = rememberInfiniteTransition(label = "pulse_floating")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = if (isRecording || isCountdown) 1.35f else 1.1f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (isRecording) 600 else 1200),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    Box(
        modifier = modifier
            .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    offsetX = (offsetX + dragAmount.x).coerceAtLeast(0f)
                    offsetY = (offsetY + dragAmount.y).coerceAtLeast(0f)
                }
            }
            .testTag("in_app_floating_controller")
    ) {
        Surface(
            shape = RoundedCornerShape(32.dp),
            color = Color(0xF50F1424), // High-contrast rich dark glass
            tonalElevation = 16.dp,
            shadowElevation = 16.dp,
            modifier = Modifier
                .clip(RoundedCornerShape(32.dp))
                .border(
                    width = 2.dp,
                    brush = Brush.linearGradient(
                        when {
                            isRecording -> listOf(Color(0xFFFF1744), Color(0xFFFF5252))
                            isPaused -> listOf(Color(0xFFFFD600), Color(0xFFFFAB00))
                            isCountdown -> listOf(Color(0xFF2979FF), Color(0xFF00E5FF))
                            else -> listOf(Color(0xFFFF3D00), Color(0xFFFF9100))
                        }
                    ),
                    shape = RoundedCornerShape(32.dp)
                )
        ) {
            Row(
                modifier = Modifier
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Interactive Status Pill / Drag Anchor
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = Color.White.copy(alpha = 0.12f),
                    onClick = { isExpanded = !isExpanded }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .scale(pulseScale)
                                .background(
                                    color = when {
                                        isRecording -> Color(0xFFFF1744)
                                        isPaused -> Color(0xFFFFD600)
                                        isCountdown -> Color(0xFF00E5FF)
                                        else -> Color(0xFFFF3D00)
                                    },
                                    shape = CircleShape
                                )
                        )
                        Spacer(modifier = Modifier.width(7.dp))
                        Text(
                            text = when {
                                isRecording -> recordingState.formattedTimer
                                isPaused -> "PAUSED (${recordingState.formattedTimer})"
                                isCountdown -> "REC IN ${recordingState.countdownRemaining}"
                                else -> "FLOATING REC"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                            fontSize = 13.sp
                        )
                    }
                }

                // Interactive Buttons
                AnimatedVisibility(
                    visible = isExpanded,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (isIdle) {
                            // Quick Start Record Button in Floating Overlay
                            IconButton(
                                onClick = onStartRecording,
                                modifier = Modifier
                                    .size(38.dp)
                                    .background(Color(0xFFFF1744), CircleShape)
                                    .testTag("floating_start_rec_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FiberManualRecord,
                                    contentDescription = "Start Recording",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        } else if (isRecording || isPaused) {
                            // Pause / Resume Button
                            IconButton(
                                onClick = {
                                    if (isRecording) onPauseRecording() else onResumeRecording()
                                },
                                modifier = Modifier
                                    .size(38.dp)
                                    .background(Color(0x33FFFFFF), CircleShape)
                                    .testTag("floating_pause_resume_btn")
                            ) {
                                Icon(
                                    imageVector = if (isRecording) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (isRecording) "Pause" else "Resume",
                                    tint = if (isRecording) Color(0xFFFFD600) else Color(0xFF00E676),
                                    modifier = Modifier.size(22.dp)
                                )
                            }

                            // Stop Recording Button
                            IconButton(
                                onClick = onStopRecording,
                                modifier = Modifier
                                    .size(38.dp)
                                    .background(Color(0xFFFF1744), CircleShape)
                                    .testTag("floating_stop_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Stop,
                                    contentDescription = "Stop Recording",
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }

                // Mini Collapse / Expand Arrow Button
                IconButton(
                    onClick = { isExpanded = !isExpanded },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = if (isExpanded) Icons.Default.ChevronLeft else Icons.Default.ChevronRight,
                        contentDescription = if (isExpanded) "Collapse" else "Expand",
                        tint = Color.White.copy(alpha = 0.8f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
