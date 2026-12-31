package com.sgshs.simple.handprint.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.backup.BackupHeader
import com.sgshs.simple.handprint.core.backup.BackupPlace
import com.sgshs.simple.handprint.core.backup.BackupWriter
import com.sgshs.simple.handprint.core.id.UuidV7
import com.sgshs.simple.handprint.core.summary.SummaryPeriod
import com.sgshs.simple.handprint.data.MetaStore
import com.sgshs.simple.handprint.data.RenameResult
import com.sgshs.simple.handprint.data.SummaryRepository
import com.sgshs.simple.handprint.data.TimelineRepository
import com.sgshs.simple.handprint.data.VisitItem
import com.sgshs.simple.handprint.data.renamePlace
import com.sgshs.simple.handprint.importer.BytesSource
import com.sgshs.simple.handprint.importer.FileImportSource
import com.sgshs.simple.handprint.importer.ImportEnv
import com.sgshs.simple.handprint.importer.ImportOutcome
import com.sgshs.simple.handprint.importer.fixtureBytes
import com.sgshs.simple.handprint.map.MapMessages
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * 장소에 이름 붙이기(docs/tech/0.3-plan.md 「장소에 이름 붙이기」, T4): 저장·다시 가져오기·백업·되살리기를 지나도 남는가.
 * 값은 전부 합성이다. 「다른 폰」은 메모리 DB 두 개다: [old] 에서 이름을 붙여 백업하고 [phone] 에 되살린다.
 */
@RunWith(AndroidJUnit4::class)
class PlaceNamingTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var old: ImportEnv
    private lateinit var phone: ImportEnv
    private lateinit var dir: File
    private var now = 1_780_000_000_000L

    @Before
    fun setUp() {
        old = ImportEnv(context)
        phone = ImportEnv(context)
        dir = File(context.cacheDir, "naming-test-" + UUID.randomUUID()).also { it.mkdirs() }
    }

    @After
    fun tearDown() {
        old.close()
        phone.close()
        dir.deleteRecursively()
    }

    // ---- 도구 ----

    private fun timeline(env: ImportEnv, fixture: String = "segments-basic") {
        assertTrue(env.importAndWait(BytesSource(fixtureBytes(fixture))) is ImportOutcome.Done)
    }

    /** 방문이 가리키는 장소들의 (googlePlaceId → id). */
    private fun places(env: ImportEnv) = env.db.placeDao().all().associate { it.googlePlaceId to it.id }

    private fun somePlace(env: ImportEnv) = places(env).keys.sorted().first()

    private fun name(env: ImportEnv, googleId: String): String? = env.db.placeDao().byGoogleId(googleId)!!.userLabel

    private fun rename(env: ImportEnv, googleId: String, name: String) = env.db.renamePlace(places(env).getValue(googleId), name, now++)

    private fun lacks(env: ImportEnv) = env.db.metaDao().get(MetaStore.BACKUP_LACKS_RECORDS)

    private fun backup(env: ImportEnv, name: String = "b"): File =
        File(dir, "$name-${UUID.randomUUID()}.handprint").also { writeBackup(env.db, it, createdAt = BACKUP_AT) }

    private fun runner(env: ImportEnv) =
        RestoreRunner(env.db, File(dir, "work"), env.scope, {}, { now++ }, UuidV7.shared, { Long.MAX_VALUE }, 2L shl 30, 7, RestoreHooks())

    private fun preview(file: File, env: ImportEnv = phone, runner: RestoreRunner = runner(env)): RestorePreview =
        runBlocking { (runner.check(FileImportSource(file)).await() as CheckOutcome.Ready).preview }

    private fun restore(file: File, env: ImportEnv = phone): RestoreResult {
        val runner = runner(env)
        return runBlocking { (runner.restore(preview(file, env, runner)).await() as RestoreOutcome.Done).result }
    }

    // ---- 저장 ----

    @Test
    fun aNameIsStoredByTheRuleAndMarksTheBackupAsLackingInTheSameStep() {
        timeline(old)
        val place = somePlace(old)
        MetaStore(old.db).noteBackupHoldsAll(5)

        assertEquals(RenameResult.SAVED, rename(old, place, "  엄마\n집\u202E "))
        assertEquals("엄마집", name(old, place))
        assertEquals("1", lacks(old))
        assertTrue(old.db.readLastBackup() is LastBackup.NewRecordsSince)

        // 같은 이름(규칙을 거치면 같은 것)을 다시 저장하면 아무것도 쓰지 않는다.
        MetaStore(old.db).noteBackupHoldsAll(6)
        val before = old.db.dumpAll()
        assertEquals(RenameResult.UNCHANGED, rename(old, place, "엄마집  "))
        assertEquals(before, old.db.dumpAll())

        assertEquals(RenameResult.SAVED, rename(old, place, "할머니 댁"))
        assertEquals("1", lacks(old))

        // 비우면 지운다. 지우는 것도 바뀐 것이다.
        MetaStore(old.db).noteBackupHoldsAll(7)
        assertEquals(RenameResult.SAVED, rename(old, place, " \u200B "))
        assertNull(name(old, place))
        assertEquals("1", lacks(old))

        MetaStore(old.db).noteBackupHoldsAll(8)
        assertEquals(RenameResult.UNCHANGED, rename(old, place, ""))
        assertEquals("0", lacks(old))
        assertEquals(RenameResult.NOT_FOUND, old.db.renamePlace("no-such-place", "x", now))
        assertEquals("0", lacks(old))
    }

    @Test
    fun longEmojiAndMarkupNamesAreStoredWholeAndShownWhereThePlaceAppears() {
        timeline(old)
        val summaries = SummaryRepository(old.db)
        val top = runBlocking { summaries.summary(SummaryPeriod.All) }.topPlaces.first()
        val googleId = places(old).entries.first { it.value == top.placeKey }.key
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        for (input in listOf("<script>alert(\"x\")</script>", "'\"` \\ %s \${a}", family.repeat(45), "가".repeat(200))) {
            assertEquals(RenameResult.SAVED, rename(old, googleId, input))
            val stored = name(old, googleId)!!
            assertEquals(com.sgshs.simple.handprint.core.place.PlaceName.normalize(input), stored)
            assertEquals(stored, runBlocking { summaries.summary(SummaryPeriod.All) }.topPlaces.first().userLabel)
            assertEquals(stored, runBlocking { summaries.place(top.placeKey) }!!.userLabel)
            val repo = TimelineRepository(old.db)
            val day = repo.dayBlocking(20250303)
            val named = day.items.filterIsInstance<VisitItem>().filter { it.placeKey == top.placeKey }
            if (named.isNotEmpty()) assertTrue(named.all { it.userLabel == stored })
            // 지도로 가는 글에는 이름이 없다.
            val message = MapMessages.day(repo.mapDayBlocking(20250303), instant = true)
            assertFalse(message.contains(stored.take(3)))
        }
    }

    @Test
    fun theDayListCarriesTheAppsOwnPlaceNumberAndTheName() {
        timeline(old)
        val repo = TimelineRepository(old.db)
        val visits = repo.dayBlocking(20250303).items.filterIsInstance<VisitItem>()
        assertTrue(visits.isNotEmpty())
        val key = visits.first().placeKey!!
        assertTrue(key in places(old).values)
        assertNull(visits.first().userLabel)
        old.db.renamePlace(key, "우리 집", now++)
        assertEquals("우리 집", repo.dayBlocking(20250303).items.filterIsInstance<VisitItem>().first().userLabel)
    }

    // ---- 다시 가져오기 ----

    @Test
    fun importingAgainKeepsTheNames() {
        timeline(old)
        val named = places(old).keys.sorted()
        for ((i, id) in named.withIndex()) rename(old, id, "이름 $i")
        val before = named.associateWith { name(old, it) }

        timeline(old)
        timeline(old, "segments-timezones")
        // 값이 바뀐 파일(같은 키, 다른 좌표): 장소의 좌표는 바뀌어도 이름은 그대로다.
        val changed = String(fixtureBytes("segments-basic")).replace("37.56", "37.57").toByteArray()
        assertTrue(old.importAndWait(BytesSource(changed)) is ImportOutcome.Done)

        assertEquals(before, named.associateWith { name(old, it) })
    }

    // ---- 되살리기: 네 경우 ----

    @Test
    fun aNewPhoneThatImportedTheTimelineFirstGetsTheNamesBack() {
        timeline(old)
        val place = somePlace(old)
        rename(old, place, "엄마 집")
        val file = backup(old)

        timeline(phone)
        assertNull(name(phone, place))
        val preview = preview(file)
        assertEquals(1L, preview.namesToFill)
        assertEquals(0L, preview.toAdd.total)
        assertTrue(preview.canRestore)
        assertEquals(0L, preview.comparison!!.changedOnPhone)
        assertEquals(0L, preview.comparison!!.namesNotInFile)

        val result = restore(file)

        assertEquals(1L, result.namesFilled)
        assertEquals(RecordCounts.ZERO, result.added)
        assertEquals("엄마 집", name(phone, place))
        // 채우고 나면 폰의 것이 모두 그 파일에 있다: 그 파일이 마지막 백업이다.
        assertTrue(result.backupDateRecorded)
        assertEquals("0", lacks(phone))
    }

    @Test
    fun anEmptyPhoneGetsTheNamesWithTheRecords() {
        timeline(old)
        val place = somePlace(old)
        rename(old, place, "엄마 집")
        val result = restore(backup(old))
        assertEquals("엄마 집", name(phone, place))
        // 새로 들어온 장소의 이름은 「채움」으로 세지 않는다.
        assertEquals(0L, result.namesFilled)
        assertTrue(result.added.total > 0)
    }

    @Test
    fun theSameNameOnBothSidesIsNotCountedAndTheFileHoldsEverything() {
        timeline(old)
        val place = somePlace(old)
        rename(old, place, "엄마 집")
        timeline(phone)
        rename(phone, place, "엄마 집")
        val preview = preview(backup(old))
        assertEquals(0L, preview.namesToFill)
        assertEquals(0L, preview.comparison!!.namesNotInFile)
        assertTrue(preview.comparison!!.allPhoneRecordsInFile)
        assertFalse(preview.canRestore)
    }

    @Test
    fun aDifferentNameOnThePhoneStaysAndTheFileIsNotCalledComplete() {
        timeline(old)
        val place = somePlace(old)
        rename(old, place, "옛 이름")
        val file = backup(old)
        timeline(phone)
        rename(phone, place, "새 이름")
        MetaStore(phone.db).noteBackupHoldsAll(5)

        val preview = preview(file)
        assertEquals(0L, preview.namesToFill)
        assertEquals(1L, preview.comparison!!.namesNotInFile)
        // 이름 하나를 그 장소의 방문 수만큼 세지 않는다.
        assertEquals(0L, preview.comparison!!.changedOnPhone)
        assertFalse(preview.comparison!!.allPhoneRecordsInFile)

        // 더할 것을 만들어 되살려도 폰의 이름이 남고 「마지막 백업」은 이 파일이 되지 않는다.
        timeline(old, "segments-timezones")
        val result = restore(backup(old))
        assertEquals("새 이름", name(phone, place))
        assertFalse(result.backupDateRecorded)
        assertEquals("1", lacks(phone))
    }

    @Test
    fun aNameOnlyThePhoneHasIsMissingFromTheFileWhetherOrNotAVisitStillPointsAtThePlace() {
        timeline(old)
        val file = backup(old)
        timeline(phone)
        val place = somePlace(phone)
        rename(phone, place, "우리 집")
        assertEquals(1L, preview(file).comparison!!.namesNotInFile)
        // 다시 가져오기로 방문이 다른 장소를 가리키게 되면 이름 붙인 장소만 남는다. 그래도 잃으면 안 된다.
        phone.db.sql("INSERT INTO place (id,googlePlaceId,latE7,lngE7,userLabel,isSensitive,createdAt,updatedAt) VALUES ('orphan','SYNTH_orphan',1,2,'옛 회사',0,1,1)")
        val preview = preview(file)
        assertEquals(2L, preview.comparison!!.namesNotInFile)
        assertFalse(preview.comparison!!.allPhoneRecordsInFile)
    }

    @Test
    fun namesFilledFromAFileThatLacksSomethingElseLeaveTheBackupBehind() {
        timeline(old)
        val (first, second) = places(old).keys.sorted()
        rename(old, first, "옛 이름")
        val file = backup(old)
        timeline(phone)
        rename(phone, second, "파일에 없는 이름")
        MetaStore(phone.db).noteBackupHoldsAll(5)

        val result = restore(file)

        assertEquals(1L, result.namesFilled)
        assertFalse(result.backupDateRecorded)
        // 채운 이름은 「마지막 백업」 파일에 없었을 수 있다: 「최신」이라 하지 않는다.
        assertEquals("1", lacks(phone))
    }

    @Test
    fun aPlaceThePhoneDoesNotHaveComesWithItsName() {
        timeline(old)
        timeline(old, "segments-timezones")
        for ((i, id) in places(old).keys.sorted().withIndex()) rename(old, id, "이름 $i")
        timeline(phone)
        val mine = places(phone).keys
        val onlyInFile = places(old).keys - mine
        assertTrue(onlyInFile.isNotEmpty())

        val result = restore(backup(old))

        assertEquals(mine.size.toLong(), result.namesFilled)
        for (id in places(old).keys) assertEquals(name(old, id), name(phone, id))
    }

    /** 손으로 만든 파일: 폰에 없는 같은 장소가 두 번 있다. 둘째 줄에서는 이미 폰에 있지만 이번에 넣은 것이라 「채움」이 아니다. */
    @Test
    fun aNewPlaceListedTwiceInTheFileIsNotCountedAsFilled() {
        val file = File(dir, "twice.handprint")
        file.outputStream().use { out ->
            BackupWriter().write(out, BackupHeader(BACKUP_AT, "0", "o")) {
                places(listOf("p1", "p2").map { BackupPlace(it, "SYNTH_twice", 1, 2, "엄마 집", false, null, null, null, 1, 2, null) })
            }
        }
        assertEquals(0L, preview(file).namesToFill)
        assertEquals(0L, restore(file).namesFilled)
        assertEquals("엄마 집", name(phone, "SYNTH_twice"))
    }

    @Test
    fun restoringTwiceGivesTheSameResultAsOnce() {
        timeline(old)
        rename(old, somePlace(old), "엄마 집")
        val file = backup(old)
        timeline(phone)
        assertEquals(1L, restore(file).namesFilled)
        val once = phone.db.dumpAll(RECORD_TABLES)

        val again = preview(file)
        assertEquals(0L, again.namesToFill)
        assertFalse(again.canRestore)
        assertEquals(0L, restore(file).namesFilled)
        assertEquals(once, phone.db.dumpAll(RECORD_TABLES))
    }

    @Test
    fun aDeletedNameComesBackFromTheFileBecauseThePhoneNameIsEmpty() {
        timeline(old)
        val place = somePlace(old)
        rename(old, place, "엄마 집")
        val file = backup(old)
        rename(old, place, "")
        assertEquals(1L, restore(file, old).namesFilled)
        assertEquals("엄마 집", name(old, place))
    }

    @Test
    fun aHostileNameInTheFileIsFilledByTheRule() {
        timeline(old)
        val place = somePlace(old)
        old.db.sql("UPDATE place SET userLabel = ? WHERE googlePlaceId = ?", "  <script>\n\u202E" + "가".repeat(100_000), place)
        timeline(phone)
        assertEquals(1L, restore(backup(old)).namesFilled)
        assertEquals("<script>" + "가".repeat(32), name(phone, place))
    }

    /** 새로 들어오는 장소의 이름은 파일의 글 그대로 저장된다. 그래서 보여 주는 쪽이 규칙을 거친다. */
    @Test
    fun aRawNameThatCameWithANewPlaceIsShownByTheRule() {
        timeline(old)
        val summaries = SummaryRepository(old.db)
        val top = runBlocking { summaries.summary(SummaryPeriod.All) }.topPlaces.first()
        val googleId = places(old).entries.first { it.value == top.placeKey }.key
        val raw = "  <script>\n\u202E" + "가".repeat(100)
        val shown = "<script>" + "가".repeat(32)
        old.db.sql("UPDATE place SET userLabel = ? WHERE googlePlaceId = ?", raw, googleId)

        restore(backup(old))

        assertEquals(raw, name(phone, googleId))
        val restored = SummaryRepository(phone.db)
        val place = places(phone).getValue(googleId)
        assertEquals(shown, runBlocking { restored.summary(SummaryPeriod.All) }.topPlaces.first { it.placeKey == place }.userLabel)
        assertEquals(shown, runBlocking { restored.place(place) }!!.userLabel)
        val timeline = TimelineRepository(phone.db)
        val named = listOf(20250303, 20250304, 20250305).flatMap { timeline.dayBlocking(it).items }.filterIsInstance<VisitItem>().filter { it.placeKey == place }
        assertTrue(named.isNotEmpty())
        assertTrue(named.all { it.userLabel == shown })
    }

    @Test
    fun aFileNameThatIsBlankByTheRuleFillsNothing() {
        timeline(old)
        old.db.sql("UPDATE place SET userLabel = ?", "\u200B\u202E\n")
        timeline(phone)
        val preview = preview(backup(old))
        assertEquals(0L, preview.namesToFill)
        assertFalse(preview.canRestore)
    }

    /** 0.2.3 까지는 이름을 붙이는 화면이 없어 그 앱의 파일에는 `userLabel` 이 모두 `null` 이다. 형식 번호는 그대로다. */
    @Test
    fun aBackupWithoutAnyNameLosesNothingButIsMissingThePhonesNames() {
        timeline(old)
        val file = backup(old)
        timeline(phone)
        val place = somePlace(phone)
        rename(phone, place, "우리 집")
        restore(file)
        assertEquals("우리 집", name(phone, place))
        assertEquals(1, com.sgshs.simple.handprint.core.backup.BackupFormat.SCHEMA_VERSION)
    }
}
