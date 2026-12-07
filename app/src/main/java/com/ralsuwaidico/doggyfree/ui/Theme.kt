package com.ralsuwaidico.doggyfree.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import com.ralsuwaidico.doggyfree.core.Quality
import com.ralsuwaidico.doggyfree.warnings.Zone

data class Palette(
    val bg: Color, val card: Color, val cardHi: Color, val text: Color, val dim: Color, val accent: Color,
    val normal: Color, val caution: Color, val critical: Color, val line: Color,
)

val NightPalette = Palette(Color(0xFF0B0D10), Color(0xFF15191F), Color(0xFF1E242C), Color(0xFFF4F6F8), Color(0xFF8C96A3), Color(0xFFFF8A00),
    Color(0xFF2ECC71), Color(0xFFFFC400), Color(0xFFFF3B30), Color(0xFF2A313A))
val DayPalette = Palette(Color(0xFFFFFFFF), Color(0xFFF1F3F5), Color(0xFFE2E6EA), Color(0xFF000000), Color(0xFF3A4048), Color(0xFFD35400),
    Color(0xFF0A8F3C), Color(0xFFB37400), Color(0xFFC0001A), Color(0xFFB8C0C8))
val RedPalette = Palette(Color(0xFF000000), Color(0xFF120404), Color(0xFF1E0808), Color(0xFFFF3B2F), Color(0xFF992219), Color(0xFFFF5A3C),
    Color(0xFFB34030), Color(0xFFFF7A3C), Color(0xFFFF1A1A), Color(0xFF3A0E0A))

val LocalPalette = compositionLocalOf { NightPalette }

@Composable
fun DoggyTheme(p: Palette, content: @Composable () -> Unit) {
    val scheme = if (p == DayPalette) lightColorScheme(primary = p.accent, background = p.bg, surface = p.card, onSurface = p.text, onBackground = p.text)
    else darkColorScheme(primary = p.accent, background = p.bg, surface = p.card, onSurface = p.text, onBackground = p.text, surfaceVariant = p.cardHi)
    androidx.compose.runtime.CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

fun Palette.zone(z: Zone) = when (z) { Zone.NORMAL -> normal; Zone.CAUTION -> caution; Zone.CRITICAL -> critical }

fun Palette.quality(q: Quality) = when (q) {
    Quality.LIVE -> normal; Quality.ESTIMATED -> Color(0xFF4FA3FF); Quality.CALCULATED -> Color(0xFF9B8CFF)
    Quality.STALE -> caution; Quality.UNAVAILABLE -> dim; Quality.SIMULATED -> Color(0xFFFF4FD8)
}

val SeriesColors = listOf(Color(0xFFFF8A00), Color(0xFF4FA3FF), Color(0xFF2ECC71), Color(0xFFFF4F7A), Color(0xFFB98CFF), Color(0xFFFFD84F))
