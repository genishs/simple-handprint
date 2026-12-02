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

    @Test
    fun theCspNamesOnlyOurOriginAndTheTwoTileHosts() {
        val csp = MapConfig.contentSecurityPolicy()
        assertEquals(true, csp.contains("default-src 'none'"))
        for (bad in listOf("cesium", "ion", "*", "http:")) assertEquals(bad, false, csp.contains(" $bad ") || csp.contains(" $bad;"))
        assertEquals(true, csp.contains("img-src 'self' data: blob: https://tile.openstreetmap.org"))
        assertEquals(true, csp.contains("connect-src 'self' data: blob: https://tile.openstreetmap.org https://s3.amazonaws.com"))
    }
}
