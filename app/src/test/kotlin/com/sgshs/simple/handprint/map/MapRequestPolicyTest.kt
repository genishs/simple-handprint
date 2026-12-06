package com.sgshs.simple.handprint.map

import org.junit.Assert.assertEquals
import org.junit.Test

/** WebView 요청의 허용 목록. ion·cesium.com 을 포함한 그 밖의 호스트는 모두 막힌다. */
class MapRequestPolicyTest {
    private fun route(url: String, method: String = "GET"): MapRoute {
        val u = java.net.URI(url)
        return MapRequestPolicy.route(u.scheme, u.host, u.path, method)
    }

    @Test
    fun ourAssetsUnderTheMapFolderAreServedLocally() {
        assertEquals(MapRoute.ASSET, route("https://appassets.androidplatform.net/assets/map/index.html"))
        assertEquals(MapRoute.ASSET, route("https://appassets.androidplatform.net/assets/map/cesium/Cesium.js"))
    }

    @Test
    fun assetsOutsideTheMapFolderOrWithTraversalOrOtherSchemesAreBlocked() {
        assertEquals(MapRoute.BLOCK, route("https://appassets.androidplatform.net/assets/other.txt"))
        assertEquals(MapRoute.BLOCK, route("https://appassets.androidplatform.net/res/x"))
        assertEquals(MapRoute.BLOCK, route("https://appassets.androidplatform.net/assets/map/../secret"))
        assertEquals(MapRoute.BLOCK, route("http://appassets.androidplatform.net/assets/map/index.html"))
        assertEquals(MapRoute.BLOCK, route("https://appassets.androidplatform.net/assets/map/index.html", "POST"))
    }

    @Test
    fun osmTilesAndTerrainTilesAreBothProxiedByTheApp() {
        assertEquals(MapRoute.OSM_TILE, route("https://tile.openstreetmap.org/12/3490/1587.png"))
        assertEquals(MapRoute.OSM_TILE, route("https://tile.openstreetmap.org/12/3490/1587.png", "OPTIONS"))
        assertEquals(MapRoute.TERRAIN_TILE, route("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/12/3490/1587.png"))
    }

    @Test
    fun onlyTheExactTileShapesOnTheTwoHostsPass() {
        assertEquals(MapRoute.BLOCK, route("https://tile.openstreetmap.org/"))
        assertEquals(MapRoute.BLOCK, route("https://tile.openstreetmap.org/12/3490/1587.jpg"))
        assertEquals(MapRoute.BLOCK, route("https://tile.openstreetmap.org/12/3490.png"))
        assertEquals(MapRoute.BLOCK, route("https://tile.openstreetmap.org/12/3490/1587.png", "POST"))
        assertEquals(MapRoute.BLOCK, route("http://tile.openstreetmap.org/12/3490/1587.png"))
        assertEquals(MapRoute.BLOCK, route("https://a.tile.openstreetmap.org/12/3490/1587.png"))
        assertEquals(MapRoute.BLOCK, route("https://s3.amazonaws.com/other-bucket/x.png"))
        assertEquals(MapRoute.BLOCK, route("https://s3.amazonaws.com/elevation-tiles-prod/normal/1/2/3.png"))
        assertEquals(MapRoute.BLOCK, route("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/12/3490/1587.png", "OPTIONS"))
    }

    @Test
    fun cesiumIonAndEveryOtherHostAreBlockedBeforeTheyLeaveTheDevice() {
        for (url in listOf(
            "https://api.cesium.com/v1/assets",
            "https://assets.ion.cesium.com/x",
            "https://cesium.com/",
            "https://example.com/",
            "https://www.google.com/",
            "https://tile.openstreetmap.org.evil.example/12/3490/1587.png",
        )) assertEquals(url, MapRoute.BLOCK, route(url))
    }

    @Test
    fun dataAndBlobUrlsStayInsideTheWebView() {
        assertEquals(MapRoute.PASS, MapRequestPolicy.route("data", null, null, "GET"))
        assertEquals(MapRoute.PASS, MapRequestPolicy.route("blob", null, null, "GET"))
    }

    @Test
    fun missingPartsAreBlocked() {
        assertEquals(MapRoute.BLOCK, MapRequestPolicy.route(null, null, null, null))
        assertEquals(MapRoute.BLOCK, MapRequestPolicy.route("https", null, "/x", "GET"))
        assertEquals(MapRoute.BLOCK, MapRequestPolicy.route("file", "x", "/etc/passwd", "GET"))
    }

    // 페이지 CSP 의 정본 문구. 한 글자라도 바뀌면(예: `img-src` 에 `https:` 가 더해지면) 이 시험이 깨진다 — 바꾸려면 이 문구와 decisions.md 9절을 함께 고친다.
    private val expectedCsp = "default-src 'none'; " +
        "script-src 'self' 'unsafe-eval' blob:; " +
        "style-src 'self' 'unsafe-inline'; " +
        "img-src 'self' data: blob: https://tile.openstreetmap.org; " +
        "connect-src 'self' data: blob: https://tile.openstreetmap.org https://s3.amazonaws.com; " +
        "worker-src 'self' blob:; " +
        "font-src 'self'; " +
        "base-uri 'none'; " +
        "form-action 'none'; " +
        "frame-ancestors 'none'"

    @Test
    fun theCspIsExactlyTheExpectedPolicy() {
        assertEquals(expectedCsp, MapConfig.contentSecurityPolicy())
    }

    @Test
    fun theCspDirectivesAndTheirSourcesAreExactlyTheExpectedSets() {
        // 같은 내용을 지시어 → 출처 집합으로도 비교한다(실패 메시지가 어느 지시어가 달라졌는지 보여 준다). 지시어 중복·넓은 출처(`https:`·`*`·`http:`)도 따로 막는다.
        fun parse(csp: String): Map<String, Set<String>> {
            val names = csp.split("; ").map { it.substringBefore(' ') }
            assertEquals("지시어가 중복됐다", names.size, names.toSet().size)
            return csp.split("; ").associate { d -> d.substringBefore(' ') to d.substringAfter(' ', "").split(' ').filter { it.isNotEmpty() }.toSet() }
        }
        val actual = parse(MapConfig.contentSecurityPolicy())
        assertEquals(parse(expectedCsp), actual)
        for ((directive, sources) in actual) {
            for (wide in listOf("*", "https:", "http:", "ws:", "wss:", "'unsafe-hashes'")) {
                assertEquals("$directive 에 넓은 출처 $wide", false, wide in sources)
            }
            assertEquals("$directive 에 외부 호스트", emptySet<String>(), sources.filter { it.startsWith("https://") } .toSet() - setOf("https://tile.openstreetmap.org", "https://s3.amazonaws.com"))
        }
        // 외부 호스트가 나올 수 있는 곳은 이미지와 fetch 뿐이다. 스크립트·작업자·스타일·글꼴은 우리 출처와 blob: 만.
        for (d in listOf("default-src", "script-src", "style-src", "worker-src", "font-src")) {
            assertEquals(d, emptySet<String>(), actual.getValue(d).filter { it.startsWith("https://") }.toSet())
        }
    }
}
