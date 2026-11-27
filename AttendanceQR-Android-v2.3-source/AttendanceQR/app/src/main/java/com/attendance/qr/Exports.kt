package com.attendance.qr

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object Exports {
    private const val PREFIX = "STU:"
    private val TEAL = Color.rgb(15, 118, 110)

    /** The QR content depends ONLY on the student ID => same QR for every lecturer, all year. */
    fun parse(raw: String): String? = parseFull(raw)?.first

    /** "STU:<id>" or "STU:<id>:<nonce>" (nonce added when the code is regenerated on the web dashboard). */
    fun parseFull(raw: String): Pair<String, String?>? {
        val body = raw.trim().takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.trim()?.ifEmpty { null } ?: return null
        val id = body.substringBefore(':').trim().ifEmpty { return null }
        val nonce = if (body.contains(':')) body.substringAfter(':').trim().ifEmpty { null } else null
        return id to nonce
    }

    fun content(s: Student): String = PREFIX + s.id + (s.qrNonce?.let { ":$it" } ?: "")

    private fun safe(s: String) = s.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
    private fun out(ctx: Context, name: String): File {
        val d = File(ctx.cacheDir, "shared"); d.mkdirs(); return File(d, name)
    }

    fun share(ctx: Context, f: File, mime: String) {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".provider", f)
        val i = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(i, "مشاركة").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun qr(text: String, size: Int): Bitmap {
        val m = QRCodeWriter().encode(
            text, BarcodeFormat.QR_CODE, size, size,
            mapOf(EncodeHintType.MARGIN to 1, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M)
        )
        val px = IntArray(size * size) { if (m.get(it % size, it / size)) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
    }

    private fun drawCard(cv: Canvas, l: Float, t: Float, r: Float, b: Float, s: Student) {
        val w = r - l; val h = b - t
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = TEAL; strokeWidth = 1.5f }
        cv.drawRoundRect(RectF(l, t, r, b), 14f, 14f, border)
        val q = minOf(h * 0.64f, w - 24f)
        val bmp = qr(content(s), 420)
        val x = l + (w - q) / 2
        cv.drawBitmap(bmp, null, RectF(x, t + 10f, x + q, t + 10f + q), Paint(Paint.FILTER_BITMAP_FLAG))
        bmp.recycle()
        val name = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER; textSize = h * 0.095f
        }
        while (name.measureText(s.name) > w - 20f && name.textSize > 6f) name.textSize -= 1f
        val y = t + 10f + q + h * 0.12f
        cv.drawText(s.name, l + w / 2, y, name)
        val idp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.DKGRAY; textAlign = Paint.Align.CENTER; textSize = h * 0.075f }
        cv.drawText(s.id, l + w / 2, y + h * 0.1f, idp)
    }

    /** 8 QR cards per A4 page, ready to print and cut. */
    fun qrPdf(ctx: Context, c: ClassItem): File {
        val doc = PdfDocument()
        val cw = 262f; val ch = 188f
        c.students.sortedArabic().chunked(8).forEachIndexed { pi, chunk ->
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, pi + 1).create())
            chunk.forEachIndexed { i, s ->
                val l = 30f + (i % 2) * (cw + 11f)
                val t = 30f + (i / 2) * (ch + 12f)
                drawCard(page.canvas, l, t, l + cw, t + ch, s)
            }
            doc.finishPage(page)
        }
        val f = out(ctx, "QR_${safe(c.name)}.pdf")
        f.outputStream().use { doc.writeTo(it) }
        doc.close()
        return f
    }

    /** One PNG image per student (to send via WhatsApp etc.). */
    fun qrZip(ctx: Context, c: ClassItem): File {
        val f = out(ctx, "QR_${safe(c.name)}.zip")
        ZipOutputStream(f.outputStream()).use { z ->
            c.students.sortedArabic().forEachIndexed { i, s ->
                val bmp = Bitmap.createBitmap(600, 700, Bitmap.Config.ARGB_8888)
                val cv = Canvas(bmp)
                cv.drawColor(Color.WHITE)
                drawCard(cv, 10f, 10f, 590f, 690f, s)
                z.putNextEntry(ZipEntry("${i + 1}_${safe(s.name)}.png"))
                bmp.compress(Bitmap.CompressFormat.PNG, 100, z)
                z.closeEntry()
                bmp.recycle()
            }
        }
        return f
    }

    private fun paint(size: Float, bold: Boolean = false, color: Int = Color.BLACK, align: Paint.Align = Paint.Align.CENTER) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size; this.color = color; textAlign = align
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    /** "القسم · المرحلة · مجموعة A · الفصل الأول · القاعة · الأستاذ" for report headers. */
    private fun subjectLine(c: ClassItem): String = listOf(c.department, c.stage, if (c.grp.isNotBlank()) "مجموعة ${c.grp}" else "", c.semester, c.room, c.teacher)
        .filter { it.isNotBlank() }.joinToString(" · ")

    fun reportPdf(ctx: Context, c: ClassItem, s: Session): File {
        val list = c.students.sortedArabic()
        val present = list.count { it.id in s.attended }
        val doc = PdfDocument()
        val perPage = 28
        val pages = maxOf(1, (list.size + perPage - 1) / perPage)
        // columns (right to left): #, name, id, status
        val colL = floatArrayOf(519f, 319f, 149f, 36f)
        val colR = floatArrayOf(559f, 519f, 319f, 149f)
        val green = Color.rgb(22, 163, 74); val red = Color.rgb(220, 38, 38)
        for (p in 0 until pages) {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, p + 1).create())
            val cv = page.canvas
            var y = 50f
            if (p == 0) {
                cv.drawText("كشف الحضور - ${c.name}", 297.5f, y, paint(20f, true, TEAL)); y += 24f
                cv.drawText(s.title, 297.5f, y, paint(13f, color = Color.DKGRAY)); y += 20f
                subjectLine(c).takeIf { it.isNotEmpty() }?.let { cv.drawText(it, 297.5f, y, paint(11f, color = Color.DKGRAY)); y += 18f }
                cv.drawText("الحاضرون: $present     الغائبون: ${list.size - present}     الإجمالي: ${list.size}", 297.5f, y, paint(13f, true)); y += 22f
            }
            val top = y
            val lp = Paint().apply { color = Color.rgb(203, 213, 225); strokeWidth = 0.8f }
            val hp = Paint().apply { color = TEAL }
            cv.drawRect(36f, y, 559f, y + 24f, hp)
            val heads = arrayOf("م", "الاسم", "ملاحظات", "الحالة")
            for (k in 0..3) cv.drawText(heads[k], (colL[k] + colR[k]) / 2, y + 16f, paint(12f, true, Color.WHITE))
            y += 24f
            list.drop(p * perPage).take(perPage).forEachIndexed { i, st ->
                val idx = p * perPage + i + 1
                if (i % 2 == 0) cv.drawRect(36f, y, 559f, y + 24f, Paint().apply { color = Color.rgb(241, 245, 244) })
                val stt = s.statuses[st.id] ?: "absent"
                val ok = stt == "present" || stt == "late"
                cv.drawText("$idx", (colL[0] + colR[0]) / 2, y + 16f, paint(11f))
                cv.drawText(st.name, colR[1] - 8f, y + 16f, paint(12f, align = Paint.Align.RIGHT))
                cv.drawText(STATUS_LABELS[stt] ?: "غائب", (colL[3] + colR[3]) / 2, y + 16f, paint(12f, true, if (ok) green else if (stt == "absent") red else Color.rgb(37, 99, 235)))
                y += 24f
                cv.drawLine(36f, y, 559f, y, lp)
            }
            for (x in floatArrayOf(36f, 149f, 319f, 519f, 559f)) cv.drawLine(x, top, x, y, lp)
            cv.drawText("صفحة ${p + 1} / $pages", 297.5f, 820f, paint(10f, color = Color.GRAY))
            doc.finishPage(page)
        }
        val f = out(ctx, "حضور_${safe(c.name)}.pdf")
        f.outputStream().use { doc.writeTo(it) }
        doc.close()
        return f
    }

    private fun esc(t: String) = t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun para(text: String, bold: Boolean = false, size: Int = 24, color: String = "000000") =
        "<w:p><w:pPr><w:bidi/><w:jc w:val=\"center\"/></w:pPr><w:r><w:rPr>" +
            "<w:rFonts w:ascii=\"Arial\" w:hAnsi=\"Arial\" w:cs=\"Arial\"/>" +
            (if (bold) "<w:b/><w:bCs/>" else "") +
            "<w:color w:val=\"$color\"/><w:sz w:val=\"$size\"/><w:szCs w:val=\"$size\"/><w:rtl/></w:rPr>" +
            "<w:t xml:space=\"preserve\">${esc(text)}</w:t></w:r></w:p>"

    private fun cell(text: String, w: Int, fill: String?, bold: Boolean = false, color: String = "000000") =
        "<w:tc><w:tcPr><w:tcW w:w=\"$w\" w:type=\"dxa\"/>" +
            (if (fill != null) "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"$fill\"/>" else "") +
            "</w:tcPr>${para(text, bold, 22, color)}</w:tc>"

    fun reportDocx(ctx: Context, c: ClassItem, s: Session): File {
        val list = c.students.sortedArabic()
        val present = list.count { it.id in s.attended }
        val widths = intArrayOf(700, 4200, 2000, 1600)
        val b = StringBuilder()
        b.append(para("كشف الحضور - ${c.name}", true, 36, "0F766E"))
        b.append(para(s.title, false, 24, "555555"))
        subjectLine(c).takeIf { it.isNotEmpty() }?.let { b.append(para(it, false, 20, "555555")) }
        b.append(para("الحاضرون: $present   |   الغائبون: ${list.size - present}   |   الإجمالي: ${list.size}", true, 24))
        b.append("<w:tbl><w:tblPr><w:bidiVisual/><w:tblW w:w=\"8500\" w:type=\"dxa\"/><w:tblBorders>")
        for (side in listOf("top", "left", "bottom", "right", "insideH", "insideV"))
            b.append("<w:$side w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"999999\"/>")
        b.append("</w:tblBorders></w:tblPr><w:tblGrid>")
        widths.forEach { b.append("<w:gridCol w:w=\"$it\"/>") }
        b.append("</w:tblGrid>")
        b.append("<w:tr><w:trPr><w:tblHeader/></w:trPr>")
        arrayOf("م", "الاسم", "ملاحظات", "الحالة").forEachIndexed { i, h -> b.append(cell(h, widths[i], "0F766E", true, "FFFFFF")) }
        b.append("</w:tr>")
        list.forEachIndexed { i, st ->
            val stt = s.statuses[st.id] ?: "absent"
            val ok = stt == "present" || stt == "late"
            val fill = if (i % 2 == 0) "F1F5F4" else null
            b.append("<w:tr>")
            b.append(cell("${i + 1}", widths[0], fill))
            b.append(cell(st.name, widths[1], fill))
            b.append(cell("", widths[2], fill))
            b.append(cell(STATUS_LABELS[stt] ?: "غائب", widths[3], fill, true, if (ok) "16A34A" else if (stt == "absent") "DC2626" else "2563EB"))
            b.append("</w:tr>")
        }
        b.append("</w:tbl>")
        val doc = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>$b" +
            "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1000\" w:right=\"1000\" w:bottom=\"1000\" w:left=\"1000\" w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/><w:bidi/></w:sectPr></w:body></w:document>"
        val types = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
            "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
            "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>"
        val rels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>"
        val f = out(ctx, "حضور_${safe(c.name)}.docx")
        ZipOutputStream(f.outputStream()).use { z ->
            fun put(n: String, t: String) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray(Charsets.UTF_8)); z.closeEntry() }
            put("[Content_Types].xml", types); put("_rels/.rels", rels); put("word/document.xml", doc)
        }
        return f
    }

    private fun colName(i: Int): String {
        var n = i
        val sb = StringBuilder()
        do { sb.insert(0, 'A' + n % 26); n = n / 26 - 1 } while (n >= 0)
        return sb.toString()
    }

    /** One sheet: a column per selected lecture (حاضر / غائب) + totals. */
    fun reportXlsx(ctx: Context, c: ClassItem, sessions: List<Session>): File {
        val list = c.students.sortedArabic()
        val nl = sessions.size
        val sb = StringBuilder()
        fun str(r: Int, col: Int, text: String, style: Int) {
            sb.append("<c r=\"${colName(col)}$r\" s=\"$style\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${esc(text)}</t></is></c>")
        }
        fun num(r: Int, col: Int, v: Int, style: Int) {
            sb.append("<c r=\"${colName(col)}$r\" s=\"$style\"><v>$v</v></c>")
        }
        sb.append("<row r=\"1\" ht=\"48\" customHeight=\"1\">")
        str(1, 0, "م", 1); str(1, 1, "الاسم", 1); str(1, 2, "الرقم الجامعي", 1)
        sessions.forEachIndexed { i, s -> str(1, 3 + i, s.title, 1) }
        str(1, 3 + nl, "عدد الحضور", 1); str(1, 4 + nl, "نسبة الحضور", 1); str(1, 5 + nl, "ملاحظات", 1)
        sb.append("</row>")
        list.forEachIndexed { i, st ->
            val r = i + 2
            sb.append("<row r=\"$r\">")
            num(r, 0, i + 1, 2); str(r, 1, st.name, 5); str(r, 2, st.id, 2)
            var cnt = 0
            sessions.forEachIndexed { k, s ->
                val stt = s.statuses[st.id] ?: "absent"
                val ok = stt == "present" || stt == "late"
                if (ok) cnt++
                str(r, 3 + k, STATUS_LABELS[stt] ?: "غائب", if (ok) 3 else 4)
            }
            num(r, 3 + nl, cnt, 2); str(r, 4 + nl, "${cnt * 100 / maxOf(1, nl)}%", 2); str(r, 5 + nl, "", 5)
            sb.append("</row>")
        }
        val sheet = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" +
            "<sheetViews><sheetView rightToLeft=\"1\" workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews>" +
            "<cols><col min=\"1\" max=\"1\" width=\"6\" customWidth=\"1\"/><col min=\"2\" max=\"2\" width=\"32\" customWidth=\"1\"/><col min=\"3\" max=\"3\" width=\"16\" customWidth=\"1\"/>" +
            "<col min=\"4\" max=\"${3 + nl}\" width=\"24\" customWidth=\"1\"/><col min=\"${4 + nl}\" max=\"${5 + nl}\" width=\"13\" customWidth=\"1\"/><col min=\"${6 + nl}\" max=\"${6 + nl}\" width=\"30\" customWidth=\"1\"/></cols>" +
            "<sheetData>$sb</sheetData></worksheet>"
        val border = "<border><left style=\"thin\"><color rgb=\"FFCBD5E1\"/></left><right style=\"thin\"><color rgb=\"FFCBD5E1\"/></right><top style=\"thin\"><color rgb=\"FFCBD5E1\"/></top><bottom style=\"thin\"><color rgb=\"FFCBD5E1\"/></bottom><diagonal/></border>"
        fun xf(font: Int, fill: Int, border: Int, center: Boolean) =
            "<xf numFmtId=\"0\" fontId=\"$font\" fillId=\"$fill\" borderId=\"$border\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\">" +
                "<alignment ${if (center) "horizontal=\"center\" " else ""}vertical=\"center\" wrapText=\"1\"/></xf>"
        val styles = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" +
            "<fonts count=\"4\"><font><sz val=\"11\"/><name val=\"Arial\"/></font>" +
            "<font><b/><sz val=\"11\"/><color rgb=\"FFFFFFFF\"/><name val=\"Arial\"/></font>" +
            "<font><b/><sz val=\"11\"/><color rgb=\"FF16A34A\"/><name val=\"Arial\"/></font>" +
            "<font><b/><sz val=\"11\"/><color rgb=\"FFDC2626\"/><name val=\"Arial\"/></font></fonts>" +
            "<fills count=\"5\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill>" +
            "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF0F766E\"/><bgColor indexed=\"64\"/></patternFill></fill>" +
            "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFDCFCE7\"/><bgColor indexed=\"64\"/></patternFill></fill>" +
            "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFFEE2E2\"/><bgColor indexed=\"64\"/></patternFill></fill></fills>" +
            "<borders count=\"2\"><border><left/><right/><top/><bottom/><diagonal/></border>$border</borders>" +
            "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
            "<cellXfs count=\"6\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>" +
            xf(1, 2, 1, true) + xf(0, 0, 1, true) + xf(2, 3, 1, true) + xf(3, 4, 1, true) + xf(0, 0, 1, false) +
            "</cellXfs></styleSheet>"
        val types = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
            "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
            "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>" +
            "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" +
            "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/></Types>"
        val rels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>"
        val wb = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">" +
            "<bookViews><workbookView/></bookViews><sheets><sheet name=\"كشف الحضور\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>"
        val wbRels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>" +
            "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/></Relationships>"
        val f = out(ctx, "حضور_${safe(c.name)}.xlsx")
        ZipOutputStream(f.outputStream()).use { z ->
            fun put(n: String, t: String) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray(Charsets.UTF_8)); z.closeEntry() }
            put("[Content_Types].xml", types); put("_rels/.rels", rels); put("xl/workbook.xml", wb)
            put("xl/_rels/workbook.xml.rels", wbRels); put("xl/styles.xml", styles); put("xl/worksheets/sheet1.xml", sheet)
        }
        return f
    }
}
