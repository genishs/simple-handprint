package com.sgshs.simple.handprint.map

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 앱 ↔ 지도 페이지 메시지 형식(MapMessages 가 정본). 좌표는 합성(서울시청 근처)이다. */
@RunWith(AndroidJUnit4::class)
class MapMessagesTest {
    private val day = MapDay(
        lines = listOf(intArrayOf(1_269_780_000, 375_665_000, 1_269_790_000, 375_670_000), intArrayOf(1_269_800_000, 375_680_000, 1_269_810_000, 375_690_000)),
        visits = listOf(MapVisit(0, 1_269_780_000, 375_665_000), MapVisit(3, 1_269_810_000, 375_690_000)),
        acts = listOf(MapAct(1, 1_269_780_000, 375_665_000, 1_269_790_000, 375_670_000)),
    )

    @Test
    fun initCarriesTheTileUrlTemplatesFromMapConfigAndNothingElse() {
        val m = JSONObject(MapMessages.init())
        assertEquals("init", m.getString("t"))
        assertEquals(MapConfig.OSM_TILE_URL, m.getString("osm"))
        assertEquals(MapConfig.TERRAIN_TILE_URL, m.getString("terrain"))
        assertEquals(MapConfig.OSM_MAX_LEVEL, m.getInt("osmMaxLevel"))
        assertEquals(MapConfig.TERRAIN_SAMPLES, m.getInt("samples"))
        assertFalse(m.has("noGl"))
        assertEquals(setOf("t", "osm", "terrain", "osmMaxLevel", "samples"), m.keys().asSequence().toSet())
        assertTrue(JSONObject(MapMessages.init(noGl = true)).getBoolean("noGl"))
    }

    @Test
    fun dayCarriesLinesVisitsAndActsAsIntegersInTheListOrder() {
        val m = JSONObject(MapMessages.day(day, instant = false))
        assertEquals("day", m.getString("t"))
        assertFalse(m.getBoolean("instant"))
        val lines = m.getJSONArray("lines")
        assertEquals(2, lines.length())
        assertEquals(4, lines.getJSONArray(0).length())
        assertEquals(1_269_780_000, lines.getJSONArray(0).getInt(0))
        assertEquals(375_665_000, lines.getJSONArray(0).getInt(1))
        val visits = m.getJSONArray("visits")
        assertEquals(listOf(0, 1_269_780_000, 375_665_000), (0 until 3).map { visits.getJSONArray(0).getInt(it) })
        assertEquals(3, visits.getJSONArray(1).getInt(0))
        val acts = m.getJSONArray("acts")
        assertEquals(listOf(1, 1_269_780_000, 375_665_000, 1_269_790_000, 375_670_000), (0 until 5).map { acts.getJSONArray(0).getInt(it) })
    }

    @Test
    fun anEmptyDayIsStillAValidMessage() {
        val m = JSONObject(MapMessages.day(MapDay(emptyList(), emptyList(), emptyList()), instant = true))
        assertTrue(m.getBoolean("instant"))
        assertEquals(0, m.getJSONArray("lines").length())
        assertEquals(0, m.getJSONArray("visits").length())
        assertEquals(0, m.getJSONArray("acts").length())
    }

    @Test
    fun flyCarriesTheItemIndexAndTheInstantFlag() {
        val m = JSONObject(MapMessages.fly(7, instant = true))
        assertEquals("fly", m.getString("t"))
        assertEquals(7, m.getInt("i"))
        assertTrue(m.getBoolean("instant"))
    }

    @Test
    fun theDayModelNeverPrintsItsCoordinates() {
        assertEquals("MapDay(<redacted>)", day.toString())
        assertEquals("MapVisit(<redacted>)", day.visits[0].toString())
        assertEquals("MapAct(<redacted>)", day.acts[0].toString())
    }

    @Test
    fun pageMessagesAreParsedAndAnythingElseIsIgnored() {
        assertEquals(FromPage.Ready, MapMessages.parse("""{"t":"ready"}"""))
        assertEquals(FromPage.Status(MapStatus.DRAWN), MapMessages.parse("""{"t":"status","s":"drawn"}"""))
        assertEquals(FromPage.Status(MapStatus.WEBGL_UNAVAILABLE), MapMessages.parse("""{"t":"status","s":"webgl"}"""))
        assertEquals(FromPage.Status(MapStatus.TERRAIN_FAILED), MapMessages.parse("""{"t":"status","s":"terrain-failed"}"""))
        assertEquals(FromPage.Status(MapStatus.TERRAIN_OK), MapMessages.parse("""{"t":"status","s":"terrain-ok"}"""))
        assertEquals(FromPage.Status(MapStatus.ERROR), MapMessages.parse("""{"t":"status","s":"error"}"""))
        for (bad in listOf(null, "", "not json", "{}", """{"t":"status"}""", """{"t":"status","s":"nope"}""", """{"t":"unknown"}""", "[1,2]", "x".repeat(600))) {
            assertNull(bad, MapMessages.parse(bad))
        }
    }

    @Test
    fun aMessageOver512CharactersIsIgnoredEvenWhenItIsValidJson() {
        // 가장 흔한 실수: 상한 시험이 깨진 JSON(`"x".repeat(600)`)으로만 돌아 상한을 풀어도 통과한다 — 여기서는 **올바른 JSON** 의 길이만 바꾼다.
        fun padded(total: Int): String {
            val head = """{"t":"ready","pad":""""
            val tail = "\"}"
            return head + "x".repeat(total - head.length - tail.length) + tail
        }
        assertEquals(512, padded(512).length)
        assertEquals(FromPage.Ready, MapMessages.parse(padded(512)))
        assertEquals(513, padded(513).length)
        assertNull(MapMessages.parse(padded(513)))
        assertNull(MapMessages.parse(padded(5000)))
        assertNull(MapMessages.parse("""{"t":"status","s":"drawn","pad":"""" + "x".repeat(600) + "\"}"))
    }
}
