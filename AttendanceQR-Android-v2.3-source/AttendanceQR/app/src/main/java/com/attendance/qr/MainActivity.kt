package com.attendance.qr

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

val Teal = Color(0xFF0F766E)
val TealDark = Color(0xFF134E4A)
val Amber = Color(0xFFF59E0B)
val Bg = Color(0xFFF4F7F8)
val MutedText = Color(0xFF64748B)
val Green = Color(0xFF16A34A)
val Red = Color(0xFFDC2626)
val Blue = Color(0xFF2563EB)
val LateColor = Color(0xFFB45309)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Sync.init(applicationContext)
        Store.init(applicationContext)
        Sync.startLoop()
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Teal, secondary = Amber, background = Bg, surface = Color.White, onSurface = Color(0xFF102A43))) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { Root() }
            }
        }
    }
}

@Composable
fun Root() {
    var welcome by remember { mutableStateOf(Sync.needsWelcome()) }
    if (welcome) { WelcomeScreen { welcome = false }; return }
    var openId by remember { mutableStateOf<String?>(null) }
    var session by remember { mutableStateOf<String?>(null) }
    val cls = Store.classes.find { it.id == openId }
    BackHandler(openId != null) { openId = null }
    if (cls == null) HomeScreen { openId = it; session = null }
    else {
        val s = cls.sessions.find { it.id == session } ?: cls.sessions.lastOrNull()
        ClassScreen(cls, s?.id, { session = it }, { openId = null })
    }
}
