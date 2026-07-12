package com.example.stemsplit

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable data object Main : NavKey

/** Opens the live mixer screen for a completed separation session. */
@Serializable data class LiveMixer(
    val stemsCachePath: String,  // absolute path to context.cacheDir/stems
    val mode: String,            // "2-stem" or "4-stem"
) : NavKey
