package com.example.stemsplit.ui.main

import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.io.File
import kotlin.math.roundToInt

// ─────────────────────────────────────────────────────────────────────────────
// Data model for each mixer channel
// ─────────────────────────────────────────────────────────────────────────────
data class MixerTrack(
    val name: String,
    val emoji: String,
    val file: File,
    val color: Color,
)

// ─────────────────────────────────────────────────────────────────────────────
// LiveMixerScreen
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun LiveMixerScreen(
    stemsCacheDir: File,   // context.cacheDir/stems
    mode: String,          // "2-stem" or "4-stem"
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // ── Build track list from available files ─────────────────────────────
    val tracks = remember(mode) {
        if (mode == "2-stem") {
            listOfNotNull(
                stemFile(stemsCacheDir, "vocals.wav")?.let {
                    MixerTrack("Vocals", "🎤", it, Color(0xFF9D4EDD))
                },
                stemFile(stemsCacheDir, "instrumental.wav")?.let {
                    MixerTrack("Instrumental", "🎸", it, Color(0xFF00E5FF))
                },
            )
        } else {
            listOfNotNull(
                stemFile(stemsCacheDir, "vocals.wav")?.let {
                    MixerTrack("Vocals", "🎤", it, Color(0xFF9D4EDD))
                },
                stemFile(stemsCacheDir, "drums.wav")?.let {
                    MixerTrack("Drums", "🥁", it, Color(0xFFFF6B35))
                },
                stemFile(stemsCacheDir, "bass.wav")?.let {
                    MixerTrack("Bass", "🎵", it, Color(0xFF00E676))
                },
                stemFile(stemsCacheDir, "other.wav")?.let {
                    MixerTrack("Melody", "🎹", it, Color(0xFFFFD60A))
                },
            )
        }
    }

    // ── Per-track state ───────────────────────────────────────────────────
    val volumes  = remember { mutableStateListOf(*FloatArray(tracks.size) { 1f }.toTypedArray()) }
    val muted    = remember { mutableStateListOf(*BooleanArray(tracks.size) { false }.toTypedArray()) }
    val players  = remember { mutableStateListOf<MediaPlayer?>(*arrayOfNulls(tracks.size)) }

    // ── Global playback state ─────────────────────────────────────────────
    var isPlaying    by remember { mutableStateOf(false) }
    var positionMs   by remember { mutableStateOf(0L) }
    var durationMs   by remember { mutableStateOf(1L) }
    var isSeeking    by remember { mutableStateOf(false) }

    // ── Initialise all MediaPlayers ───────────────────────────────────────
    LaunchedEffect(Unit) {
        tracks.forEachIndexed { i, track ->
            val mp = MediaPlayer().apply {
                setDataSource(track.file.absolutePath)
                prepare()
                setVolume(volumes[i], volumes[i])
                isLooping = false
                setOnCompletionListener {
                    isPlaying = false
                    positionMs = 0L
                }
            }
            players[i] = mp
            if (i == 0) durationMs = mp.duration.toLong().coerceAtLeast(1L)
        }
    }

    // ── Cleanup on leave ──────────────────────────────────────────────────
    DisposableEffect(Unit) {
        onDispose {
            players.forEach { it?.release() }
        }
    }

    // ── Position tracker (polling while playing) ──────────────────────────
    LaunchedEffect(isPlaying) {
        while (isActive && isPlaying) {
            val p = players.firstOrNull { it != null }
            if (p != null && !isSeeking) {
                positionMs = p.currentPosition.toLong()
            }
            delay(50)
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────
    fun applyVolume(index: Int) {
        val v = if (muted[index]) 0f else volumes[index]
        players[index]?.setVolume(v, v)
    }

    fun seekAll(ms: Long) {
        players.forEach { it?.seekTo(ms.toInt()) }
        positionMs = ms
    }

    fun playAll() {
        players.forEach { it?.start() }
        isPlaying = true
    }

    fun pauseAll() {
        players.forEach { it?.pause() }
        isPlaying = false
    }

    fun stopAll() {
        pauseAll()
        seekAll(0L)
    }

    // ── UI ────────────────────────────────────────────────────────────────
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(BackgroundColor)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {

        // ── Header ────────────────────────────────────────────────────────
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(CardBackgroundColor)
                    .clickable { stopAll(); onBack() },
                contentAlignment = Alignment.Center
            ) {
                Text("←", fontSize = 20.sp, color = TextPrimaryColor)
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    "🎚️ Live Mixer",
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 22.sp,
                    color = TextPrimaryColor,
                )
                Text(
                    "Blend stems in real time",
                    fontSize = 12.sp,
                    color = TextSecondaryColor,
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        // ── Waveform-style position display ───────────────────────────────
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = CardBackgroundColor),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                // Time labels
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(formatMs(positionMs), fontSize = 13.sp, color = AccentCyan, fontWeight = FontWeight.Bold)
                    Text(formatMs(durationMs), fontSize = 13.sp, color = TextSecondaryColor)
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Seekbar
                Slider(
                    value = if (durationMs > 0) positionMs / durationMs.toFloat() else 0f,
                    onValueChange = { frac ->
                        isSeeking = true
                        seekAll((frac * durationMs).toLong())
                    },
                    onValueChangeFinished = { isSeeking = false },
                    modifier = Modifier.fillMaxWidth(),
                    colors = SliderDefaults.colors(
                        thumbColor        = AccentCyan,
                        activeTrackColor  = AccentCyan,
                        inactiveTrackColor = CardBackgroundColor,
                    )
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Transport controls
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Rewind to start
                    TransportButton(label = "⏮", size = 44.dp, color = TextSecondaryColor) {
                        stopAll()
                    }
                    Spacer(modifier = Modifier.width(16.dp))

                    // Play / Pause
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .shadow(8.dp, CircleShape)
                            .clip(CircleShape)
                            .background(
                                Brush.radialGradient(listOf(AccentCyan.copy(alpha = 0.9f), AccentPurple))
                            )
                            .clickable { if (isPlaying) pauseAll() else playAll() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (isPlaying) "⏸" else "▶",
                            fontSize = 26.sp,
                            color = Color.White,
                        )
                    }

                    Spacer(modifier = Modifier.width(16.dp))

                    // Stop
                    TransportButton(label = "⏹", size = 44.dp, color = TextSecondaryColor) {
                        stopAll()
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // ── Channel strips ────────────────────────────────────────────────
        Text(
            "Channel Strips",
            fontSize = 13.sp,
            color = TextSecondaryColor,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp),
        )

        tracks.forEachIndexed { i, track ->
            MixerChannelCard(
                track      = track,
                volume     = volumes[i],
                isMuted    = muted[i],
                onVolumeChange = { v ->
                    volumes[i] = v
                    applyVolume(i)
                },
                onMuteToggle = {
                    muted[i] = !muted[i]
                    applyVolume(i)
                },
            )
            Spacer(modifier = Modifier.height(10.dp))
        }

        Spacer(modifier = Modifier.height(16.dp))

        // ── Reset / Solo hints ────────────────────────────────────────────
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Reset all volumes to 100%
            OutlinedButton(
                onClick = {
                    tracks.indices.forEach { i ->
                        volumes[i] = 1f
                        muted[i]   = false
                        applyVolume(i)
                    }
                },
                modifier = Modifier.weight(1f),
                shape  = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentCyan),
                border = androidx.compose.foundation.BorderStroke(1.dp, AccentCyan.copy(alpha = 0.5f)),
            ) {
                Text("Reset Mix", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }

            // Mute all
            OutlinedButton(
                onClick = {
                    val allMuted = muted.all { it }
                    tracks.indices.forEach { i ->
                        muted[i] = !allMuted
                        applyVolume(i)
                    }
                },
                modifier = Modifier.weight(1f),
                shape  = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFF6B35)),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFF6B35).copy(alpha = 0.5f)),
            ) {
                Text(
                    if (muted.all { it }) "Unmute All" else "Mute All",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        Spacer(modifier = Modifier.height(32.dp))
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// MixerChannelCard — one channel strip per stem
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun MixerChannelCard(
    track: MixerTrack,
    volume: Float,
    isMuted: Boolean,
    onVolumeChange: (Float) -> Unit,
    onMuteToggle: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.dp,
                if (isMuted) Color.Gray.copy(alpha = 0.3f) else track.color.copy(alpha = 0.4f),
                RoundedCornerShape(14.dp),
            ),
        shape  = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = CardBackgroundColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Emoji + label
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.width(56.dp),
            ) {
                Text(
                    text     = track.emoji,
                    fontSize = 22.sp,
                    color    = if (isMuted) Color.Gray else track.color,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text     = track.name,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color    = if (isMuted) Color.Gray else TextPrimaryColor,
                    textAlign = TextAlign.Center,
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            // Volume slider + dB label
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text  = "Vol",
                        fontSize = 11.sp,
                        color = TextSecondaryColor,
                    )
                    // Volume % badge
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(track.color.copy(alpha = if (isMuted) 0.1f else 0.15f))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text  = if (isMuted) "MUTE" else "${(volume * 100).roundToInt()}%",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isMuted) Color.Gray else track.color,
                        )
                    }
                }
                Slider(
                    value    = volume,
                    onValueChange = onVolumeChange,
                    enabled  = !isMuted,
                    modifier = Modifier.fillMaxWidth(),
                    colors   = SliderDefaults.colors(
                        thumbColor         = track.color,
                        activeTrackColor   = track.color,
                        inactiveTrackColor = Color.Gray.copy(alpha = 0.25f),
                        disabledThumbColor = Color.Gray.copy(alpha = 0.4f),
                        disabledActiveTrackColor  = Color.Gray.copy(alpha = 0.3f),
                        disabledInactiveTrackColor = Color.Gray.copy(alpha = 0.15f),
                    ),
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            // Mute button
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(
                        if (isMuted) Color(0xFF3A1010)
                        else track.color.copy(alpha = 0.12f)
                    )
                    .clickable { onMuteToggle() },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text     = if (isMuted) "🔇" else "🔊",
                    fontSize = 16.sp,
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Transport control button
// ─────────────────────────────────────────────────────────────────────────────
@Composable
private fun TransportButton(
    label: String,
    size: androidx.compose.ui.unit.Dp,
    color: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(CardBackgroundColor)
            .border(1.dp, color.copy(alpha = 0.4f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 18.sp, color = color)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Helpers
// ─────────────────────────────────────────────────────────────────────────────
private fun stemFile(cacheDir: File, name: String): File? {
    val f = File(cacheDir, name)
    return if (f.exists()) f else null
}

private fun formatMs(ms: Long): String {
    val totalSecs = ms / 1000
    val m = totalSecs / 60
    val s = totalSecs % 60
    return "%d:%02d".format(m, s)
}
