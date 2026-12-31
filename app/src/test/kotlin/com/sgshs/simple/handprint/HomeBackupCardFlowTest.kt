package com.sgshs.simple.handprint

import android.os.Looper
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.backup.BackupResult
import com.sgshs.simple.handprint.backup.FakeDocumentsProvider
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.importer.BytesSource
import com.sgshs.simple.handprint.importer.ImportEnd
import com.sgshs.simple.handprint.importer.ImportUiState
import com.sgshs.simple.handprint.importer.synthBytes
import com.sgshs.simple.handprint.ui.backupDayLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import kotlin.io.path.createTempDirectory

/**
 * 홈의 백업 카드가 **실제 흐름에서** 바뀐다(0.2-plan.md T6): 가져오기 → 백업 → 새 기록 → 변화 없는 재가져오기 → 더 옛 파일 되살리기 → 전부 지우기.
 * 화면·입구·실행기·DB 는 앱의 것이고, 저장할 곳만 [FakeDocumentsProvider] 다. 값은 전부 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class HomeBackupCardFlowTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app: HandprintApp get() = ApplicationProvider.getApplicationContext()
    private val entry get() = app.importEntry

    private fun s(@StringRes id: Int, vararg args: Any) = app.getString(id, *args)

    private fun waitUntil(cond: () -> Boolean) = rule.waitUntil(60_000) {
        shadowOf(Looper.getMainLooper()).idle()
        cond()
    }

    private fun tags(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes()

    private fun finish(): ImportEnd {
        waitUntil { entry.state.value is ImportUiState.Ended }
        val end = (entry.state.value as ImportUiState.Ended).end
        entry.dismiss()
        waitUntil { entry.state.value == ImportUiState.Idle }
        return end
    }

    private fun import(bytes: ByteArray) {
        assertTrue(entry.submit(BytesSource(bytes)))
        val end = finish()
        assertTrue("$end", end is ImportEnd.Done)
    }

    private fun assertCard(text: String) {
        waitUntil {
            tags("home-backup-status").isNotEmpty() &&
                runCatching { rule.onNodeWithTag("home-backup-status").assertTextEquals(text) }.isSuccess
        }
    }

    private fun today() = backupDayLabel(app, System.currentTimeMillis())
    private fun never() = s(R.string.backup_status_never)
    private fun latest() = s(R.string.backup_status_latest, today())
    private fun newRecords() = s(R.string.backup_status_new, today())

    @Test
    fun theCardFollowsImportsBackupsRestoresAndWiping() {
        // 앱 폴더 밖에 둔다: 전부 지우기가 앱의 캐시를 비운다.
        val (provider, _) = FakeDocumentsProvider.create(app, createTempDirectory("flow-docs").toFile())
        val first = synthBytes(SyntheticConfig(days = 4)).first
        val second = synthBytes(SyntheticConfig(seed = 2, days = 9)).first
        val other = synthBytes(SyntheticConfig(seed = 5, days = 3)).first

        fun backup(): ByteArray {
            assertTrue(entry.prepareBackup())
            val uri = provider.createFile()
            assertTrue(entry.startBackup(uri))
            val end = finish()
            assertTrue("$end", end is ImportEnd.BackupEnded && end.result is BackupResult.Completed)
            return provider.bytes(uri)!!
        }

        ActivityScenario.launch(MainActivity::class.java).use {
            waitUntil { tags("home-restore").isNotEmpty() }
            assertTrue(tags("home-backup-card").isEmpty())

            import(first)
            assertCard(never())
            val oldFile = backup()
            assertCard(latest())
            import(second)
            assertCard(newRecords())
            import(second)
            assertCard(newRecords())
            backup()
            assertCard(latest())
            import(first)
            assertCard(latest())

            assertTrue(entry.startWipe { app.dataWiper.wipe() })
            finish()
            waitUntil { tags("home-restore").isNotEmpty() && tags("home-backup-card").isEmpty() }

            // 더 옛 파일 되살리기: 기록이 늘었는데 마지막 백업 파일에는 그 기록이 없다.
            import(other)
            assertCard(never())
            backup()
            assertCard(latest())
            assertTrue(entry.submit(BytesSource(oldFile, displayName = "old.handprint")))
            waitUntil { entry.state.value is ImportUiState.Preview }
            assertTrue(entry.confirmRestore())
            val restored = finish()
            assertTrue("$restored", restored is ImportEnd.Restored && restored.result.added.total > 0)
            assertCard(newRecords())
            backup()
            assertCard(latest())
        }
    }
}
