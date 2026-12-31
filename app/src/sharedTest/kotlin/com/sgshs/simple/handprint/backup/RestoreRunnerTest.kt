package com.sgshs.simple.handprint.backup

import android.content.Context
import android.database.sqlite.SQLiteFullException
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.backup.BackupActivity
import com.sgshs.simple.handprint.core.backup.BackupHeader
import com.sgshs.simple.handprint.core.backup.BackupPathPoint
import com.sgshs.simple.handprint.core.backup.BackupPlace
import com.sgshs.simple.handprint.core.backup.BackupReader
import com.sgshs.simple.handprint.core.backup.BackupVisit
import com.sgshs.simple.handprint.core.backup.BackupWriter
import com.sgshs.simple.handprint.core.id.UuidV7
import com.sgshs.simple.handprint.data.AppDatabase
import com.sgshs.simple.handprint.data.ImportRecordEntity
import com.sgshs.simple.handprint.data.MetaStore
import com.sgshs.simple.handprint.data.TimelineRepository
import com.sgshs.simple.handprint.data.recalculatePathDates
import com.sgshs.simple.handprint.importer.BACKUP_FORMAT_KIND
import com.sgshs.simple.handprint.importer.BytesSource
import com.sgshs.simple.handprint.importer.FileImportSource
import com.sgshs.simple.handprint.importer.ImportEnv
import com.sgshs.simple.handprint.importer.ImportOutcome
import com.sgshs.simple.handprint.importer.ImportSource
import com.sgshs.simple.handprint.importer.fixtureBytes
import com.sgshs.simple.handprint.ui.HistoryKind
import com.sgshs.simple.handprint.ui.historyKindOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/**
 * 백업 확인하기·되살리기(docs/tech/0.2-plan.md 「확인하고 되살리기」, T4)를 진짜 SQLite(Room) 위에서 시험한다. 값은 전부 합성이다.
 * 「다른 폰」은 메모리 DB 두 개다: [source] 에서 백업 파일을 만들고 [phone] 에 되살린다.
 */
@RunWith(AndroidJUnit4::class)
class RestoreRunnerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var source: ImportEnv
    private lateinit var phone: ImportEnv
    private lateinit var dir: File
    private lateinit var workDir: File

    private var now = 1_780_000_000_000L
    private var changes = 0

    private val hour = 3_600_000L

    /** 2026-01-05 00:00 UTC. 픽스처의 기록과 겹치지 않는다. */
    private val t0 = 1_767_571_200_000L

    @Before
    fun setUp() {
        source = ImportEnv(context)
        phone = ImportEnv(context)
        dir = File(context.cacheDir, "restore-test-" + UUID.randomUUID()).also { it.mkdirs() }
        workDir = File(dir, "restore-work")
    }

    @After
    fun tearDown() {
        source.close()
        phone.close()
        dir.deleteRecursively()
    }

    // ---- 도구 ----

    private fun runner(
        env: ImportEnv = phone,
        hooks: RestoreHooks = RestoreHooks(),
        freeSpace: () -> Long = { Long.MAX_VALUE },
        maxBytes: Long = 2L shl 30,
        batchSize: Int = 7,
    ) = RestoreRunner(env.db, workDir, env.scope, { changes++ }, { now++ }, UuidV7.shared, freeSpace, maxBytes, batchSize, hooks)

    private fun workFiles(): List<String> = workDir.list()?.sorted() ?: emptyList()

    private fun backup(env: ImportEnv = source, name: String = "backup", ownerId: String? = null, createdAt: Long = BACKUP_AT): File {
        val file = File(dir, "$name.handprint")
        if (ownerId == null) writeBackup(env.db, file, createdAt = createdAt) else writeBackup(env.db, file, ownerId, createdAt)
        return file
    }

    private fun check(file: File, runner: RestoreRunner = runner()): CheckOutcome = runBlocking { runner.check(FileImportSource(file)).await() }

    private fun preview(file: File, runner: RestoreRunner = runner()): RestorePreview {
        val outcome = check(file, runner)
        assertTrue("Ready 여야 한다: $outcome", outcome is CheckOutcome.Ready)
        return (outcome as CheckOutcome.Ready).preview
    }

    private fun restore(preview: RestorePreview, runner: RestoreRunner): RestoreOutcome = runBlocking { runner.restore(preview).await() }

    private fun restoreOk(file: File, runner: RestoreRunner = runner()): RestoreResult {
        val outcome = restore(preview(file, runner), runner)
        assertTrue("Done 이어야 한다: $outcome", outcome is RestoreOutcome.Done)
        return (outcome as RestoreOutcome.Done).result
    }

    private fun timeline(env: ImportEnv, fixture: String) {
        val outcome = env.importAndWait(BytesSource(fixtureBytes(fixture), displayName = "$fixture.json"))
        assertTrue(outcome is ImportOutcome.Done)
    }

    private fun visit(
        env: ImportEnv,
        id: String,
        start: Long,
        end: Long = start + hour,
        level: Int = 0,
        offset: Int = 540,
        placeRef: String? = null,
        semanticType: String? = "UNKNOWN",
        deletedAt: Long? = null,
        lat: Int = 375_663_000,
        probability: Double? = 0.5,
    ) = env.db.sql(
        "INSERT INTO visit (id,startUtcMs,endUtcMs,hierarchyLevel,startOffsetMin,endOffsetMin,startLocalDate,endLocalDate,placeRef,latE7,lngE7," +
            "semanticType,probability,candidateProbability,visibility,locationPrecision,firstImportId,lastImportId,createdAt,updatedAt,deletedAt) " +
            "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,'private','exact','i','i',11,12,?)",
        id, start, end, level, offset, offset, date(start, offset), date(end, offset), placeRef, lat, 1_269_779_000,
        semanticType, probability, null, deletedAt,
    )

    private fun activity(env: ImportEnv, id: String, start: Long, end: Long = start + hour, offset: Int = 540, deletedAt: Long? = null, distance: Double? = 100.0) =
        env.db.sql(
            "INSERT INTO activity (id,startUtcMs,endUtcMs,startOffsetMin,endOffsetMin,startLocalDate,endLocalDate,startLatE7,startLngE7,endLatE7,endLngE7," +
                "distanceMeters,mode,visibility,locationPrecision,firstImportId,lastImportId,createdAt,updatedAt,deletedAt) " +
                "VALUES (?,?,?,?,?,?,?,1,2,3,4,?,'WALKING','private','exact','i','i',11,12,?)",
            id, start, end, offset, offset, date(start, offset), date(end, offset), distance, deletedAt,
        )

    private fun point(env: ImportEnv, time: Long, lat: Int = 375_663_000, lng: Int = 1_269_779_000, offset: Int = 540, importId: String = "i") =
        env.db.sql(
            "INSERT INTO path_point (timeUtcMs,latE7,lngE7,offsetMin,localDate,lastImportId) VALUES (?,?,?,?,?,?)",
            time, lat, lng, offset, date(time, offset), importId,
        )

    private fun place(env: ImportEnv, id: String, googleId: String, userLabel: String? = null) = env.db.sql(
        "INSERT INTO place (id,googlePlaceId,latE7,lngE7,userLabel,isSensitive,createdAt,updatedAt) VALUES (?,?,?,?,?,0,21,22)",
        id, googleId, 375_663_000, 1_269_779_000, userLabel,
    )

    private fun date(utcMs: Long, offset: Int) = com.sgshs.simple.handprint.core.time.LocalDates.fromInstant(utcMs, offset)

    private fun meta(env: ImportEnv, key: String): String? = env.db.metaDao().get(key)

    private fun history(env: ImportEnv = phone): List<ImportRecordEntity> = env.db.importRecordDao().all().filter { it.formatKind == BACKUP_FORMAT_KIND }

    /** 픽스처 둘을 가져오고, 가져오기로는 안 생기는 것(지움 표시·손으로 쓴 값·빈 값·음수 좌표·주인 없는 장소)을 더한 「옛 폰」. */
    private fun richSource() {
        timeline(source, "segments-basic")
        timeline(source, "segments-timezones")
        val db = source.db
        db.sql("UPDATE visit SET deletedAt = 777, updatedAt = 778 WHERE rowid = 2")
        db.sql("UPDATE activity SET deletedAt = 779 WHERE rowid = 3")
        db.sql("UPDATE import_record SET sourceName = '타임라인 — 🧭 \"따옴표\" \\ }' WHERE rowid = 1")
        db.sql("UPDATE visit SET probability = NULL, candidateProbability = 0.1, semanticType = NULL, sigunguCode = '11110', boundaryVersion = 'v' WHERE rowid = 4")
        place(source, "orphan-place", "SYNTH_orphan_광장", userLabel = "우리 집 🏠")
        db.sql("UPDATE place SET isSensitive = 1, deletedAt = 5, dongCode = '1' WHERE id = 'orphan-place'")
        visit(source, "negative", t0, placeRef = "orphan-place", offset = -600, lat = -338_688_000, level = -1)
        activity(source, "parked", t0 + 2 * hour, offset = -600)
        db.sql("UPDATE activity SET parkingLatE7 = -1, parkingLngE7 = -2, parkingUtcMs = 3, distanceMeters = 1234.5678901234567 WHERE id = 'parked'")
        point(source, t0 + 10, lat = -338_688_000, offset = -600)
        point(source, t0 + 10, lat = -338_688_001, offset = -600)
        db.recalculatePathDates()
        MetaStore(db).ownerId()
    }

    // ---- 빈 앱에 되살리기 ----

    @Test
    fun anEmptyAppGetsEveryRowBackWithTheSameValuesAndIds() {
        richSource()
        // 가져오기 목록에 없는 번호의 점: 파일에는 -1, 되살리면 빈 값.
        point(source, t0 + 20, importId = "gone")
        source.db.recalculatePathDates()
        val file = backup()

        val runner = runner()
        val preview = preview(file, runner)
        assertEquals("확인은 DB 를 안 바꾼다", emptyMap<String, Any>(), phone.db.dumpAll().filterValues { it.isNotEmpty() })
        assertNull("빈 폰은 견줄 것이 없다", preview.comparison)
        assertFalse(preview.differentOwner)
        assertEquals(BACKUP_AT, preview.createdAtUtcMs)
        assertNotNull(preview.range)
        val counts = RecordCounts(source.db.visitDao().count(), source.db.activityDao().count(), source.db.pathPointDao().count())
        assertEquals(counts, preview.inFile)
        assertEquals(counts, preview.toAdd)

        val outcome = restore(preview, runner) as RestoreOutcome.Done
        assertEquals(counts, outcome.result.added)
        assertEquals(RecordCounts.ZERO, outcome.result.alreadyThere)
        assertTrue(outcome.result.backupDateRecorded)

        for (table in listOf("place", "visit", "activity")) assertEquals(table, source.db.dump(table), phone.db.dump(table))
        val knownImports = source.db.dump("import_record").map { it["id"] }.toSet()
        val expectedPoints = source.db.dump("path_point").map { if (it["lastImportId"] in knownImports) it else it + ("lastImportId" to "") }
        assertTrue("가져오기를 가리키는 점도, 못 가리키는 점도 있어야 시험이 뜻이 있다", expectedPoints.map { it["lastImportId"] == "" }.toSet().size == 2)
        assertEquals("경로 점의 값·순서·날짜", expectedPoints, phone.db.dump("path_point"))

        val restored = phone.db.dump("import_record")
        assertEquals(source.db.dump("import_record").map { it + ("originalCopyName" to null) }, restored.dropLast(1))
        val row = history().single()
        assertEquals(restored.last()["id"], row.id)
        assertEquals("DONE", row.status)
        assertEquals("backup.handprint", row.sourceName)
        assertEquals(file.length(), row.sizeBytes)
        assertNull(row.sha256)
        assertEquals(preview.range?.startUtcMs, row.rangeStartUtcMs)
        assertEquals(counts.visits, row.visitsNew)
        assertEquals(counts.activities, row.activitiesNew)
        assertEquals(counts.pathPoints, row.pathPointsNew)

        assertEquals(meta(source, MetaStore.OWNER_ID), meta(phone, MetaStore.OWNER_ID))
        assertEquals(BACKUP_AT.toString(), meta(phone, MetaStore.LAST_BACKUP_AT))
        assertEquals("2", meta(phone, MetaStore.PATH_OFFSET_RULE))
        assertEquals("사본이 남지 않는다", emptyList<String>(), workFiles())
        assertEquals(1, changes)
    }

    @Test
    fun theRecordsOfARestoredAppAreTheSameBytesExceptTheRestoreLine() {
        richSource()
        val first = backup(name = "first")
        restoreOk(first)
        val second = backup(phone, name = "second")

        fun records(f: File) = ZipFile(f).use { zip -> zip.getInputStream(zip.getEntry("records.json")).readBytes().toString(Charsets.UTF_8) }
        val again = records(second)
        val restoreId = history().single().id
        val from = again.indexOf(",{\"id\":\"$restoreId\"")
        assertTrue(from > 0)
        val to = again.indexOf('}', from)
        assertEquals(records(first), again.removeRange(from, to + 1))
    }

    @Test
    fun theSameTimelineFileIsStillKnownAfterARestoreAndAddsNothing() {
        timeline(source, "segments-basic")
        restoreOk(backup())
        val before = phone.db.dumpAll(RECORD_TABLES).mapValues { it.value.size }

        val outcome = phone.importAndWait(BytesSource(fixtureBytes("segments-basic"))) as ImportOutcome.Done

        assertTrue("이미 가져온 파일", outcome.result.alreadyImported)
        assertEquals(0L, outcome.result.visits.new + outcome.result.activities.new + outcome.result.pathPoints.new)
        assertEquals(0L, outcome.result.visits.updated + outcome.result.activities.updated + outcome.result.pathPoints.updated)
        assertEquals(before, phone.db.dumpAll(RECORD_TABLES).mapValues { it.value.size })
    }

    @Test
    fun theLastTimelineImportIgnoresRestoreLines() {
        timeline(source, "segments-basic")
        val timelineRecord = source.db.importRecordDao().all().single()
        restoreOk(backup())

        assertEquals(timelineRecord.id, phone.db.importRecordDao().lastDone()?.id)
        assertEquals(timelineRecord.id, TimelineRepository(phone.db).overviewBlocking().lastImport?.id)

        val second = phone.importAndWait(BytesSource(fixtureBytes("segments-timezones"))) as ImportOutcome.Done
        assertEquals("다음 타임라인 파일은 지난 타임라인 파일의 기간과 견준다", timelineRecord.rangeStartUtcMs, second.result.previousRange?.startUtcMs)
    }

    // ---- 이미 기록이 있는 앱 ----

    @Test
    fun anOlderBackupWithDifferentValuesChangesNotASingleExistingCell() {
        // 옛 백업: 같은 픽스처를 가져온 다른 설치(id 가 다르다)에서 값을 바꾸고, 폰에 없는 기록을 더했다.
        timeline(source, "segments-basic")
        val db = source.db
        db.sql("UPDATE visit SET semanticType = 'OLD', latE7 = latE7 + 5, probability = 0.01, createdAt = 1, updatedAt = 2, deletedAt = 3")
        db.sql("UPDATE activity SET mode = 'OLD', distanceMeters = 1.5, createdAt = 1, updatedAt = 2")
        db.sql("UPDATE place SET latE7 = 1, lngE7 = 2, userLabel = 'old', updatedAt = 3")
        db.sql("UPDATE import_record SET sourceName = 'old'")
        place(source, "extra-place", "SYNTH_only_in_backup")
        visit(source, "extra-visit", t0, placeRef = "extra-place")
        activity(source, "extra-activity", t0 + 2 * hour)
        point(source, t0 + 10)

        timeline(phone, "segments-basic")
        MetaStore(phone.db).ownerId()
        val before = phone.db.dumpAll()

        val result = restoreOk(backup())

        assertEquals(RecordCounts(1, 1, 1), result.added)
        val after = phone.db.dumpAll()
        for (table in listOf("import_record", "visit", "activity", "path_point")) {
            assertEquals("$table: 있던 행은 그대로", before.getValue(table), after.getValue(table).take(before.getValue(table).size))
        }
        // 장소의 있던 행에서 바뀌는 것은 비어 있던 이름(과 그 행을 고친 때)뿐이다(0.3 「되살리기」). 좌표·만든 때는 그대로다.
        fun named(rows: List<Map<String, Any?>>) = rows.map { it + ("userLabel" to "old") - "updatedAt" }
        assertEquals(named(before.getValue("place")), named(after.getValue("place").take(before.getValue("place").size)))
        assertTrue(after.getValue("place").take(before.getValue("place").size).all { it["userLabel"] == "old" })
        assertEquals(before.getValue("place").size.toLong(), result.namesFilled)
        assertEquals(before.getValue("visit").size + 1, after.getValue("visit").size)
        assertEquals(before.getValue("activity").size + 1, after.getValue("activity").size)
        assertEquals(before.getValue("path_point").size + 1, after.getValue("path_point").size)
        assertEquals(before.getValue("place").size + 1, after.getValue("place").size)
        assertEquals(meta(phone, MetaStore.OWNER_ID), before.getValue("meta").first { it["key"] == "ownerId" }["value"])

        // 두 번째는 0건이고 이력 한 줄만 는다.
        val between = phone.db.dumpAll()
        val again = restoreOk(backup(name = "again"))
        assertEquals(RecordCounts.ZERO, again.added)
        assertEquals(result.alreadyThere.total + result.added.total, again.alreadyThere.total)
        val last = phone.db.dumpAll()
        for (table in RECORD_TABLES) assertEquals(table, between.getValue(table), last.getValue(table))
        // meta 는 키-값이라 행 순서에 뜻이 없다(같은 값을 다시 쓰면 뒤로 간다).
        fun meta(dump: Map<String, List<Map<String, Any?>>>) = dump.getValue("meta").associate { it["key"] to it["value"] }
        assertEquals("meta", meta(between), meta(last))
        assertEquals(between.getValue("import_record").size + 1, last.getValue("import_record").size)
    }

    @Test
    fun aTimelineImportedFirstDoesNotGetDuplicatePlacesAndEveryPlaceRefStaysAlive() {
        timeline(source, "segments-basic")
        timeline(phone, "segments-basic")
        // 폰에는 장소만 남고 그 장소의 방문이 없는 상태를 만든다: 백업의 방문이 폰의 장소를 가리켜야 한다.
        phone.db.sql("DELETE FROM visit WHERE rowid % 2 = 0")
        val places = phone.db.dump("place")

        val result = restoreOk(backup())

        assertTrue(result.added.visits > 0)
        assertEquals("장소는 늘지 않고 바뀌지도 않는다", places, phone.db.dump("place"))
        val byId = phone.db.dump("place").associate { it["id"] to it["googlePlaceId"] }
        val sourceById = source.db.dump("place").associate { it["id"] to it["googlePlaceId"] }
        fun key(v: Map<String, Any?>) = listOf(v["startUtcMs"], v["endUtcMs"], v["hierarchyLevel"])
        val expected = source.db.dump("visit").associate { key(it) to sourceById[it["placeRef"]] }
        val actual = phone.db.dump("visit").associate { key(it) to byId[it["placeRef"]] }
        assertEquals(expected, actual)
        assertTrue(phone.db.dump("visit").all { it["placeRef"] == null || it["placeRef"] in byId })
    }

    @Test
    fun deletionsOnThePhoneStayAndDeletionsInTheBackupArriveDeleted() {
        visit(source, "a", t0)
        visit(source, "b", t0 + 2 * hour, deletedAt = 99)
        activity(source, "c", t0 + 4 * hour)
        activity(source, "d", t0 + 6 * hour, deletedAt = 98)
        visit(phone, "a-here", t0, deletedAt = 55)
        activity(phone, "c-here", t0 + 4 * hour, deletedAt = 56)

        restoreOk(backup())

        fun deleted(table: String) = phone.db.dump(table).associate { it["id"] to it["deletedAt"] }
        assertEquals(mapOf<Any?, Any?>("a-here" to 55L, "b" to 99L), deleted("visit"))
        assertEquals(mapOf<Any?, Any?>("c-here" to 56L, "d" to 98L), deleted("activity"))
    }

    // ---- 「이 폰의 기록이 모두 이 파일에 있습니다」 ----

    private fun commonRecords(env: ImportEnv, prefix: String) {
        place(env, "$prefix-p", "SYNTH_common")
        visit(env, "$prefix-v", t0, placeRef = "$prefix-p")
        activity(env, "$prefix-a", t0 + 2 * hour)
        point(env, t0 + 10)
    }

    private fun comparisonAfter(change: () -> Unit): RestoreComparison {
        commonRecords(source, "s")
        commonRecords(phone, "p")
        change()
        return preview(backup()).comparison!!
    }

    @Test
    fun everythingIsInTheFileWhenOnlyIdsAndTimesOfCreationDiffer() {
        val c = comparisonAfter { phone.db.sql("UPDATE visit SET createdAt = 999, updatedAt = 1000, firstImportId = 'x'") }
        assertTrue(c.allPhoneRecordsInFile)
        assertEquals(RestoreComparison(RecordCounts.ZERO, RecordCounts.ZERO, 0), c)
    }

    @Test
    fun oneVisitOnlyOnThePhoneRemovesTheSentence() {
        val c = comparisonAfter { visit(phone, "new", t0 + 24 * hour) }
        assertFalse(c.allPhoneRecordsInFile)
        assertEquals(RecordCounts(1, 0, 0), c.onlyOnPhone)
    }

    @Test
    fun aVisitThatDiffersOnlyInLevelIsAnotherRecord() {
        val c = comparisonAfter { visit(phone, "new", t0, level = 1) }
        assertEquals(RecordCounts(1, 0, 0), c.onlyOnPhone)
    }

    @Test
    fun oneActivityOnlyOnThePhoneRemovesTheSentence() {
        val c = comparisonAfter { activity(phone, "new", t0 + 2 * hour, end = t0 + 3 * hour + 1) }
        assertEquals(RecordCounts(0, 1, 0), c.onlyOnPhone)
        assertFalse(c.allPhoneRecordsInFile)
    }

    @Test
    fun onePathPointOnlyOnThePhoneRemovesTheSentence() {
        val c = comparisonAfter { point(phone, t0 + 10, lat = 375_663_001) }
        assertEquals(RecordCounts(0, 0, 1), c.onlyOnPhone)
        assertFalse(c.allPhoneRecordsInFile)
    }

    @Test
    fun aRecordDeletedOnThePhoneButMissingFromTheFileStillCounts() {
        val c = comparisonAfter { visit(phone, "gone", t0 + 24 * hour, deletedAt = 1) }
        assertEquals(RecordCounts(1, 0, 0), c.onlyOnPhone)
    }

    @Test
    fun aVisibleRecordThatTheFileOnlyHasAsDeletedIsNotInTheFile() {
        val c = comparisonAfter { source.db.sql("UPDATE visit SET deletedAt = 1") ; source.db.sql("UPDATE activity SET deletedAt = 1") }
        assertEquals(RecordCounts(1, 1, 0), c.onlyOnPhone)
        assertFalse(c.allPhoneRecordsInFile)
    }

    @Test
    fun aRecordDeletedOnThePhoneThatTheFileStillShowsCountsAsChanged() {
        // 앱을 지우고 이 파일로 되살리면 지운 방문이 다시 보인다.
        val c = comparisonAfter { phone.db.sql("UPDATE visit SET deletedAt = 1") }
        assertEquals(RecordCounts.ZERO, c.onlyOnPhone)
        assertEquals(1L, c.changedOnPhone)
        assertFalse(c.allPhoneRecordsInFile)
    }

    @Test
    fun deletedOnBothSidesAtDifferentTimesIsTheSame() {
        val c = comparisonAfter {
            for (t in listOf("visit", "activity")) {
                source.db.sql("UPDATE $t SET deletedAt = 1")
                phone.db.sql("UPDATE $t SET deletedAt = 2")
            }
        }
        assertEquals(RestoreComparison(RecordCounts.ZERO, RecordCounts.ZERO, 0), c)
    }

    @Test
    fun aRecordDeletedOnlyInTheFileIsCountedOnceAsOnlyOnThePhone() {
        val c = comparisonAfter { source.db.sql("UPDATE visit SET deletedAt = 1") }
        assertEquals(RecordCounts(1, 0, 0), c.onlyOnPhone)
        assertEquals(0L, c.changedOnPhone)
    }

    @Test
    fun differentValuesUnderTheSameKeyAreCountedSeparately() {
        val c = comparisonAfter {
            phone.db.sql("UPDATE visit SET semanticType = 'HOME'")
            phone.db.sql("UPDATE activity SET distanceMeters = 101.0")
        }
        assertEquals("키는 모두 있다", RecordCounts.ZERO, c.onlyOnPhone)
        assertEquals(2L, c.changedOnPhone)
        assertFalse(c.allPhoneRecordsInFile)
    }

    @Test
    fun aDifferentPlaceForTheSameVisitCountsAsChanged() {
        val c = comparisonAfter { phone.db.sql("UPDATE place SET googlePlaceId = 'SYNTH_moved'") }
        assertEquals(1L, c.changedOnPhone)
    }

    /**
     * 백업을 만든 뒤 폰의 기록이 [change] 로 바뀌면: 문장이 거짓이고 되살려도 「마지막 백업」 날짜가 그대로다.
     * 새 백업을 만들면 둘 다 돌아온다.
     */
    private fun assertTheOldFileIsNoLongerABackup(changedRecords: Long = 1L, missingNames: Long = 0L, change: () -> Unit) {
        commonRecords(source, "s")
        commonRecords(phone, "p")
        change()
        MetaStore(phone.db).put(MetaStore.LAST_BACKUP_AT, "5")
        val runner = runner()

        val old = preview(backup(), runner)
        val c = old.comparison!!
        assertEquals(RecordCounts.ZERO, c.onlyInFile)
        assertEquals(RecordCounts.ZERO, c.onlyOnPhone)
        assertEquals(changedRecords, c.changedOnPhone)
        assertEquals(missingNames, c.namesNotInFile)
        assertFalse(c.allPhoneRecordsInFile)
        val done = restore(old, runner) as RestoreOutcome.Done
        assertFalse(done.result.backupDateRecorded)
        assertEquals("5", meta(phone, MetaStore.LAST_BACKUP_AT))

        val fresh = preview(backup(phone, name = "fresh"), runner)
        assertEquals(0L, fresh.comparison!!.changedOnPhone)
        assertEquals(0L, fresh.comparison!!.namesNotInFile)
        assertTrue(fresh.comparison!!.allPhoneRecordsInFile)
        assertTrue((restore(fresh, runner) as RestoreOutcome.Done).result.backupDateRecorded)
        assertEquals(BACKUP_AT.toString(), meta(phone, MetaStore.LAST_BACKUP_AT))
    }

    @Test
    fun aVisitWithAnotherValueMakesTheFileNoLongerABackup() =
        assertTheOldFileIsNoLongerABackup { phone.db.sql("UPDATE visit SET semanticType = 'HOME'") }

    @Test
    fun anActivityWithAnotherValueMakesTheFileNoLongerABackup() =
        assertTheOldFileIsNoLongerABackup { phone.db.sql("UPDATE activity SET mode = 'CYCLING'") }

    @Test
    fun aVisitThatOnlyPointsAtAnotherPlaceMakesTheFileNoLongerABackup() = assertTheOldFileIsNoLongerABackup {
        place(phone, "p-other", "SYNTH_other")
        phone.db.sql("UPDATE visit SET placeRef = 'p-other'")
    }

    @Test
    fun aVisitWhosePlaceGotANameMakesTheFileNoLongerABackup() =
        assertTheOldFileIsNoLongerABackup(changedRecords = 0, missingNames = 1) { phone.db.sql("UPDATE place SET userLabel = 'synthetic name'") }

    /**
     * 표의 **모든 열**을 하나씩 바꿔 본다. 세지 않는 열은 여기 적힌 것뿐이다: 열이 늘면 「다름」에 들어야 통과한다.
     */
    @Test
    fun everyValueColumnCountsAndOnlyTheListedColumnsDoNot() {
        // 키 열은 바꾸면 다른 기록이 된다. 현지 날짜는 파일에 없고 다시 계산한다.
        val ignored = mapOf(
            "visit" to setOf(
                "id", "startUtcMs", "endUtcMs", "hierarchyLevel", "startLocalDate", "endLocalDate",
                "firstImportId", "lastImportId", "createdAt", "updatedAt",
            ),
            "activity" to setOf("id", "startUtcMs", "endUtcMs", "startLocalDate", "endLocalDate", "firstImportId", "lastImportId", "createdAt", "updatedAt"),
            // 장소의 id 는 방문이 가리키므로 여기서는 바꾸지 않는다. 대표 좌표는 방문의 좌표를 따라가는 값이다.
            "place" to setOf("id", "latE7", "lngE7", "createdAt", "updatedAt"),
        )
        commonRecords(source, "s")
        commonRecords(phone, "p")
        place(phone, "p-other", "SYNTH_other")
        val file = backup()
        val runner = runner()
        fun comparison() = preview(file, runner).comparison!!
        // 방문의 값이 다르면 changedOnPhone, 장소 이름이 파일에 없으면 namesNotInFile 로 센다(이름 하나를 방문 수만큼 세지 않는다).
        fun changed() = comparison().let { it.changedOnPhone to it.namesNotInFile }
        assertEquals(0L to 0L, changed())

        for ((table, skip) in ignored) {
            val where = if (table == "place") " WHERE id = 'p-p'" else ""
            val original = phone.db.rows("SELECT * FROM $table$where").single()
            assertTrue("$table: 없는 열을 적었다", original.keys.containsAll(skip))
            for ((column, value) in original) {
                if (column == "id") continue
                val other: Any = when {
                    column == "placeRef" -> "p-other"
                    column == "googlePlaceId" -> "SYNTH_renamed"
                    // 장소의 isSensitive(0 → 1)와 빈 칸(→ 1)을 함께 다룬다.
                    value == null -> 1
                    value is Long -> value + 1
                    value is Double -> value + 1.0
                    else -> "$value-x"
                }
                phone.db.sql("UPDATE $table SET $column = ?$where", other)
                // 키 열을 바꾸면 다른 기록(「폰에만 있음」)이라 여기서도 0 이다.
                val expected = when {
                    column in skip -> 0L to 0L
                    column == "userLabel" -> 0L to 1L
                    else -> 1L to 0L
                }
                assertEquals("$table.$column", expected, changed())
                phone.db.sql("UPDATE $table SET $column = ?$where", value)
            }
        }
        assertEquals(0L to 0L, changed())
    }

    /**
     * 갓 만든 백업에서는 어떤 값이든 「다름」이 나오지 않는다: 만든 폰에서도, 그 파일을 되살린 새 폰에서도, 새 폰이 다시 만든 파일을 옛 폰에서 열어도.
     */
    @Test
    fun aFreshBackupOfRandomValuesHasNoChangedRecords() {
        for (seed in 0 until 25) {
            for (env in listOf(source, phone)) for (t in TABLES) env.db.sql("DELETE FROM $t")
            randomRecords(source, Random(seed))
            val file = backup(name = "fresh$seed")

            fun assertSame(label: String, f: File, on: ImportEnv) {
                val runner = runner(on, batchSize = 1 + seed % 9)
                val preview = preview(f, runner)
                val c = preview.comparison!!
                assertEquals("seed $seed $label", RestoreComparison(RecordCounts.ZERO, RecordCounts.ZERO, 0), c)
                val done = restore(preview, runner) as RestoreOutcome.Done
                assertTrue("seed $seed $label", done.result.backupDateRecorded)
            }
            assertSame("만든 폰", file, source)
            restoreOk(file)
            assertSame("새 폰", file, phone)
            assertSame("새 폰이 다시 만든 파일을 옛 폰에서", backup(phone, name = "again$seed"), source)
        }
    }

    private fun randomRecords(env: ImportEnv, random: Random) {
        fun <T> pick(vararg values: T): T = values[random.nextInt(values.size)]
        fun text() = pick(null, "", "UNKNOWN", "HOME", "우리 집 🏠", "따옴표 \" \\ }", "a\nb\tc", "\u0001", "private")
        fun required() = text() ?: "x"
        fun int() = pick(0, 1, -1, Int.MAX_VALUE, Int.MIN_VALUE, random.nextInt())
        fun real(): Double? = pick(null, 0.0, -0.0, 1.0, 0.1, -2.5, 1e-310, Double.MIN_VALUE, Double.MAX_VALUE, 1234.5678901234567, random.nextDouble())
        fun time() = pick(0L, 1L, -1L, Long.MAX_VALUE, random.nextLong())
        fun maybeTime(): Long? = if (random.nextInt(3) == 0) time() else null
        fun offset() = pick(0, 540, -600, 345, 840, -720)

        val places = List(4) { "place-$it" }
        for ((i, id) in places.withIndex()) {
            env.db.sql(
                "INSERT INTO place (id,googlePlaceId,latE7,lngE7,userLabel,isSensitive,sigunguCode,dongCode,boundaryVersion,createdAt,updatedAt,deletedAt) " +
                    "VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
                id, "SYNTH_${i}_${required()}", int(), int(), text(), random.nextInt(2), text(), text(), text(), time(), time(), maybeTime(),
            )
        }
        repeat(12) { i ->
            val start = t0 + i * 2 * hour
            val startOffset = offset()
            val endOffset = offset()
            env.db.sql(
                "INSERT INTO visit (id,startUtcMs,endUtcMs,hierarchyLevel,startOffsetMin,endOffsetMin,startLocalDate,endLocalDate,placeRef,latE7,lngE7," +
                    "semanticType,probability,candidateProbability,visibility,locationPrecision,sigunguCode,dongCode,boundaryVersion," +
                    "firstImportId,lastImportId,createdAt,updatedAt,deletedAt) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                "v$i", start, start + hour, pick(-1, 0, 1), startOffset, endOffset, date(start, startOffset), date(start + hour, endOffset),
                pick(null, *places.toTypedArray()), int(), int(), text(), real(), real(), required(), required(), text(), text(), text(),
                "i", "j", time(), time(), maybeTime(),
            )
            env.db.sql(
                "INSERT INTO activity (id,startUtcMs,endUtcMs,startOffsetMin,endOffsetMin,startLocalDate,endLocalDate,startLatE7,startLngE7,endLatE7,endLngE7," +
                    "distanceMeters,mode,modeProbability,probability,parkingLatE7,parkingLngE7,parkingUtcMs,visibility,locationPrecision," +
                    "firstImportId,lastImportId,createdAt,updatedAt,deletedAt) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                "a$i", start, start + hour, startOffset, endOffset, date(start, startOffset), date(start + hour, endOffset),
                int(), int(), int(), int(), real(), text(), real(), real(), pick(null, int()), pick(null, int()), maybeTime(),
                required(), required(), "i", "j", time(), time(), maybeTime(),
            )
            point(env, start + 10, lat = int(), lng = int(), offset = offset())
        }
    }

    /** 같은 키를 두 번 담은(정상 앱이 못 만드는) 파일이 폰에만 있는 다른 기록을 가리면 안 된다. */
    @Test
    fun duplicateKeysInTheFileDoNotHideARecordThatIsOnlyOnThePhone() {
        visit(phone, "a", t0)
        visit(phone, "b", t0 + 2 * hour)
        activity(phone, "c", t0)
        activity(phone, "d", t0 + 2 * hour)
        point(phone, t0 + 1)
        point(phone, t0 + 2)
        val file = File(dir, "twice.handprint")
        file.outputStream().use { out ->
            BackupWriter().write(out, BackupHeader(BACKUP_AT, "0", "o")) {
                visits(listOf(backupVisitOf("x", t0), backupVisitOf("y", t0)))
                activities(listOf(backupActivityOf("x", t0), backupActivityOf("y", t0)))
                pathPoints(listOf(backupPointOf(t0 + 1), backupPointOf(t0 + 1)))
            }
        }

        val runner = runner()
        val preview = preview(file, runner)
        assertEquals(RecordCounts(1, 1, 1), preview.comparison!!.onlyOnPhone)
        assertFalse(preview.comparison!!.allPhoneRecordsInFile)
        val done = restore(preview, runner) as RestoreOutcome.Done
        assertFalse(done.result.backupDateRecorded)
        assertNull(meta(phone, MetaStore.LAST_BACKUP_AT))
    }

    /** 파일 안에서 겹친 키가 폰에 없던 것이면, 방금 넣은 행을 「원래 있던 행」으로 세지 않는다. */
    @Test
    fun aDuplicateOfARowAddedByThisRestoreDoesNotHideAPhoneRecord() {
        visit(phone, "mine", t0)
        val file = File(dir, "twice.handprint")
        file.outputStream().use { out ->
            BackupWriter().write(out, BackupHeader(BACKUP_AT, "0", "o")) {
                visits(listOf(backupVisitOf("x", t0 + 5 * hour), backupVisitOf("y", t0 + 5 * hour)))
            }
        }
        val result = restoreOk(file)
        assertEquals(RecordCounts(1, 0, 0), result.added)
        assertFalse(result.backupDateRecorded)
    }

    /** 경로 점도 같다: 방금 넣은 점을 다시 만나도 「원래 있던 점이 파일에 있었다」로 세지 않는다. */
    @Test
    fun aDuplicatePathPointAddedByThisRestoreDoesNotHideAPhoneOnlyPoint() {
        point(phone, t0 + 1)
        val file = File(dir, "twice.handprint")
        file.outputStream().use { out ->
            BackupWriter().write(out, BackupHeader(BACKUP_AT, "0", "o")) {
                pathPoints(listOf(backupPointOf(t0 + 5 * hour), backupPointOf(t0 + 5 * hour)))
            }
        }
        val result = restoreOk(file)
        assertEquals(RecordCounts(0, 0, 1), result.added)
        assertFalse("폰에만 있는 점이 남아 있다", result.backupDateRecorded)
        assertNull(meta(phone, MetaStore.LAST_BACKUP_AT))
    }

    /** 방금 이 되살리기가 넣은 행은 「바뀐 기록」으로 견주지 않는다(파일 안 키 겹침의 두 값이 달라도). */
    @Test
    fun aDifferingDuplicateOfARowAddedByThisRestoreIsNotAChangedRecord() {
        visit(phone, "mine", t0)
        visit(source, "mine-too", t0)
        val mine = backupVisitOf("mine-too", t0).copy(latE7 = 375_663_000, lngE7 = 1_269_779_000, probability = 0.5)
        val file = File(dir, "twice.handprint")
        file.outputStream().use { out ->
            BackupWriter().write(out, BackupHeader(BACKUP_AT, "0", "o")) {
                visits(listOf(mine, backupVisitOf("x", t0 + 5 * hour), backupVisitOf("y", t0 + 5 * hour).copy(semanticType = "HOME")))
            }
        }
        val result = restoreOk(file)
        assertEquals(RecordCounts(1, 0, 0), result.added)
        assertTrue(result.backupDateRecorded)
    }

    private fun backupVisitOf(id: String, start: Long, placeRef: String? = null) = BackupVisit(
        id, start, start + hour, 0, 540, 540, placeRef, 1, 2, "UNKNOWN", null, null, "private", "exact", null, null, null, "i", "i", 1, 2, null,
    )

    private fun backupActivityOf(id: String, start: Long) = BackupActivity(
        id, start, start + hour, 540, 540, 1, 2, 3, 4, null, null, null, null, null, null, null, "private", "exact", "i", "i", 1, 2, null,
    )

    private fun backupPointOf(time: Long) = BackupPathPoint(time, 375_663_000, 1_269_779_000, 540, null)

    /**
     * 임의의 부분집합 둘(폰, 파일)로 여러 번: 폰에만 있는 수·파일에만 있는 수가 집합의 차와 **정확히** 같고,
     * 되살리면 합집합이 되며 있던 행은 그대로다.
     */
    @Test
    fun countsMatchSetDifferenceForRandomOverlaps() {
        val universe = 40
        repeat(60) { seed ->
            val random = Random(seed)
            for (env in listOf(source, phone)) for (t in TABLES) env.db.sql("DELETE FROM $t")
            val density = random.nextInt(4)
            fun pick(): Set<Int> = (0 until universe).filter { random.nextInt(4) <= density }.toSet()
            val inPhone = List(3) { pick() }
            val inFile = List(3) { if (random.nextInt(5) == 0) inPhone[it] else pick() }
            for ((env, sets, prefix) in listOf(Triple(phone, inPhone, "p"), Triple(source, inFile, "s"))) {
                for (i in sets[0].shuffled(random)) visit(env, "$prefix$i", t0 + i * 2 * hour)
                for (i in sets[1].shuffled(random)) activity(env, "$prefix$i", t0 + i * 2 * hour)
                for (i in sets[2].shuffled(random)) point(env, t0 + i * 60_000L)
            }
            fun size(f: (Int) -> Set<Int>) = RecordCounts(f(0).size.toLong(), f(1).size.toLong(), f(2).size.toLong())
            val onlyPhone = size { inPhone[it] - inFile[it] }
            val onlyFile = size { inFile[it] - inPhone[it] }
            val before = phone.db.dumpAll(RECORD_TABLES)

            val runner = runner(batchSize = 1 + random.nextInt(9))
            val preview = preview(backup(name = "r$seed"), runner)
            val empty = inPhone.all { it.isEmpty() }
            assertEquals("seed $seed", if (empty) null else onlyPhone, preview.comparison?.onlyOnPhone)
            assertEquals("seed $seed", onlyFile, preview.toAdd)
            val done = restore(preview, runner) as RestoreOutcome.Done
            assertEquals("seed $seed", onlyFile, done.result.added)
            assertEquals("seed $seed", onlyPhone.total == 0L, done.result.backupDateRecorded)
            val after = phone.db.dumpAll(RECORD_TABLES)
            for (t in RECORD_TABLES) assertEquals("seed $seed $t", before.getValue(t), after.getValue(t).take(before.getValue(t).size))
            assertEquals("seed $seed", (inPhone[0] + inFile[0]).size, after.getValue("visit").size)
            assertEquals("seed $seed", (inPhone[1] + inFile[1]).size, after.getValue("activity").size)
            assertEquals("seed $seed", (inPhone[2] + inFile[2]).size, after.getValue("path_point").size)
        }
    }

    @Test
    fun theBackupDateIsDecidedByWhatThePhoneHasAtRestoreTime() {
        commonRecords(source, "s")
        commonRecords(phone, "p")
        val runner = runner()
        val preview = preview(backup(), runner)
        assertTrue(preview.comparison!!.allPhoneRecordsInFile)
        visit(phone, "arrived-later", t0 + 48 * hour)

        val done = restore(preview, runner) as RestoreOutcome.Done

        assertFalse(done.result.backupDateRecorded)
        assertNull(meta(phone, MetaStore.LAST_BACKUP_AT))
    }

    @Test
    fun aLaterBackupDateIsKeptAndAFutureFileDateIsCappedAtNow() {
        commonRecords(source, "s")
        MetaStore(phone.db).put(MetaStore.LAST_BACKUP_AT, (BACKUP_AT + 5).toString())
        restoreOk(backup())
        assertEquals((BACKUP_AT + 5).toString(), meta(phone, MetaStore.LAST_BACKUP_AT))

        for (t in TABLES) phone.db.sql("DELETE FROM $t")
        restoreOk(backup(name = "future", createdAt = now + 1_000_000_000))
        assertTrue(meta(phone, MetaStore.LAST_BACKUP_AT)!!.toLong() <= now)
    }

    // ---- ownerId ----

    @Test
    fun anEmptyPhoneTakesTheOwnerOfTheBackupEvenIfItHasOne() {
        commonRecords(source, "s")
        MetaStore(phone.db).ownerId()
        val runner = runner()
        val preview = preview(backup(ownerId = "other-owner"), runner)
        assertFalse(preview.differentOwner)
        restore(preview, runner)
        assertEquals("other-owner", meta(phone, MetaStore.OWNER_ID))
    }

    @Test
    fun aPhoneWithRecordsKeepsItsOwnerAndSaysSo() {
        commonRecords(source, "s")
        commonRecords(phone, "p")
        val mine = MetaStore(phone.db).ownerId()
        val runner = runner()
        val preview = preview(backup(ownerId = "other-owner"), runner)
        assertTrue(preview.differentOwner)
        restore(preview, runner)
        assertEquals(mine, meta(phone, MetaStore.OWNER_ID))
    }

    @Test
    fun aPhoneWithRecordsButNoOwnerTakesTheOwnerOfTheBackup() {
        commonRecords(source, "s")
        commonRecords(phone, "p")
        val runner = runner()
        val preview = preview(backup(ownerId = "other-owner"), runner)
        assertFalse(preview.differentOwner)
        restore(preview, runner)
        assertEquals("other-owner", meta(phone, MetaStore.OWNER_ID))
        assertNotNull(meta(phone, MetaStore.DB_CREATED_AT))
    }

    // ---- id 만 겹치는 변조 파일 ----

    private fun assertRejectedAndNothingChanged(file: File) {
        val before = phone.db.dumpAll()
        val runner = runner(batchSize = 1)
        val outcome = restore(preview(file, runner), runner)
        assertEquals(RestoreOutcome.Failed(RestoreError.BROKEN), outcome)
        val after = phone.db.dumpAll()
        for (table in RECORD_TABLES + "meta") assertEquals(table, before.getValue(table), after.getValue(table))
        assertEquals(before.getValue("import_record"), after.getValue("import_record").dropLast(1))
        assertEquals("FAILED", history().single().status)
        assertEquals(emptyList<String>(), workFiles())
    }

    @Test
    fun aVisitWithAKnownIdButAnotherKeyRejectsTheWholeFile() {
        visit(phone, "taken", t0)
        visit(source, "fine", t0 + 10 * hour)
        visit(source, "taken", t0 + 20 * hour)
        assertRejectedAndNothingChanged(backup())
    }

    @Test
    fun anActivityWithAKnownIdButAnotherKeyRejectsTheWholeFile() {
        activity(phone, "taken", t0)
        visit(source, "fine", t0 + 10 * hour)
        activity(source, "taken", t0 + 20 * hour)
        assertRejectedAndNothingChanged(backup())
    }

    @Test
    fun aPlaceWithAKnownIdButAnotherGoogleIdRejectsTheWholeFile() {
        place(phone, "taken", "SYNTH_here")
        place(source, "fine", "SYNTH_fine")
        place(source, "taken", "SYNTH_elsewhere")
        assertRejectedAndNothingChanged(backup())
    }

    @Test
    fun twoVisitsSharingAnIdInsideTheFileRejectIt() {
        val file = File(dir, "same-id.handprint")
        file.outputStream().use { out ->
            BackupWriter().write(out, BackupHeader(BACKUP_AT, "0", "o")) { visits(listOf(backupVisitOf("same", t0), backupVisitOf("same", t0 + 5 * hour))) }
        }
        assertRejectedAndNothingChanged(file)
    }

    // ---- 취소·예외 ----

    private class Boom : RuntimeException("synthetic")

    private fun assertInterruptedRestoreChangesNothing(cancel: Boolean, hooksAt: (action: () -> Unit) -> RestoreHooks) {
        for (t in TABLES) for (env in listOf(source, phone)) env.db.sql("DELETE FROM $t")
        timeline(source, "segments-basic")
        visit(source, "extra", t0)
        // 폰에는 다른 기록이 있고, 날짜 계산이 고칠 점(옛 규칙의 값)도 있다 — 되돌려지는 것까지 본다.
        visit(phone, "mine", t0 + 100 * hour, offset = 60)
        point(phone, t0 + 100 * hour + 1, offset = 540)
        val before = phone.db.dumpAll()
        var job: RestoreJob<RestoreOutcome>? = null
        var fired = 0
        val runner = runner(
            hooks = hooksAt {
                fired++
                if (cancel) job!!.cancel() else throw Boom()
            },
        )
        val preview = preview(backup(), runner)
        val started = CompletableGate()
        // 훅이 job 을 알기 전에 돌지 않게, 시작한 뒤 문을 연다.
        gate = started
        job = runner.restore(preview)
        started.open()
        val outcome = runBlocking { job!!.await() }
        gate = null

        assertTrue("훅이 불려야 시험이 뜻이 있다", fired > 0)
        assertEquals(if (cancel) RestoreOutcome.Cancelled else RestoreOutcome.Failed(RestoreError.OTHER), outcome)
        val after = phone.db.dumpAll()
        for (table in RECORD_TABLES + "meta") assertEquals(table, before.getValue(table), after.getValue(table))
        assertEquals(before.getValue("import_record"), after.getValue("import_record").dropLast(1))
        val row = history().single()
        assertEquals(if (cancel) "CANCELLED" else "FAILED", row.status)
        assertEquals(0L, row.visitsNew + row.activitiesNew + row.pathPointsNew)
        assertEquals(if (cancel) HistoryKind.CANCELLED else HistoryKind.FAILED, historyKindOf(row))
        assertEquals(emptyList<String>(), workFiles())
        assertEquals(RestoreProgress.Phase.FINISHED, job!!.progress.value.phase)
    }

    private class CompletableGate {
        private val latch = java.util.concurrent.CountDownLatch(1)

        fun open() = latch.countDown()

        fun await() = latch.await()
    }

    @Volatile
    private var gate: CompletableGate? = null

    private fun interrupt(cancel: Boolean) {
        // 첫 묶음, 가운데 묶음, 마지막 검사 직전의 묶음
        for (nth in listOf(1, 5, 20)) {
            assertInterruptedRestoreChangesNothing(cancel) { action ->
                var n = 0
                RestoreHooks(afterBatch = { gate?.await(); if (++n == nth) action() })
            }
        }
        assertInterruptedRestoreChangesNothing(cancel) { action -> RestoreHooks(beforePathDates = { gate?.await(); action() }) }
        assertInterruptedRestoreChangesNothing(cancel) { action -> RestoreHooks(beforeCommit = { gate?.await(); action() }) }
    }

    @Test
    fun cancellingAtAnyPointBeforeCommitLeavesTheDatabaseAsItWas() = interrupt(cancel = true)

    @Test
    fun anExceptionAtAnyPointBeforeCommitLeavesTheDatabaseAsItWas() = interrupt(cancel = false)

    @Test
    fun cancellingAfterTheCommitDoesNothing() {
        commonRecords(source, "s")
        val runner = runner()
        val job = runner.restore(preview(backup(), runner))
        val outcome = runBlocking { job.await() }
        job.cancel()
        assertTrue(outcome is RestoreOutcome.Done)
        assertEquals(1L, phone.db.visitDao().count())
    }

    // ---- 확인에서 거르는 파일 ----

    private fun assertCheckFails(expected: CheckOutcome, sourceOf: ImportSource, runner: RestoreRunner = runner()) {
        val before = phone.db.dumpAll()
        assertEquals(expected, runBlocking { runner.check(sourceOf).await() })
        assertEquals(before, phone.db.dumpAll())
        assertEquals("사본이 남지 않는다", emptyList<String>(), workFiles())
    }

    private fun failed(e: RestoreError) = CheckOutcome.Failed(e)

    private fun goodBytes(): ByteArray {
        timeline(source, "segments-basic")
        return backup().readBytes()
    }

    private fun zipOf(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, text) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** 조작한 파일(장소 수백만 건 등)은 힙을 넘길 수 있다. 받는 쪽에서 모자라도 「못 읽는 파일」로 끝나고 아무것도 남지 않는다. */
    @Test
    fun runningOutOfMemoryEndsAsAnUnreadableFileWithNothingChanged() {
        richSource()
        visit(phone, "mine", t0 + 200 * hour)
        val file = backup()
        val before = phone.db.dumpAll()

        // 확인(비교) 중
        val checking = runner(hooks = RestoreHooks(inSink = { throw OutOfMemoryError("synthetic") }))
        assertEquals(CheckOutcome.Failed(RestoreError.BROKEN), check(file, checking))
        assertEquals(before, phone.db.dumpAll())
        assertEquals(emptyList<String>(), workFiles())

        // 되살리기 중: 가져오기·장소·방문의 묶음을 넣은 뒤
        var armed = false
        var calls = 0
        val runner = runner(batchSize = 1, hooks = RestoreHooks(inSink = { if (armed && ++calls == 8) throw OutOfMemoryError("synthetic") }))
        val preview = preview(file, runner)
        armed = true
        assertEquals(RestoreOutcome.Failed(RestoreError.BROKEN), restore(preview, runner))
        val after = phone.db.dumpAll()
        for (table in RECORD_TABLES + "meta") assertEquals(table, before.getValue(table), after.getValue(table))
        assertEquals("FAILED", history().single().status)
        assertEquals(emptyList<String>(), workFiles())

        // 다음 일은 정상이다(러너가 「도는 중」에 남지 않는다).
        armed = false
        assertTrue(restore(preview(file, runner), runner) is RestoreOutcome.Done)
    }

    /** 읽는 쪽은 기록당 4MiB 까지 받지만, 2MB 를 넘는 행은 넣고 나서 앱이 읽다 죽는다. 상한까지는 받고 넘으면 거절한다. */
    @Test
    fun rowsTooLargeForTheAppToReadBackAreRejected() {
        fun fileWith(label: String, mode: String? = null): File {
            val file = File(dir, "long.handprint")
            file.outputStream().use { out ->
                BackupWriter().write(out, BackupHeader(BACKUP_AT, "0", "o")) {
                    places(listOf(BackupPlace("p", "G", 1, 2, label, false, null, null, null, 1, 2, null)))
                    activities(listOf(backupActivityOf("a", t0).copy(mode = mode)))
                }
            }
            return file
        }
        val limit = RestoreWalk.MAX_ROW_TEXT_BYTES.toInt()
        // 장소의 다른 글자 열은 id "p"·googlePlaceId "G" 로 두 바이트다. 한글은 3바이트, 그림 글자(서러게이트 두 개)는 4바이트다.
        val accepted = listOf("a".repeat(limit - 2), "가".repeat((limit - 2) / 3), "\uD83D\uDCCD".repeat((limit - 2) / 4), "a".repeat(600_000))
        for (label in accepted) {
            for (t in TABLES) phone.db.sql("DELETE FROM $t")
            restoreOk(fileWith(label))
            // 넣은 행을 앱의 조회로 다시 읽을 수 있다.
            assertEquals(label, phone.db.placeDao().all().single().userLabel)
        }

        for (t in TABLES) phone.db.sql("DELETE FROM $t")
        val rejected = listOf("a".repeat(limit - 1), "가".repeat((limit - 2) / 3 + 1), "\uD83D\uDCCD".repeat((limit - 2) / 4 + 1))
        for (label in rejected) assertCheckFails(CheckOutcome.Failed(RestoreError.BROKEN), FileImportSource(fileWith(label)))
        assertCheckFails(CheckOutcome.Failed(RestoreError.BROKEN), FileImportSource(fileWith("ok", mode = "M".repeat(limit))))
        assertEquals(0L, phone.db.placeDao().count())
    }

    /** `ZipFile` 은 CRC 를 보지 않는다. 목록의 CRC 와 manifest 가 어긋나면 읽는 쪽이 거절한다. */
    @Test
    fun aManifestThatDoesNotMatchItsChecksumIsRejected() {
        richSource()
        val bytes = backup().readBytes()
        // 가운데 목록(PK 01 02)에서 manifest.json 항목의 CRC(16번째 바이트부터)를 바꾼다.
        val text = String(bytes, Charsets.ISO_8859_1)
        var at = text.indexOf("PK\u0001\u0002")
        while (at >= 0 && !text.startsWith("manifest.json", at + 46)) at = text.indexOf("PK\u0001\u0002", at + 4)
        assertTrue(at >= 0)
        bytes[at + 16] = (bytes[at + 16].toInt() xor 0x01).toByte()

        assertCheckFails(CheckOutcome.Failed(RestoreError.BROKEN), BytesSource(bytes))
    }

    @Test
    fun badFilesEndWithTheirOwnErrorAndTouchNothing() {
        commonRecords(phone, "p")
        val good = goodBytes()
        assertCheckFails(failed(RestoreError.BROKEN), BytesSource(good.copyOf(good.size - 1)))
        assertCheckFails(failed(RestoreError.BROKEN), BytesSource(good.copyOf(good.size / 2)))
        assertCheckFails(failed(RestoreError.BROKEN), BytesSource(good.clone().also { it[60] = (it[60].toInt() xor 0x55).toByte() }))
        assertCheckFails(failed(RestoreError.BROKEN), BytesSource(ByteArray(0)))
        assertCheckFails(failed(RestoreError.BROKEN), BytesSource("PK\u0003\u0004 not a zip".toByteArray()))
        assertCheckFails(failed(RestoreError.NOT_OURS), BytesSource(zipOf("a.txt" to "hello")))
        assertCheckFails(failed(RestoreError.NOT_OURS), BytesSource(zipOf("manifest.json" to "{\"format\":\"else\",\"schemaVersion\":1}")))
        assertCheckFails(
            failed(RestoreError.TOO_NEW),
            BytesSource(zipOf("manifest.json" to "{\"format\":\"com.sgshs.simple.handprint.backup\",\"schemaVersion\":2}")),
        )
    }

    @Test
    fun aHashOrCountMismatchFoundAtTheVeryEndChangesNothingInRestoreEither() {
        timeline(source, "segments-basic")
        val good = backup()
        // 검사를 통과한 뒤에 사본이 망가진 경우: 되살리기가 다시 검사하므로 전부 되돌아간다.
        val runner = runner()
        val preview = preview(good, runner)
        val copy = File(workDir, workFiles().single())
        val manifest = ZipFile(copy).use { it.getInputStream(it.getEntry("manifest.json")).readBytes().toString(Charsets.UTF_8) }
        val records = ZipFile(copy).use { it.getInputStream(it.getEntry("records.json")).readBytes().toString(Charsets.UTF_8) }
        val sha = BackupReader().readManifest(copy).recordsSha256
        copy.writeBytes(zipOf("records.json" to records, "manifest.json" to manifest.replace(sha, sha.reversed())))
        val before = phone.db.dumpAll(RECORD_TABLES + "meta")

        assertEquals(RestoreOutcome.Failed(RestoreError.BROKEN), restore(preview, runner))

        assertEquals(before, phone.db.dumpAll(RECORD_TABLES + "meta"))
        assertEquals(1, phone.db.importRecordDao().count())
    }

    @Test
    fun sizeLimitsAndSpaceAndReadErrors() {
        val good = goodBytes()
        assertCheckFails(failed(RestoreError.TOO_LARGE), BytesSource(good), runner(maxBytes = good.size - 1L))
        assertCheckFails(failed(RestoreError.TOO_LARGE), BytesSource(good, reportSize = false), runner(maxBytes = good.size - 1L))
        assertCheckFails(failed(RestoreError.NO_SPACE), BytesSource(good), runner(freeSpace = { good.size - 1L }))
        assertCheckFails(
            failed(RestoreError.IO),
            object : ImportSource {
                override val displayName: String? get() = throw SecurityException("x")
                override val sizeBytes: Long? get() = throw SecurityException("x")
                override fun open(): InputStream = throw SecurityException("x")
            },
        )
        assertCheckFails(failed(RestoreError.IO), sourceReading(good, onEnd = { throw IOException("x") }))
        // 사본을 쓸 수 없다: 폴더 자리에 파일이 있다.
        workDir.deleteRecursively()
        workDir.writeText("x")
        assertCheckFails(failed(RestoreError.IO), BytesSource(good))
        assertCheckFails(failed(RestoreError.NO_SPACE), BytesSource(good, reportSize = false), runner(freeSpace = { 0 }))
    }

    private fun sourceReading(bytes: ByteArray, onChunk: () -> Unit = {}, onEnd: () -> Unit = {}) = object : ImportSource {
        override val displayName = "s.handprint"
        override val sizeBytes: Long? = null

        override fun open(): InputStream = object : FilterInputStream(ByteArrayInputStream(bytes)) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = super.read(b, off, minOf(len, 512))
                if (n < 0) onEnd() else onChunk()
                return n
            }
        }
    }

    @Test
    fun cancellingDuringTheCopyOrTheCheckTouchesNothing() {
        val good = goodBytes()
        // 복사 중(첫 조각 뒤)
        var job: RestoreJob<CheckOutcome>? = null
        val opened = CompletableGate()
        val runner = runner()
        job = runner.check(
            sourceReading(good, onEnd = {
                opened.await()
                job!!.cancel()
            }),
        )
        opened.open()
        assertEquals(CheckOutcome.Cancelled, runBlocking { job.await() })
        assertEquals(emptyList<String>(), workFiles())
        assertEquals(emptyMap<String, Any>(), phone.db.dumpAll().filterValues { it.isNotEmpty() })
        // 취소한 뒤에도 다시 쓸 수 있다.
        assertTrue(check(backup(), runner) is CheckOutcome.Ready)

        // 복사 중(첫 조각): 끝까지 읽지 않고 멈춘다.
        var chunks = 0
        var second: RestoreJob<CheckOutcome>? = null
        val secondOpened = CompletableGate()
        second = runner.check(
            sourceReading(good, onChunk = {
                secondOpened.await()
                chunks++
                second!!.cancel()
            }),
        )
        secondOpened.open()
        assertEquals(CheckOutcome.Cancelled, runBlocking { second.await() })
        assertEquals(1, chunks)
        assertEquals(emptyList<String>(), workFiles())
    }

    // ---- 공간·미리 보기의 수명 ----

    @Test
    fun restoreNeedsThreeTimesTheRecordBytesFree() {
        timeline(source, "segments-basic")
        val file = backup()
        val bytes = BackupReader().readManifest(file).recordsBytes
        var free = Long.MAX_VALUE
        val runner = runner(freeSpace = { free })

        val first = preview(file, runner)
        free = bytes * 3 - 1
        assertEquals(RestoreOutcome.Failed(RestoreError.NO_SPACE), restore(first, runner))
        assertEquals("시작하지 않았으니 이력도 없다", 0L, phone.db.importRecordDao().count())
        assertEquals(emptyList<String>(), workFiles())

        free = Long.MAX_VALUE
        val second = preview(file, runner)
        free = bytes * 3
        assertTrue(restore(second, runner) is RestoreOutcome.Done)
    }

    @Test
    fun aPreviewIsUsedOnceAndDiscardRemovesTheCopyWithoutHistory() {
        commonRecords(source, "s")
        val file = backup()
        val runner = runner()

        val discarded = preview(file, runner)
        assertEquals(1, workFiles().size)
        runBlocking { runner.discard(discarded).join() }
        assertEquals(emptyList<String>(), workFiles())
        assertEquals(RestoreOutcome.Failed(RestoreError.IO), restore(discarded, runner))
        assertEquals(emptyMap<String, Any>(), phone.db.dumpAll().filterValues { it.isNotEmpty() })

        val used = preview(file, runner)
        assertTrue(restore(used, runner) is RestoreOutcome.Done)
        assertEquals(RestoreOutcome.Failed(RestoreError.IO), restore(used, runner))
        assertEquals(1, history().size)
    }

    @Test
    fun aNewCheckReplacesTheOlderPreviewAndOnlyLeftoversArePurged() {
        commonRecords(source, "s")
        val file = backup()
        val runner = runner()
        val older = preview(file, runner)
        val newer = preview(file, runner)
        assertEquals("사본은 하나만", 1, workFiles().size)
        assertEquals(RestoreOutcome.Failed(RestoreError.IO), restore(older, runner))

        File(workDir, "restore-left-by-a-dead-process.tmp").writeText("x")
        File(workDir, "belongs-to-someone-else").writeText("x")
        runner.purgeLeftovers()
        assertEquals("쥐고 있는 사본과 남의 파일은 두고 남은 것만", 2, workFiles().size)
        assertTrue("belongs-to-someone-else" in workFiles())
        assertTrue(restore(newer, runner) is RestoreOutcome.Done)
        assertEquals(listOf("belongs-to-someone-else"), workFiles())
    }

    @Test
    fun onlyOneJobRunsAtATime() {
        val good = goodBytes()
        val gate = CompletableGate()
        val runner = runner()
        val job = runner.check(sourceReading(good, onEnd = { gate.await() }))
        try {
            runner.check(FileImportSource(backup()))
            fail("도는 중에는 받지 않는다")
        } catch (_: IllegalStateException) {
        }
        gate.open()
        assertTrue(runBlocking { job.await() } is CheckOutcome.Ready)
    }

    @Test
    fun progressGoesThroughThePhasesAndNothingPrintsValues() {
        commonRecords(source, "s")
        val runner = runner()
        val job = runner.check(FileImportSource(backup()))
        val outcome = runBlocking { job.await() } as CheckOutcome.Ready
        assertEquals(1f, job.progress.value.fraction)
        assertEquals("RestorePreview(<redacted>)", outcome.preview.toString())
        assertFalse(outcome.toString().contains("backup.handprint"))
        val seen = ArrayList<RestoreProgress.Phase>()
        var restoring: RestoreJob<RestoreOutcome>? = null
        val gate = CompletableGate()
        val watched = runner(
            hooks = RestoreHooks(
                afterBatch = { gate.await(); seen.add(restoring!!.progress.value.phase) },
                beforePathDates = { seen.add(restoring!!.progress.value.phase) },
            ),
        )
        restoring = watched.restore(preview(backup(name = "p"), watched))
        gate.open()
        runBlocking { restoring.await() }
        assertEquals(listOf(RestoreProgress.Phase.RESTORING, RestoreProgress.Phase.FINISHING), seen.distinct())
    }

    // ---- 실패·취소 뒤의 WAL ----

    /**
     * 파일 DB(WAL)에 넣다가 [hooks] 의 자리에서 빠져나간다. 되돌린 뒤 WAL 파일이 비어 있어야 한다. 메모리 DB 에는 WAL 이 없어 따로 만든다.
     * 빠져나가기 전에 WAL 이 정말 자랐는지 함께 본다(자라지 않았으면 시험이 뜻이 없다).
     */
    private fun assertWalIsEmptyAfter(expected: RestoreOutcome, hooks: (job: () -> RestoreJob<RestoreOutcome>, grown: () -> Unit) -> RestoreHooks) {
        source.db.runInTransaction { repeat(60_000) { point(source, t0 + it * 1_000L) } }
        val file = backup()
        val name = "wal-" + UUID.randomUUID() + ".db"
        val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            // 끝난 뒤의 확인을 시험 스레드(메인)에서 읽는다.
            .allowMainThreadQueries()
            .build()
        try {
            val wal = File(context.getDatabasePath(name).path + "-wal")
            fun walRunner(h: RestoreHooks) =
                RestoreRunner(db, workDir, phone.scope, {}, { now++ }, UuidV7.shared, { Long.MAX_VALUE }, 2L shl 30, BackupReader.DEFAULT_BATCH_SIZE, h)
            val preview = preview(file, walRunner(RestoreHooks()))
            var walBeforeLeaving = 0L
            val job = CompletableDeferred<RestoreJob<RestoreOutcome>>()
            var walAtRecord = -1L
            val leaving = hooks({ runBlocking { job.await() } }, { walBeforeLeaving = maxOf(walBeforeLeaving, wal.length()) })
            val runner = walRunner(
                RestoreHooks(afterBatch = leaving.afterBatch, beforeCommit = leaving.beforeCommit, beforeFailureRecord = { walAtRecord = wal.length() }),
            )
            val started = runner.restore(preview)
            job.complete(started)

            assertEquals(expected, runBlocking { started.await() })
            assertTrue("빠져나가기 전에 WAL 이 자라 있어야 한다: $walBeforeLeaving", walBeforeLeaving > 1_000_000)
            assertEquals("이력을 쓰기 전에 비운다", 0L, walAtRecord)
            assertEquals("끝난 뒤", 0L, wal.length())
            assertEquals(0L, db.pathPointDao().count())
            assertEquals("이력 한 줄은 남는다", 1L, db.importRecordDao().count())
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun theWalIsEmptyAfterACancelThatCameAfterEveryInsert() = assertWalIsEmptyAfter(RestoreOutcome.Cancelled) { job, grown ->
        RestoreHooks(beforeCommit = { grown(); job().cancel() })
    }

    @Test
    fun theWalIsEmptyAfterRunningOutOfSpaceWhileInserting() {
        var batches = 0
        // 묶음 500개짜리 80번 = 점 4만 개를 넣은 뒤.
        assertWalIsEmptyAfter(RestoreOutcome.Failed(RestoreError.NO_SPACE)) { _, grown ->
            RestoreHooks(afterBatch = { if (++batches == 80) { grown(); throw SQLiteFullException() } })
        }
    }

    // ---- 날짜 ----

    @Test
    fun dayDatesAreRecalculatedFromTheSegmentsAfterRestore() {
        // 파일의 점은 옛 값(오프셋 +9 시간)이고, 그 시각의 방문은 -10 시간이다.
        visit(source, "v", t0, offset = -600)
        point(source, t0 + 10, offset = 540)
        restoreOk(backup())
        val row = phone.db.dump("path_point").single()
        assertEquals(-600L, row["offsetMin"])
        assertEquals(date(t0 + 10, -600).toLong(), row["localDate"])
        assertEquals(date(t0, -600).toLong(), phone.db.dump("visit").single()["startLocalDate"])
    }
}
