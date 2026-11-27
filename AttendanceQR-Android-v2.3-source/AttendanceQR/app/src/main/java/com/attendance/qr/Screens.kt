@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.attendance.qr

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// ---------------------------------------------------------------- Home
@Composable
fun HomeScreen(onOpen: (String) -> Unit) {
    var showAdd by remember { mutableStateOf(false) }
    var showSync by remember { mutableStateOf(false) }
    var showQr by remember { mutableStateOf(false) }
    var rosterResult by remember { mutableStateOf<RosterResult?>(null) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // roster import: administrators (or the phone used without an account)
    val canEditRoster = !Sync.ui.loggedIn || Sync.ui.role in setOf("super_admin", "admin", "dept_admin")
    val rosterPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val list = withContext(Dispatchers.IO) { Importer.read(ctx, uri) }
                if (list.isEmpty()) Toast.makeText(ctx, "لم يتم العثور على طلاب في الملف", Toast.LENGTH_LONG).show()
                else rosterResult = Store.importRoster(list)
            } catch (e: Exception) { Toast.makeText(ctx, e.message ?: "تعذّر قراءة الملف", Toast.LENGTH_LONG).show() }
        }
    }
    var query by remember { mutableStateOf("") }
    // filters (القسم / المرحلة / المجموعة / الفصل الدراسي) — kept while the app is open
    var fDept by rememberSaveable { mutableStateOf("") }
    var fStage by rememberSaveable { mutableStateOf("") }
    var fGrp by rememberSaveable { mutableStateOf("") }
    var fSem by rememberSaveable { mutableStateOf("") }
    val all = Store.classes
    val totalStudents = all.sumOf { it.students.size }
    val totalSessions = all.sumOf { it.sessions.size }
    val q = query.trim()
    val visibleClasses = all.filter { c ->
        (q.isEmpty() || listOf(c.name, c.teacher, c.department, c.stage, c.grp, c.room, c.semester).any { it.contains(q, ignoreCase = true) }) &&
            (fDept.isEmpty() || c.department == fDept) && (fStage.isEmpty() || c.stage == fStage) &&
            (fGrp.isEmpty() || c.grp == fGrp) && (fSem.isEmpty() || c.semester == fSem)
    }
    val col = remember { java.text.Collator.getInstance(java.util.Locale("ar")) }
    // grouped like the web dashboard: القسم — المرحلة, then group / name
    val groups = visibleClasses.groupBy { c -> listOf(c.department.ifBlank { "بدون قسم" }, c.stage).filter { it.isNotBlank() }.joinToString(" — ") }
        .toSortedMap { a, b -> col.compare(a, b) }
        .mapValues { (_, v) -> v.sortedWith { a, b -> col.compare(a.grp + " " + a.semester + " " + a.name, b.grp + " " + b.semester + " " + b.name) } }
    fun opts(f: (ClassItem) -> String) = all.map(f).filter { it.isNotBlank() }.distinct().sortedWith { a, b -> col.compare(a, b) }

    Scaffold(
        containerColor = Bg,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showAdd = true },
                containerColor = Teal, contentColor = Color.White,
                shape = RoundedCornerShape(18.dp),
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text("إضافة مادة", fontWeight = FontWeight.Bold) }
            )
        }
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(bottom = 100.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            item {
                Column(
                    Modifier.fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Teal, TealDark)), RoundedCornerShape(bottomStart = 30.dp, bottomEnd = 30.dp))
                        .padding(horizontal = 22.dp, vertical = 26.dp)
                ) {
                    Text("AttendanceQR", color = Color.White.copy(alpha = 0.78f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text("حضور الطلاب", color = Color.White, fontSize = 29.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(5.dp))
                    Text("إدارة المواد وتسجيل الحضور بسهولة", color = Color.White.copy(alpha = 0.88f), fontSize = 14.sp)
                    Spacer(Modifier.height(20.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        HomeMetric("المواد", Store.classes.size.toString(), Modifier.weight(1f))
                        HomeMetric("الطلاب", totalStudents.toString(), Modifier.weight(1f))
                        HomeMetric("المحاضرات", totalSessions.toString(), Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(14.dp))
                    SyncBar { showSync = true }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (canEditRoster) Button(onClick = { rosterPicker.launch(arrayOf("*/*")) }, Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.18f))) { Text("📚 ملف طلاب المرحلة", fontSize = 13.sp, textAlign = TextAlign.Center) }
                        Button(onClick = { showQr = true }, Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Amber)) { Text("🔳 تصدير رموز QR", fontSize = 13.sp, textAlign = TextAlign.Center) }
                    }
                    if (Store.roster.isNotEmpty()) Text("سجل الطلاب: ${Store.roster.size} طالب", color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                }
            }
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(top = 22.dp)) {
                    Text("المواد الدراسية", color = Color(0xFF102A43), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("اختر مادة لعرض الطلاب وتسجيل الحضور", color = MutedText, fontSize = 13.sp, modifier = Modifier.padding(top = 3.dp, bottom = 14.dp))
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = { Text("ابحث عن مادة...") },
                        leadingIcon = { Text("⌕", fontSize = 24.sp, color = Teal) },
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Teal,
                            unfocusedBorderColor = Color(0xFFDCE5E8),
                            focusedContainerColor = Color.White,
                            unfocusedContainerColor = Color.White
                        )
                    )
                    if (all.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            FilterMenu("كل الأقسام", opts { it.department }, fDept) { fDept = it }
                            FilterMenu("كل المراحل", opts { it.stage }, fStage) { fStage = it }
                            FilterMenu("كل المجموعات", opts { it.grp }, fGrp, prefix = "مجموعة ") { fGrp = it }
                            FilterMenu("كل الفصول الدراسية", opts { it.semester }, fSem) { fSem = it }
                            if (fDept + fStage + fGrp + fSem != "") TextButton(onClick = { fDept = ""; fStage = ""; fGrp = ""; fSem = "" }) { Text("✕ مسح", color = Red, fontSize = 13.sp) }
                        }
                        Text("${visibleClasses.size} من ${all.size} مادة", color = MutedText, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            if (Store.classes.isEmpty()) {
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 36.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(Modifier.size(76.dp).clip(CircleShape).background(Color(0xFFE0F2F1)), contentAlignment = Alignment.Center) {
                            Text("＋", color = Teal, fontSize = 36.sp, fontWeight = FontWeight.Light)
                        }
                        Spacer(Modifier.height(14.dp))
                        Text("ابدأ بإضافة أول مادة", color = Color(0xFF102A43), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        Text("ستظهر المواد وقوائم الطلاب هنا", color = MutedText, fontSize = 14.sp, textAlign = TextAlign.Center)
                    }
                }
            } else if (visibleClasses.isEmpty()) {
                item { Text("لا توجد مادة مطابقة للبحث أو التصفية", color = MutedText, modifier = Modifier.fillMaxWidth().padding(32.dp), textAlign = TextAlign.Center) }
            } else {
                groups.forEach { (title, list) ->
                    item(key = "h:$title") {
                        Text("$title  (${list.size})", color = TealDark, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 18.dp, bottom = 2.dp))
                    }
                    items(list, key = { it.id }) { c -> SubjectCard(c) { onOpen(c.id) } }
                }
            }
        }
    }
    if (showSync) SyncDialog { showSync = false }
    if (showQr) QrExportDialog { showQr = false }
    rosterResult?.let { r ->
        AlertDialog(
            onDismissRequest = { rosterResult = null },
            title = { Text("نتيجة استيراد ملف المرحلة", fontWeight = FontWeight.Bold) },
            text = {
                Text("طلاب جدد: ${r.added}\nتحديث بيانات: ${r.updated}\nأرقام مولّدة تلقائيًا: ${r.generated}\nأُضيفوا إلى قوائم المواد: ${r.distributed}" +
                    (if (r.skipped > 0) "\nصفوف متخطاة (بلا اسم أو مكررة): ${r.skipped}" else "") +
                    "\n\nكل مادة تأخذ طلاب قسمها ومرحلتها ومجموعتها تلقائيًا، والمادة بلا مجموعة تأخذ كل مجموعات المرحلة.")
            },
            confirmButton = { TextButton(onClick = { rosterResult = null }) { Text("تم", color = Teal, fontWeight = FontWeight.Bold) } }
        )
    }
    if (showAdd) SubjectDialog(
        title = "مادة جديدة",
        initial = SubjectInfo(department = fDept, stage = fStage, grp = fGrp, semester = fSem),
        copyChoices = all.filter { it.students.isNotEmpty() },
        onDismiss = { showAdd = false }
    ) { info, copyFrom -> showAdd = false; onOpen(Store.addClass(info, copyFrom)) }
}

/** QR codes for a department / stage / group from the roster (or every subject's students if the roster is empty). */
@Composable
private fun QrExportDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var fDept by remember { mutableStateOf("") }
    var fStage by remember { mutableStateOf("") }
    var fGrp by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val col = remember { java.text.Collator.getInstance(java.util.Locale("ar")) }
    val src = Store.roster.ifEmpty {
        Store.classes.flatMap { c -> c.students.map { RosterStudent(it.id, it.name, it.dept.ifBlank { c.department }, it.stage.ifBlank { c.stage }, it.grp.ifBlank { c.grp }) } }.distinctBy { it.no }
    }
    fun opts(f: (RosterStudent) -> String) = src.map(f).filter { it.isNotBlank() }.distinct().sortedWith { a, b -> col.compare(a, b) }
    val picked = src.filter { (fDept.isEmpty() || it.dept == fDept) && (fStage.isEmpty() || it.stage == fStage) && (fGrp.isEmpty() || it.grp == fGrp) }
    val title = listOf(fDept, fStage, if (fGrp.isNotBlank()) "مجموعة $fGrp" else "").filter { it.isNotBlank() }.joinToString(" — ").ifBlank { "كل الطلاب" }
    fun export(mime: String, build: (ClassItem) -> java.io.File) {
        if (busy || picked.isEmpty()) return
        busy = true
        val pseudo = ClassItem("qr", title, picked.map { Student(it.no, it.name) }, emptyList())
        scope.launch {
            try { val f = withContext(Dispatchers.IO) { build(pseudo) }; Exports.share(ctx, f, mime) }
            catch (e: Exception) { Toast.makeText(ctx, "تعذّر التصدير", Toast.LENGTH_LONG).show() }
            finally { busy = false }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("تصدير رموز QR", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (src.isEmpty()) Text("لا يوجد طلاب بعد — استورد ملف طلاب المرحلة أولًا", color = MutedText)
                else {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterMenu("كل الأقسام", opts { it.dept }, fDept) { fDept = it }
                        FilterMenu("كل المراحل", opts { it.stage }, fStage) { fStage = it }
                        FilterMenu("كل المجموعات", opts { it.grp }, fGrp, prefix = "مجموعة ") { fGrp = it }
                    }
                    Text("$title: ${picked.size} طالب", fontWeight = FontWeight.Bold)
                    Text("الرمز ثابت لكل طالب ويصلح لكل مواده.", fontSize = 12.sp, color = MutedText)
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Amber)
                    Button(onClick = { export("application/pdf") { Exports.qrPdf(ctx, it) } }, Modifier.fillMaxWidth(), enabled = picked.isNotEmpty() && !busy) { Text("📄 ملف PDF للطباعة") }
                    Button(onClick = { export("application/zip") { Exports.qrZip(ctx, it) } }, Modifier.fillMaxWidth(), enabled = picked.isNotEmpty() && !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = Amber)) { Text("🗜 صور PNG (ZIP)") }
                }
            }
        },
        confirmButton = {}, dismissButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } }
    )
}

/** One subject in the home list: name, stage / group / semester / classroom tags, teacher, counters. */
@Composable
private fun SubjectCard(c: ClassItem, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(top = 10.dp),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(17.dp)).background(Color(0xFFE0F2F1)), contentAlignment = Alignment.Center) {
                Text(c.name.trim().take(1).ifBlank { "م" }, color = Teal, fontSize = 23.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(c.name, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color(0xFF102A43))
                val tags = listOf(c.stage, if (c.grp.isNotBlank()) "مجموعة ${c.grp}" else "", c.semester, if (c.room.isNotBlank()) "📍 ${c.room}" else "").filter { it.isNotBlank() }
                if (tags.isNotEmpty()) Row(Modifier.padding(top = 5.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    tags.forEach { t -> Text(t, fontSize = 11.sp, color = TealDark, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xFFE6F2F1)).padding(horizontal = 8.dp, vertical = 2.dp)) }
                }
                if (c.teacher.isNotBlank()) Text("👤 ${c.teacher}", color = MutedText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
                Spacer(Modifier.height(3.dp))
                Text("${c.students.size} طالب  •  ${c.sessions.size}${if (c.planned > 0) " / ${c.planned}" else ""} محاضرة", color = MutedText, fontSize = 12.sp)
            }
            Text("‹", color = Teal, fontSize = 30.sp, fontWeight = FontWeight.Light)
        }
    }
}

/** Chip with a drop-down list of values; first entry ([allLabel]) clears the filter. */
@Composable
private fun FilterMenu(allLabel: String, options: List<String>, value: String, prefix: String = "", onChange: (String) -> Unit) {
    if (options.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(selected = value.isNotEmpty(), onClick = { open = true },
            label = { Text(if (value.isEmpty()) allLabel else prefix + value, maxLines = 1, fontSize = 13.sp) },
            trailingIcon = { Text("▾", fontSize = 12.sp) })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(allLabel) }, onClick = { onChange(""); open = false })
            options.forEach { o -> DropdownMenuItem(text = { Text(prefix + o) }, onClick = { onChange(o); open = false }) }
        }
    }
}

/** Text field with a ▾ list of suggestions (free text is still allowed). */
@Composable
private fun SuggestField(label: String, value: String, options: List<String>, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val opts = options.filter { it.isNotBlank() }.distinct()
    Box {
        OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, shape = RoundedCornerShape(14.dp),
            trailingIcon = { if (opts.isNotEmpty()) IconButton(onClick = { open = true }) { Text("▾", fontSize = 16.sp) } })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            opts.forEach { o -> DropdownMenuItem(text = { Text(o) }, onClick = { onChange(o); open = false }) }
        }
    }
}

/**
 * Add / edit a subject (المادة): name, teacher, semester, department, stage, group, classroom, planned lectures —
 * the same fields as «إضافة مادة» on the web dashboard. [copyChoices] (new subject only) copies another subject's student list.
 */
@Composable
fun SubjectDialog(title: String, initial: SubjectInfo, copyChoices: List<ClassItem>, onDismiss: () -> Unit, onSave: (SubjectInfo, String?) -> Unit) {
    var name by remember { mutableStateOf(initial.name) }
    var teacher by remember { mutableStateOf(initial.teacher) }
    var semester by remember { mutableStateOf(initial.semester) }
    var department by remember { mutableStateOf(initial.department) }
    var stage by remember { mutableStateOf(initial.stage) }
    var grp by remember { mutableStateOf(initial.grp) }
    var room by remember { mutableStateOf(initial.room) }
    var planned by remember { mutableStateOf(if (initial.planned > 0) initial.planned.toString() else "") }
    var copyFrom by remember { mutableStateOf<ClassItem?>(null) }
    var copyOpen by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf(false) }
    var errPlace by remember { mutableStateOf(false) }
    val all = Store.classes
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it; err = false }, Modifier.fillMaxWidth(), label = { Text("اسم المادة *") }, singleLine = true,
                    isError = err, shape = RoundedCornerShape(14.dp))
                SuggestField("اسم الأستاذ", teacher, all.map { it.teacher } + Sync.ui.user) { teacher = it }
                Text("الفصل الدراسي", fontSize = 13.sp, color = MutedText)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (listOf("الفصل الأول", "الفصل الثاني", "سنوي (فصلان)") + listOf(semester).filter { it.isNotBlank() && it !in listOf("الفصل الأول", "الفصل الثاني", "سنوي (فصلان)") }).forEach { o ->
                        FilterChip(selected = semester == o, onClick = { semester = if (semester == o) "" else o }, label = { Text(o, fontSize = 12.sp) })
                    }
                }
                val L = Store.lists
                SuggestField("القسم *", department, L.depts + all.map { it.department } + Store.roster.map { it.dept }) { department = it; errPlace = false }
                SuggestField("المرحلة *", stage, L.stages + all.map { it.stage } + Store.roster.map { it.stage }) { stage = it; errPlace = false }
                if (errPlace) Text("القسم والمرحلة مطلوبان", color = Red, fontSize = 12.sp)
                SuggestField("المجموعة (فارغة = كل مجموعات المرحلة)", grp, L.groups + all.map { it.grp } + Store.roster.map { it.grp }) { grp = it }
                SuggestField("القاعة الدراسية", room, all.map { it.room }) { room = it }
                OutlinedTextField(planned, { planned = it.filter { ch -> ch.isDigit() }.take(3) }, Modifier.fillMaxWidth(), label = { Text("عدد المحاضرات المخطط") },
                    singleLine = true, shape = RoundedCornerShape(14.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                if (copyChoices.isNotEmpty()) {
                    Text("نسخ قائمة الطلاب من مادة أخرى (اختياري)", fontSize = 13.sp, color = MutedText)
                    Box {
                        OutlinedButton(onClick = { copyOpen = true }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                            Text(copyFrom?.let { "${it.name} (${it.students.size})" } ?: "— بدون نسخ —", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        DropdownMenu(expanded = copyOpen, onDismissRequest = { copyOpen = false }) {
                            DropdownMenuItem(text = { Text("— بدون نسخ —") }, onClick = { copyFrom = null; copyOpen = false })
                            copyChoices.forEach { o ->
                                val sub = listOf(o.department, o.stage, if (o.grp.isNotBlank()) "مجموعة ${o.grp}" else "").filter { it.isNotBlank() }.joinToString(" · ")
                                DropdownMenuItem(text = { Text("${o.name}${if (sub.isNotEmpty()) " — $sub" else ""} (${o.students.size})") }, onClick = { copyFrom = o; copyOpen = false })
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (name.isBlank()) err = true
                else if (department.isBlank() || stage.isBlank()) errPlace = true
                else onSave(SubjectInfo(name.trim(), teacher.trim(), semester.trim(), department.trim(), stage.trim(), grp.trim(), room.trim(), planned.toIntOrNull() ?: 0), copyFrom?.id)
            }) { Text("حفظ", color = Teal, fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

@Composable
private fun HomeMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.13f)).padding(horizontal = 10.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(value, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(2.dp))
        Text(label, color = Color.White.copy(alpha = 0.88f), fontSize = 11.sp)
    }
}

// ---------------------------------------------------------------- Class
@Composable
fun ClassScreen(c: ClassItem, selected: String?, onSelect: (String) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = c.sessions.find { it.id == selected } ?: c.sessions.lastOrNull()
    val sorted = remember(c.students) { c.students.sortedArabic() }
    val attended = session?.attended ?: emptySet()
    val presentCount = sorted.count { it.id in attended }
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var dlgXlsx by remember { mutableStateOf(false) }
    val picked = remember { mutableStateListOf<String>() }
    BackHandler(scanning) { scanning = false }
    var dlgDeleteClass by remember { mutableStateOf(false) }
    var dlgQr by remember { mutableStateOf(false) }
    var dlgAdd by remember { mutableStateOf(false) }
    var dlgDelSession by remember { mutableStateOf(false) }
    var dlgDelStudent by remember { mutableStateOf<Student?>(null) }
    var dlgStatus by remember { mutableStateOf<Student?>(null) }
    var dlgEdit by remember { mutableStateOf(false) }
    var dlgRename by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    var newId by remember { mutableStateOf("") }
    var newName by remember { mutableStateOf("") }

    fun toast(t: String) = Toast.makeText(ctx, t, Toast.LENGTH_LONG).show()

    fun export(mime: String, build: () -> File) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val f = withContext(Dispatchers.IO) { build() }
                Exports.share(ctx, f, mime)
            } catch (e: Exception) {
                toast("تعذّر التصدير")
            } finally { busy = false }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val list = withContext(Dispatchers.IO) { Importer.read(ctx, uri) }
                if (list.isEmpty()) toast("لم يتم العثور على طلاب في الملف")
                else { val (added, updated) = Store.setStudents(c.id, list); toast("تمت إضافة $added طالب" + (if (updated > 0) " وتحديث $updated" else "") + " (${list.size} في الملف)") }
            } catch (e: Exception) {
                toast(e.message ?: "تعذّر قراءة الملف")
            }
        }
    }

    val pdfMime = "application/pdf"
    val xlsxMime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    val docxMime = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    val btnShape = RoundedCornerShape(14.dp)

    Scaffold(
        containerColor = Bg,
        topBar = {
            TopAppBar(
                title = { Text(c.name, fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "رجوع") } },
                actions = {
                    IconButton(onClick = { dlgEdit = true }) { Icon(Icons.Default.Edit, "تعديل المادة") }
                    IconButton(onClick = { dlgDeleteClass = true }) { Icon(Icons.Default.Delete, "حذف المادة") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Teal, titleContentColor = Color.White,
                    navigationIconContentColor = Color.White, actionIconContentColor = Color.White)
            )
        }
    ) { pad ->
        Column(Modifier.padding(pad)) {
        if (scanning && session != null) key(session.id) { ScannerPanel(c.id, session.id) { scanning = false } }
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = Amber) }
            val details = listOf(c.department, c.stage, if (c.grp.isNotBlank()) "مجموعة ${c.grp}" else "", c.semester, if (c.room.isNotBlank()) "📍 ${c.room}" else "", if (c.teacher.isNotBlank()) "👤 ${c.teacher}" else "")
                .filter { it.isNotBlank() }
            if (c.department.isNotBlank() || c.stage.isNotBlank()) item {
                Text("📋 قائمة هذه المادة تُملأ تلقائيًا من سجل الطلاب حسب القسم والمرحلة والمجموعة", color = Teal, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            }
            if (details.isNotEmpty()) item {
                Text(details.joinToString("  ·  "), color = TealDark, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFFE6F2F1)).padding(horizontal = 12.dp, vertical = 9.dp))
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { picker.launch(arrayOf("*/*")) }, Modifier.weight(1f), shape = btnShape) {
                        Text("📥 رفع قائمة الطلاب (Excel)", textAlign = TextAlign.Center, fontSize = 13.sp)
                    }
                    Button(onClick = { dlgQr = true }, Modifier.weight(1f), enabled = sorted.isNotEmpty(), shape = btnShape) {
                        Text("🔳 تصدير QR للطلاب", textAlign = TextAlign.Center, fontSize = 13.sp)
                    }
                }
            }
            if (sorted.isEmpty()) item {
                Text("ارفع ملف Excel (xlsx) بالأعمدة:\nت • اسم الطالب • المرحلة • القسم • المجموعة (الرقم الجامعي اختياري)\nأو بعمودين: الرقم الجامعي ثم اسم الطالب",
                    color = Color.Gray, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
            }
            item {
                Button(
                    onClick = { scanning = !scanning }, Modifier.fillMaxWidth().height(56.dp), enabled = sorted.isNotEmpty() && session != null,
                    shape = btnShape, colors = ButtonDefaults.buttonColors(containerColor = if (scanning) Red else Amber)
                ) { Text(if (scanning) "⏹ إنهاء المسح" else "📷 بدء مسح الحضور", fontSize = 18.sp, fontWeight = FontWeight.Bold) }
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(c.sessions.withIndex().toList(), key = { it.value.id }) { (i, s) ->
                        FilterChip(selected = s.id == session?.id, onClick = { onSelect(s.id) }, label = { Text(lectureLabel(s, i) + if (s.locked) " 🔒" else "", maxLines = 1) })
                    }
                    item { AssistChip(onClick = { onSelect(Store.newSession(c.id)) }, label = { Text("+ محاضرة جديدة") }) }
                }
            }
            if (session != null) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(session.title + if (session.locked) "  🔒 مقفلة" else "", color = Color.Gray, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    if (!session.locked) TextButton(onClick = { renameText = session.title; dlgRename = true }) { Text("✎ إعادة تسمية", color = Teal, fontSize = 12.sp) }
                    if (c.sessions.size > 1) TextButton(onClick = { dlgDelSession = true }) { Text("حذف المحاضرة", color = Red, fontSize = 12.sp) }
                }
            }
            item {
                // unscanned = absent (same rule as the web dashboard); excused / leave are not absences
                val absentN = sorted.count { (session?.statuses?.get(it.id) ?: "absent") == "absent" }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Stat("حاضر", presentCount, Green)
                    Stat("غائب", absentN, Red)
                    Stat("الإجمالي", sorted.size, Teal)
                }
            }
            item {
                val lateN = sorted.count { session?.statuses?.get(it.id) == "late" }
                val excN = sorted.count { session?.statuses?.get(it.id) == "excused" }
                val leaveN = sorted.count { session?.statuses?.get(it.id) == "leave" }
                if (lateN + excN + leaveN > 0) Row(Modifier.padding(top = 0.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Stat("منها متأخر", lateN, LateColor)
                    Stat("غائب بعذر", excN, Blue)
                    Stat("مجاز", leaveN, LeaveColor)
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { session?.let { s -> export(pdfMime) { Exports.reportPdf(ctx, c, s) } } },
                        Modifier.weight(1f), enabled = sorted.isNotEmpty() && session != null, shape = btnShape
                    ) { Text("📄 مشاركة PDF") }
                    OutlinedButton(
                        onClick = { session?.let { s -> export(docxMime) { Exports.reportDocx(ctx, c, s) } } },
                        Modifier.weight(1f), enabled = sorted.isNotEmpty() && session != null, shape = btnShape
                    ) { Text("📝 مشاركة Word") }
                }
            }
            item {
                OutlinedButton(
                    onClick = { picked.clear(); picked.addAll(c.sessions.map { it.id }); dlgXlsx = true },
                    Modifier.fillMaxWidth(), enabled = sorted.isNotEmpty(), shape = btnShape
                ) { Text("📊 تصدير Excel (عدة محاضرات)") }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        query, { query = it }, Modifier.weight(1f), singleLine = true,
                        placeholder = { Text("بحث بالاسم أو الرقم") }, shape = btnShape
                    )
                    Spacer(Modifier.width(8.dp))
                    FilledTonalIconButton(onClick = { newId = ""; newName = ""; dlgAdd = true }) { Icon(Icons.Default.Add, "إضافة طالب") }
                }
            }
            val q = query.trim()
            val shown = sorted.withIndex().filter { q.isEmpty() || it.value.name.contains(q) || it.value.id.contains(q) }
            items(shown, key = { it.value.id }) { (i, s) ->
                StudentRow(i + 1, s, session?.statuses?.get(s.id),
                    onClick = { session?.let { if (it.locked) toast("المحاضرة مقفلة — التعديل من لوحة الويب بصلاحية المسؤول") else Store.toggle(c.id, it.id, s.id) } },
                    onLong = { dlgStatus = s })
            }
            if (sorted.isNotEmpty()) item {
                Text("اضغط على الطالب لتغيير حالته (حاضر/غائب) • اضغط مطولًا لـ: متأخر، غائب بعذر، مجاز أو الحذف", color = Color.Gray,
                    fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
        }
        }
    }

    if (dlgEdit) SubjectDialog("تعديل المادة", c.info(), emptyList(), onDismiss = { dlgEdit = false }) { info, _ ->
        Store.updateClass(c.id, info); dlgEdit = false
    }
    if (dlgRename && session != null) AlertDialog(
        onDismissRequest = { dlgRename = false },
        title = { Text("إعادة تسمية المحاضرة") },
        text = { OutlinedTextField(renameText, { renameText = it }, Modifier.fillMaxWidth(), label = { Text("اسم المحاضرة") }, singleLine = true, shape = RoundedCornerShape(14.dp)) },
        confirmButton = { TextButton(onClick = { if (renameText.isNotBlank()) { Store.renameSession(c.id, session.id, renameText); dlgRename = false } }) { Text("حفظ", color = Teal, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = { dlgRename = false }) { Text("إلغاء") } }
    )
    dlgStatus?.let { st ->
        val cur = session?.statuses?.get(st.id) ?: "absent"
        AlertDialog(
            onDismissRequest = { dlgStatus = null },
            title = { Text(st.name, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(st.id, color = Color.Gray, fontSize = 12.sp)
                    if (session == null || session.locked) Text("المحاضرة مقفلة — التعديل من لوحة الويب بصلاحية المسؤول", color = Red, fontSize = 13.sp)
                    else STATUS_LABELS.forEach { (k, label) ->
                        val col = statusColor(k)
                        OutlinedButton(onClick = { Store.setManual(c.id, session.id, st.id, k); dlgStatus = null }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = if (k == cur) col.copy(alpha = 0.14f) else Color.Transparent, contentColor = col)) {
                            Text(label + if (k == cur) "  ✓" else "", fontWeight = FontWeight.Bold)
                        }
                    }
                    TextButton(onClick = { dlgStatus = null; dlgDelStudent = st }, Modifier.fillMaxWidth()) { Text("حذف الطالب من المادة", color = Red) }
                }
            },
            confirmButton = {}, dismissButton = { TextButton(onClick = { dlgStatus = null }) { Text("إغلاق") } }
        )
    }
    if (dlgXlsx) AlertDialog(
        onDismissRequest = { dlgXlsx = false },
        title = { Text("اختر المحاضرات للتصدير") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                c.sessions.forEach { s ->
                    Row(
                        Modifier.fillMaxWidth().clickable { if (s.id in picked) picked.remove(s.id) else picked.add(s.id) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = s.id in picked, onCheckedChange = null)
                        Spacer(Modifier.width(8.dp))
                        Text(s.title, fontSize = 13.sp, modifier = Modifier.padding(vertical = 10.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = picked.isNotEmpty(), onClick = {
                dlgXlsx = false
                val chosen = c.sessions.filter { it.id in picked }
                export(xlsxMime) { Exports.reportXlsx(ctx, c, chosen) }
            }) { Text("تصدير") }
        },
        dismissButton = { TextButton(onClick = { dlgXlsx = false }) { Text("إلغاء") } }
    )
    if (dlgDeleteClass) AlertDialog(
        onDismissRequest = { dlgDeleteClass = false },
        title = { Text("حذف المادة؟") },
        text = { Text(if (Sync.ui.loggedIn) "ستُحذف المادة من هذا الجهاز وتُنقل إلى المحذوفات على الخادم مع الاحتفاظ بسجلات الحضور (يمكن للمسؤول استعادتها)." else "سيتم حذف قائمة الطلاب وجميع سجلات الحضور لهذه المادة من هذا الجهاز.") },
        confirmButton = { TextButton(onClick = { dlgDeleteClass = false; Store.deleteClass(c.id); onBack() }) { Text("حذف", color = Red) } },
        dismissButton = { TextButton(onClick = { dlgDeleteClass = false }) { Text("إلغاء") } }
    )
    if (dlgDelSession && session != null) AlertDialog(
        onDismissRequest = { dlgDelSession = false },
        title = { Text("حذف هذه المحاضرة؟") },
        confirmButton = { TextButton(onClick = { dlgDelSession = false; Store.deleteSession(c.id, session.id) }) { Text("حذف", color = Red) } },
        dismissButton = { TextButton(onClick = { dlgDelSession = false }) { Text("إلغاء") } }
    )
    dlgDelStudent?.let { s ->
        AlertDialog(
            onDismissRequest = { dlgDelStudent = null },
            title = { Text("حذف الطالب؟") }, text = { Text(s.name) },
            confirmButton = { TextButton(onClick = { Store.removeStudent(c.id, s.id); dlgDelStudent = null }) { Text("حذف", color = Red) } },
            dismissButton = { TextButton(onClick = { dlgDelStudent = null }) { Text("إلغاء") } }
        )
    }
    if (dlgQr) AlertDialog(
        onDismissRequest = { dlgQr = false },
        title = { Text("تصدير رموز QR") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("الرمز ثابت لكل طالب طوال السنة، ويصلح لأي محاضر يرفع نفس القائمة.", fontSize = 13.sp, color = Color.Gray)
                Button(onClick = { dlgQr = false; export(pdfMime) { Exports.qrPdf(ctx, c) } }, Modifier.fillMaxWidth()) { Text("ملف PDF للطباعة") }
                Button(onClick = { dlgQr = false; export("application/zip") { Exports.qrZip(ctx, c) } }, Modifier.fillMaxWidth()) { Text("صور PNG (ZIP) لإرسالها للطلاب") }
            }
        },
        confirmButton = {}, dismissButton = { TextButton(onClick = { dlgQr = false }) { Text("إلغاء") } }
    )
    if (dlgAdd) AlertDialog(
        onDismissRequest = { dlgAdd = false },
        title = { Text("إضافة طالب") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(newId, { newId = it }, label = { Text("الرقم الجامعي") }, singleLine = true)
                OutlinedTextField(newName, { newName = it }, label = { Text("اسم الطالب") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val id = Importer.norm(newId)
                if (id.isEmpty() || newName.isBlank()) toast("أدخل الرقم والاسم")
                else { Store.addStudent(c.id, Student(id, newName.trim())); dlgAdd = false }
            }) { Text("إضافة") }
        },
        dismissButton = { TextButton(onClick = { dlgAdd = false }) { Text("إلغاء") } }
    )
}

val LeaveColor = Color(0xFF0891B2)

fun statusColor(status: String): Color = when (status) { "present" -> Green; "late" -> LateColor; "excused" -> Blue; "leave" -> LeaveColor; else -> Red }

/** Chip label: the lecture's own name if it was renamed (web or phone), otherwise "محاضرة N". */
fun lectureLabel(s: Session, i: Int): String {
    val t = s.title.trim()
    val isDefault = t.isEmpty() || Regex("^(محاضرة|Lecture)\\s*\\d+(\\s*[•·-].*)?$", RegexOption.IGNORE_CASE).matches(t)
    return if (isDefault) "محاضرة ${if (s.number > 0) s.number else i + 1}" else if (t.length > 26) t.take(26) + "…" else t
}

@Composable
fun RowScope.Stat(label: String, value: Int, color: Color) {
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Color.White).padding(vertical = 13.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("$value", color = color, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Text(label, color = color, fontSize = 13.sp)
    }
}

@Composable
fun StudentRow(index: Int, s: Student, status: String?, onClick: () -> Unit, onLong: () -> Unit) {
    val color = statusColor(status ?: "absent")
    val label = when (status) { "present" -> "حاضر ✓"; "late" -> "متأخر"; "excused" -> "بعذر"; "leave" -> "مجاز"; else -> "غائب" }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White)
            .combinedClickable(onClick = onClick, onLongClick = onLong).padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("$index", color = Color.Gray, modifier = Modifier.width(32.dp), fontSize = 13.sp)
        Column(Modifier.weight(1f)) {
            Text(s.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = Color(0xFF0F172A))
            Text(s.id, color = Color.Gray, fontSize = 12.sp)
        }
        Box(Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.14f)).padding(horizontal = 14.dp, vertical = 6.dp)) {
            Text(label, color = color, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
    }
}
