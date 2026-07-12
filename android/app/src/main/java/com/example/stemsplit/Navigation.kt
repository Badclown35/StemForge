package com.example.stemsplit

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.example.stemsplit.ui.main.LiveMixerScreen
import com.example.stemsplit.ui.main.MainScreen
import java.io.File

@Composable
fun MainNavigation(isDark: Boolean, onToggleTheme: () -> Unit) {
  val backStack = rememberNavBackStack(Main)

  NavDisplay(
    backStack = backStack,
    onBack = { backStack.removeLastOrNull() },
    entryProvider =
      entryProvider {
        entry<Main> {
          MainScreen(
            isDark = isDark,
            onToggleTheme = onToggleTheme,
            onItemClick = { navKey -> backStack.add(navKey) },
            modifier = Modifier.safeDrawingPadding()
          )
        }
        entry<LiveMixer> { key ->
          LiveMixerScreen(
            stemsCacheDir = File(key.stemsCachePath),
            mode          = key.mode,
            onBack        = { backStack.removeLastOrNull() },
            modifier      = Modifier.safeDrawingPadding(),
          )
        }
      },
  )
}
