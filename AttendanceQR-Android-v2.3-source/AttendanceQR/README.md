# حضور الطلاب (Attendance QR) — v2.0 with web sync

## What changed in v2.3 (matches web dashboard v1.5)

- **First run: teacher code.** On the first launch the app asks for the 6-character code the administrator gives the teacher
  (Lecturers page on the web). After the code, the teacher's subjects and their students appear automatically. The screen is shown
  only once; «استخدام التطبيق بدون رمز» keeps the app working on its own as before. The code can also be entered later from the
  sync bar (the sync dialog has «رمز الأستاذ» and «اسم المستخدم (للمسؤول)»).
- If the administrator renews the code, the phone is signed out and the teacher enters the new code.
- Department and stage are required when adding a subject on the phone.
- versionCode 5 / versionName 2.3.

## What changed in v2.2 (matches web dashboard v1.4)

- **Stage file (سجل الطلاب):** home button «📚 ملف طلاب المرحلة» imports one Excel/CSV file for a whole stage
  (ت - الاسم - القسم - المرحلة - المجموعة - رقم الهاتف). Students are kept in a roster and every subject is filled automatically:
  same department and stage, and the same group if the subject has one. A subject with an empty group takes every group
  of its stage; an empty department takes every department of the stage.
- **Scanning:** a roster student who belongs to another group/stage is rejected with «الطالب من مجموعة أخرى» and is never
  counted absent in this subject.
- **QR export:** home button «🔳 تصدير رموز QR» exports PDF or PNG (ZIP) for any department / stage / group.
- **Stage, department and group lists** come from the server settings (Settings → عام on the web), so more than two stages are supported.
- Roster rows sync with the server (`roster.upsert`); the first sync after upgrading does one full re-download.
- versionCode 4 / versionName 2.2.

## What changed in v2.1 (matches web dashboard v1.3)
- **Subjects (المواد) with full details.** «إضافة مادة» now has the same fields as on the web: subject name, teacher, semester, department, stage, group, classroom and planned lectures. The ✎ button on a subject edits them, and every change syncs both ways.
- **Copy a student list** from another subject when creating a new one. Student numbers stay the same, so each student keeps one QR code for all subjects.
- **Filters on the home screen:** department, stage, group and semester, plus search by name, teacher or classroom. Subjects are grouped by «القسم — المرحلة».
- **New status «مجاز» (leave).** A long press on a student opens a status menu: present, late, absent, excused, leave, or delete. «مجاز» and «غائب بعذر» do not count as absences. Unscanned students are counted as absent, the same rule as the web.
- **Rename a lecture** with «✎ إعادة تسمية». A renamed lecture shows its name on the chip, and names given on the web appear after sync.
- **Excel import** reads the web template: ت | اسم الطالب | المرحلة | القسم | المجموعة | الرقم الجامعي (اختياري).
  - The «ت» column is ignored.
  - A missing student ID is reused from the same student already on the phone, or generated (9xxxxxxx).
  - The old 2-column format (ID, name) still works.
- **Reports** (PDF, Word, Excel) show the subject details and the real status of each student: حاضر, متأخر, غائب, غائب بعذر or مجاز.

> Tip: upload a group's student list **once** (on the web or the phone), then use «نسخ قائمة الطلاب من مادة أخرى» for that group's other subjects.
> This keeps one student ID and one QR code per student.

## What changed in v2.0
- **Two-way sync** with the AttendanceQR web dashboard (Cloudflare Worker + D1): `https://app.attendanceqr.workers.dev`.
- Home screen shows a **sync bar** (online/offline, pending changes, last sync). Tap it to sign in with the same
  lecturer account used on the web, sync now, retry failed changes, or sign out.
- Works **fully offline**: every change (class, student, lecture, attendance, QR scan) is stored in a local queue
  (`queue.json`) with a unique operation id and sent automatically when the connection returns. Re-sending is safe
  (the server ignores operations it has already applied).
- Attendance conflicts are resolved by event time on the server and **every scan is kept in the attendance history**,
  so nothing is lost if the phone and the web change the same student at the same time.
- New statuses from the web (late = متأخر, excused = بعذر) are displayed; lectures locked on the web cannot be changed
  on the phone. QR codes regenerated on the web (`STU:<id>:<nonce>`) are recognised; old codes are rejected.
- Excel import now **adds new students and updates names** instead of replacing the whole list.
- Existing data from v1.0 is migrated automatically on first start and uploaded at the first sign-in.

## Build the APK
- Android Studio: open this folder → **Build > Build APK(s)** → `app/build/outputs/apk/debug/app-debug.apk`
- Terminal: `./gradlew assembleDebug` (or `gradle assembleDebug` with Gradle 8.7)
- GitHub: push this folder to a repository → **Actions > Build APK** produces the APK as an artifact.

No new libraries were added (sync uses `HttpURLConnection` + `org.json`). New permissions: `INTERNET`, `ACCESS_NETWORK_STATE`.

## Excel format
Column A = student ID, Column B = student name (header row optional). Save as .xlsx (or .csv).
QR content = "STU:<student ID>" only, so the same list gives identical QR codes for every lecturer.
The web dashboard additionally supports .xls, column mapping, e-mail/phone/group/section columns and a preview step.
