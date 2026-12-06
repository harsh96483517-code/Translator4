package com.harsh.pdfhinditranslator.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.filled.*

val Purple = Color(0xFF7C5CFF)
val Blue = Color(0xFF3B82F6)
val LocalHaptics = compositionLocalOf { true }

@Composable
fun isDark(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

@Composable
fun AppTheme(mode: Int, content: @Composable () -> Unit) {
    val dark = when (mode) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    val scheme = if (dark) darkColorScheme(
        primary = Purple, secondary = Blue, background = Color(0xFF0B0B1F), surface = Color(0xFF14142B),
        onBackground = Color(0xFFEDEBFF), onSurface = Color(0xFFEDEBFF)
    ) else lightColorScheme(
        primary = Color(0xFF6A47F0), secondary = Color(0xFF2563EB), background = Color(0xFFF4F2FF), surface = Color.White,
        onBackground = Color(0xFF16133A), onSurface = Color(0xFF16133A)
    )
    MaterialTheme(colorScheme = scheme, content = content)
}

/** Soft blurred colour orbs behind everything: the "liquid" part of the glass look. */
@Composable
fun GlassBackground(content: @Composable BoxScope.() -> Unit) {
    val dark = isDark()
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.size(320.dp).offset((-100).dp, (-80).dp).blur(90.dp).background(Purple.copy(alpha = if (dark) .45f else .35f), CircleShape))
        Box(Modifier.size(300.dp).align(Alignment.BottomEnd).offset(90.dp, 60.dp).blur(90.dp).background(Blue.copy(alpha = if (dark) .4f else .3f), CircleShape))
        content()
    }
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val dark = isDark()
    val shape = RoundedCornerShape(24.dp)
    val fill = if (dark) Color.White.copy(alpha = .08f) else Color.White.copy(alpha = .62f)
    val border = Brush.linearGradient(
        listOf(Color.White.copy(alpha = if (dark) .35f else .9f), Color.White.copy(alpha = if (dark) .05f else .25f))
    )
    var m = modifier.clip(shape).background(fill).border(1.dp, border, shape)
    if (onClick != null) m = m.clickable(onClick = onClick)
    Column(m.padding(16.dp), content = content)
}

@Composable
fun GradientButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null, onClick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val on = LocalHaptics.current
    Box(
        modifier.clip(RoundedCornerShape(18.dp))
            .background(Brush.horizontalGradient(listOf(Purple, Blue)), alpha = if (enabled) 1f else .4f)
            .clickable(enabled = enabled) {
                if (on) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, null, tint = Color.White)
                Spacer(Modifier.width(8.dp))
            }
            Text(text, color = Color.White, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun ScreenTitle(title: String, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        actions()
    }
}

fun fmtSize(b: Long): String = when {
    b >= 1L shl 30 -> "%.1f GB".format(b / 1073741824.0)
    b >= 1L shl 20 -> "%.1f MB".format(b / 1048576.0)
    b >= 1L shl 10 -> "%.0f KB".format(b / 1024.0)
    else -> "$b B"
}

fun fmtEta(sec: Int): String = when {
    sec < 0 -> "calculating…"
    sec < 60 -> "$sec s"
    else -> "${sec / 60} min ${sec % 60} s"
}
