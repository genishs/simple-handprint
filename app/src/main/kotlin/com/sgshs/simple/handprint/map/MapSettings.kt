package com.sgshs.simple.handprint.map

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** 하루 화면이 지도 자리에 무엇을 보이는가. */
enum class MapGate {
    /** 설정의 「지도 표시」가 꺼져 있다. 지도 영역(WebView)을 만들지 않는다 — 지도 관련 통신이 0 이다. */
    OFF,

    /** 켜져 있지만 첫 안내를 아직 확인하지 않았다. 안내만 보이고 WebView 는 만들지 않는다 — 요청 0. */
    NEEDS_NOTICE,

    /** 안내를 확인했다. 지도를 띄운다. */
    ACTIVE,
}

/**
 * 지도 설정(0.1-plan.md T9, decisions.md 9절 「타일 요청이 드러내는 것」): 「지도 표시」 스위치(기본 켬)와 첫 안내 확인 여부.
 * 기록이 아니라 설정이라 「기기 안 데이터 전부 지우기」가 지우지 않는다(지도를 껐던 사람이 지운 뒤 도로 켜지지 않게).
 *
 * - 기본: 켬 + 안내 미확인 → [MapGate.NEEDS_NOTICE]. 확인 전에는 WebView 를 만들지 않으니 타일 요청이 하나도 없다.
 * - 안내의 「지도 보기」 = [acknowledge]. 「지도 없이 보기」 = [turnOff](설정 스위치를 끈 것과 같다). 다시 묻지 않는다.
 * - 설정에서 다시 켜면 안내를 한 번 더 보인다([setEnabled]).
 */
class MapSettings(private val prefs: SharedPreferences) {
    data class State(val enabled: Boolean, val acknowledged: Boolean) {
        val gate: MapGate
            get() = when {
                !enabled -> MapGate.OFF
                !acknowledged -> MapGate.NEEDS_NOTICE
                else -> MapGate.ACTIVE
            }
    }

    private val _state = MutableStateFlow(State(prefs.getBoolean(KEY_ENABLED, true), prefs.getBoolean(KEY_ACKNOWLEDGED, false)))
    val state: StateFlow<State> get() = _state

    /** 안내에서 「지도 보기」. */
    fun acknowledge() = write(State(enabled = true, acknowledged = true))

    /** 안내에서 「지도 없이 보기」. 설정 스위치를 끈 것과 같다. */
    fun turnOff() = write(_state.value.copy(enabled = false))

    /** 설정 스위치. 켜면 안내를 한 번 더 보인다(확인 전까지 지도를 띄우지 않는다). */
    fun setEnabled(enabled: Boolean) {
        val cur = _state.value
        if (cur.enabled == enabled) return
        write(if (enabled) State(enabled = true, acknowledged = false) else cur.copy(enabled = false))
    }

    private fun write(next: State) {
        _state.value = next
        prefs.edit().putBoolean(KEY_ENABLED, next.enabled).putBoolean(KEY_ACKNOWLEDGED, next.acknowledged).apply()
    }

    companion object {
        const val PREFS_NAME = "map_settings"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_ACKNOWLEDGED = "acknowledged"
    }
}
