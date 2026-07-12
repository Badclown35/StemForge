package com.example.stemsplit

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.example.stemsplit.theme.StemSplitTheme

class MainActivity : ComponentActivity() {

    // ─── Runtime permission request ──────────────────────────────────────────
    // All permissions requested together in a single prompt batch.
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        // Log which permissions were granted/denied for debugging
        results.forEach { (perm, granted) ->
            android.util.Log.d("MainActivity", "Permission $perm → ${if (granted) "GRANTED" else "DENIED"}")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestRequiredPermissions()

        setContent {
            var isDarkTheme by remember { mutableStateOf(true) }
            StemSplitTheme(darkTheme = isDarkTheme, dynamicColor = false) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    MainNavigation(isDark = isDarkTheme, onToggleTheme = { isDarkTheme = !isDarkTheme })
                }
            }
        }
    }

    /**
     * Builds the correct permission list for the running Android version and requests
     * only the ones that haven't been granted yet.
     *
     * Android version mapping:
     *  - API < 29 (Android 9-): needs WRITE_EXTERNAL_STORAGE + READ_EXTERNAL_STORAGE
     *  - API 29–32 (Android 10–12): needs READ_EXTERNAL_STORAGE only (scoped storage for writes)
     *  - API 33+ (Android 13+): needs READ_MEDIA_AUDIO + POST_NOTIFICATIONS
     */
    private fun requestRequiredPermissions() {
        val required = mutableListOf<String>()

        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                // Android 13+ — granular media permission + notifications
                required += Manifest.permission.READ_MEDIA_AUDIO
                required += Manifest.permission.POST_NOTIFICATIONS
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                // Android 10–12 — scoped storage; only need READ for content URIs
                required += Manifest.permission.READ_EXTERNAL_STORAGE
            }
            else -> {
                // Android 9 and below — full external storage access
                required += Manifest.permission.READ_EXTERNAL_STORAGE
                required += Manifest.permission.WRITE_EXTERNAL_STORAGE
            }
        }

        // Only request permissions that haven't been granted yet
        val toRequest = required.filter { perm ->
            ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED
        }

        if (toRequest.isNotEmpty()) {
            permissionLauncher.launch(toRequest.toTypedArray())
        }
    }
}
