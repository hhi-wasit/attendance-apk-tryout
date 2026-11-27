package com.attendance.qr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun timeText(ms: Long): String =
    if (ms == 0L) "لم تتم بعد" else SimpleDateFormat("d MMM  h:mm a", Locale("ar")).format(Date(ms))

/** Compact status row in the home header: online/offline, pending changes, last sync. */
@Composable
fun SyncBar(onClick: () -> Unit) {
    val u = Sync.ui
    val dot = when { !u.loggedIn -> Color(0xFFCBD5E1); u.running -> Amber; !u.online -> Red; u.failed > 0 -> Color(0xFFEA580C); u.pending > 0 -> Amber; else -> Color(0xFF4ADE80) }
    val text = when {
        !u.loggedIn -> "المزامنة غير مفعّلة — اضغط لتسجيل الدخول"
        u.running -> "جارٍ المزامنة…"
        !u.online -> "غير متصل • ${u.pending} تغيير بانتظار الإرسال"
        u.pending > 0 -> "بانتظار الإرسال: ${u.pending}"
        u.failed > 0 -> "فشل ${u.failed} • آخر مزامنة ${timeText(u.lastSync)}"
        else -> "متزامن • آخر مزامنة ${timeText(u.lastSync)}"
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.13f)).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(8.dp))
        Text(text, color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text("⟳", color = Color.White, fontSize = 18.sp, modifier = Modifier.clickable { if (u.loggedIn) Sync.requestSync() else onClick() })
    }
}

/** Login + sync details (server, user, pending/failed changes, sync now, retry, logout). */
@Composable
fun SyncDialog(onDismiss: () -> Unit) {
    val u = Sync.ui
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf(u.server) }
    var byCode by remember { mutableStateOf(true) }
    var code by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (u.loggedIn) "المزامنة مع لوحة الويب" else "تسجيل الدخول للمزامنة", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!u.loggedIn) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = byCode, onClick = { byCode = true; err = null }, label = { Text("رمز الأستاذ") })
                        FilterChip(selected = !byCode, onClick = { byCode = false; err = null }, label = { Text("اسم المستخدم (للمسؤول)") })
                    }
                }
                if (!u.loggedIn && byCode) {
                    Text("اكتب الرمز المكوّن من 6 خانات الذي أعطاك إياه مسؤول البرنامج، فتظهر موادك تلقائيًا.", fontSize = 13.sp, color = MutedText)
                    CodeField(code) { code = it; err = null }
                } else if (!u.loggedIn) {
                    Text("سجّل الدخول بحساب المحاضر نفسه المستخدم في لوحة الويب. يعمل التطبيق دون إنترنت وتُرسل التغييرات تلقائيًا عند الاتصال.", fontSize = 13.sp, color = MutedText)
                    OutlinedTextField(server, { server = it }, label = { Text("عنوان الخادم") }, singleLine = true, shape = RoundedCornerShape(14.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    OutlinedTextField(user, { user = it }, label = { Text("اسم المستخدم") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                    OutlinedTextField(pass, { pass = it }, label = { Text("كلمة المرور") }, singleLine = true, shape = RoundedCornerShape(14.dp),
                        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                    if (u.pending > 0) Text("لديك ${u.pending} تغيير محفوظ على الجهاز سيُرفع بعد تسجيل الدخول.", fontSize = 12.sp, color = Teal)
                } else {
                    Line("المستخدم", u.user)
                    Line("الخادم", u.server)
                    Line("الحالة", if (u.running) "جارٍ المزامنة…" else if (u.online) "متصل" else "غير متصل")
                    Line("آخر مزامنة ناجحة", timeText(u.lastSync))
                    Line("تغييرات بانتظار الإرسال", u.pending.toString())
                    Line("عمليات فاشلة", u.failed.toString())
                    Line("هذا الجهاز", u.deviceId)
                    if (u.failures.isNotEmpty()) {
                        Text("أخطاء المزامنة:", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        u.failures.take(8).forEach { Text("• $it", fontSize = 12.sp, color = Red) }
                    }
                }
                (err ?: u.error)?.let { Text(it, color = Red, fontSize = 13.sp) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Amber)
            }
        },
        confirmButton = {
            if (!u.loggedIn && byCode) TextButton(enabled = !busy && code.length == 6, onClick = {
                busy = true; err = null
                scope.launch { val e = Sync.loginWithCode(code); busy = false; if (e == null) onDismiss() else err = e }
            }) { Text("دخول", color = Teal, fontWeight = FontWeight.Bold) }
            else if (!u.loggedIn) TextButton(enabled = !busy && user.isNotBlank() && pass.isNotEmpty(), onClick = {
                busy = true; err = null
                scope.launch { val e = Sync.login(server, user, pass); busy = false; if (e == null) onDismiss() else err = e }
            }) { Text("تسجيل الدخول", color = Teal, fontWeight = FontWeight.Bold) }
            else Row {
                if (u.failed > 0) TextButton(onClick = { Sync.retryFailed() }) { Text("إعادة المحاولة") }
                TextButton(onClick = { Sync.requestSync() }) { Text("مزامنة الآن", color = Teal, fontWeight = FontWeight.Bold) }
            }
        },
        dismissButton = {
            Row {
                if (u.loggedIn) TextButton(onClick = { Sync.logout(); onDismiss() }) { Text("تسجيل الخروج", color = Red) }
                TextButton(onClick = onDismiss) { Text("إغلاق") }
            }
        }
    )
}

@Composable
private fun Line(k: String, v: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(k, color = MutedText, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(v, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** 6-character teacher code input (letters + digits, upper case, spaced monospace). */
@Composable
fun CodeField(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, { v -> onChange(v.uppercase().filter { it.isLetterOrDigit() && it.code < 128 }.take(6)) },
        Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(16.dp),
        placeholder = { Text("مثال: K7M2Q9", textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 26.sp, letterSpacing = 6.sp, textAlign = TextAlign.Center, fontWeight = FontWeight.Bold),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, keyboardType = KeyboardType.Ascii)
    )
}

/** First run only: the teacher types the code from the administrator, or continues without an account. */
@Composable
fun WelcomeScreen(onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    Column(
        Modifier.fillMaxSize().background(Bg).verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        Spacer(Modifier.height(40.dp))
        Box(Modifier.size(84.dp).clip(RoundedCornerShape(26.dp)).background(Teal), contentAlignment = Alignment.Center) { Text("✓", color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.height(18.dp))
        Text("حضور الطلاب", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = TealDark)
        Text("أهلًا بك", fontSize = 15.sp, color = MutedText)
        Spacer(Modifier.height(28.dp))
        Card(shape = RoundedCornerShape(22.dp), colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("رمز الأستاذ", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("اكتب الرمز المكوّن من 6 خانات الذي أعطاك إياه مسؤول البرنامج، فتظهر موادك وطلابها تلقائيًا.", fontSize = 13.sp, color = MutedText)
                CodeField(code) { code = it; err = null }
                err?.let { Text(it, color = Red, fontSize = 13.sp) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Amber)
                Button(
                    onClick = { busy = true; err = null; scope.launch { val e = Sync.loginWithCode(code); busy = false; if (e == null) onDone() else err = e } },
                    enabled = code.length == 6 && !busy, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Teal)
                ) { Text("دخول", fontSize = 17.sp, fontWeight = FontWeight.Bold) }
            }
        }
        Spacer(Modifier.height(14.dp))
        TextButton(onClick = { Sync.skipWelcome(); onDone() }) { Text("استخدام التطبيق بدون رمز", color = MutedText) }
        Text("يمكن إدخال الرمز لاحقًا من شريط المزامنة في الشاشة الرئيسية.", fontSize = 12.sp, color = MutedText, textAlign = TextAlign.Center)
    }
}
