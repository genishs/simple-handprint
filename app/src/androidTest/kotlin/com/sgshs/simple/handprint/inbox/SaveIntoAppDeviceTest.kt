package com.sgshs.simple.handprint.inbox

import android.app.UiAutomation
import android.content.Intent
import android.os.Build
import android.os.Process
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.sgshs.simple.handprint.HandprintApp
import com.sgshs.simple.handprint.MainActivity
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.backup.writeBackup
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.importer.BytesSource
import com.sgshs.simple.handprint.importer.ImportEnv
import com.sgshs.simple.handprint.importer.synthBytes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileInputStream
import java.util.regex.Pattern

/**
 * **저장 위치로 이 앱을 고르는 길의 종단 시험**(0.1-plan.md T9c): 진짜 시스템 저장 화면(DocumentsUI)을 사람처럼 누른다.
 *
 * 쓰는 앱은 시험 APK 의 [WriterActivity](자바, 다른 패키지·다른 프로세스 `:writer` — 구글 지도와 같은 길)다. 이 시험은 그것을 띄워 저장 화면을 열고,
 * 위치 목록에서 이 앱을 골라 저장하고, 이 앱을 열어 확인 화면과 「가져오기」까지 따라간다. 값은 전부 합성이다.
 *
 * - **DocumentsUI 의 화면 구성(자원 이름·메뉴)에 기댄다.** 에뮬레이터 API 36 의 시스템 저장 화면 기준이고, 못 알아보면(`assumeTrue`) 건너뛴다 —
 *   그러면 수동 확인(0.1-plan.md T9c 「수동 확인 절차」)으로 대신한다. 글자는 시스템 언어를 따르므로 **자원 이름과 앱 이름**으로 찾고,
 *   앱 쪽 문구는 앱의 문자열 자원으로 찾는다.
 * - 오래 걸리는 시험([sizeCapStopsARealTwoGibWrite])은 `-e heavy true` 를 줄 때만 돈다.
 */
@RunWith(AndroidJUnit4::class)
class SaveIntoAppDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val dev: UiDevice = UiDevice.getInstance(inst)
    private val app: HandprintApp get() = inst.targetContext.applicationContext as HandprintApp
    private val appName: String get() = inst.targetContext.getString(R.string.app_name)
    private val payload by lazy { synthBytes(SyntheticConfig(days = 3)).first }
    private val docsPkg: Pattern = Pattern.compile("com\\.(google\\.)?android\\.documentsui|com\\.google\\.android\\.documentsui")

    private fun str(id: Int): String = inst.targetContext.getString(id)

    @Before
    fun setUp() {
        dev.wakeUp()
        dev.executeShellCommand("wm dismiss-keyguard")
        app.importEntry.cancel()
        app.importEntry.dismiss()
        app.inbox.deleteAll()
        dev.pressHome()
    }

    @After
    fun tearDown() {
        app.importEntry.cancel()
        app.importEntry.dismiss()
        app.inbox.deleteAll()
        dev.pressHome()
    }

    // ---- 손 대신 하는 일 -------------------------------------------------------------------------------------------

    private fun startWriter(mode: String = WriterActivity.MODE_COMPLETE, name: String = "TL-synthetic.json", bigMib: Int = 0, content: ByteArray? = null) {
        val i = Intent().setClassName(inst.context.packageName, WriterActivity::class.java.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra(WriterActivity.EXTRA_MODE, mode)
            .putExtra(WriterActivity.EXTRA_NAME, name)
            .putExtra(WriterActivity.EXTRA_PAYLOAD, if (bigMib > 0) ByteArray(0) else content ?: payload)
            .putExtra(WriterActivity.EXTRA_BIG_MIB, bigMib)
        inst.context.startActivity(i)
        // 저장 화면이 안 뜨면 시험이 깨진 것이다(쓰는 앱이 죽었거나 이 기기에 저장 화면이 없다). 건너뛰지 않고 실패시킨다.
        assertTrue("시스템 저장 화면(DocumentsUI)이 떠야 한다", dev.wait(Until.hasObject(By.pkg(docsPkg)), 20_000))
    }

    private fun docs(): String = dev.currentPackageName

    /** 저장 단추: 아래 저장 막대(`container_save`) 안의 것. 대화상자의 확인 단추도 같은 `button1` 이라 막대 안에서만 찾는다. */
    private fun saveButton() = dev.wait(Until.findObject(By.pkg(docsPkg).res(docs(), "container_save")), 5_000)?.findObject(By.res("android:id/button1"))

    /** 저장 화면이 이 앱의 위치에 있는가(가운데 제목에 앱 이름이 보인다). */
    private fun inOurLocation(waitMs: Long = 3_000): Boolean = dev.wait(Until.hasObject(By.pkg(docsPkg).text(appName)), waitMs)

    /** 위치 목록(☰)을 열고 이 앱을 고른다. 이미 이 앱의 위치에서 열렸으면 아무것도 하지 않는다. */
    private fun pickOurLocation() {
        if (inOurLocation(2_000)) return
        val nav = dev.findObject(By.pkg(docsPkg).desc(Pattern.compile("(?i).*roots.*"))) ?: dev.findObject(By.pkg(docsPkg).clazz("android.widget.ImageButton"))
        assumeTrue("저장 화면의 위치 목록 단추를 알아보지 못했다", nav != null)
        nav!!.click()
        val list = dev.wait(Until.findObject(By.pkg(docsPkg).res(docs(), "roots_list")), 5_000)
        assumeTrue("위치 목록이 열리지 않았다", list != null)
        val entry = dev.wait(Until.findObject(By.pkg(docsPkg).text(appName)), 5_000)
        assertNotNull("위치 목록에 이 앱($appName)이 보여야 한다", entry)
        entry.click()
        assertTrue("이 앱의 위치로 들어가야 한다", inOurLocation(5_000))
    }

    private fun clickSave() {
        val save = checkNotNull(saveButton()) { "저장 단추가 보여야 한다. 화면의 글자: " + visibleTexts() }
        assertTrue("저장 단추가 눌릴 수 있어야 한다", save.isEnabled)
        save.click()
        var closed = dev.wait(Until.gone(By.pkg(docsPkg)), 4_000)
        if (!closed) {
            // 「새 폴더」 실패 뒤에는 첫 눌림이 먹히지 않는 일이 있다(에뮬레이터 확인: 시스템 저장 화면이 안내를 거두며 첫 탭을 삼킨다). 한 번 더 누른다.
            checkNotNull(saveButton()).click()
            closed = dev.wait(Until.gone(By.pkg(docsPkg)), 15_000)
        }
        assertTrue("저장 화면이 닫혀야 한다. 화면의 글자: " + visibleTexts() + " / 창: " + shell("dumpsys window windows").first.lines().filter { it.contains("documentsui") }.take(6), closed)
    }

    private fun visibleTexts(): String = try {
        val out = java.io.ByteArrayOutputStream()
        dev.dumpWindowHierarchy(out)
        Regex("""(?:text|content-desc)="([^"]+)"""").findAll(out.toString(Charsets.UTF_8)).map { it.groupValues[1] }.distinct().take(25).joinToString(" | ")
    } catch (_: Exception) {
        "(읽지 못함)"
    }

    private fun inboxItems(): List<String> = app.inbox.dir.listFiles()?.map { it.name }.orEmpty()

    private fun awaitUntil(what: String, ms: Long = 20_000, pred: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            if (pred()) return
            Thread.sleep(100)
        }
        fail("$what 에 이르지 못함. 받은 파일함: ${inboxItems().map { it.substringAfterLast('.') }}")
    }

    /** [ms] 동안 [bad] 가 한 번도 참이 아니어야 한다. */
    private fun neverFor(ms: Long, what: String, bad: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            assertFalse(what, bad())
            Thread.sleep(200)
        }
    }

    private fun <T> onBackground(block: () -> T): T {
        var out: Result<T>? = null
        val t = Thread { out = runCatching(block) }
        t.start()
        t.join()
        return out!!.getOrThrow()
    }

    private fun recordCount(): Long = onBackground { app.database.importRecordDao().count() }

    private fun openApp() {
        inst.targetContext.startActivity(
            Intent(inst.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
    }

    private fun awaitConfirmScreen() {
        assertTrue("앱을 열면 확인 화면이 떠야 한다", dev.wait(Until.hasObject(By.text(str(R.string.confirm_title))), 20_000))
    }

    // ---- 시험 ------------------------------------------------------------------------------------------------------

    @Test
    fun saveThenOpenTheAppStopsAtTheConfirmScreenAndConfirmingImportsAndEmptiesTheInbox() {
        val before = recordCount()
        startWriter(name = "TL-save-7c1e.json")
        pickOurLocation()
        clickSave()
        awaitUntil("받은 파일함에 다 쓰인 파일이 올라옴") { app.inbox.nextReady() != null }
        assertEquals("저장만으로는 가져오지 않는다", before, recordCount())

        openApp()
        awaitConfirmScreen()
        assertTrue("저장 위치로 받은 파일임을 알리는 안내", dev.hasObject(By.text(str(R.string.confirm_from_saved))))
        assertTrue("파일 이름이 보인다", dev.hasObject(By.textContains("TL-save-7c1e.json")))
        assertEquals("확인하기 전에는 가져오지 않는다", before, recordCount())

        dev.findObject(By.text(str(R.string.confirm_go))).click()
        assertTrue("가져오기가 끝난다", dev.wait(Until.hasObject(By.text(str(R.string.result_title_done))), 60_000))
        assertEquals("가져온 기록이 하나 생긴다", before + 1, recordCount())
        awaitUntil("가져온 뒤 받은 파일함이 빔") { inboxItems().isEmpty() }
    }

    /** 합성 기록으로 만든 백업 파일. */
    private fun backupPayload(): ByteArray {
        val env = ImportEnv(inst.targetContext)
        try {
            env.importAndWait(BytesSource(payload))
            val file = File(env.dir, "synthetic.handprint")
            writeBackup(env.db, file)
            return file.readBytes()
        } finally {
            env.close()
        }
    }

    @Test
    fun aBackupFileSavedIntoTheAppOpensThePreviewAndClosingItEmptiesTheInbox() {
        val backup = backupPayload()
        val before = recordCount()
        startWriter(name = "synthetic-backup.handprint", content = backup)
        pickOurLocation()
        clickSave()
        awaitUntil("받은 파일함에 올라옴") { app.inbox.nextReady() != null }
        openApp()
        awaitConfirmScreen()
        dev.findObject(By.text(str(R.string.confirm_go))).click()
        assertTrue("백업 파일의 미리 보기", dev.wait(Until.hasObject(By.text(str(R.string.preview_title))), 60_000))
        assertTrue("닫기", dev.wait(Until.hasObject(By.text(str(R.string.import_close))), 30_000))
        awaitUntil("앱 폴더에 복사한 뒤 받은 파일함이 빔") { inboxItems().isEmpty() }
        assertEquals("미리 보기까지는 바뀌지 않는다", before, recordCount())
        dev.findObject(By.text(str(R.string.import_close))).click()
        awaitUntil("닫으면 앱 폴더의 사본이 지워짐") { app.restoreWorkDir.list().orEmpty().isEmpty() }
        assertEquals(before, recordCount())
    }

    @Test
    fun cancellingAtTheConfirmScreenDiscardsTheFileAndTheSecondSaveOpensAtTheApp() {
        val before = recordCount()
        startWriter()
        pickOurLocation()
        clickSave()
        awaitUntil("받은 파일함에 올라옴") { app.inbox.nextReady() != null }
        openApp()
        awaitConfirmScreen()
        dev.findObject(By.text(str(R.string.confirm_cancel))).click()
        awaitUntil("취소하면 받은 파일이 지워짐") { inboxItems().isEmpty() }
        assertEquals("취소하면 가져오지 않는다", before, recordCount())
        dev.pressHome()

        // 두 번째: 저장 화면이 처음부터 이 앱의 위치에서 열린다(저장 화면이 마지막 위치를 기억한다).
        startWriter()
        assertTrue("두 번째부터는 저장 화면이 이 앱의 위치에서 열린다", inOurLocation(8_000))
        clickSave()
        awaitUntil("두 번째 파일도 올라옴") { app.inbox.nextReady() != null }
        openApp()
        awaitConfirmScreen()
        dev.findObject(By.text(str(R.string.confirm_cancel))).click()
        awaitUntil("취소하면 지워짐") { inboxItems().isEmpty() }
        assertEquals(before, recordCount())
    }

    @Test
    fun theNewFolderButtonFailsPolitelyAndSavingStillWorks() {
        startWriter()
        pickOurLocation()
        val create = dev.findObject(By.pkg(docsPkg).res(docs(), "option_menu_create_dir"))
        assumeTrue("저장 화면에 「새 폴더」 단추가 없다 — 가릴 수 있는 환경이면 더 좋다(이 시험은 단추가 있을 때만 의미가 있다)", create != null)
        create.click()
        // 대화상자가 그려지는 동안 객체가 낡을 수 있어 다시 찾아 가며 쓴다.
        var typed = false
        repeat(5) {
            if (!typed) {
                try {
                    val field = dev.wait(Until.findObject(By.pkg(docsPkg).clazz("android.widget.EditText")), 5_000)
                    assertNotNull("폴더 이름 입력칸", field)
                    field.text = "abc"
                    typed = true
                } catch (_: androidx.test.uiautomator.StaleObjectException) {
                    Thread.sleep(300)
                }
            }
        }
        assertTrue("폴더 이름을 적었다", typed)
        val ok = dev.wait(Until.findObject(By.pkg(docsPkg).text(Pattern.compile("(?i)ok|확인"))), 5_000)
        assertNotNull("폴더 만들기 확인 단추", ok)
        ok.click()
        Thread.sleep(1_500)
        // 정중한 실패: 앱이 죽지 않고 저장 화면이 그대로 있고, 받은 파일함에는 폴더도 파일도 생기지 않았고, 저장은 여전히 된다.
        assertTrue("저장 화면이 그대로 있다", dev.hasObject(By.pkg(docsPkg)))
        assertTrue("이 앱의 위치에 그대로 있다", inOurLocation(2_000))
        assertTrue("폴더 만들기가 받은 파일함에 아무것도 만들지 않았다: ${inboxItems()}", inboxItems().none { it.startsWith("abc") } && inboxItems().isEmpty())
        clickSave()
        awaitUntil("저장은 된다") { app.inbox.nextReady() != null }
    }

    @Test
    fun aWriterThatClosesWithAnErrorLeavesNothingBehind() {
        startWriter(mode = WriterActivity.MODE_ERROR)
        pickOurLocation()
        clickSave()
        neverFor(8_000, "오류로 닫힌 파일이 가져올 파일로 올라왔다") { app.inbox.nextReady() != null }
        awaitUntil("오류로 닫히면 쓰다 만 파일이 지워짐") { inboxItems().isEmpty() }
    }

    @Test
    fun aWriterThatDiesMidWriteLeavesNothingBehind() {
        startWriter(mode = WriterActivity.MODE_DIE)
        pickOurLocation()
        clickSave()
        neverFor(10_000, "쓰다 죽은 파일이 가져올 파일로 올라왔다") { app.inbox.nextReady() != null }
        awaitUntil("쓰는 앱이 죽으면 쓰다 만 파일이 지워짐", 30_000) { inboxItems().isEmpty() }
    }

    @Test
    fun otherCallersCannotCallTheProvider() {
        assumeTrue(Build.VERSION.SDK_INT >= 30)
        startWriter()
        pickOurLocation()
        clickSave()
        awaitUntil("올라옴") { app.inbox.nextReady() != null }
        val id = app.inbox.nextReady()!!.id
        val auth = "${inst.targetContext.packageName}.documents"
        // 셸(권한 없는 호출자)이 문서 화면 없이 제공자를 부른다: 목록·문서 조회가 거절돼야 한다(읽기 자체는 제공자가 열어 주지 않는다 — JVM 시험).
        for (cmd in listOf(
            "content query --uri content://$auth/root",
            "content query --uri content://$auth/document/$id",
            "content query --uri content://$auth/document/inbox/children",
        )) {
            val (out, err) = shell(cmd)
            val all = out + err
            assertTrue("셸이 아무 말도 안 했다 — 읽기가 깨졌을 수 있다: $cmd", all.isNotBlank())
            assertTrue("거절돼야 한다: $cmd → $all", all.contains("Permission Denial") || all.contains("SecurityException") || all.contains("MANAGE_DOCUMENTS"))
            assertFalse("내용이 새면 안 된다", all.contains(appName) || all.contains("semanticSegments"))
        }
        assertTrue("받은 파일은 그대로", app.inbox.nextReady() != null)
    }

    @Test
    fun ourProcessLogNeverCarriesFileNamesOrContent() {
        startWriter(name = "TL-logcheck-9d2f.json")
        pickOurLocation()
        clickSave()
        awaitUntil("올라옴") { app.inbox.nextReady() != null }
        openApp()
        awaitConfirmScreen()
        dev.findObject(By.text(str(R.string.confirm_go))).click()
        assertTrue(dev.wait(Until.hasObject(By.text(str(R.string.result_title_done))), 60_000))
        val (log, _) = shell("logcat -d --pid=${Process.myPid()}")
        assertTrue("로그를 읽지 못했다면 아래 검사는 아무것도 보증하지 못한다(길이 ${log.length})", log.length > 200)
        assertFalse("파일 이름이 로그에 있다", log.contains("TL-logcheck-9d2f"))
        assertFalse("합성 값이 로그에 있다", log.contains("SYNTH"))
        assertFalse("받은 파일함 이름이 로그에 있다", log.contains(".ready") || log.contains(".part"))
    }

    @Test
    fun sizeCapStopsARealTwoGibWrite() {
        assumeTrue("오래 걸려 평소엔 건너뛴다(-e heavy true)", InstrumentationRegistry.getArguments().getString("heavy") == "true")
        val free0 = app.noBackupFilesDir.usableSpace
        startWriter(mode = WriterActivity.MODE_BIG, bigMib = 2_048 + 64)
        pickOurLocation()
        clickSave()
        neverFor(5_000, "2GiB 를 넘은 파일이 가져올 파일로 올라왔다") { app.inbox.nextReady() != null }
        awaitUntil("상한을 넘기면 파일이 지워짐", 240_000) { inboxItems().isEmpty() }
        val free1 = app.noBackupFilesDir.usableSpace
        assertTrue("디스크가 돌아와야 한다: 처음 $free0 → 끝 $free1", free1 > free0 - (256L shl 20))
    }

    // ---- 셸 ---------------------------------------------------------------------------------------------------------

    /** 셸 명령의 (표준 출력, 표준 오류). 두 흐름을 동시에 읽고 [timeoutMs] 가 지나면 읽은 데까지만 돌려준다(끝나지 않는 명령이 시험을 붙잡지 않게). */
    private fun shell(cmd: String, timeoutMs: Long = 30_000): Pair<String, String> {
        val pfds: Array<ParcelFileDescriptor> = inst.uiAutomation.executeShellCommandRwe(cmd)
        // executeShellCommandRwe 의 순서: [0] 표준 출력(읽기), [1] 표준 입력(쓰기), [2] 표준 오류(읽기).
        runCatching { pfds[1].close() } // 표준 입력은 바로 닫는다
        fun reader(pfd: ParcelFileDescriptor, sink: StringBuilder) = Thread {
            runCatching { FileInputStream(pfd.fileDescriptor).bufferedReader(Charsets.UTF_8).forEachLine { synchronized(sink) { sink.appendLine(it) } } }
        }.apply { isDaemon = true; start() }
        val out = StringBuilder()
        val err = StringBuilder()
        val t1 = reader(pfds[0], out)
        val t2 = reader(pfds[2], err)
        t1.join(timeoutMs)
        t2.join(1_000)
        runCatching { pfds[0].close(); pfds[2].close() }
        return synchronized(out) { out.toString() } to synchronized(err) { err.toString() }
    }
}
