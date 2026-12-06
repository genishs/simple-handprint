package com.sgshs.simple.handprint.map

import org.json.JSONException
import org.json.JSONObject

/**
 * 앱과 지도 페이지(assets/map/map.js)가 주고받는 메시지(`WebMessageListener`). **형식의 정본은 이 파일이다.** 좌표는 이 메시지로만 오간다 —
 * 주소(URL)·로그에는 싣지 않는다.
 *
 * 앱 → 페이지(JSON 문자열):
 * - `{"t":"init","osm":…,"terrain":…,"osmMaxLevel":18,"samples":65[,"noGl":true]}` — 타일 주소 꼴과 설정. 페이지가 `ready` 를 알린 뒤 한 번.
 * - `{"t":"day","instant":false,"lines":[[lngE7,latE7,…]],"visits":[[i,lngE7,latE7]],"acts":[[i,slngE7,slatE7,elngE7,elatE7]]}` — 그날 선·점(좌표는 도 × 10⁷ 정수).
 * - `{"t":"fly","i":3,"instant":false}` — 목록 항목 `i` 로 날아간다.
 * 페이지 → 앱: `{"t":"ready"}`, `{"t":"status","s":"drawn"|"webgl"|"terrain-failed"|"terrain-ok"|"error"}`. 좌표·주소는 싣지 않는다.
 */
object MapMessages {
    fun init(noGl: Boolean = false): String = buildString {
        append("{\"t\":\"init\",\"osm\":").append(JSONObject.quote(MapConfig.OSM_TILE_URL))
        append(",\"terrain\":").append(JSONObject.quote(MapConfig.TERRAIN_TILE_URL))
        append(",\"osmMaxLevel\":").append(MapConfig.OSM_MAX_LEVEL)
        append(",\"samples\":").append(MapConfig.TERRAIN_SAMPLES)
        if (noGl) append(",\"noGl\":true")
        append('}')
    }

    fun day(day: MapDay, instant: Boolean): String = buildString {
        append("{\"t\":\"day\",\"instant\":").append(instant)
        append(",\"lines\":[")
        day.lines.forEachIndexed { k, line ->
            if (k > 0) append(',')
            append('[')
            for (i in line.indices) {
                if (i > 0) append(',')
                append(line[i])
            }
            append(']')
        }
        append("],\"visits\":[")
        day.visits.forEachIndexed { k, v ->
            if (k > 0) append(',')
            append('[').append(v.index).append(',').append(v.lngE7).append(',').append(v.latE7).append(']')
        }
        append("],\"acts\":[")
        day.acts.forEachIndexed { k, a ->
            if (k > 0) append(',')
            append('[').append(a.index).append(',').append(a.startLngE7).append(',').append(a.startLatE7)
            append(',').append(a.endLngE7).append(',').append(a.endLatE7).append(']')
        }
        append("]}")
    }

    fun fly(index: Int, instant: Boolean): String = "{\"t\":\"fly\",\"i\":$index,\"instant\":$instant}"

    /** 페이지가 보낸 메시지. 알 수 없는 것·깨진 것은 `null`(무시한다). */
    fun parse(raw: String?): FromPage? {
        if (raw == null || raw.length > 512) return null
        val obj = try {
            JSONObject(raw)
        } catch (_: JSONException) {
            return null
        }
        return when (obj.optString("t")) {
            "ready" -> FromPage.Ready
            "status" -> when (obj.optString("s")) {
                "drawn" -> FromPage.Status(MapStatus.DRAWN)
                "webgl" -> FromPage.Status(MapStatus.WEBGL_UNAVAILABLE)
                "terrain-failed" -> FromPage.Status(MapStatus.TERRAIN_FAILED)
                "terrain-ok" -> FromPage.Status(MapStatus.TERRAIN_OK)
                "error" -> FromPage.Status(MapStatus.ERROR)
                else -> null
            }
            else -> null
        }
    }
}

sealed interface FromPage {
    data object Ready : FromPage

    data class Status(val status: MapStatus) : FromPage
}

enum class MapStatus { DRAWN, WEBGL_UNAVAILABLE, TERRAIN_FAILED, TERRAIN_OK, ERROR }
