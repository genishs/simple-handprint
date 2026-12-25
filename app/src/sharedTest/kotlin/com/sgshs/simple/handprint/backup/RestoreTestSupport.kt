package com.sgshs.simple.handprint.backup

import android.database.Cursor
import com.sgshs.simple.handprint.core.backup.BackupActivity
import com.sgshs.simple.handprint.core.backup.BackupHeader
import com.sgshs.simple.handprint.core.backup.BackupImport
import com.sgshs.simple.handprint.core.backup.BackupManifest
import com.sgshs.simple.handprint.core.backup.BackupPathPoint
import com.sgshs.simple.handprint.core.backup.BackupPlace
import com.sgshs.simple.handprint.core.backup.BackupVisit
import com.sgshs.simple.handprint.core.backup.BackupWriter
import com.sgshs.simple.handprint.data.AppDatabase
import java.io.BufferedOutputStream
import java.io.File
import java.security.MessageDigest

/*
 * 되살리기 시험의 공통 도구. JVM(Robolectric)과 에뮬레이터가 같은 소스를 쓴다. 값은 전부 합성이다.
 * DB 를 읽는 것은 Room 의 엔티티를 거치지 않고 `SELECT *` 다 — 열이 늘어도 「한 칸도 안 바뀌었다」가 그 열까지 본다.
 */

internal const val BACKUP_AT = 1_767_000_000_000L

internal val TABLES = listOf("meta", "import_record", "place", "visit", "activity", "path_point")

internal val RECORD_TABLES = listOf("place", "visit", "activity", "path_point")

/** `rowid` 순서의 모든 행. 열 이름 → 값. */
internal fun AppDatabase.dump(table: String): List<Map<String, Any?>> = rows("SELECT * FROM $table ORDER BY rowid")

internal fun AppDatabase.dumpAll(tables: List<String> = TABLES): Map<String, List<Map<String, Any?>>> = tables.associateWith { dump(it) }

internal fun AppDatabase.rows(sql: String): List<Map<String, Any?>> = openHelper.writableDatabase.query(sql).use { c ->
    val out = ArrayList<Map<String, Any?>>(c.count)
    while (c.moveToNext()) out.add(row(c))
    out
}

private fun row(c: Cursor): Map<String, Any?> {
    val m = LinkedHashMap<String, Any?>()
    for (i in 0 until c.columnCount) {
        m[c.getColumnName(i)] = when (c.getType(i)) {
            Cursor.FIELD_TYPE_NULL -> null
            Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
            Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
            else -> c.getString(i)
        }
    }
    return m
}

internal fun AppDatabase.sql(statement: String, vararg args: Any?) = openHelper.writableDatabase.execSQL(statement, args)

/** 표 전체의 지문(행 수와 SHA-256). 큰 DB 를 메모리에 올리지 않고 앞뒤를 견준다. */
internal fun AppDatabase.digest(tables: List<String> = TABLES): String {
    val out = StringBuilder()
    for (table in tables) {
        val md = MessageDigest.getInstance("SHA-256")
        var count = 0L
        openHelper.writableDatabase.query("SELECT * FROM $table ORDER BY rowid").use { c ->
            while (c.moveToNext()) {
                md.update(row(c).values.joinToString("\u0001", postfix = "\u0002").toByteArray())
                count++
            }
        }
        out.append(table).append('=').append(count).append(':').append(md.digest().joinToString("") { "%02x".format(it) }).append(';')
    }
    return out.toString()
}

private const val PAGE = 2_000

/** `rowid` 로 끊어 읽어 [each] 에 묶음으로 넘긴다. */
private fun <T> AppDatabase.pages(table: String, map: (Cursor) -> T, each: (List<T>) -> Unit) {
    var after = Long.MIN_VALUE
    while (true) {
        val batch = ArrayList<T>(PAGE)
        openHelper.writableDatabase.query("SELECT rowid AS _row, * FROM $table WHERE rowid > $after ORDER BY rowid LIMIT $PAGE").use { c ->
            while (c.moveToNext()) {
                after = c.getLong(0)
                batch.add(map(c))
            }
        }
        if (batch.isNotEmpty()) each(batch)
        if (batch.size < PAGE) return
    }
}

private fun Cursor.col(name: String) = getColumnIndexOrThrow(name)

private fun Cursor.str(name: String): String = getString(col(name))

private fun Cursor.strOrNull(name: String): String? = col(name).let { if (isNull(it)) null else getString(it) }

private fun Cursor.long(name: String): Long = getLong(col(name))

private fun Cursor.longOrNull(name: String): Long? = col(name).let { if (isNull(it)) null else getLong(it) }

private fun Cursor.int(name: String): Int = getInt(col(name))

private fun Cursor.intOrNull(name: String): Int? = col(name).let { if (isNull(it)) null else getInt(it) }

private fun Cursor.doubleOrNull(name: String): Double? = col(name).let { if (isNull(it)) null else getDouble(it) }

/** DB 하나를 백업 파일로 쓴다(「만들기」(T3) 없이 왕복을 시험하려고 `BackupWriter` 를 직접 부른다). */
internal fun writeBackup(
    db: AppDatabase,
    file: File,
    ownerId: String = db.rows("SELECT value FROM meta WHERE `key` = 'ownerId'").firstOrNull()?.get("value") as String? ?: "owner-of-backup",
    createdAt: Long = BACKUP_AT,
): BackupManifest = BufferedOutputStream(file.outputStream(), 1 shl 16).use { out ->
    BackupWriter().write(out, BackupHeader(createdAt, "0.0.0", ownerId)) {
        db.pages("import_record", ::backupImport) { imports(it) }
        db.pages("place", ::backupPlace) { places(it) }
        db.pages("visit", ::backupVisit) { visits(it) }
        db.pages("activity", ::backupActivity) { activities(it) }
        db.pages("path_point", ::backupPathPoint) { pathPoints(it) }
    }
}

private fun backupImport(c: Cursor) = BackupImport(
    c.str("id"), c.long("startedAt"), c.longOrNull("finishedAt"), c.str("status"), c.strOrNull("sourceName"), c.longOrNull("sizeBytes"),
    c.strOrNull("sha256"), c.strOrNull("formatKind"), c.longOrNull("rangeStartUtcMs"), c.longOrNull("rangeEndUtcMs"),
    c.long("visitsNew"), c.long("visitsUpdated"), c.long("visitsUnchanged"), c.long("visitsInFileDup"), c.long("visitsKeyConflict"),
    c.long("activitiesNew"), c.long("activitiesUpdated"), c.long("activitiesUnchanged"), c.long("activitiesInFileDup"),
    c.long("activitiesKeyConflict"), c.long("pathPointsNew"), c.long("pathPointsUpdated"), c.long("pathPointsUnchanged"),
    c.long("pathPointsInFileDup"), c.long("visitsNoLevel"), c.long("skippedSegments"), c.long("unknownKinds"), c.long("memoriesSeen"),
)

internal fun backupPlace(c: Cursor) = BackupPlace(
    c.str("id"), c.str("googlePlaceId"), c.int("latE7"), c.int("lngE7"), c.strOrNull("userLabel"), c.int("isSensitive") != 0,
    c.strOrNull("sigunguCode"), c.strOrNull("dongCode"), c.strOrNull("boundaryVersion"),
    c.long("createdAt"), c.long("updatedAt"), c.longOrNull("deletedAt"),
)

internal fun backupVisit(c: Cursor) = BackupVisit(
    c.str("id"), c.long("startUtcMs"), c.long("endUtcMs"), c.int("hierarchyLevel"), c.int("startOffsetMin"), c.int("endOffsetMin"),
    c.strOrNull("placeRef"), c.int("latE7"), c.int("lngE7"), c.strOrNull("semanticType"), c.doubleOrNull("probability"),
    c.doubleOrNull("candidateProbability"), c.str("visibility"), c.str("locationPrecision"), c.strOrNull("sigunguCode"),
    c.strOrNull("dongCode"), c.strOrNull("boundaryVersion"), c.str("firstImportId"), c.str("lastImportId"),
    c.long("createdAt"), c.long("updatedAt"), c.longOrNull("deletedAt"),
)

internal fun backupActivity(c: Cursor) = BackupActivity(
    c.str("id"), c.long("startUtcMs"), c.long("endUtcMs"), c.int("startOffsetMin"), c.int("endOffsetMin"),
    c.int("startLatE7"), c.int("startLngE7"), c.int("endLatE7"), c.int("endLngE7"), c.doubleOrNull("distanceMeters"),
    c.strOrNull("mode"), c.doubleOrNull("modeProbability"), c.doubleOrNull("probability"), c.intOrNull("parkingLatE7"),
    c.intOrNull("parkingLngE7"), c.longOrNull("parkingUtcMs"), c.str("visibility"), c.str("locationPrecision"),
    c.str("firstImportId"), c.str("lastImportId"), c.long("createdAt"), c.long("updatedAt"), c.longOrNull("deletedAt"),
)

private fun backupPathPoint(c: Cursor) =
    BackupPathPoint(c.long("timeUtcMs"), c.int("latE7"), c.int("lngE7"), c.int("offsetMin"), c.strOrNull("lastImportId"))
