package com.sgshs.simple.handprint

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** 백업 임시 폴더(`backup-work`)가 앱에 이어져 있는지: 시작할 때 남은 사본을 지우고, 전부 지우기에도 들어간다. */
@RunWith(AndroidJUnit4::class)
class RestoreWiringTest {
    private val app: HandprintApp get() = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        app.database.close()
    }

    private fun leftover() = File(app.backupWorkDir.apply { mkdirs() }, "restore-left.tmp").apply { writeText("x") }

    @Test
    fun theFolderIsInsideTheAppAndOutOfSystemBackups() {
        assertEquals(File(app.noBackupFilesDir, "backup-work"), app.backupWorkDir)
    }

    @Test
    fun startingTheAppRemovesACopyLeftByADeadProcess() {
        val file = leftover()

        app.onCreate()

        val until = System.currentTimeMillis() + 10_000
        while (file.exists() && System.currentTimeMillis() < until) Thread.sleep(20)
        assertFalse(file.exists())
    }

    @Test
    fun wipingEverythingAlsoEmptiesTheFolder() {
        runBlocking { app.pathDatesJob!!.join() }
        val file = leftover()

        val report = runBlocking(Dispatchers.IO) { app.dataWiper.wipe() }

        assertFalse(file.exists())
        assertTrue(report.clean)
    }
}
