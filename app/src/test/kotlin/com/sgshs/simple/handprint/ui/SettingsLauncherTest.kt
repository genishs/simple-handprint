package com.sgshs.simple.handprint.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 「위치 설정 열기」(0.1-plan.md T9b): 위치 설정 → 안 되면 설정 첫 화면 → 그것도 안 되면 실패 알림. **공식 설정 화면만** 연다.
 */
@RunWith(AndroidJUnit4::class)
class SettingsLauncherTest {
    @Test
    fun theLocationSettingsScreenComesFirstAndNothingElseIsOpenedWhenItWorks() {
        val started = ArrayList<Intent>()
        val result = SettingsLauncher.open { started += it }
        assertEquals(SettingsLauncher.Result.LOCATION_SETTINGS, result)
        assertEquals(listOf(Settings.ACTION_LOCATION_SOURCE_SETTINGS), started.map { it.action })
    }

    @Test
    fun withoutALocationSettingsScreenItFallsBackToTheGeneralSettings() {
        val tried = ArrayList<String?>()
        val result = SettingsLauncher.open { intent ->
            tried += intent.action
            if (intent.action == Settings.ACTION_LOCATION_SOURCE_SETTINGS) throw ActivityNotFoundException()
        }
        assertEquals(SettingsLauncher.Result.GENERAL_SETTINGS, result)
        assertEquals(listOf(Settings.ACTION_LOCATION_SOURCE_SETTINGS, Settings.ACTION_SETTINGS), tried)
    }

    @Test
    fun whenNothingOpensItReportsFailureWithoutCrashing() {
        val tried = ArrayList<String?>()
        val result = SettingsLauncher.open { tried += it.action; throw ActivityNotFoundException() }
        assertEquals(SettingsLauncher.Result.FAILED, result)
        assertEquals("두 후보만 시도하고 다른 화면은 시도하지 않는다", listOf(Settings.ACTION_LOCATION_SOURCE_SETTINGS, Settings.ACTION_SETTINGS), tried)
    }

    @Test
    fun aSecurityExceptionFromAnOemSettingsAppIsTreatedLikeAMissingScreen() {
        val first = SettingsLauncher.open { if (it.action == Settings.ACTION_LOCATION_SOURCE_SETTINGS) throw SecurityException() }
        assertEquals(SettingsLauncher.Result.GENERAL_SETTINGS, first)
        assertEquals(SettingsLauncher.Result.FAILED, SettingsLauncher.open { throw SecurityException() })
    }

    @Test
    fun theIntentsAreOnlyTheTwoPublicSettingsActionsWithNoGoogleComponent() {
        assertEquals(listOf("android.settings.LOCATION_SOURCE_SETTINGS", "android.settings.SETTINGS"), SettingsLauncher.ACTIONS)
        val seen = ArrayList<Intent>()
        SettingsLauncher.open { seen += it; throw ActivityNotFoundException() }
        for (intent in seen) {
            assertNull("특정 앱·화면을 지정하지 않는다(구글 플레이 서비스 내부 화면 금지)", intent.component)
            assertNull(intent.`package`)
            assertNull(intent.data)
            assertTrue(intent.extras == null || intent.extras!!.isEmpty)
        }
    }
}
