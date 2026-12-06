package com.sgshs.simple.handprint.map

import android.content.Context
import android.net.Uri
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.webkit.JavaScriptExecutionException
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewOutcomeReceiver
import androidx.webkit.WebMessageCompat
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 다리(MapBridge)가 우리 출처의 `ready` 만 받아 `init`·`day` 를 보내는지, 지도 설정이 안내·끔·켬을 규칙대로 가르는지. */
@RunWith(AndroidJUnit4::class)
class MapBridgeAndSettingsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private class Reply : JavaScriptReplyProxy() {
        val sent = ArrayList<String>()
        override fun postMessage(message: String) {
            sent += message
        }

        override fun postMessage(arrayBuffer: ByteArray) = error("바이트 메시지는 쓰지 않는다")

        override fun executeJavaScript(script: String, callback: WebViewOutcomeReceiver<String, JavaScriptExecutionException>?) = error("스크립트 실행은 쓰지 않는다")
    }

    private val ourOrigin: Uri = Uri.parse(MapConfig.ASSET_ORIGIN)
    private val day = MapDay(listOf(intArrayOf(1, 2, 3, 4)), listOf(MapVisit(0, 1, 2)), emptyList())

    private fun post(bridge: MapBridge, json: String, origin: Uri = ourOrigin, main: Boolean = true, reply: Reply = Reply()): Reply {
        bridge.onPostMessage(WebView(context), WebMessageCompat(json), origin, main, reply)
        return reply
    }

    @Test
    fun readyFromOurOriginGetsInitThenTheDay() {
        val bridge = MapBridge(animationsEnabled = { true })
        bridge.setDay(day) // 페이지가 열리기 전에 쥐고 있다가
        val reply = post(bridge, """{"t":"ready"}""")
        assertEquals(2, reply.sent.size)
        assertEquals("init", JSONObject(reply.sent[0]).getString("t"))
        val d = JSONObject(reply.sent[1])
        assertEquals("day", d.getString("t"))
        assertFalse(d.getBoolean("instant"))
    }

    @Test
    fun withAnimationsRemovedTheMovesAreInstant() {
        val bridge = MapBridge(animationsEnabled = { false })
        val reply = post(bridge, """{"t":"ready"}""")
        bridge.setDay(day)
        bridge.fly(3)
        assertTrue(JSONObject(reply.sent[1]).getBoolean("instant"))
        val fly = JSONObject(reply.sent[2])
        assertEquals("fly", fly.getString("t"))
        assertEquals(3, fly.getInt("i"))
        assertTrue(fly.getBoolean("instant"))
    }

    @Test
    fun messagesFromOtherOriginsOrSubframesAreIgnored() {
        val bridge = MapBridge()
        for (origin in listOf("https://example.com", "http://appassets.androidplatform.net", "https://appassets.androidplatform.net:8443", "https://evil.appassets.androidplatform.net")) {
            assertTrue(origin, post(bridge, """{"t":"ready"}""", Uri.parse(origin)).sent.isEmpty())
        }
        assertTrue(post(bridge, """{"t":"ready"}""", main = false).sent.isEmpty())
    }

    @Test
    fun theDayIsResentWhenThePageReloadsAndStatusesReachTheCallback() {
        val seen = ArrayList<MapStatus>()
        val bridge = MapBridge(onStatus = { seen += it })
        bridge.setDay(day)
        assertEquals(2, post(bridge, """{"t":"ready"}""").sent.size)
        assertEquals(2, post(bridge, """{"t":"ready"}""").sent.size)
        post(bridge, """{"t":"status","s":"webgl"}""")
        post(bridge, """{"t":"status","s":"drawn"}""")
        post(bridge, "garbage")
        assertEquals(listOf(MapStatus.WEBGL_UNAVAILABLE, MapStatus.DRAWN), seen)
    }

    @Test
    fun beforeThePageIsReadyNothingIsSent() {
        val bridge = MapBridge()
        bridge.setDay(day)
        bridge.fly(1) // 열리기 전에 눌러도 죽지 않는다
    }

    @Test
    fun noWebGlTestPathIsSentToThePageOnlyWhenAsked() {
        val on = post(MapBridge(noGl = true), """{"t":"ready"}""")
        assertTrue(JSONObject(on.sent[0]).getBoolean("noGl"))
        val off = post(MapBridge(), """{"t":"ready"}""")
        assertFalse(JSONObject(off.sent[0]).has("noGl"))
    }

    private fun settings(): MapSettings {
        val prefs = context.getSharedPreferences("map-settings-test-${System.nanoTime()}", Context.MODE_PRIVATE)
        return MapSettings(prefs)
    }

    @Test
    fun theDefaultIsOnButTheNoticeComesFirst() {
        assertEquals(MapGate.NEEDS_NOTICE, settings().state.value.gate)
    }

    @Test
    fun acknowledgingShowsTheMapAndSkippingTurnsItOffWithoutAskingAgain() {
        val a = settings()
        a.acknowledge()
        assertEquals(MapGate.ACTIVE, a.state.value.gate)

        val b = settings()
        b.turnOff()
        assertEquals(MapGate.OFF, b.state.value.gate)
        assertFalse(b.state.value.enabled)
    }

    @Test
    fun turningItOnFromSettingsShowsTheNoticeOnceMore() {
        val s = settings()
        s.acknowledge()
        s.setEnabled(false)
        assertEquals(MapGate.OFF, s.state.value.gate)
        s.setEnabled(true)
        assertEquals(MapGate.NEEDS_NOTICE, s.state.value.gate)
        s.setEnabled(true) // 이미 켜져 있으면 안내를 다시 걸지 않는다
        assertEquals(MapGate.NEEDS_NOTICE, s.state.value.gate)
        s.acknowledge()
        s.setEnabled(true)
        assertEquals(MapGate.ACTIVE, s.state.value.gate)
    }

    @Test
    fun theChoiceSurvivesARestart() {
        val name = "map-settings-persist-${System.nanoTime()}"
        val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        MapSettings(prefs).turnOff()
        assertEquals(MapGate.OFF, MapSettings(context.getSharedPreferences(name, Context.MODE_PRIVATE)).state.value.gate)
        MapSettings(prefs).setEnabled(true)
        MapSettings(prefs).acknowledge()
        assertEquals(MapGate.ACTIVE, MapSettings(context.getSharedPreferences(name, Context.MODE_PRIVATE)).state.value.gate)
    }
}
