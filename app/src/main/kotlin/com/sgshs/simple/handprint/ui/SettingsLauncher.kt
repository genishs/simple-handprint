package com.sgshs.simple.handprint.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * 내보내기 안내 화면의 「위치 설정 열기」(0.1-plan.md T9b). **공식 설정 화면만** 연다:
 * 1. [Settings.ACTION_LOCATION_SOURCE_SETTINGS](위치 설정) — 타임라인 메뉴는 보통 이 화면 안이나 근처에 있다.
 * 2. 그 화면을 열어 줄 앱이 없으면 [Settings.ACTION_SETTINGS](설정 첫 화면).
 * 3. 그것도 안 되면 [Result.FAILED] — 화면이 안내 문구를 띄운다.
 *
 * 구글 플레이 서비스 안쪽 액티비티로 타임라인 화면에 바로 가는 비공식 인텐트는 쓰지 않는다(그 이름은 판마다 바뀌고, 앱이 구글 앱 내부에 기대게 된다).
 * 권한은 필요 없다(`checkPermissions` 가 지켜 본다). 설정 화면을 열기만 하고 그 안의 값을 읽지 않는다.
 *
 * 인텐트를 풀어 볼 수 있는지(`resolveActivity`)는 보지 않는다: 안드로이드 11 부터 패키지 가시성 때문에 `<queries>` 없이는 있는 화면도 「없음」으로 나온다.
 * 대신 **열어 보고 [ActivityNotFoundException] 이 나면 다음 것**으로 넘어간다. 일부 제조사 설정 앱이 던지는 [SecurityException] 도 같게 다룬다.
 */
internal object SettingsLauncher {
    enum class Result { LOCATION_SETTINGS, GENERAL_SETTINGS, FAILED }

    /** 시도하는 순서대로의 인텐트 동작. 시험이 순서를 단언한다. */
    val ACTIONS: List<String> = listOf(Settings.ACTION_LOCATION_SOURCE_SETTINGS, Settings.ACTION_SETTINGS)

    /** [start] 는 인텐트를 받아 화면을 여는 함수(못 열면 [ActivityNotFoundException]/[SecurityException] 을 던진다). */
    fun open(start: (Intent) -> Unit): Result {
        for ((index, action) in ACTIONS.withIndex()) {
            try {
                start(Intent(action))
                return if (index == 0) Result.LOCATION_SETTINGS else Result.GENERAL_SETTINGS
            } catch (_: ActivityNotFoundException) {
                // 다음 후보로
            } catch (_: SecurityException) {
                // 다음 후보로
            }
        }
        return Result.FAILED
    }

    /** 실제 화면 열기. 액티비티가 아닌 컨텍스트에서 부르면 새 작업으로 연다. */
    fun open(context: Context): Result = open { intent ->
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
