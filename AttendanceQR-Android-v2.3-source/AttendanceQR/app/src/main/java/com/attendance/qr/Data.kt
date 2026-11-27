package com.attendance.qr

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Collator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Student: [id] is the university/student number (as in the original app); [uid] is the synced server id.
 * QR content stays "STU:<id>" (or "STU:<id>:<nonce>" after the code is regenerated on the web dashboard).
 */
data class Student(
    val id: String, val name: String, val uid: String = "", val qrNonce: String? = null, val version: Int = 0,
    val stage: String = "", val dept: String = "", val grp: String = "", val phone: String = ""
)

/** Unified roster (سجل الطلاب): every student once, with a fixed number (= QR code) and department / stage / group. */
data class RosterStudent(val no: String, val name: String, val dept: String = "", val stage: String = "", val grp: String = "", val phone: String = "") {
    fun label() = listOf(dept, stage, if (grp.isNotBlank()) "مجموعة $grp" else "").filter { it.isNotBlank() }.joinToString(" — ")
}

/** Choice lists edited in the web settings (synced). */
data class ChoiceLists(
    val stages: List<String> = listOf("المرحلة الأولى", "المرحلة الثانية"),
    val depts: List<String> = emptyList(),
    val groups: List<String> = listOf("A", "B", "C", "D")
)

/** Same normalisation as the server, so roster students match subjects even offline. */
object Canon {
    private val ORD = listOf("الأولى", "الثانية", "الثالثة", "الرابعة", "الخامسة", "السادسة", "السابعة", "الثامنة")
    private val EN = listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth")
    fun norm(v: String): String = Importer.norm(v).replace(Regex("\\s+"), " ").trim()
    fun key(v: String): String = norm(v).replace(Regex("[أإآ]"), "ا").replace('ة', 'ه').replace('ى', 'ي')
        .replace(Regex("[\\u064B-\\u0652\\u0640]"), "").lowercase()
    private val KEYS = ORD.map { key(it) }
    fun stage(v: String): String {
        val s = norm(v)
        if (s.isEmpty()) return ""
        val k = key(s).replace(Regex("^(المرحله|مرحله|stage|year|level|grade)\\s*"), "").replace(Regex("\\s*(year|stage)$"), "").trim()
        val num = Regex("^(\\d+)(st|nd|rd|th)?$").find(k)
        val i = if (num != null) (num.groupValues[1].toIntOrNull() ?: 0) - 1
        else KEYS.indexOf(if (k.startsWith("ال")) k else "ال$k").let { if (it < 0) EN.indexOf(k) else it }
        return if (i in ORD.indices) "المرحلة ${ORD[i]}" else s.take(60)
    }
    fun grp(v: String): String {
        val s = norm(v).replace(Regex("^(المجموعة|مجموعة|المجموعه|مجموعه|الشعبة|شعبة|الشعبه|شعبه|group|grp|section|كروب)\\s*", RegexOption.IGNORE_CASE), "").trim()
        return if (Regex("^[a-zA-Z]$").matches(s)) s.uppercase() else s.take(40)
    }
    fun dept(v: String): String = norm(v).replace(Regex("^قسم\\s+"), "").trim().take(120)
    /** Subject ↔ roster rule: department and/or stage required; an empty subject field matches any value. */
    fun matches(c: ClassItem, r: RosterStudent): Boolean =
        (c.department.isNotBlank() || c.stage.isNotBlank()) &&
            (c.department.isBlank() || c.department == r.dept) && (c.stage.isBlank() || c.stage == r.stage) && (c.grp.isBlank() || c.grp == r.grp)
}

/** Result of a roster (stage file) import on the phone. */
data class RosterResult(val added: Int, val updated: Int, val generated: Int, val distributed: Int, val skipped: Int)

/** Lecture (session). [statuses] maps student number -> present | late | excused | leave (مجاز) | absent. */
data class Session(
    val id: String, val title: String, val statuses: Map<String, String> = emptyMap(),
    val number: Int = 0, val date: String = "", val locked: Boolean = false, val version: Int = 0
) {
    /** Students counted as attended (present or late) — used by scanner, counters and exports. */
    val attended: Set<String> get() = statuses.filterValues { it == "present" || it == "late" }.keys
}

/** Subject (المادة) with the same details as the web dashboard: teacher, semester, department, stage, group, classroom, planned lectures. */
data class ClassItem(
    val id: String, val name: String, val students: List<Student>, val sessions: List<Session>, val version: Int = 0,
    val teacher: String = "", val semester: String = "", val department: String = "", val stage: String = "",
    val grp: String = "", val room: String = "", val planned: Int = 0
)

/** Editable subject details (add / edit subject dialog). */
data class SubjectInfo(
    val name: String = "", val teacher: String = "", val semester: String = "", val department: String = "",
    val stage: String = "", val grp: String = "", val room: String = "", val planned: Int = 0
)

fun ClassItem.info() = SubjectInfo(name, teacher, semester, department, stage, grp, room, planned)

/** Arabic labels shared by the student list, counters and the status menu. */
val STATUS_LABELS = linkedMapOf("present" to "حاضر", "late" to "متأخر", "absent" to "غائب", "excused" to "غائب بعذر", "leave" to "مجاز")

enum class ScanResult { OK, DUPLICATE, UNKNOWN, LOCKED, OLD_QR, OTHER_GROUP }

fun List<Student>.sortedArabic(): List<Student> {
    val col = Collator.getInstance(Locale("ar"))
    return sortedWith { a, b -> col.compare(a.name, b.name) }
}

fun newId(): String = UUID.randomUUID().toString()
fun studentUid(classId: String, no: String) = "$classId:$no"
fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

object Store {
    var classes by mutableStateOf<List<ClassItem>>(emptyList())
        private set
    var roster by mutableStateOf<List<RosterStudent>>(emptyList())
        private set
    var lists by mutableStateOf(ChoiceLists())
        private set
    private lateinit var file: File

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "data.json")
        if (!file.exists()) return
        try {
            val text = file.readText().trim()
            if (text.startsWith("[")) migrateV1(JSONArray(text))
            else {
                val root = JSONObject(text)
                classes = parseV2(root)
                root.optJSONArray("roster")?.let { a -> roster = (0 until a.length()).map { i -> a.getJSONObject(i).let { r ->
                    RosterStudent(r.optString("no"), r.optString("name"), r.optString("dept"), r.optString("stage"), r.optString("grp"), r.optString("phone")) } } }
                root.optJSONObject("lists")?.let { l -> lists = parseLists(l) }
            }
        } catch (_: Exception) {
        }
    }

    // ---------------------------------------------------------------- persistence
    private fun parseV2(root: JSONObject): List<ClassItem> {
        val arr = root.getJSONArray("classes")
        return (0 until arr.length()).map { i ->
            val c = arr.getJSONObject(i)
            val st = c.getJSONArray("students")
            val se = c.getJSONArray("sessions")
            ClassItem(
                c.getString("id"), c.getString("name"),
                (0 until st.length()).map {
                    val s = st.getJSONObject(it)
                    Student(s.getString("id"), s.getString("name"), s.optString("uid", ""),
                        if (s.isNull("qr")) null else s.optString("qr", "").ifEmpty { null }, s.optInt("v", 0),
                        s.optString("sg", ""), s.optString("dp", ""), s.optString("gr", ""), s.optString("ph", ""))
                },
                (0 until se.length()).map {
                    val s = se.getJSONObject(it)
                    val m = s.optJSONObject("st") ?: JSONObject()
                    val statuses = HashMap<String, String>()
                    m.keys().forEach { k -> statuses[k] = m.getString(k) }
                    Session(s.getString("id"), s.getString("title"), statuses, s.optInt("n", it + 1), s.optString("d", ""), s.optBoolean("lk", false), s.optInt("v", 0))
                },
                c.optInt("v", 0),
                teacher = c.optString("teacher", ""), semester = c.optString("semester", ""), department = c.optString("department", ""),
                stage = c.optString("stage", ""), grp = c.optString("grp", ""), room = c.optString("room", ""), planned = c.optInt("planned", 0)
            )
        }
    }

    /** Old (v1) data: numeric ids and a list of attended student numbers. Converted and queued for upload. */
    private fun migrateV1(arr: JSONArray) {
        val out = ArrayList<ClassItem>()
        for (i in 0 until arr.length()) {
            val c = arr.getJSONObject(i)
            val cid = newId()
            val st = c.getJSONArray("students")
            val students = (0 until st.length()).map { st.getJSONObject(it).let { s -> Student(s.getString("id"), s.getString("name"), studentUid(cid, s.getString("id"))) } }
            val se = c.getJSONArray("sessions")
            val sessions = (0 until se.length()).map {
                val s = se.getJSONObject(it)
                val a = s.getJSONArray("attended")
                val ts = s.optLong("id", System.currentTimeMillis())
                Session(newId(), s.getString("title"), (0 until a.length()).associate { j -> a.getString(j) to "present" }, it + 1,
                    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ts)))
            }
            out.add(ClassItem(cid, c.getString("name"), students, sessions))
        }
        classes = out
        save()
        out.forEach { enqueueWholeClass(it) }
    }

    private fun enqueueWholeClass(c: ClassItem) {
        Sync.enqueue("class.upsert", JSONObject().put("id", c.id).put("name", c.name).put("first_lecture", false))
        c.students.forEach { s -> Sync.enqueue("student.upsert", studentJson(c.id, s)) }
        c.sessions.forEach { s ->
            Sync.enqueue("lecture.upsert", lectureJson(c.id, s))
            s.statuses.forEach { (no, status) ->
                val uid = c.students.find { it.id == no }?.uid ?: studentUid(c.id, no)
                Sync.enqueue("att.set", JSONObject().put("class_id", c.id).put("lecture_id", s.id).put("student_id", uid).put("status", status).put("source", "manual"))
            }
        }
    }

    private fun save() {
        val arr = JSONArray()
        classes.forEach { c ->
            val st = JSONArray()
            c.students.forEach { st.put(JSONObject().put("id", it.id).put("name", it.name).put("uid", it.uid).put("qr", it.qrNonce ?: JSONObject.NULL).put("v", it.version)
                .put("sg", it.stage).put("dp", it.dept).put("gr", it.grp).put("ph", it.phone)) }
            val se = JSONArray()
            c.sessions.forEach { s ->
                val m = JSONObject(); s.statuses.forEach { (k, v) -> m.put(k, v) }
                se.put(JSONObject().put("id", s.id).put("title", s.title).put("st", m).put("n", s.number).put("d", s.date).put("lk", s.locked).put("v", s.version))
            }
            arr.put(JSONObject().put("id", c.id).put("name", c.name).put("students", st).put("sessions", se).put("v", c.version)
                .put("teacher", c.teacher).put("semester", c.semester).put("department", c.department).put("stage", c.stage)
                .put("grp", c.grp).put("room", c.room).put("planned", c.planned))
        }
        val tmp = File(file.parentFile, "data.json.tmp")
        val ro = JSONArray()
        roster.forEach { r -> ro.put(JSONObject().put("no", r.no).put("name", r.name).put("dept", r.dept).put("stage", r.stage).put("grp", r.grp).put("phone", r.phone)) }
        val li = JSONObject().put("stages", JSONArray(lists.stages)).put("depts", JSONArray(lists.depts)).put("groups", JSONArray(lists.groups))
        tmp.writeText(JSONObject().put("v", 2).put("classes", arr).put("roster", ro).put("lists", li).toString())
        if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
    }

    private fun update(id: String, f: (ClassItem) -> ClassItem) {
        classes = classes.map { if (it.id == id) f(it) else it }
        save()
    }

    /** Replaces local data with the merged server state (called by Sync on the main thread). */
    fun replaceAll(list: List<ClassItem>) { classes = list; save() }

    /** Stage / department / group are only sent when known, so the phone never clears values entered on the web. */
    private fun studentJson(cid: String, s: Student) =
        JSONObject().put("id", s.uid.ifEmpty { studentUid(cid, s.id) }).put("class_id", cid).put("student_no", s.id).put("name", s.name).also { j ->
            if (s.stage.isNotBlank()) j.put("stage", s.stage)
            if (s.dept.isNotBlank()) j.put("dept", s.dept)
            if (s.grp.isNotBlank()) j.put("grp", s.grp)
            if (s.phone.isNotBlank()) j.put("phone", s.phone)
        }

    private fun nameKey(n: String) = n.replace(Regex("\\s+"), " ").replace(Regex("[أإآ]"), "ا").replace('ة', 'ه').replace('ى', 'ي').trim()

    private fun lectureJson(cid: String, s: Session) =
        JSONObject().put("id", s.id).put("class_id", cid).put("number", s.number).put("title", s.title).put("lecture_date", s.date.ifEmpty { today() })

    private fun sessionTitle(n: Int) =
        "محاضرة $n • " + SimpleDateFormat("d MMMM yyyy  h:mm a", Locale("ar")).format(Date())

    // ---------------------------------------------------------------- mutations (each one is queued for sync)
    private fun infoJson(id: String, i: SubjectInfo) = JSONObject().put("id", id).put("name", i.name.trim())
        .put("teacher_name", i.teacher.trim()).put("semester", i.semester.trim()).put("department", i.department.trim())
        .put("stage", i.stage.trim()).put("grp", i.grp.trim()).put("room", i.room.trim())
        .put("planned_lectures", if (i.planned > 0) i.planned else JSONObject.NULL)

    private fun ClassItem.withInfo(i: SubjectInfo) = copy(name = i.name.trim(), teacher = i.teacher.trim(), semester = i.semester.trim(),
        department = Canon.dept(i.department), stage = Canon.stage(i.stage), grp = Canon.grp(i.grp), room = i.room.trim(), planned = i.planned)

    fun addClass(name: String): String = addClass(SubjectInfo(name = name))

    /** New subject (مادة). [copyFrom] = id of another subject whose student list is copied (same student numbers → same QR codes). */
    fun addClass(info: SubjectInfo, copyFrom: String? = null): String {
        val id = newId()
        val first = Session(newId(), sessionTitle(1), emptyMap(), 1, today())
        val students = classes.find { it.id == copyFrom }?.students?.map { Student(it.id, it.name, studentUid(id, it.id), it.qrNonce, 0, it.stage, it.dept, it.grp) } ?: emptyList()
        classes = classes + fillFromRoster(ClassItem(id, info.name.trim(), students, listOf(first)).withInfo(info))
        save()
        Sync.enqueue("class.upsert", infoJson(id, info)
            .put("first_lecture_id", first.id).put("first_lecture_title", first.title).put("first_lecture_date", first.date))
        students.forEach { Sync.enqueue("student.upsert", studentJson(id, it)) }
        return id
    }

    /** Edits the subject details (synced to the web dashboard). */
    fun updateClass(id: String, info: SubjectInfo) {
        val c = classes.find { it.id == id } ?: return
        update(id) { fillFromRoster(it.withInfo(info)) }
        Sync.enqueue("class.upsert", infoJson(id, info), c.version)
    }

    /** Removes the class from this device; on the server it is moved to "deleted" (recoverable by an administrator). */
    fun deleteClass(id: String) {
        classes = classes.filter { it.id != id }; save()
        Sync.enqueue("class.status", JSONObject().put("id", id).put("status", "deleted"))
    }

    /** Excel import: adds new students and updates names of existing ones (never silently drops students). */
    fun setStudents(id: String, list: List<Student>): Pair<Int, Int> {
        val c = classes.find { it.id == id } ?: return 0 to 0
        var added = 0; var updated = 0
        val byNo = c.students.associateBy { it.id }.toMutableMap()
        // File without student IDs (web template): reuse the ID of the same student (by name) in any subject on this phone, otherwise generate one.
        val known = classes.flatMap { it.students }.associateBy { nameKey(it.name) + "|" + it.stage + "|" + it.dept }
        val knownByName = classes.flatMap { it.students }.groupBy { nameKey(it.name) }
        val used = classes.flatMap { it.students.map { s -> s.id } }.toMutableSet()
        val fixed = list.map { s ->
            if (s.id.isNotEmpty()) s
            else {
                val same = known[nameKey(s.name) + "|" + s.stage + "|" + s.dept] ?: knownByName[nameKey(s.name)]?.distinctBy { it.id }?.singleOrNull()
                val no = same?.id ?: generateSequence { "9" + (0 until 7).map { kotlin.random.Random.nextInt(10) }.joinToString("") }.first { it !in used }
                used.add(no); s.copy(id = no)
            }
        }.distinctBy { it.id }
        fixed.forEach { s ->
            val ex = byNo[s.id]
            if (ex == null) { val n = s.copy(uid = studentUid(id, s.id)); byNo[s.id] = n; added++; Sync.enqueue("student.upsert", studentJson(id, n)) }
            else if (ex.name != s.name || (s.stage.isNotBlank() && ex.stage != s.stage) || (s.dept.isNotBlank() && ex.dept != s.dept) || (s.grp.isNotBlank() && ex.grp != s.grp)) {
                val n = ex.copy(name = s.name, stage = s.stage.ifBlank { ex.stage }, dept = s.dept.ifBlank { ex.dept }, grp = s.grp.ifBlank { ex.grp })
                byNo[s.id] = n; updated++; Sync.enqueue("student.upsert", studentJson(id, n), ex.version)
            }
        }
        update(id) { it.copy(students = byNo.values.toList()) }
        return added to updated
    }

    fun addStudent(id: String, s: Student) {
        val c = classes.find { it.id == id } ?: return
        val ex = c.students.find { it.id == s.id }
        val n = (ex ?: s).copy(name = s.name, uid = ex?.uid?.ifEmpty { null } ?: studentUid(id, s.id))
        update(id) { cl -> cl.copy(students = cl.students.filter { it.id != s.id } + n) }
        Sync.enqueue("student.upsert", studentJson(id, n), ex?.version)
    }

    fun removeStudent(id: String, sid: String) {
        val s = classes.find { it.id == id }?.students?.find { it.id == sid } ?: return
        update(id) { c -> c.copy(students = c.students.filter { it.id != sid }) }
        Sync.enqueue("student.status", JSONObject().put("id", s.uid.ifEmpty { studentUid(id, sid) }).put("status", "deleted"))
    }

    fun newSession(cid: String): String {
        val c = classes.find { it.id == cid } ?: return ""
        val n = (c.sessions.maxOfOrNull { it.number } ?: c.sessions.size) + 1
        val s = Session(newId(), sessionTitle(n), emptyMap(), n, today())
        update(cid) { it.copy(sessions = it.sessions + s) }
        Sync.enqueue("lecture.upsert", lectureJson(cid, s))
        return s.id
    }

    /** Renames a lecture (the web dashboard shows the new name after sync). */
    fun renameSession(cid: String, sid: String, title: String) {
        val s = classes.find { it.id == cid }?.sessions?.find { it.id == sid } ?: return
        if (title.isBlank() || s.locked) return
        update(cid) { c -> c.copy(sessions = c.sessions.map { if (it.id == sid) it.copy(title = title.trim()) else it }) }
        Sync.enqueue("lecture.upsert", JSONObject().put("id", sid).put("class_id", cid).put("title", title.trim()), s.version)
    }

    // ---------------------------------------------------------------- unified roster (سجل الطلاب)
    fun rosterOf(no: String): RosterStudent? = roster.find { it.no == no }

    /** Adds the matching roster students to a subject (same ids as the server: "<subject>:<number>"). */
    private fun fillFromRoster(c: ClassItem): ClassItem {
        val match = roster.filter { Canon.matches(c, it) }
        if (match.isEmpty()) return c
        val byNo = c.students.associateBy { it.id }.toMutableMap()
        match.forEach { r ->
            val ex = byNo[r.no]
            byNo[r.no] = ex?.copy(name = r.name, stage = r.stage, dept = r.dept, grp = r.grp, phone = r.phone.ifBlank { ex.phone })
                ?: Student(r.no, r.name, studentUid(c.id, r.no), null, 0, r.stage, r.dept, r.grp, r.phone)
        }
        return c.copy(students = byNo.values.toList())
    }

    /**
     * Stage file import (ت | الاسم | القسم | المرحلة | المجموعة | رقم الهاتف | الرقم الجامعي اختياري): updates the roster,
     * distributes students to every matching subject on this phone and queues roster.upsert for the server (which does the same).
     */
    fun importRoster(list: List<Student>): RosterResult {
        val known = (roster.map { Triple(it.no, it.name, it.stage + "|" + it.dept) } + classes.flatMap { c -> c.students.map { Triple(it.id, it.name, it.stage + "|" + it.dept) } })
        val byKey = known.associate { nameKey(it.second) + "|" + it.third to it.first }.toMutableMap()
        val byName = known.groupBy { nameKey(it.second) }.mapValues { e -> e.value.map { it.first }.distinct() }
        val used = known.map { it.first }.toMutableSet()
        val cur = roster.associateBy { it.no }.toMutableMap()
        var added = 0; var updated = 0; var generated = 0; var skipped = 0
        val seen = HashSet<String>()
        list.forEach { s ->
            val name = Canon.norm(s.name)
            if (name.isEmpty()) { skipped++; return@forEach }
            val dept = Canon.dept(s.dept); val stage = Canon.stage(s.stage); val grp = Canon.grp(s.grp)
            var no = Importer.norm(s.id)
            if (no.isEmpty()) no = byKey[nameKey(name) + "|" + stage + "|" + dept] ?: byName[nameKey(name)]?.singleOrNull() ?: ""
            if (no.isEmpty()) { no = generateSequence { "9" + (0 until 7).map { kotlin.random.Random.nextInt(10) }.joinToString("") }.first { it !in used }; generated++ }
            if (!seen.add(no)) { skipped++; return@forEach }
            used.add(no); byKey[nameKey(name) + "|" + stage + "|" + dept] = no
            val r = RosterStudent(no, name, dept, stage, grp, Canon.norm(s.phone).ifBlank { cur[no]?.phone ?: "" })
            val ex = cur[no]
            if (ex == null) added++ else if (ex != r) updated++ else return@forEach
            cur[no] = r
            Sync.enqueue("roster.upsert", JSONObject().put("student_no", no).put("name", name).put("dept", dept).put("stage", stage).put("grp", grp)
                .put("phone", if (r.phone.isBlank()) JSONObject.NULL else r.phone))
        }
        roster = cur.values.toList()
        val before = classes.sumOf { it.students.size }
        classes = classes.map { fillFromRoster(it) }
        save()
        return RosterResult(added, updated, generated, classes.sumOf { it.students.size } - before, skipped)
    }

    /** Roster rows from the server pull (active / archived). */
    fun mergeRoster(arr: JSONArray?, listsJson: JSONObject?) {
        if (listsJson != null) lists = parseLists(listsJson)
        if (arr == null || arr.length() == 0) { if (listsJson != null) save(); return }
        val cur = roster.associateBy { it.no }.toMutableMap()
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            val no = r.optString("student_no")
            if (r.optString("status") != "active") cur.remove(no)
            else cur[no] = RosterStudent(no, r.optString("name"), r.optString("dept").takeUnless { r.isNull("dept") } ?: "",
                r.optString("stage").takeUnless { r.isNull("stage") } ?: "", r.optString("grp").takeUnless { r.isNull("grp") } ?: "", cur[no]?.phone ?: "")
        }
        roster = cur.values.toList()
        save()
    }

    private fun parseLists(l: JSONObject): ChoiceLists {
        fun arr(k: String): List<String> = l.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() && it != "null" } } ?: emptyList()
        return ChoiceLists(arr("stages").ifEmpty { ChoiceLists().stages }, arr("depts"), arr("groups").ifEmpty { ChoiceLists().groups })
    }

    fun deleteSession(cid: String, sid: String) {
        update(cid) { c -> c.copy(sessions = c.sessions.filter { it.id != sid }) }
        Sync.enqueue("lecture.status", JSONObject().put("id", sid).put("class_id", cid).put("status", "deleted"))
    }

    private fun setStatus(cid: String, sid: String, studentNo: String, status: String?, source: String) {
        val c = classes.find { it.id == cid } ?: return
        val uid = c.students.find { it.id == studentNo }?.uid?.ifEmpty { null } ?: studentUid(cid, studentNo)
        update(cid) { cl ->
            cl.copy(sessions = cl.sessions.map {
                if (it.id != sid) it else it.copy(statuses = if (status == null) it.statuses - studentNo else it.statuses + (studentNo to status))
            })
        }
        Sync.enqueue("att.set", JSONObject().put("class_id", cid).put("lecture_id", sid).put("student_id", uid)
            .put("status", status ?: JSONObject.NULL).put("source", source))
    }

    /** Sets an explicit status from the status menu: present | late | absent | excused | leave (مجاز). */
    fun setManual(cid: String, sid: String, studentId: String, status: String) {
        val s = classes.find { it.id == cid }?.sessions?.find { it.id == sid } ?: return
        if (s.locked || status !in STATUS_LABELS) return
        setStatus(cid, sid, studentId, status, "manual")
    }

    fun isLocked(cid: String, sid: String) = classes.find { it.id == cid }?.sessions?.find { it.id == sid }?.locked == true

    /** Tap on a student (same as the original app): present/late -> absent, otherwise -> present. */
    fun toggle(cid: String, sid: String, studentId: String) {
        val s = classes.find { it.id == cid }?.sessions?.find { it.id == sid } ?: return
        if (s.locked) return
        val cur = s.statuses[studentId]
        setStatus(cid, sid, studentId, if (cur == "present" || cur == "late") "absent" else "present", "manual")
    }

    fun mark(cid: String, sid: String, studentId: String, nonce: String? = null): ScanResult {
        val c = classes.find { it.id == cid } ?: return ScanResult.UNKNOWN
        val st = c.students.find { it.id == studentId } ?: return if (rosterOf(studentId) != null) ScanResult.OTHER_GROUP else ScanResult.UNKNOWN
        if (st.qrNonce != null && st.qrNonce != nonce) return ScanResult.OLD_QR
        val s = c.sessions.find { it.id == sid } ?: return ScanResult.UNKNOWN
        if (s.locked) return ScanResult.LOCKED
        if (studentId in s.attended) return ScanResult.DUPLICATE
        setStatus(cid, sid, studentId, "present", "qr")
        return ScanResult.OK
    }
}
