package com.example.stemsplit.ui.main

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import androidx.navigation3.runtime.NavKey
import com.example.stemsplit.OnnxStemmer
import com.example.stemsplit.Mega53ModelStore
import com.example.stemsplit.StemSplitService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    isDark: Boolean,
    onToggleTheme: () -> Unit,
    onItemClick: (NavKey) -> Unit,
    modifier: Modifier = Modifier
) {
    isDarkThemeGlobal = isDark
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    
    // Audio selection states
    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var selectedFileName by remember { mutableStateOf("") }
    var selectedFileSize by remember { mutableStateOf("") }
    
    // Custom Output Directory states
    var customOutputUri by remember { mutableStateOf<Uri?>(null) }
    var customOutputFolderName by remember { mutableStateOf("Downloads/StemSplit") }
    
    // Settings states
    var selectedMode by remember { mutableStateOf("2-stem") }
    var executionMode by remember { mutableStateOf("2-stem") } // Locked mode upon separation success
    
    // Processing states — initialised from StemSplitService so the UI
    // reconnects correctly if the user closes and reopens the app mid-separation.
    var isProcessing by remember { mutableStateOf(StemSplitService.isRunning) }
    var progressMessage by remember { mutableStateOf(StemSplitService.lastProgressMessage) }
    var progressValue by remember { mutableStateOf(StemSplitService.lastProgressValue) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    // Dialog state for the "stop separation?" back-press confirmation
    var showStopDialog by remember { mutableStateOf(false) }
    
    // Completion states
    var completedStemsDir by remember { mutableStateOf<String?>(null) }
    
    // Audio Preview Player states
    var playerInst by remember { mutableStateOf<MediaPlayer?>(null) }
    var playerDrums by remember { mutableStateOf<MediaPlayer?>(null) }
    var playerBass by remember { mutableStateOf<MediaPlayer?>(null) }
    var playerOther by remember { mutableStateOf<MediaPlayer?>(null) }
    
    var isInstPlaying by remember { mutableStateOf(false) }
    var isDrumsPlaying by remember { mutableStateOf(false) }
    var isBassPlaying by remember { mutableStateOf(false) }
    var isOtherPlaying by remember { mutableStateOf(false) }
    
    var progressInst by remember { mutableStateOf(0f) }
    var progressDrums by remember { mutableStateOf(0f) }
    var progressBass by remember { mutableStateOf(0f) }
    var progressOther by remember { mutableStateOf(0f) }

    // Dynamic players for the twelve selected Mega 53 instrument outputs.
    val megaPlayers = remember { mutableStateMapOf<String, MediaPlayer>() }
    val megaPlaying = remember { mutableStateMapOf<String, Boolean>() }
    val megaProgress = remember { mutableStateMapOf<String, Float>() }

    fun stopAllPlayers() {
        playerInst?.pause()
        playerDrums?.pause()
        playerBass?.pause()
        playerOther?.pause()
        megaPlayers.values.forEach { it.pause() }

        isInstPlaying = false
        isDrumsPlaying = false
        isBassPlaying = false
        isOtherPlaying = false
        megaPlaying.keys.toList().forEach { megaPlaying[it] = false }
    }

    fun releaseAllPlayers() {
        stopAllPlayers()
        playerInst?.release()
        playerDrums?.release()
        playerBass?.release()
        playerOther?.release()
        megaPlayers.values.forEach { it.release() }

        playerInst = null
        playerDrums = null
        playerBass = null
        playerOther = null
        megaPlayers.clear()
        megaPlaying.clear()
        megaProgress.clear()

        progressInst = 0f
        progressDrums = 0f
        progressBass = 0f
        progressOther = 0f
    }

    // Launchers
    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            releaseAllPlayers()
            selectedUri = uri
            selectedFileName = getFileName(context, uri) ?: "Selected Audio File"
            selectedFileSize = getFileSizeString(context, uri)
            completedStemsDir = null
        }
    }
    
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, takeFlags)
            customOutputUri = uri
            customOutputFolderName = getFolderNameFromUri(context, uri) ?: "Selected Folder"
        }
    }

    // ── Reconnect: if the service is already running when this composable first
    // appears (app reopened while separation is ongoing), restore the UI state.
    LaunchedEffect(Unit) {
        if (StemSplitService.isRunning) {
            isProcessing    = true
            progressMessage = StemSplitService.lastProgressMessage
            progressValue   = StemSplitService.lastProgressValue
        }
    }

    // ── Back press guard: show a confirmation dialog instead of closing the app
    // while separation is in progress (so the user can't accidentally lose work).
    BackHandler(enabled = isProcessing) {
        showStopDialog = true
    }

    // ── Stop-separation confirmation dialog ─────────────────────────────
    if (showStopDialog) {
        AlertDialog(
            onDismissRequest = { showStopDialog = false },
            title = { Text("⚠️ Separation in Progress", fontWeight = FontWeight.Bold) },
            text  = {
                Text(
                    "Stems are still being separated in the background.\n\n" +
                    "Do you want to stop the separation?",
                    color = TextSecondaryColor
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showStopDialog = false
                    StemSplitService.stopSeparation(context)
                    isProcessing    = false
                    progressMessage = "Cancelled"
                    progressValue   = 0f
                }) {
                    Text("Stop Separation", color = Color(0xFFFF5252), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showStopDialog = false }) {
                    Text("Keep Running", color = AccentCyan, fontWeight = FontWeight.Bold)
                }
            },
            containerColor  = CardBackgroundColor,
            titleContentColor = TextPrimaryColor
        )
    }

    // ── BroadcastReceiver: listens to StemSplitService progress/done events ──
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    StemSplitService.BROADCAST_PROGRESS -> {
                        progressMessage = intent.getStringExtra(StemSplitService.EXTRA_PROGRESS_MSG) ?: ""
                        progressValue   = intent.getFloatExtra(StemSplitService.EXTRA_PROGRESS_VAL, progressValue)
                        errorMessage    = null // clear any previous error while progressing
                    }
                    StemSplitService.BROADCAST_DONE -> {
                        isProcessing = false
                        val success  = intent.getBooleanExtra(StemSplitService.EXTRA_SUCCESS, false)
                        if (success) {
                            errorMessage = null
                            completedStemsDir = customOutputFolderName
                            Toast.makeText(context, "✅ Stems exported successfully!", Toast.LENGTH_LONG).show()
                        } else {
                            val err = intent.getStringExtra(StemSplitService.EXTRA_ERROR_MSG) ?: "Unknown error"
                            errorMessage = err
                            Toast.makeText(context, "❌ Separation failed: $err", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(StemSplitService.BROADCAST_PROGRESS)
            addAction(StemSplitService.BROADCAST_DONE)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { 
            try { context.unregisterReceiver(receiver) } catch (_: Exception) {}
        }
    }

    // Release players on disposal
    DisposableEffect(Unit) {
        onDispose {
                playerInst?.release()
            playerDrums?.release()
            playerBass?.release()
            playerOther?.release()
            megaPlayers.values.forEach { it.release() }
        }
    }

    // Progress updater loop
    LaunchedEffect(
        isInstPlaying, isDrumsPlaying, isBassPlaying, isOtherPlaying,
        megaPlaying.values.any { it }
    ) {
        while (
            isInstPlaying || isDrumsPlaying || isBassPlaying || isOtherPlaying ||
            megaPlaying.values.any { it }
        ) {
            megaPlayers.toMap().forEach { (stemName, player) ->
                if (megaPlaying[stemName] == true) {
                    val duration = player.duration
                    if (duration > 0) {
                        megaProgress[stemName] = player.currentPosition.toFloat() / duration
                    }
                }
            }
            if (isInstPlaying && playerInst != null) {
                val dur = playerInst!!.duration
                if (dur > 0) progressInst = playerInst!!.currentPosition.toFloat() / dur
            }
            if (isDrumsPlaying && playerDrums != null) {
                val dur = playerDrums!!.duration
                if (dur > 0) progressDrums = playerDrums!!.currentPosition.toFloat() / dur
            }
            if (isBassPlaying && playerBass != null) {
                val dur = playerBass!!.duration
                if (dur > 0) progressBass = playerBass!!.currentPosition.toFloat() / dur
            }
            if (isOtherPlaying && playerOther != null) {
                val dur = playerOther!!.duration
                if (dur > 0) progressOther = playerOther!!.currentPosition.toFloat() / dur
            }
            delay(250)
        }
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        "StemSplit",
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.sp,
                        color = TextPrimaryColor,
                        fontSize = 26.sp
                    )
                },
                actions = {
                    IconButton(onClick = onToggleTheme) {
                        Text(
                            text = if (isDark) "☀️" else "🌙",
                            fontSize = 20.sp
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = BackgroundColor
                )
            )
        },
        containerColor = BackgroundColor,
        modifier = modifier.fillMaxSize()
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .padding(paddingValues)
                .fillMaxSize()
                .background(BackgroundColor)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Top
        ) {
            Text(
                "High Fidelity Audio Separation (100% Offline)",
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                fontStyle = FontStyle.Italic,
                color = AccentCyan,
                modifier = Modifier.padding(bottom = 20.dp)
            )
            
            // 1. File Selection Card
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp)
                    .border(1.dp, CardBackgroundColor.copy(alpha = 0.8f), RoundedCornerShape(16.dp))
                    .shadow(8.dp, RoundedCornerShape(16.dp)),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = CardBackgroundColor)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (selectedUri != null) {
                        Text(
                            "Selected Track",
                            color = TextSecondaryColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 6.dp)
                        )
                        Text(
                            text = selectedFileName,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = TextPrimaryColor,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (selectedFileSize.isNotEmpty()) {
                            Text(
                                text = "Size: $selectedFileSize",
                                fontSize = 13.sp,
                                color = TextSecondaryColor,
                                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp)
                            )
                        }
                        
                        Button(
                            onClick = { filePickerLauncher.launch("audio/*") },
                            colors = ButtonDefaults.buttonColors(containerColor = CardBackgroundColor.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .border(1.dp, AccentCyan.copy(alpha = 0.3f), RoundedCornerShape(10.dp)),
                            shape = RoundedCornerShape(10.dp),
                            enabled = !isProcessing
                        ) {
                            Text("Change File", color = AccentCyan, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(120.dp)
                                .border(1.5.dp, AccentPurple.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { filePickerLauncher.launch("audio/*") }
                                .background(CardBackgroundColor.copy(alpha = 0.3f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("🎵", fontSize = 38.sp, modifier = Modifier.padding(bottom = 6.dp))
                                Text("Tap to select audio file", color = TextPrimaryColor, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text("WAV, MP3, M4A, FLAC supported", color = TextSecondaryColor, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }

            // 2. Mode Selector Card
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp)
                    .border(1.dp, CardBackgroundColor.copy(alpha = 0.8f), RoundedCornerShape(16.dp)),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = CardBackgroundColor)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        "Separation Mode",
                        color = TextPrimaryColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                    
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        Button(
                            onClick = { selectedMode = "2-stem" },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (selectedMode == "2-stem") AccentPurple else CardBackgroundColor.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 6.dp)
                                .border(1.dp, if (selectedMode == "2-stem") AccentCyan.copy(alpha = 0.3f) else Color.Transparent, RoundedCornerShape(10.dp)),
                            shape = RoundedCornerShape(10.dp),
                            enabled = !isProcessing
                        ) {
                            Text("Instrumental Only", color = if (selectedMode == "2-stem") Color.White else TextPrimaryColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        
                        Button(
                            onClick = { selectedMode = "4-stem" },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (selectedMode == "4-stem") AccentPurple else CardBackgroundColor.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 6.dp)
                                .border(1.dp, if (selectedMode == "4-stem") AccentCyan.copy(alpha = 0.3f) else Color.Transparent, RoundedCornerShape(10.dp)),
                            shape = RoundedCornerShape(10.dp),
                            enabled = !isProcessing
                        ) {
                            Text("3 Instrument Stems", color = if (selectedMode == "4-stem") Color.White else TextPrimaryColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }

                        Button(
                            onClick = { selectedMode = "12-instrument" },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (selectedMode == "12-instrument") AccentPurple else CardBackgroundColor.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 6.dp)
                                .border(1.dp, if (selectedMode == "12-instrument") AccentCyan.copy(alpha = 0.3f) else Color.Transparent, RoundedCornerShape(10.dp)),
                            shape = RoundedCornerShape(10.dp),
                            enabled = !isProcessing
                        ) {
                            Text("12 Stems (HQ)", color = if (selectedMode == "12-instrument") Color.White else TextPrimaryColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // 3. Target Directory Card
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 20.dp)
                    .border(1.dp, CardBackgroundColor.copy(alpha = 0.8f), RoundedCornerShape(16.dp))
                    .shadow(4.dp, RoundedCornerShape(16.dp)),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = CardBackgroundColor)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        "📁 Target Directory",
                        color = TextPrimaryColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                    
                    Text(
                        text = customOutputFolderName,
                        color = AccentCyan,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(BackgroundColor.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                    
                    Spacer(modifier = Modifier.height(10.dp))
                    
                    Button(
                        onClick = { folderPickerLauncher.launch(null) },
                        colors = ButtonDefaults.buttonColors(containerColor = CardBackgroundColor.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, TextSecondaryColor.copy(alpha = 0.3f), RoundedCornerShape(10.dp)),
                        shape = RoundedCornerShape(10.dp),
                        enabled = !isProcessing
                    ) {
                        Text("Select Output Folder", color = TextPrimaryColor, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            
            // 4. Separation Processing / Progress Card
            if (isProcessing) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 20.dp)
                        .border(1.dp, AccentPurple.copy(alpha = 0.3f), RoundedCornerShape(16.dp)),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = CardBackgroundColor)
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "Processing Audio...",
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            color = AccentPurple,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                        
                        Text(
                            progressMessage,
                            fontSize = 13.sp,
                            color = TextPrimaryColor,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(bottom = 16.dp)
                        )
                        
                        LinearProgressIndicator(
                            progress = { progressValue },
                            color = AccentCyan,
                            trackColor = BackgroundColor,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                        )
                        
                        Text(
                            "${(progressValue * 100).toInt()}%",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 15.sp,
                            color = AccentCyan,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
            }

            // 5. Completion Preview Players Card
            if (completedStemsDir != null && !isProcessing) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 20.dp)
                        .border(1.dp, SuccessGreen.copy(alpha = 0.3f), RoundedCornerShape(16.dp)),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = CardBackgroundColor)
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "✅ Separation Successful!",
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            color = SuccessGreen,
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                        Text(
                            "Saved in: $customOutputFolderName",
                            fontSize = 11.sp,
                            color = TextSecondaryColor,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(bottom = 20.dp)
                        )
                        
                        if (executionMode == "2-stem") {
                            // Instrumental-only mix; vocal output is deliberately discarded.
                            PreviewPlayerCard(
                                title = "Instrumental Stem",
                                isPlaying = isInstPlaying,
                                progress = progressInst,
                                onPlayPauseToggle = {
                                    val file = File(context.cacheDir, "stems/instrumental.wav")
                                    if (file.exists()) {
                                        if (isInstPlaying) {
                                            playerInst?.pause()
                                            isInstPlaying = false
                                        } else {
                                            stopAllPlayers()
                                            if (playerInst == null) {
                                                playerInst = MediaPlayer().apply {
                                                    setDataSource(file.absolutePath)
                                                    prepare()
                                                    setOnCompletionListener {
                                                        isInstPlaying = false
                                                        progressInst = 0f
                                                    }
                                                }
                                            }
                                            playerInst?.start()
                                            isInstPlaying = true
                                        }
                                    }
                                },
                                onShareClick = {
                                    val file = File(context.cacheDir, "stems/instrumental.wav")
                                    if (file.exists()) shareAudioFile(context, file)
                                }
                            )
                        } else if (executionMode == "12-instrument") {
                            // Twelve instrument-specific outputs from the experimental Mega 53 model.
                            Mega53ModelStore.DEFAULT_INSTRUMENTS.forEach { stemName ->
                                val stemFile = File(context.cacheDir, "stems/$stemName.wav")
                                val stemLabel = stemName.replace('-', ' ').replaceFirstChar { it.uppercase() }
                                PreviewPlayerCard(
                                    title = "$stemLabel Stem",
                                    isPlaying = megaPlaying[stemName] == true,
                                    progress = megaProgress[stemName] ?: 0f,
                                    onPlayPauseToggle = {
                                        if (stemFile.exists()) {
                                            if (megaPlaying[stemName] == true) {
                                                megaPlayers[stemName]?.pause()
                                                megaPlaying[stemName] = false
                                            } else {
                                                stopAllPlayers()
                                                var player = megaPlayers[stemName]
                                                if (player == null) {
                                                    player = MediaPlayer().apply {
                                                        setDataSource(stemFile.absolutePath)
                                                        prepare()
                                                        setOnCompletionListener {
                                                            megaPlaying[stemName] = false
                                                            megaProgress[stemName] = 0f
                                                        }
                                                    }
                                                    megaPlayers[stemName] = player
                                                }
                                                player.start()
                                                megaPlaying[stemName] = true
                                            }
                                        }
                                    },
                                    onShareClick = {
                                        if (stemFile.exists()) shareAudioFile(context, stemFile)
                                    }
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                            }
                        } else {
                            // Three instrument stems; the model's vocal output is never surfaced.
                            PreviewPlayerCard(
                                title = "Drums Stem",
                                isPlaying = isDrumsPlaying,
                                progress = progressDrums,
                                onPlayPauseToggle = {
                                    val file = File(context.cacheDir, "stems/drums.wav")
                                    if (file.exists()) {
                                        if (isDrumsPlaying) {
                                            playerDrums?.pause()
                                            isDrumsPlaying = false
                                        } else {
                                            stopAllPlayers()
                                            if (playerDrums == null) {
                                                playerDrums = MediaPlayer().apply {
                                                    setDataSource(file.absolutePath)
                                                    prepare()
                                                    setOnCompletionListener {
                                                        isDrumsPlaying = false
                                                        progressDrums = 0f
                                                    }
                                                }
                                            }
                                            playerDrums?.start()
                                            isDrumsPlaying = true
                                        }
                                    }
                                },
                                onShareClick = {
                                    val file = File(context.cacheDir, "stems/drums.wav")
                                    if (file.exists()) shareAudioFile(context, file)
                                }
                            )
                            
                            Spacer(modifier = Modifier.height(12.dp))
                            
                            PreviewPlayerCard(
                                title = "Bass Stem",
                                isPlaying = isBassPlaying,
                                progress = progressBass,
                                onPlayPauseToggle = {
                                    val file = File(context.cacheDir, "stems/bass.wav")
                                    if (file.exists()) {
                                        if (isBassPlaying) {
                                            playerBass?.pause()
                                            isBassPlaying = false
                                        } else {
                                            stopAllPlayers()
                                            if (playerBass == null) {
                                                playerBass = MediaPlayer().apply {
                                                    setDataSource(file.absolutePath)
                                                    prepare()
                                                    setOnCompletionListener {
                                                        isBassPlaying = false
                                                        progressBass = 0f
                                                    }
                                                }
                                            }
                                            playerBass?.start()
                                            isBassPlaying = true
                                        }
                                    }
                                },
                                onShareClick = {
                                    val file = File(context.cacheDir, "stems/bass.wav")
                                    if (file.exists()) shareAudioFile(context, file)
                                }
                            )
                            
                            Spacer(modifier = Modifier.height(12.dp))
                            
                            PreviewPlayerCard(
                                title = "Other (Melodies) Stem",
                                isPlaying = isOtherPlaying,
                                progress = progressOther,
                                onPlayPauseToggle = {
                                    val file = File(context.cacheDir, "stems/other.wav")
                                    if (file.exists()) {
                                        if (isOtherPlaying) {
                                            playerOther?.pause()
                                            isOtherPlaying = false
                                        } else {
                                            stopAllPlayers()
                                            if (playerOther == null) {
                                                playerOther = MediaPlayer().apply {
                                                    setDataSource(file.absolutePath)
                                                    prepare()
                                                    setOnCompletionListener {
                                                        isOtherPlaying = false
                                                        progressOther = 0f
                                                    }
                                                }
                                            }
                                            playerOther?.start()
                                            isOtherPlaying = true
                                        }
                                    }
                                },
                                onShareClick = {
                                    val file = File(context.cacheDir, "stems/other.wav")
                                    if (file.exists()) shareAudioFile(context, file)
                                }
                            )
                        }
                    }
                }

                // ── Open Live Mixer button ────────────────────────────────
                if (completedStemsDir != null) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Button(
                        onClick = {
                            onItemClick(
                                com.example.stemsplit.LiveMixer(
                                    stemsCachePath = File(context.cacheDir, "stems").absolutePath,
                                    mode           = executionMode,
                                )
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .shadow(10.dp, RoundedCornerShape(14.dp)),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                        contentPadding = PaddingValues(),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(Color(0xFF7B2FBE), Color(0xFF00B8D9))
                                    )
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Text("🎚️", fontSize = 18.sp)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    "Open Live Mixer",
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize   = 15.sp,
                                    color      = Color.White,
                                )
                            }
                        }
                    }
                }
            }

            // Error card — shown when separation fails
            errorMessage?.let { err ->
                Spacer(modifier = Modifier.height(10.dp))
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, Color(0xFFFF5252).copy(alpha = 0.6f), RoundedCornerShape(12.dp)),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF2D0A0A))
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("❌ Separation Failed", color = Color(0xFFFF5252), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(err, color = Color(0xFFFFABAB), fontSize = 12.sp)
                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(onClick = { errorMessage = null }) {
                            Text("Dismiss", color = Color(0xFFFF5252), fontSize = 12.sp)
                        }
                    }
                }
            }

            // 6. Separate trigger Button
            if (selectedUri != null && !isProcessing) {
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = {
                        coroutineScope.launch {
                            // Check audio permission before proceeding
                            val audioPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                                Manifest.permission.READ_MEDIA_AUDIO
                            else
                                Manifest.permission.READ_EXTERNAL_STORAGE

                            if (ContextCompat.checkSelfPermission(context, audioPermission)
                                != PackageManager.PERMISSION_GRANTED
                            ) {
                                Toast.makeText(
                                    context,
                                    "Storage permission is required. Please grant it in Settings → App permissions.",
                                    Toast.LENGTH_LONG
                                ).show()
                                return@launch
                            }

                            releaseAllPlayers()
                            isProcessing = true
                            errorMessage = null
                            progressValue = 0f
                            progressMessage = "Reading source file..."
                            executionMode = selectedMode

                            if (selectedMode == "12-instrument") {
                                progressMessage = "Checking Mega 53 model…"
                                progressValue = 0f
                                try {
                                    withContext(Dispatchers.IO) {
                                        Mega53ModelStore.installBundledModel(context) { copied, total ->
                                            val fraction = if (total > 0L) copied.toFloat() / total else 0f
                                            progressValue = fraction * 0.18f
                                            progressMessage = "Preparing bundled Mega 53… ${(fraction * 100).toInt()}%"
                                        }
                                    }
                                } catch (e: Exception) {
                                    Log.e("MainScreen", "Bundled Mega 53 model installation failed", e)
                                    isProcessing = false
                                    errorMessage = e.localizedMessage ?: "Could not install the bundled Mega 53 model."
                                    return@launch
                                }
                            }

                            progressMessage = "Reading source file…"
                            val tempFile = try {
                                withContext(Dispatchers.IO) {
                                    copyUriToTempFile(context, selectedUri!!)
                                }
                            } catch (e: Exception) {
                                Log.e("MainScreen", "Failed to copy URI to temp file", e)
                                isProcessing = false
                                errorMessage = "Could not read the audio file: ${e.localizedMessage}"
                                return@launch
                            }

                            val outputDir = File(context.cacheDir, "stems").apply { mkdirs() }.absolutePath

                            // Hand off to Foreground Service — survives app backgrounding
                            StemSplitService.startSeparation(
                                context         = context,
                                inputPath       = tempFile.absolutePath,
                                outputDir       = outputDir,
                                mode            = selectedMode,
                                customOutputUri = customOutputUri?.toString()
                            )
                            // isProcessing stays true; BROADCAST_DONE will set it to false
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth(0.95f)
                        .height(56.dp)
                        .shadow(12.dp, RoundedCornerShape(14.dp)),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                    contentPadding = PaddingValues()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(PrimaryGradient),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "Separate Tracks",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 16.sp,
                            color = Color.White
                        )
                    }
                }
            }

            // Cancel button — shown while processing
            if (isProcessing) {
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = {
                        StemSplitService.stopSeparation(context)
                        isProcessing = false
                        progressMessage = "Cancelled"
                        progressValue = 0f
                    },
                    modifier = Modifier
                        .fillMaxWidth(0.95f)
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFF5252)),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFF5252).copy(alpha = 0.6f))
                ) {
                    Text("Cancel Separation", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
fun PreviewPlayerCard(
    title: String,
    isPlaying: Boolean,
    progress: Float,
    onPlayPauseToggle: () -> Unit,
    onShareClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, CardBackgroundColor.copy(alpha = 0.8f), RoundedCornerShape(12.dp)),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = BackgroundColor.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (isPlaying) AccentCyan.copy(alpha = 0.15f) else AccentPurple.copy(alpha = 0.15f))
                    .clickable { onPlayPauseToggle() },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (isPlaying) "⏸" else "▶",
                    fontSize = 16.sp,
                    color = if (isPlaying) AccentCyan else AccentPurple
                )
            }
            
            Spacer(modifier = Modifier.width(16.dp))
            
            Column(
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = title,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = TextPrimaryColor
                )
                
                Spacer(modifier = Modifier.height(6.dp))
                
                LinearProgressIndicator(
                    progress = { progress },
                    color = if (isPlaying) AccentCyan else AccentPurple,
                    trackColor = CardBackgroundColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                )
            }
            
            Spacer(modifier = Modifier.width(16.dp))
            
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(CardBackgroundColor)
                    .clickable { onShareClick() },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "📤",
                    fontSize = 16.sp
                )
            }
        }
    }
}

private fun getFileName(context: Context, uri: Uri): String? {
    var result: String? = null
    if (uri.scheme == "content") {
        val cursor = context.contentResolver.query(uri, null, null, null, null)
        cursor?.use {
            if (it.moveToFirst()) {
                val index = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (index != -1) {
                    result = it.getString(index)
                }
            }
        }
    }
    if (result == null) {
        result = uri.path
        val cut = result?.lastIndexOf('/') ?: -1
        if (cut != -1) {
            result = result?.substring(cut + 1)
        }
    }
    return result
}

private fun getFileSizeString(context: Context, uri: Uri): String {
    var sizeBytes: Long = 0
    if (uri.scheme == "content") {
        val cursor = context.contentResolver.query(uri, null, null, null, null)
        cursor?.use {
            if (it.moveToFirst()) {
                val index = it.getColumnIndex(android.provider.OpenableColumns.SIZE)
                if (index != -1) {
                    sizeBytes = it.getLong(index)
                }
            }
        }
    }
    if (sizeBytes <= 0) return ""
    val kb = sizeBytes / 1024.0
    val mb = kb / 1024.0
    return if (mb >= 1.0) {
        String.format("%.1f MB", mb)
    } else {
        String.format("%.0f KB", kb)
    }
}

private fun getFolderNameFromUri(context: Context, uri: Uri): String? {
    val document = DocumentFile.fromTreeUri(context, uri)
    return document?.name
}

private fun copyUriToTempFile(context: Context, uri: Uri): File {
    val tempFile = File.createTempFile("input_audio", ".tmp", context.cacheDir)
    tempFile.deleteOnExit()
    context.contentResolver.openInputStream(uri)?.use { input ->
        FileOutputStream(tempFile).use { output ->
            val buffer = ByteArray(1024 * 1024)
            var read: Int
            while (input.read(buffer).also { read = it } != -1) {
                output.write(buffer, 0, read)
            }
            output.flush()
        }
    }
    return tempFile
}

private fun shareAudioFile(context: Context, file: File) {
    try {
        val uri = FileProvider.getUriForFile(
            context,
            "com.example.stemsplit.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "audio/wav"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share Separated Stem"))
    } catch (e: Exception) {
        Log.e("MainScreen", "Share failed", e)
        Toast.makeText(context, "Sharing failed: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
    }
}

private fun copyStemsToDownloads(context: Context, stemsFolder: File, mode: String) {
    val outputs = when (mode) {
        "2-stem" -> listOf("instrumental.wav")
        "12-instrument" -> Mega53ModelStore.DEFAULT_INSTRUMENTS.map { "$it.wav" }
        else -> listOf("drums.wav", "bass.wav", "other.wav")
    }
    
    for (name in outputs) {
        val file = File(stemsFolder, name)
        if (!file.exists()) continue
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val contentValues = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "audio/wav")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/StemSplit")
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues)
            if (uri != null) {
                resolver.openOutputStream(uri)?.use { outputStream ->
                    FileInputStream(file).use { inputStream ->
                        inputStream.copyTo(outputStream)
                    }
                }
            }
        } else {
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val stemSplitFolder = File(downloadsDir, "StemSplit")
            if (!stemSplitFolder.exists()) {
                stemSplitFolder.mkdirs()
            }
            val destFile = File(stemSplitFolder, name)
            FileInputStream(file).use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            }
        }
    }
}

private fun copyStemsToCustomFolder(context: Context, stemsFolder: File, treeUri: Uri, mode: String) {
    val pickedDir = DocumentFile.fromTreeUri(context, treeUri) ?: return
    val outputs = when (mode) {
        "2-stem" -> listOf("instrumental.wav")
        "12-instrument" -> Mega53ModelStore.DEFAULT_INSTRUMENTS.map { "$it.wav" }
        else -> listOf("drums.wav", "bass.wav", "other.wav")
    }
    
    for (name in outputs) {
        val file = File(stemsFolder, name)
        if (!file.exists()) continue
        
        val existing = pickedDir.findFile(name)
        existing?.delete()
        
        val docFile = pickedDir.createFile("audio/wav", name)
        if (docFile != null) {
            context.contentResolver.openOutputStream(docFile.uri)?.use { outputStream ->
                FileInputStream(file).use { inputStream ->
                    inputStream.copyTo(outputStream)
                }
            }
        }
    }
}
