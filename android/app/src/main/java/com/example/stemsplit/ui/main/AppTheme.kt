package com.example.stemsplit.ui.main

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// ─────────────────────────────────────────────────────────────────────────────
// Global dark/light theme flag — set by MainScreen on each composition
// ─────────────────────────────────────────────────────────────────────────────
var isDarkThemeGlobal: Boolean = true

// ─────────────────────────────────────────────────────────────────────────────
// App-wide design token colours — accessible from all UI files in this package
// ─────────────────────────────────────────────────────────────────────────────
val PrimaryGradient: Brush
    get() = if (isDarkThemeGlobal) {
        Brush.horizontalGradient(listOf(Color(0xFF7C4DFF), Color(0xFF00E5FF)))
    } else {
        Brush.horizontalGradient(listOf(Color(0xFF6200EE), Color(0xFF00ACC1)))
    }

val BackgroundColor: Color
    get() = if (isDarkThemeGlobal) Color(0xFF0C0A1C) else Color(0xFFF5F4FA)

val CardBackgroundColor: Color
    get() = if (isDarkThemeGlobal) Color(0xFF171430) else Color(0xFFFFFFFF)

val TextPrimaryColor: Color
    get() = if (isDarkThemeGlobal) Color(0xFFF0EFFF) else Color(0xFF1A1730)

val TextSecondaryColor: Color
    get() = if (isDarkThemeGlobal) Color(0xFF9E9AC3) else Color(0xFF6E6A8A)

val AccentCyan: Color
    get() = if (isDarkThemeGlobal) Color(0xFF00E5FF) else Color(0xFF008D9B)

val AccentPurple: Color
    get() = if (isDarkThemeGlobal) Color(0xFF7C4DFF) else Color(0xFF6200EE)

val SuccessGreen: Color
    get() = if (isDarkThemeGlobal) Color(0xFF00E676) else Color(0xFF2E7D32)
