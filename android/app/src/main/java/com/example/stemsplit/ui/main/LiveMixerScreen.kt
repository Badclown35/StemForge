package com.example.stemsplit.ui.main

import com.example.stemsplit.Mega53ModelStore

import android.media.MediaPlayer
import android.util.Log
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
// Vision UI Color Palette
// ─────────────────────────────────────────────────────────────────────────────
val VisionPink = Color(0xFFEE75D2)
val VisionCyan = Color(0xFF75D8EE)
val VisionLime = Color(0xFFDEEE75)
val VisionPurple = Color(0xFF9375EE)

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
    // ── Theme State: Dark Cyber vs Vision Glass ───────────────────────────
    var isVisionMode by remember { mutableStateOf(false) }

    val bgBrush = if (isVisionMode) {
        Brush.verticalGradient(
            listOf(
                Color(0xFF261D42),
                Color(0xFF161129),
                Color(0xFF0E0A1A)
            )
        )
    } else {
        Brush.verticalGradient(
            listOf(
                Color(0xFF0F0A1F),
                Color(0xFF07050F),
                Color(0xFF030206)
            )
        )
    }

    val cardBg = if (isVisionMode) Color(0x38FFFFFF) else Color(0x14FFFFFF)
    val glassBorder = if (isVisionMode) Color(0x55FFFFFF) else Color(0x22FFFFFF)
    val textPrimary = Color.White
    val textSecondary = if (isVisionMode) Color(0xDDFFFFFF) else Color(0x99FFFFFF)

    // ── Build track list from available files ─────────────────────────────
    val tracks = remember(mode, stemsCacheDir) {
        if (mode == "2-stem") {
            listOfNotNull(
                stemFile(stemsCacheDir, "instrumental.wav")?.let {
                    MixerTrack("Instrumental", "🎸", it, VisionCyan)
                },
            )
        } else if (mode == "12-instrument") {
            Mega53ModelStore.DEFAULT_INSTRUMENTS.mapNotNull { stemName ->
                stemFile(stemsCacheDir, "$stemName.wav")?.let { file ->
                    val label = stemName.replace('-', ' ').replaceFirstChar { it.uppercase() }
                    MixerTrack(label, "🎵", file, VisionCyan)
                }
            }
        } else {
            listOfNotNull(
                stemFile(stemsCacheDir, "drums.wav")?.let {
                    MixerTrack("Drums", "🥁", it, VisionCyan)
                },
                stemFile(stemsCacheDir, "bass.wav")?.let {
                    MixerTrack("Bass", "🎵", it, VisionLime)
                },
                stemFile(stemsCacheDir, "other.wav")?.let {
                    MixerTrack("Melody", "🎹", it, VisionPurple)
                },
            )
        }
    }

    // ── Per-track state ───────────────────────────────────────────────────
    val volumes = remember(tracks.size) { mutableStateListOf(*FloatArray(tracks.size) { 1f }.toTypedArray()) }
    val muted   = remember(tracks.size) { mutableStateListOf(*BooleanArray(tracks.size) { false }.toTypedArray()) }
    val players = remember(tracks.size) { mutableStateListOf<MediaPlayer?>() }

    // ── Global playback state ─────────────────────────────────────────────
    var isPlaying    by remember { mutableStateOf(false) }
    var positionMs   by remember { mutableStateOf(0L) }
    var durationMs   by remember { mutableStateOf(1L) }
    var isSeeking    by remember { mutableStateOf(false) }

    // ── Initialise MediaPlayers safely ────────────────────────────────────
    LaunchedEffect(tracks) {
        players.forEach { runCatching { it?.release() } }
        players.clear()

        tracks.forEachIndexed { i, track ->
            try {
                val mp = MediaPlayer().apply {
                    setDataSource(track.file.absolutePath)
                    prepare()
                    val v = if (muted.getOrElse(i) { false }) 0f else volumes.getOrElse(i) { 1f }
                    setVolume(v, v)
                    isLooping = false
                    setOnCompletionListener {
                        // Check if all players completed
                        val anyActive = players.any { p ->
                            try { p?.isPlaying == true } catch (_: Exception) { false }
                        }
                        if (!anyActive) {
                            isPlaying = false
                            positionMs = 0L
                        }
                    }
                }
                players.add(mp)
                if (i == 0) {
                    durationMs = mp.duration.toLong().coerceAtLeast(1L)
                }
            } catch (e: Exception) {
                Log.e("LiveMixer", "Error preparing stem player: ${track.name}", e)
            }
        }
    }

    // ── Cleanup on leave ──────────────────────────────────────────────────
    DisposableEffect(Unit) {
        onDispose {
            players.forEach { runCatching { it?.release() } }
            players.clear()
        }
    }

    // ── Position tracker ──────────────────────────────────────────────────
    LaunchedEffect(isPlaying) {
        while (isActive && isPlaying) {
            val p = players.firstOrNull { it != null }
            if (p != null && !isSeeking) {
                runCatching {
                    positionMs = p.currentPosition.toLong()
                }
            }
            delay(50)
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────
    fun applyVolume(index: Int) {
        if (index in players.indices) {
            val v = if (muted.getOrElse(index) { false }) 0f else volumes.getOrElse(index) { 1f }
            runCatching { players[index]?.setVolume(v, v) }
        }
    }

    fun seekAll(ms: Long) {
        players.forEach { runCatching { it?.seekTo(ms.toInt()) } }
        positionMs = ms
    }

    fun playAll() {
        players.forEach { runCatching { it?.start() } }
        isPlaying = true
    }

    fun pauseAll() {
        players.forEach { runCatching { it?.pause() } }
        isPlaying = false
    }

    fun stopAll() {
        pauseAll()
        seekAll(0L)
    }

    // ── UI Layout ─────────────────────────────────────────────────────────
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(bgBrush)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {

        // ── Top Bar ───────────────────────────────────────────────────────
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(cardBg)
                        .border(1.dp, glassBorder, CircleShape)
                        .clickable { stopAll(); onBack() },
                    contentAlignment = Alignment.Center
                ) {
                    Text("←", fontSize = 20.sp, color = textPrimary)
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        "🎚️ Live Mixer",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 20.sp,
                        color = VisionPink,
                    )
                    Text(
                        "Vision Glass Engine",
                        fontSize = 12.sp,
                        color = textSecondary,
                    )
                }
            }

            // ── Vision Theme Toggle 👾 / 🕶️ ──────────────────────────────
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (isVisionMode) VisionPink.copy(alpha = 0.25f) else Color(0x18FFFFFF))
                    .border(1.dp, if (isVisionMode) VisionPink else glassBorder, RoundedCornerShape(20.dp))
                    .clickable { isVisionMode = !isVisionMode }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = if (isVisionMode) "🕶️ VISION" else "👾 DARK",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isVisionMode) VisionPink else VisionCyan
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        if (tracks.isEmpty()) {
            // Empty State Card
            Card(
                modifier = Modifier.fillMaxWidth().padding(top = 30.dp),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = cardBg),
                border = androidx.compose.foundation.BorderStroke(1.dp, glassBorder)
            ) {
                Column(
                    modifier = Modifier.padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("🎚️", fontSize = 48.sp)
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        "No Stems Loaded",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = VisionPink
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "Run audio separation first to generate stem tracks for live mixing.",
                        fontSize = 13.sp,
                        color = textSecondary,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            // ── Master Transport Island (Frosted Glass) ───────────────────
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = cardBg),
                border = androidx.compose.foundation.BorderStroke(1.dp, glassBorder)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    // Time labels
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(formatMs(positionMs), fontSize = 15.sp, color = VisionCyan, fontWeight = FontWeight.Bold)
                        Text(formatMs(durationMs), fontSize = 13.sp, color = textSecondary)
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Seekbar
                    Slider(
                        value = if (durationMs > 0) (positionMs / durationMs.toFloat()).coerceIn(0f, 1f) else 0f,
                        onValueChange = { frac ->
                            isSeeking = true
                            seekAll((frac * durationMs).toLong())
                        },
                        onValueChangeFinished = { isSeeking = false },
                        modifier = Modifier.fillMaxWidth(),
                        colors = SliderDefaults.colors(
                            thumbColor        = VisionCyan,
                            activeTrackColor  = VisionCyan,
                            inactiveTrackColor = Color.White.copy(alpha = 0.15f),
                        )
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    // Transport controls
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Rewind
                        TransportButton(label = "⏮", size = 44.dp, color = textSecondary, cardBg = cardBg, border = glassBorder) {
                            stopAll()
                            playAll()
                        }
                        Spacer(modifier = Modifier.width(18.dp))

                        // Play / Pause
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .shadow(12.dp, CircleShape)
                                .clip(CircleShape)
                                .background(
                                    Brush.radialGradient(listOf(VisionCyan, VisionPink))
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

                        Spacer(modifier = Modifier.width(18.dp))

                        // Stop
                        TransportButton(label = "⏹", size = 44.dp, color = textSecondary, cardBg = cardBg, border = glassBorder) {
                            stopAll()
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // ── Channel strips ────────────────────────────────────────────
            Text(
                "VISION STEM CHANNELS",
                fontSize = 12.sp,
                color = VisionCyan,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.5.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp),
            )

            tracks.forEachIndexed { i, track ->
                MixerChannelCard(
                    track          = track,
                    volume         = volumes.getOrElse(i) { 1f },
                    isMuted        = muted.getOrElse(i) { false },
                    cardBg         = cardBg,
                    glassBorder    = glassBorder,
                    textPrimary    = textPrimary,
                    textSecondary  = textSecondary,
                    onVolumeChange = { v ->
                        if (i in volumes.indices) {
                            volumes[i] = v
                            applyVolume(i)
                        }
                    },
                    onMuteToggle = {
                        if (i in muted.indices) {
                            muted[i] = !muted[i]
                            applyVolume(i)
                        }
                    },
                )
                Spacer(modifier = Modifier.height(12.dp))
            }

            Spacer(modifier = Modifier.height(16.dp))

            // ── Reset / Mute All ──────────────────────────────────────────
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Reset all
                OutlinedButton(
                    onClick = {
                        tracks.indices.forEach { i ->
                            if (i in volumes.indices) volumes[i] = 1f
                            if (i in muted.indices) muted[i] = false
                            applyVolume(i)
                        }
                    },
                    modifier = Modifier.weight(1f),
                    shape  = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = VisionCyan),
                    border = androidx.compose.foundation.BorderStroke(1.dp, VisionCyan.copy(alpha = 0.5f)),
                ) {
                    Text("🔄 Reset Mix", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }

                // Mute all
                OutlinedButton(
                    onClick = {
                        val anyUnmuted = muted.any { !it }
                        tracks.indices.forEach { i ->
                            if (i in muted.indices) muted[i] = anyUnmuted
                            applyVolume(i)
                        }
                    },
                    modifier = Modifier.weight(1f),
                    shape  = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = VisionPink),
                    border = androidx.compose.foundation.BorderStroke(1.dp, VisionPink.copy(alpha = 0.5f)),
                ) {
                    Text(
                        if (muted.all { it }) "🔊 Unmute All" else "🔇 Mute All",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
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
    cardBg: Color,
    glassBorder: Color,
    textPrimary: Color,
    textSecondary: Color,
    onVolumeChange: (Float) -> Unit,
    onMuteToggle: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.dp,
                if (isMuted) Color.Gray.copy(alpha = 0.25f) else track.color.copy(alpha = 0.45f),
                RoundedCornerShape(16.dp),
            ),
        shape  = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = cardBg),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Hexagon-style Icon Box
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isMuted) Color.Gray.copy(alpha = 0.15f) else track.color.copy(alpha = 0.25f))
                    .border(1.dp, if (isMuted) Color.Gray.copy(alpha = 0.3f) else track.color, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text     = track.emoji,
                    fontSize = 20.sp,
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Volume slider + Track info
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text  = track.name,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isMuted) Color.Gray else track.color,
                    )
                    // Volume % badge
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(track.color.copy(alpha = if (isMuted) 0.1f else 0.2f))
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
                        inactiveTrackColor = Color.White.copy(alpha = 0.15f),
                        disabledThumbColor = Color.Gray.copy(alpha = 0.3f),
                        disabledActiveTrackColor  = Color.Gray.copy(alpha = 0.2f),
                        disabledInactiveTrackColor = Color.Gray.copy(alpha = 0.1f),
                    ),
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Mute button
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(
                        if (isMuted) Color(0xFF4A1010)
                        else track.color.copy(alpha = 0.15f)
                    )
                    .border(
                        1.dp,
                        if (isMuted) Color(0xFFFF4560) else track.color.copy(alpha = 0.4f),
                        CircleShape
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
    cardBg: Color,
    border: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(cardBg)
            .border(1.dp, border, CircleShape)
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
    return "%02d:%02d".format(m, s)
}
