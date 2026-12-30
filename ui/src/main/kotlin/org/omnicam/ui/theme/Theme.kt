package org.omnicam.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * OmniCam uses a dark charcoal camera-first palette (see DESIGN.md section 6).
 * No dynamic color / GMS dependency so the foss flavor stays F-Droid clean.
 */
private val OmniCamColors = darkColorScheme(
    primary = Color(0xFF7DD3FC),
    onPrimary = Color(0xFF00131C),
    secondary = Color(0xFFA5B4FC),
    onSecondary = Color(0xFF00131C),
    background = Color(0xFF121212),
    onBackground = Color(0xFFF5F5F5),
    surface = Color(0xFF1E1E1E),
    onSurface = Color(0xFFF5F5F5),
    surfaceVariant = Color(0xFF2A2A2A),
    onSurfaceVariant = Color(0xFFCACACA),
    error = Color(0xFFFFB4AB),
)

@Composable
fun OmniCamTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = OmniCamColors,
        typography = Typography(),
        content = content,
    )
}
