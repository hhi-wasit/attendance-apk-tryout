package com.attendance.qr

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** What the sync bar on the home screen shows. */
data class SyncUi(
    val loggedIn: Boolean = false, val server: String = Sync.DEFAULT_SERVER, val user: String = "", val role: String = "",
    val online: Boolean = true, val running: Boolean = false, val lastSync: Long = 0L, val pending: Int = 0,
    val failed: Int = 0, val error: String? = null, val failures: List<String> = emptyList(), val deviceId: String = ""
)

/**
 * Two-way synchronisation with the AttendanceQR server (Cloudflare Worker + D1).
 *
 * - Every local change becomes an operation with a unique op_id, stored in queue.json (survives restarts, works offline).
 * - Sync = push queued ops (idempotent: re-sending the same op_id is ignored by the server), then pull everything that
 *   changed on the server since the last cursor and merge it into the local store.
 * - Attendance conflicts are resolved on the server by event time; every scan is also kept in the server's history.
 */
object Sync {
    const val DEFAULT_SERVER = "https://app.attendanceqr.workers.dev"
    const val APP_VERSION = "2.3"
    var ui by mutableStateOf(SyncUi())
        private set

    private lateinit var prefs: SharedPreferences
    private lateinit var queueFile: File
    private lateinit var failedFile: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val queue = ArrayList<JSONObject>()
    private val failed = ArrayList<JSONObject>()
    private var debounce: Job? = null
    private var loop: Job? = null

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("sync", Context.MODE_PRIVATE)
        queueFile = File(ctx.filesDir, "queue.json")
        failedFile = File(ctx.filesDir, "failed.json")
        readList(queueFile, queue); readList(failedFile, failed)
        if (prefs.getString("device_id", null) == null) prefs.edit().putString("device_id", "android-" + UUID.randomUUID().toString().take(13)).apply()
        refreshUi()
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        try {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { ui = ui.copy(online = true); schedule(500) }
                override fun onLost(network: Network) { ui = ui.copy(online = false) }
            })
        } catch (_: Exception) { }
    }

    private fun readList(f: File, into: MutableList<JSONObject>) {
        into.clear()
        if (!f.exists()) return
        try { val a = JSONArray(f.readText()); for (i in 0 until a.length()) into.add(a.getJSONObject(i)) } catch (_: Exception) { }
    }
    private fun writeList(f: File, list: List<JSONObject>) {
        val a = JSONArray(); list.forEach { a.put(it) }
        val tmp = File(f.parentFile, f.name + ".tmp"); tmp.writeText(a.toString())
        if (!tmp.renameTo(f)) { f.writeText(tmp.readText()); tmp.delete() }
    }
    private fun persist() { synchronized(queue) { writeList(queueFile, queue); writeList(failedFile, failed) } }

    private fun refreshUi(error: String? = ui.error) {
        val token = prefs.getString("token", null)
        ui = ui.copy(
            loggedIn = token != null, server = prefs.getString("server", DEFAULT_SERVER) ?: DEFAULT_SERVER,
            user = prefs.getString("user", "") ?: "", role = prefs.getString("role", "") ?: "",
            lastSync = prefs.getLong("last_sync", 0L), pending = synchronized(queue) { queue.size }, failed = failed.size,
            failures = failed.takeLast(20).reversed().map { it.optString("type") + " — " + it.optString("message") },
            error = error, deviceId = prefs.getString("device_id", "") ?: ""
        )
    }

    /** Adds a local change to the outgoing queue and triggers a sync shortly after. */
    fun enqueue(type: String, data: JSONObject, baseVersion: Int? = null) {
        val op = JSONObject().put("op_id", UUID.randomUUID().toString()).put("type", type).put("data", data).put("client_ts", System.currentTimeMillis())
        if (baseVersion != null && baseVersion > 0) op.put("base_version", baseVersion)
        synchronized(queue) { queue.add(op) }
        persist(); refreshUi(); schedule(2000)
    }

    fun schedule(ms: Long) {
        if (prefs.getString("token", null) == null) return
        debounce?.cancel()
        debounce = scope.launch { delay(ms); syncNow() }
    }

    /** Periodic sync while the app is open. */
    fun startLoop() {
        if (loop?.isActive == true) return
        loop = scope.launch { while (true) { syncNow(); delay(60_000) } }
    }

    // ---------------------------------------------------------------- HTTP
    private class HttpFail(val code: Int, msg: String) : IOException(msg)

    private fun http(method: String, path: String, body: JSONObject? = null, auth: Boolean = true): JSONObject {
        val base = (prefs.getString("server", DEFAULT_SERVER) ?: DEFAULT_SERVER).trimEnd('/')
        val c = URL(base + path).openConnection() as HttpURLConnection
        c.requestMethod = method; c.connectTimeout = 15000; c.readTimeout = 30000
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("X-Device-Id", prefs.getString("device_id", "") ?: "")
        if (auth) c.setRequestProperty("Authorization", "Bearer " + (prefs.getString("token", "") ?: ""))
        try {
            if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) } }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "{}"
            val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
            if (code !in 200..299) throw HttpFail(code, json.optString("message", "HTTP $code"))
            return json
        } finally { c.disconnect() }
    }

    // ---------------------------------------------------------------- account
    /** Returns null on success, otherwise an Arabic error message. */
    suspend fun login(server: String, username: String, password: String): String? = withContext(Dispatchers.IO) {
        val url = server.trim().trimEnd('/').ifEmpty { DEFAULT_SERVER }
        if (!url.startsWith("https://")) return@withContext "يجب أن يبدأ عنوان الخادم بـ https://"
        prefs.edit().putString("server", url).apply()
        try {
            val r = http("POST", "/api/auth/login", JSONObject().put("username", username.trim()).put("password", password).put("kind", "device")
                .put("device_id", prefs.getString("device_id", "")).put("device_name", Build.MANUFACTURER + " " + Build.MODEL)
                .put("platform", "android").put("app_version", APP_VERSION), auth = false)
            applySession(r)
            null
        } catch (e: HttpFail) {
            if (e.code == 429) "محاولات كثيرة، حاول لاحقًا" else if (e.code == 401) "اسم المستخدم أو كلمة المرور غير صحيحة" else (e.message ?: "تعذّر تسجيل الدخول")
        } catch (e: Exception) { "تعذّر الاتصال بالخادم" }
    }

    /** Teacher sign-in with the 6-character code from the administrator (first run). Null on success, else an Arabic message. */
    suspend fun loginWithCode(code: String): String? = withContext(Dispatchers.IO) {
        val clean = code.uppercase().filter { it.isLetterOrDigit() }
        if (clean.length != 6) return@withContext "الرمز يتكون من 6 أحرف وأرقام"
        try {
            val r = http("POST", "/api/auth/code", JSONObject().put("code", clean)
                .put("device_id", prefs.getString("device_id", "")).put("device_name", Build.MANUFACTURER + " " + Build.MODEL)
                .put("platform", "android").put("app_version", APP_VERSION), auth = false)
            applySession(r)
            null
        } catch (e: HttpFail) {
            when (e.code) { 429 -> "محاولات كثيرة، حاول بعد 15 دقيقة"; 401 -> "الرمز غير صحيح — تأكد منه لدى مسؤول البرنامج"; else -> e.message ?: "تعذّر الدخول" }
        } catch (e: Exception) { "تعذّر الاتصال بالخادم — تحقق من الإنترنت" }
    }

    private fun applySession(r: JSONObject) {
        val u = r.getJSONObject("user")
        val sameUser = prefs.getString("user_id", null) == u.getString("id")
        val ed = prefs.edit().putString("token", r.getString("token")).putString("user", u.optString("display_name"))
            .putString("user_id", u.getString("id")).putString("role", u.optString("role")).putBoolean("welcome_done", true)
        if (!sameUser) ed.putLong("cursor", 0L)
        ed.apply()
        refreshUi(null)
        scope.launch { syncNow() }
    }

    /** The code screen is shown once: on the first run, unless the phone is already signed in. */
    fun needsWelcome(): Boolean = !prefs.getBoolean("welcome_done", false) && prefs.getString("token", null) == null
    fun skipWelcome() { prefs.edit().putBoolean("welcome_done", true).apply() }

    fun logout() {
        scope.launch {
            try { http("POST", "/api/auth/logout", JSONObject()) } catch (_: Exception) { }
            prefs.edit().remove("token").apply()
            withContext(Dispatchers.Main) { refreshUi(null) }
        }
    }

    fun retryFailed() {
        synchronized(queue) {
            failed.forEach { f -> f.optJSONObject("op")?.let { op -> queue.add(op.put("op_id", UUID.randomUUID().toString()).put("client_ts", System.currentTimeMillis())) } }
            failed.clear()
        }
        persist(); refreshUi(); schedule(100)
    }
    fun clearFailed() { synchronized(queue) { failed.clear() }; persist(); refreshUi() }

    // ---------------------------------------------------------------- sync
    /** Starts a sync in the background (safe to call from the UI). */
    fun requestSync() { scope.launch { syncNow() } }

    private suspend fun syncNow(): Boolean {
        if (prefs.getString("token", null) == null) return false
        if (!mutex.tryLock()) return false
        try {
            withContext(Dispatchers.Main) { ui = ui.copy(running = true) }
            push()
            pull()
            prefs.edit().putLong("last_sync", System.currentTimeMillis()).apply()
            withContext(Dispatchers.Main) { ui = ui.copy(online = true, running = false); refreshUi(null) }
            return true
        } catch (e: HttpFail) {
            val msg = if (e.code == 401) { prefs.edit().remove("token").apply(); "انتهت الجلسة — سجّل الدخول مجددًا" } else (e.message ?: "خطأ في الخادم")
            withContext(Dispatchers.Main) { ui = ui.copy(running = false); refreshUi(msg) }
            return false
        } catch (e: Exception) {
            withContext(Dispatchers.Main) { ui = ui.copy(running = false, online = false); refreshUi("غير متصل — ستُرسل التغييرات عند عودة الاتصال") }
            return false
        } finally { mutex.unlock() }
    }

    private suspend fun push() {
        while (true) {
            val batch = synchronized(queue) { queue.take(100).toList() }
            if (batch.isEmpty()) return
            val ops = JSONArray(); batch.forEach { ops.put(it) }
            val r = http("POST", "/api/sync/push", JSONObject().put("ops", ops).put("device_name", Build.MANUFACTURER + " " + Build.MODEL)
                .put("platform", "android").put("app_version", APP_VERSION))
            val res = r.getJSONArray("results")
            val idMaps = ArrayList<Pair<String, String>>()
            for (i in 0 until res.length()) {
                val x = res.getJSONObject(i)
                x.optJSONObject("id_map")?.let { m -> idMaps.add(m.optString("from") to m.optString("to")) }
                if (!x.optBoolean("ok", false)) {
                    val op = batch.find { it.optString("op_id") == x.optString("op_id") }
                    synchronized(queue) { failed.add(JSONObject().put("type", op?.optString("type") ?: "").put("message", x.optString("message", x.optString("error"))).put("op", op ?: JSONObject())) }
                }
            }
            synchronized(queue) { queue.removeAll(batch.toSet()) }
            persist()
            if (idMaps.isNotEmpty()) withContext(Dispatchers.Main) {
                Store.replaceAll(Store.classes.map { c -> c.copy(students = c.students.map { s -> idMaps.find { it.first == s.uid }?.let { m -> s.copy(uid = m.second) } ?: s }) })
            }
        }
    }

    private suspend fun pull() {
        var more = true
        var guard = 0
        while (more && guard++ < 50) {
            // v2.2: the roster did not exist before — pull everything once so this phone gets the whole roster
            if (!prefs.getBoolean("roster_v1", false)) prefs.edit().putLong("cursor", 0L).putBoolean("roster_v1", true).apply()
            val since = prefs.getLong("cursor", 0L)
            val r = http("GET", "/api/sync/pull?since=$since")
            withContext(Dispatchers.Main) {
                Store.mergeRoster(r.optJSONArray("roster"), r.optJSONObject("settings")?.optJSONObject("lists"))
                Store.replaceAll(merge(Store.classes, r))
            }
            prefs.edit().putLong("cursor", r.optLong("cursor", since)).apply()
            more = r.optBoolean("more", false)
            r.optJSONObject("user")?.let { u -> prefs.edit().putString("user", u.optString("display_name")).putString("role", u.optString("role")).apply() }
        }
    }

    /** String field that may be JSON null (org.json returns "null" for it otherwise). */
    private fun JSONObject.text(k: String): String = if (!has(k) || isNull(k)) "" else optString(k, "")

    /** Merges a pull response into the local classes (server is the source of truth for everything it sends). */
    private fun merge(local: List<ClassItem>, r: JSONObject): List<ClassItem> {
        val map = LinkedHashMap<String, ClassItem>(); local.forEach { map[it.id] = it }
        val removed = HashSet<String>()
        val arr = { k: String -> r.optJSONArray(k) ?: JSONArray() }
        val myId = prefs.getString("user_id", "")
        val asg = arr("assignments")
        for (i in 0 until asg.length()) { val a = asg.getJSONObject(i); if (a.optInt("active", 1) == 0 && a.optString("user_id") == myId && ui.role == "lecturer") removed.add(a.optString("class_id")) }
        val cls = arr("classes")
        for (i in 0 until cls.length()) {
            val c = cls.getJSONObject(i); val id = c.getString("id")
            if (c.optString("status") != "active") { removed.add(id); continue }
            removed.remove(id)
            val ex = map[id]
            val base = ex?.copy(name = c.getString("name"), version = c.optInt("version")) ?: ClassItem(id, c.getString("name"), emptyList(), emptyList(), c.optInt("version"))
            // subject details edited on the web or on another phone
            map[id] = base.copy(teacher = c.text("teacher_name"), semester = c.text("semester"), department = c.text("department"),
                stage = c.text("stage"), grp = c.text("grp"), room = c.text("room"), planned = if (c.isNull("planned_lectures")) 0 else c.optInt("planned_lectures", 0))
        }
        val tomb = arr("tombstones")
        val deadStudents = HashSet<String>()
        for (i in 0 until tomb.length()) { val t = tomb.getJSONObject(i); if (t.optString("entity") == "class") removed.add(t.optString("id")) else if (t.optString("entity") == "student") deadStudents.add(t.optString("id")) }
        removed.forEach { map.remove(it) }
        // students
        val st = arr("students")
        for (i in 0 until st.length()) {
            val s = st.getJSONObject(i); val c = map[s.getString("class_id")] ?: continue
            val uid = s.getString("id"); val no = s.getString("student_no")
            val keep = c.students.filter { it.uid != uid && !(it.id == no && it.uid.isEmpty()) && !(it.id == no && s.optString("status") == "active") }
            val list = if (s.optString("status") == "active") keep + Student(no, s.getString("name"), uid, if (s.isNull("qr_nonce")) null else s.optString("qr_nonce"), s.optInt("version"),
                s.text("stage"), s.text("dept"), s.text("grp")) else keep
            map[c.id] = c.copy(students = list)
        }
        if (deadStudents.isNotEmpty()) map.keys.toList().forEach { k -> map[k]?.let { c -> map[k] = c.copy(students = c.students.filter { it.uid !in deadStudents }) } }
        // lectures
        val le = arr("lectures")
        for (i in 0 until le.length()) {
            val l = le.getJSONObject(i); val c = map[l.getString("class_id")] ?: continue
            val id = l.getString("id")
            val ex = c.sessions.find { it.id == id }
            val list = if (l.optString("status") == "active") {
                val s = Session(id, l.getString("title"), ex?.statuses ?: emptyMap(), l.optInt("number"), l.optString("lecture_date"), l.optInt("locked") == 1, l.optInt("version"))
                (c.sessions.filter { it.id != id } + s).sortedBy { it.number }
            } else c.sessions.filter { it.id != id }
            map[c.id] = c.copy(sessions = list)
        }
        // attendance
        val at = arr("attendance")
        for (i in 0 until at.length()) {
            val a = at.getJSONObject(i); val c = map[a.getString("class_id")] ?: continue
            val no = c.students.find { it.uid == a.getString("student_id") }?.id ?: a.getString("student_id").substringAfterLast(':')
            val status = if (a.isNull("status")) null else a.optString("status")
            map[c.id] = c.copy(sessions = c.sessions.map { s ->
                if (s.id != a.getString("lecture_id")) s else s.copy(statuses = if (status == null) s.statuses - no else s.statuses + (no to status))
            })
        }
        return map.values.toList()
    }
}
