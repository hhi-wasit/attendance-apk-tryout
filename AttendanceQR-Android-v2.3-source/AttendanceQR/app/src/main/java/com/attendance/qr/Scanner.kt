@file:OptIn(ExperimentalGetImage::class)

package com.attendance.qr

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors

@Composable
fun ScannerPanel(classId: String, sessionId: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }

    val cls = Store.classes.find { it.id == classId }
    val session = cls?.sessions?.find { it.id == sessionId }
    var msg by remember { mutableStateOf("وجّه الكاميرا نحو رمز QR الخاص بالطالب") }
    var msgColor by remember { mutableStateOf(Color(0xFF334155)) }
    var lastRaw by remember { mutableStateOf("") }
    var lastTime by remember { mutableStateOf(0L) }
    val tone = remember { ToneGenerator(AudioManager.STREAM_MUSIC, 100) }
    DisposableEffect(Unit) { onDispose { tone.release() } }

    val handler by rememberUpdatedState({ raw: String ->
        val now = SystemClock.elapsedRealtime()
        if (!(raw == lastRaw && now - lastTime < 2500)) {
            lastRaw = raw; lastTime = now
            val parsed = Exports.parseFull(raw)
            val id = parsed?.first
            val name = Store.classes.find { it.id == classId }?.students?.find { it.id == id }?.name ?: ""
            if (id == null) {
                msg = "رمز غير صالح"; msgColor = Red; tone.startTone(ToneGenerator.TONE_PROP_NACK, 250)
            } else when (Store.mark(classId, sessionId, id, parsed?.second)) {
                ScanResult.OK -> { msg = "✓ تم تسجيل الحضور: $name"; msgColor = Green; tone.startTone(ToneGenerator.TONE_PROP_BEEP, 250) }
                ScanResult.DUPLICATE -> { msg = "سبق تسجيل: $name"; msgColor = Amber; tone.startTone(ToneGenerator.TONE_PROP_NACK, 250) }
                ScanResult.UNKNOWN -> { msg = "الطالب غير موجود في هذه المادة"; msgColor = Red; tone.startTone(ToneGenerator.TONE_PROP_NACK, 250) }
                ScanResult.LOCKED -> { msg = "المحاضرة مقفلة"; msgColor = Red; tone.startTone(ToneGenerator.TONE_PROP_NACK, 250) }
                ScanResult.OLD_QR -> { msg = "رمز قديم — تم إعادة توليد رمز هذا الطالب"; msgColor = Red; tone.startTone(ToneGenerator.TONE_PROP_NACK, 250) }
                // roster student of another group / stage: not recorded here, and never counted absent here
                ScanResult.OTHER_GROUP -> { val r = Store.rosterOf(id); msg = "الطالب من مجموعة أخرى: ${r?.label() ?: ""} (${r?.name ?: id})"; msgColor = Red; tone.startTone(ToneGenerator.TONE_PROP_NACK, 250) }
            }
        }
    })

    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Black)
    ) {
        Box(Modifier.fillMaxWidth().height(280.dp)) {
            if (granted) {
                CameraPreview { handler(it) }
                Box(
                    Modifier.align(Alignment.Center).size(170.dp)
                        .border(BorderStroke(3.dp, Color.White.copy(alpha = 0.9f)), RoundedCornerShape(18.dp))
                )
            } else {
                Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("نحتاج إذن الكاميرا لمسح الرموز", color = Color.White, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) { Text("السماح بالكاميرا") }
                }
            }
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("الحضور: ${session?.attended?.size ?: 0} / ${cls?.students?.size ?: 0}", color = Color.White,
                    fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Button(onClick = onClose, colors = ButtonDefaults.buttonColors(containerColor = Red),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 2.dp)) { Text("✕ إغلاق الكاميرا", fontSize = 13.sp) }
            }
            Text(
                msg, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(msgColor).padding(12.dp)
            )
        }
    }
}

@Composable
fun CameraPreview(onCode: (String) -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val scanner = remember {
        BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
    }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { ProcessCameraProvider.getInstance(ctx).get().unbindAll() }
            scanner.close()
            executor.shutdown()
        }
    }
    AndroidView(modifier = Modifier.fillMaxSize(), factory = { c ->
        val view = PreviewView(c).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
        val future = ProcessCameraProvider.getInstance(c)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            analysis.setAnalyzer(executor) { proxy ->
                val media = proxy.image
                if (media != null) {
                    val img = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
                    scanner.process(img)
                        .addOnSuccessListener { codes -> codes.firstOrNull()?.rawValue?.let(onCode) }
                        .addOnCompleteListener { proxy.close() }
                } else proxy.close()
            }
            provider.unbindAll()
            provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        }, ContextCompat.getMainExecutor(c))
        view
    })
}
