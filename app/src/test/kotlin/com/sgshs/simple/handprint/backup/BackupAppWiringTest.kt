package com.sgshs.simple.handprint.backup

import android.content.ContentResolver
import android.content.pm.ProviderInfo
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.HandprintApp
import com.sgshs.simple.handprint.inbox.HandprintDocumentsProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** 앱에 붙인 자리: 시작할 때의 정리, 전부 지우기, 진짜 받은 파일함을 고른 경우. 값은 전부 합성이다. */
@RunWith(AndroidJUnit4::class)
class BackupAppWiringTest {
    private val app: HandprintApp get() = ApplicationProvider.getApplicationContext()
    private val workDir: File get() = File(app.noBackupFilesDir, "backup-work")

    @Before
    fun setUp() = app.inbox.deleteAll()

    @After
    fun tearDown() {
        app.inbox.deleteAll()
        workDir.deleteRecursively()
    }

    private fun leaveATempFile() {
        workDir.mkdirs()
        File(workDir, "backup.tmp").writeText("synthetic leftover")
    }

    @Test
    fun startingTheAppRemovesTheTempFileLeftByADeadProcess() {
        leaveATempFile()
        app.onCreate()
        val end = System.currentTimeMillis() + 10_000
        while (workDir.list()!!.isNotEmpty() && System.currentTimeMillis() < end) Thread.sleep(20)
        assertEquals(emptyList<String>(), workDir.list()!!.toList())
    }

    @Test
    fun wipingEverythingAlsoEmptiesTheBackupWorkFolder() {
        assertEquals(workDir, app.backupRunner.workDir)
        leaveATempFile()
        runBlocking {
            withContext(Dispatchers.IO) {
                assertFalse(app.dataWiper.verify().clean)
                val report = app.dataWiper.wipe()
                assertTrue("$report", report.clean)
            }
        }
        assertEquals(emptyList<String>(), workDir.list()!!.toList())
    }

    @Test
    fun choosingTheAppsOwnInboxIsRefusedAndNothingStaysThere() {
        val provider = HandprintDocumentsProvider()
        provider.attachInfo(
            app,
            ProviderInfo().apply {
                authority = "${app.packageName}.documents"
                exported = true
                grantUriPermissions = true
                readPermission = "android.permission.MANAGE_DOCUMENTS"
                writePermission = "android.permission.MANAGE_DOCUMENTS"
            },
        )
        val id = provider.createDocument(HandprintDocumentsProvider.DIR_ID, "application/octet-stream", "synthetic.handprint")
        val uri = DocumentsContract.buildDocumentUri("${app.packageName}.documents", id)
        val runner = BackupRunner(
            db = app.database, resolver = ContentResolver.wrap(provider), workDir = workDir,
            ownAuthority = "${app.packageName}.documents", appVersion = { "0.0-test" }, scope = app.appScope,
        )
        val result = runBlocking { runner.start(uri).await() }
        assertEquals(BackupResult.Failed(BackupFailure.OWN_INBOX, mayHaveLeftover = false), result)
        assertEquals("받은 파일함에 아무것도 남지 않는다", emptyList<String>(), app.inbox.dir.list().orEmpty().toList())
        assertNull(app.inbox.nextReady())
    }
}
