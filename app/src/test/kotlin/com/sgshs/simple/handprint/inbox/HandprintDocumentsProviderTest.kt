package com.sgshs.simple.handprint.inbox

import android.content.ComponentName
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.HandprintApp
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
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.atomic.AtomicBoolean
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream

/**
 * 저장 위치 제공자의 주된 길: 만들기 → 쓰기 → 닫기 → 받은 파일함 등록, 경로·읽기 거절, 숨김(폴더는 언제나 비어 보임), manifest 설정.
 * 크기 상한의 세부는 [InboxTest](작은 상한을 넣을 수 있다). 값은 전부 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class HandprintDocumentsProviderTest {
    private val app: HandprintApp get() = ApplicationProvider.getApplicationContext()
    private lateinit var provider: HandprintDocumentsProvider

    @Before
    fun setUp() {
        app.inbox.deleteAll()
        provider = HandprintDocumentsProvider()
        // manifest 와 같은 설정이 아니면 DocumentsProvider.attachInfo 가 SecurityException 으로 거절한다 — 설정을 시험에도 건다.
        provider.attachInfo(app, ProviderInfo().apply {
            authority = "${app.packageName}.documents"
            exported = true
            grantUriPermissions = true
            readPermission = "android.permission.MANAGE_DOCUMENTS"
            writePermission = "android.permission.MANAGE_DOCUMENTS"
        })
    }

    @After
    fun tearDown() = app.inbox.deleteAll()

    private fun awaitReady(): Inbox.Entry {
        val end = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            app.inbox.nextReady()?.let { return it }
            Thread.sleep(20)
        }
        fail("받은 파일함에 올라오지 않았다")
        error("unreachable")
    }

    private fun writeThrough(mode: String, id: String, bytes: ByteArray) {
        provider.openDocument(id, mode, null).use { pfd -> FileOutputStream(pfd.fileDescriptor).use { it.write(bytes) } }
    }

    @Test
    fun theManifestDeclaresTheProviderExactlyAsTheSystemRequires() {
        val info = app.packageManager.getProviderInfo(ComponentName(app, HandprintDocumentsProvider::class.java), PackageManager.GET_META_DATA)
        assertEquals("${app.packageName}.documents", info.authority)
        assertTrue(info.exported)
        assertTrue(info.grantUriPermissions)
        assertEquals("android.permission.MANAGE_DOCUMENTS", info.readPermission)
        assertEquals("android.permission.MANAGE_DOCUMENTS", info.writePermission)
    }

    @Test
    fun theRootSupportsCreateAndNothingElse() {
        provider.queryRoots(null).use { c ->
            assertEquals(1, c.count)
            c.moveToFirst()
            val flags = c.getInt(c.getColumnIndexOrThrow(Root.COLUMN_FLAGS))
            assertTrue(flags and Root.FLAG_SUPPORTS_CREATE != 0)
            assertEquals("검색·최근·보기를 광고하지 않는다", 0, flags and (Root.FLAG_SUPPORTS_SEARCH or Root.FLAG_SUPPORTS_RECENTS or Root.FLAG_SUPPORTS_IS_CHILD))
            assertEquals(HandprintDocumentsProvider.DIR_ID, c.getString(c.getColumnIndexOrThrow(Root.COLUMN_DOCUMENT_ID)))
        }
    }

    @Test
    fun createWriteCloseRegistersTheFileInTheInbox() {
        val id = provider.createDocument(HandprintDocumentsProvider.DIR_ID, "application/json", "Timeline.json")
        provider.queryDocument(id, null).use { c ->
            c.moveToFirst()
            assertEquals("Timeline.json", c.getString(c.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)))
            assertTrue(c.getInt(c.getColumnIndexOrThrow(Document.COLUMN_FLAGS)) and Document.FLAG_SUPPORTS_WRITE != 0)
        }
        assertNull("쓰는 중에는 올라오지 않는다", app.inbox.nextReady())
        writeThrough("w", id, """{"semanticSegments":[]}""".toByteArray())
        val ready = awaitReady()
        assertEquals(id, ready.id)
        assertEquals("Timeline.json", ready.displayName)
        assertEquals("""{"semanticSegments":[]}""", ready.file.readText())
        // 다 쓴 문서는 다시 쓰기로 열 수 없다
        try {
            provider.openDocument(id, "wt", null)
            fail("다 쓴 문서가 다시 열렸다")
        } catch (_: FileNotFoundException) {
        }
        // 조회는 된다(쓰는 앱이 닫은 뒤 이름·크기를 물을 수 있다)
        provider.queryDocument(id, null).use { c -> assertEquals(1, c.count) }
    }

    @Test
    fun readOnlyOpensAreRefusedAndOnlyWriteModesAreAccepted() {
        val id = provider.createDocument(HandprintDocumentsProvider.DIR_ID, "application/json", "a.json")
        try {
            provider.openDocument(id, "r", null)
            fail("읽기가 열렸다")
        } catch (_: SecurityException) {
        }
        try {
            provider.openDocument(id, "nonsense", null)
            fail()
        } catch (_: SecurityException) {
        }
        for (mode in listOf("w", "wt", "rw", "rwt")) {
            provider.openDocument(id, mode, null).close()
        }
    }

    @Test
    fun pathsAndOtherIdsAreRejectedByEveryEntryPoint() {
        app.filesDir.resolve("secret.txt").writeText("s")
        val bad = listOf("..", "../files/secret.txt", "../../databases", "inbox/..", "/", "originals", "0".repeat(32), "A".repeat(32), "")
        for (id in bad) {
            for ((name, call) in listOf<Pair<String, () -> Any?>>(
                "queryDocument" to { provider.queryDocument(id, null) },
                "openDocument" to { provider.openDocument(id, "w", null) },
                "deleteDocument" to { provider.deleteDocument(id) },
                "queryChild" to { provider.queryChildDocuments(id, null, null as String?) },
                "createIn" to { provider.createDocument(id, "application/json", "a.json") },
            )) {
                try {
                    call()
                    fail("$name 이 거절하지 않았다: $id")
                } catch (_: FileNotFoundException) {
                }
            }
        }
        assertFalse(provider.isChildDocument(HandprintDocumentsProvider.DIR_ID, "../files/secret.txt"))
        assertTrue("밖의 파일은 그대로", app.filesDir.resolve("secret.txt").isFile)
        app.filesDir.resolve("secret.txt").delete()
    }

    @Test
    fun theFolderAlwaysLooksEmptyAndCannotBeDeleted() {
        provider.createDocument(HandprintDocumentsProvider.DIR_ID, "application/json", "a.json")
        val id2 = provider.createDocument(HandprintDocumentsProvider.DIR_ID, "application/json", "b.json")
        writeThrough("w", id2, "{}".toByteArray())
        awaitReady()
        provider.queryChildDocuments(HandprintDocumentsProvider.DIR_ID, null, null as String?).use { assertEquals("쓰는 중이든 받아 둔 것이든 안 보인다", 0, it.count) }
        try {
            provider.deleteDocument(HandprintDocumentsProvider.DIR_ID)
            fail("폴더가 지워졌다")
        } catch (_: FileNotFoundException) {
        }
    }

    @Test
    fun foldersCannotBeCreated() {
        try {
            provider.createDocument(HandprintDocumentsProvider.DIR_ID, Document.MIME_TYPE_DIR, "sub")
            fail()
        } catch (_: FileNotFoundException) {
        }
    }

    @Test
    fun deletingAStagedDocumentRemovesIt() {
        val id = provider.createDocument(HandprintDocumentsProvider.DIR_ID, "application/json", "a.json")
        provider.deleteDocument(id)
        assertNull(app.inbox.fileOf(id))
        assertNotNull(app.inbox.dir)
    }

    // ---- 다시 열기 경쟁: 확인과 열기 사이에 다른 통로가 닫혀 `.part` 가 `.ready` 가 되는 순간 ----

    /** [hook] 을 「쓸 수 있다」 확인 직후에 딱 한 번 부른다. 끝나면 풀어 둔다. */
    private fun <T> withCheckHook(hook: () -> Unit, body: () -> T): T {
        val once = AtomicBoolean(false)
        app.inbox.afterStagedCheck = { if (once.compareAndSet(false, true)) hook() }
        try {
            return body()
        } finally {
            app.inbox.afterStagedCheck = null
        }
    }

    @Test
    fun aSecondOpenThatSawTheFileWritableNeverLosesToAConcurrentCloseAndNoStrayPartAppears() {
        val id = provider.createDocument(HandprintDocumentsProvider.DIR_ID, "application/json", "Timeline.json")
        val box = app.inbox
        box.writeOpened(id) // 첫째 통로 A
        box.stagedFile(id)!!.writeText("first")
        val dir = box.dir
        var readyAtHookEnd = false
        var closed: Thread? = null
        val pfd = withCheckHook(hook = {
            // B 가 「쓸 수 있다」를 확인한 바로 그 순간에 A 가 닫히려 한다.
            closed = Thread { box.writeClosed(id, ok = true) }.also { it.start() }
            // 한 덩어리로 묶였으면 A 는 B 가 끝나기를 기다리며 막힌다(BLOCKED). 안 묶였으면 그대로 끝까지 가서 `.ready` 가 된다(TERMINATED).
            val end = System.currentTimeMillis() + 10_000
            while (closed!!.state != Thread.State.BLOCKED && closed!!.state != Thread.State.TERMINATED && System.currentTimeMillis() < end) Thread.sleep(1)
            readyAtHookEnd = File(dir, "$id.ready").exists()
        }) { provider.openDocument(id, "w", null) } // B 는 실패하면 안 된다 — 확인할 때 쓸 수 있는 문서였다
        closed!!.join(10_000)
        assertFalse("B 가 열리기 전에 파일이 완성돼 있었다 — 확인과 열기가 갈라졌다", readyAtHookEnd)
        FileOutputStream(pfd.fileDescriptor).use { it.write("second".toByteArray()) }
        pfd.close()
        val ready = awaitReady()
        assertEquals("B 가 마지막으로 쓴 것으로 한 번 완성된다", "second", ready.file.readText())
        assertEquals(listOf("$id.name", "$id.ready").sorted(), dir.list()!!.toList().sorted())
    }

    @Test
    fun openingNeverAsksTheSystemToCreateTheFile() {
        // Robolectric 의 가짜 ParcelFileDescriptor 는 MODE_CREATE 가 없어도 파일을 만든다 — 실제 열기는 에뮬레이터 시험(InboxOpenRaceDeviceTest)이 본다.
        for (mode in listOf("w", "wt", "wa", "rw", "rwt")) {
            val flags = ParcelFileDescriptor.parseMode(mode)
            val open = HandprintDocumentsProvider.withoutCreate(flags)
            assertEquals("$mode: 만들기 비트가 빠진다", 0, open and ParcelFileDescriptor.MODE_CREATE)
            assertEquals("$mode: 나머지 비트는 그대로", flags and ParcelFileDescriptor.MODE_CREATE.inv(), open)
            assertTrue("$mode: 쓰기는 남는다", open and ParcelFileDescriptor.MODE_WRITE_ONLY != 0)
        }
    }

    @Test
    fun theCallThatOpensTheFileNeverReceivesTheCreateBit() {
        val id = provider.createDocument(HandprintDocumentsProvider.DIR_ID, "application/json", "Timeline.json")
        val passed = ArrayList<Int>()
        val real = provider.openFile
        provider.openFile = { file, mode, handler, listener ->
            passed += mode
            real(file, mode, handler, listener)
        }
        for (mode in listOf("w", "wt", "wa", "rw", "rwt")) {
            val requested = ParcelFileDescriptor.parseMode(mode)
            assertTrue("$mode: 요청에는 만들기 비트가 있다", requested and ParcelFileDescriptor.MODE_CREATE != 0)
            passed.clear()
            provider.openDocument(id, mode, null).close()
            assertEquals("$mode: 여는 호출은 한 번이고 만들기 비트만 빠진다", listOf(requested and ParcelFileDescriptor.MODE_CREATE.inv()), passed)
        }
    }

    @Test
    fun fourDocumentsCreatedButNeverOpenedDoNotBlockTheNextSave() {
        val ids = (1..4).map { provider.createDocument(HandprintDocumentsProvider.DIR_ID, "application/json", "$it.json") }
        try {
            provider.createDocument(HandprintDocumentsProvider.DIR_ID, "application/json", "5.json")
            fail("막 만든 것들을 밀어냈다")
        } catch (_: FileNotFoundException) {
        }
        val old = System.currentTimeMillis() - 10 * 60_000
        ids.forEach { assertTrue(File(app.inbox.dir, "$it.part").setLastModified(old)) } // 만들고 방치된 지 10분
        val fifth = provider.createDocument(HandprintDocumentsProvider.DIR_ID, "application/json", "5.json")
        writeThrough("w", fifth, "{}".toByteArray())
        assertEquals(fifth, awaitReady().id)
    }
}
