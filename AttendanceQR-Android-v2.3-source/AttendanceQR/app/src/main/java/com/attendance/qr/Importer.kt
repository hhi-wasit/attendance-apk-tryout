package com.attendance.qr

import android.content.Context
import android.net.Uri
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.math.BigDecimal
import java.util.zip.ZipInputStream

/**
 * Reads a students list (.xlsx or .csv).
 * - With a header row (the web template): ت | اسم الطالب | المرحلة | القسم | المجموعة | الرقم الجامعي (اختياري) — columns are found by name,
 *   «ت» is ignored, and a missing student ID is returned empty (Store generates or reuses one, exactly like the web dashboard).
 * - Without a header (old APK format): column 1 = student ID, column 2 = name.
 */
object Importer {
    fun read(ctx: Context, uri: Uri): List<Student> {
        val bytes = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        if (bytes.size > 1 && bytes[0] == 0xD0.toByte() && bytes[1] == 0xCF.toByte())
            throw IllegalArgumentException("صيغة xls القديمة غير مدعومة، احفظ الملف بصيغة xlsx")
        val isZip = bytes.size > 1 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
        val rows = if (isZip) xlsx(bytes) else csv(bytes)
        return toStudents(rows)
    }

    fun norm(s: String): String {
        val ar = "٠١٢٣٤٥٦٧٨٩"; val fa = "۰۱۲۳۴۵۶۷۸۹"
        return s.replace('\u00A0', ' ').trim().map {
            val i = ar.indexOf(it).takeIf { x -> x >= 0 } ?: fa.indexOf(it)
            if (i >= 0) '0' + i else it
        }.joinToString("")
    }

    private val headerExact = setOf("name", "id", "student", "number", "الاسم", "اسم", "الرقم", "رقم", "م", "#")
    private val headerStart = listOf("الرقم", "رقم ", "اسم ", "الاسم", "student", "name ")
    private fun isHeader(c: String): Boolean {
        val t = c.trim().lowercase()
        return t in headerExact || headerStart.any { t.startsWith(it) }
    }

    private val seqRe = Regex("^(ت|ت\\.|تسلسل|التسلسل|م|#|seq|serial|s\\.?n\\.?|no\\.?)$", RegexOption.IGNORE_CASE)
    private val idRe = Regex("^(الرقم الجامعي|الرقم|رقم الطالب|رقم|id|student ?id|student ?no|university ?id|number)", RegexOption.IGNORE_CASE)
    private val nameRe = Regex("^(الاسم|اسم الطالب|اسم|name|student ?name|full ?name|student)$", RegexOption.IGNORE_CASE)
    private val stageRe = Regex("^(المرحلة|مرحلة|المرحله|stage|level|year)", RegexOption.IGNORE_CASE)
    private val deptRe = Regex("^(القسم|قسم|الفرع|department|dept)", RegexOption.IGNORE_CASE)
    private val phoneRe = Regex("(هاتف|موبايل|جوال|phone|mobile|tel)", RegexOption.IGNORE_CASE)
    private val grpRe = Regex("^(المجموعة|مجموعة|المجموعه|group|grp|كروب)", RegexOption.IGNORE_CASE)

    private fun toStudents(all: List<List<String>>): List<Student> {
        val head = all.firstOrNull()?.map { it.trim() } ?: return emptyList()
        val cName = head.indexOfFirst { nameRe.matches(it) }
        if (cName >= 0) {
            // header row found → map columns by name (web template)
            val cId = head.indexOfFirst { !seqRe.matches(it) && idRe.containsMatchIn(it) && !phoneRe.containsMatchIn(it) }
            val cStage = head.indexOfFirst { stageRe.containsMatchIn(it) }
            val cDept = head.indexOfFirst { deptRe.containsMatchIn(it) }
            val cGrp = head.indexOfFirst { grpRe.containsMatchIn(it) }
            val cPhone = head.indexOfFirst { phoneRe.containsMatchIn(it) }
            fun cell(r: List<String>, i: Int) = if (i < 0) "" else norm(r.getOrElse(i) { "" })
            return all.drop(1).mapNotNull { r ->
                val name = cell(r, cName).replace(Regex("\\s+"), " ")
                if (name.isEmpty()) return@mapNotNull null
                Student(cell(r, cId), name, stage = cell(r, cStage), dept = cell(r, cDept), grp = cell(r, cGrp), phone = cell(r, cPhone))
            }.distinctBy { if (it.id.isEmpty()) "n:" + it.name + "|" + it.stage + "|" + it.dept else it.id }
        }
        val rows = if (head.any { isHeader(it) }) all.drop(1) else all
        return rows.mapNotNull { r ->
            var a = norm(r.getOrElse(0) { "" })
            var b = norm(r.getOrElse(1) { "" })
            if (a.isEmpty() || b.isEmpty()) return@mapNotNull null
            if (!a.all { it.isDigit() } && b.all { it.isDigit() }) { val t = a; a = b; b = t }
            Student(a, b.replace(Regex("\\s+"), " "))
        }.distinctBy { it.id }
    }

    private fun csv(bytes: ByteArray): List<List<String>> =
        String(bytes, Charsets.UTF_8).removePrefix("\uFEFF").lines()
            .filter { it.isNotBlank() }
            .map { l -> l.split(',', ';', '\t').map { it.trim().trim('"') } }

    private fun xlsx(bytes: ByteArray): List<List<String>> {
        var shared: ByteArray? = null
        val sheets = sortedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            var e = z.nextEntry
            while (e != null) {
                val n = e.name
                if (n == "xl/sharedStrings.xml") shared = z.readBytes()
                else if (n.startsWith("xl/worksheets/sheet") && n.endsWith(".xml")) sheets[n] = z.readBytes()
                e = z.nextEntry
            }
        }
        val strings = shared?.let { parseShared(it) } ?: emptyList()
        val sheet = sheets["xl/worksheets/sheet1.xml"] ?: sheets.values.firstOrNull() ?: return emptyList()
        return parseSheet(sheet, strings)
    }

    private fun parser(b: ByteArray) = Xml.newPullParser().also { it.setInput(ByteArrayInputStream(b), null) }

    private fun parseShared(b: ByteArray): List<String> {
        val p = parser(b)
        val out = mutableListOf<String>()
        var sb: StringBuilder? = null
        var inT = false
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> if (p.name == "si") sb = StringBuilder() else if (p.name == "t") inT = true
                XmlPullParser.TEXT -> if (inT) sb?.append(p.text)
                XmlPullParser.END_TAG -> if (p.name == "t") inT = false
                else if (p.name == "si") { out.add(sb?.toString() ?: ""); sb = null }
            }
            ev = p.next()
        }
        return out
    }

    private fun colIndex(ref: String): Int {
        var n = 0
        for (ch in ref) { if (ch.isLetter()) n = n * 26 + (ch.uppercaseChar() - 'A' + 1) else break }
        return n - 1
    }

    private fun num(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return ""
        return runCatching { BigDecimal(t).stripTrailingZeros().toPlainString() }.getOrDefault(t)
    }

    private fun parseSheet(b: ByteArray, strings: List<String>): List<List<String>> {
        val p = parser(b)
        val rows = mutableListOf<List<String>>()
        var cur: MutableMap<Int, String>? = null
        var col = -1
        var type = ""
        var collect = false
        val buf = StringBuilder()
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "row" -> { cur = sortedMapOf(); col = -1 }
                    "c" -> {
                        val r = p.getAttributeValue(null, "r")
                        col = if (r != null) colIndex(r) else col + 1
                        type = p.getAttributeValue(null, "t") ?: ""
                        buf.setLength(0)
                    }
                    "v", "t" -> collect = true
                }
                XmlPullParser.TEXT -> if (collect) buf.append(p.text)
                XmlPullParser.END_TAG -> when (p.name) {
                    "v", "t" -> collect = false
                    "c" -> {
                        val raw = buf.toString()
                        cur?.put(col, when (type) {
                            "s" -> strings.getOrElse(raw.trim().toIntOrNull() ?: -1) { "" }
                            "inlineStr", "str" -> raw
                            else -> num(raw)
                        })
                    }
                    "row" -> cur?.let { m ->
                        val max = m.keys.maxOrNull() ?: -1
                        rows.add((0..max).map { m[it] ?: "" })
                    }
                }
            }
            ev = p.next()
        }
        return rows
    }
}
