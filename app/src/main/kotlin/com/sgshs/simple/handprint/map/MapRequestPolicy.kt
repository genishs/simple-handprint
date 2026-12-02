package com.sgshs.simple.handprint.map

/** 지도 WebView 가 내는 요청이 어디로 가는가. */
enum class MapRoute {
    /** 앱 assets(`WebViewAssetLoader`). 네트워크로 나가지 않는다. */
    ASSET,

    /** OSM 타일: 앱이 대신 받는다([TileProxy]). */
    OSM_TILE,

    /** 지형 타일: 이것도 앱이 대신 받는다([TileProxy]). WebView 가 직접 보내면 `Origin`·`X-Requested-With`·Client Hints·`Accept-Language` 가 붙는다. */
    TERRAIN_TILE,

    /** 네트워크가 아닌 WebView 안의 주소(`data:`·`blob:`)는 그대로 둔다. */
    PASS,

    /** 막는다(403). 두 타일 호스트와 우리 assets 밖은 어디도 가지 못한다. */
    BLOCK,
}

/**
 * WebView 요청 하나를 길 가른다(`shouldInterceptRequest`). **허용 목록**이다: https 의 우리 assets 지도 폴더, OSM 타일 주소 꼴, 지형 타일 주소 꼴만 통과한다.
 * 네트워크로 나가는 길은 둘 다 앱([TileProxy])이다 — WebView 가 스스로 네트워크에 나가는 요청은 없다.
 * 페이지 CSP 가 코드의 실수를 막는 첫 겹이고, 이것이 두 번째 겹이다 — 그 밖의 호스트(ion·`cesium.com` 포함)는 요청이 나가기 전에 403 이 된다.
 */
object MapRequestPolicy {
    private val OSM_PATH = Regex("^/\\d{1,2}/\\d{1,7}/\\d{1,7}\\.png$")
    private val TERRAIN_PATH = Regex("^" + Regex.escape(MapConfig.TERRAIN_PATH_PREFIX) + "\\d{1,2}/\\d{1,7}/\\d{1,7}\\.png$")

    fun route(scheme: String?, host: String?, path: String?, method: String?): MapRoute {
        val s = scheme?.lowercase()
        if (s == "data" || s == "blob") return MapRoute.PASS
        if (s != "https") return MapRoute.BLOCK
        val h = host?.lowercase() ?: return MapRoute.BLOCK
        val p = path ?: return MapRoute.BLOCK
        val m = method?.uppercase() ?: "GET"
        return when (h) {
            MapConfig.ASSET_HOST ->
                if (m == "GET" && p.startsWith("/assets/map/") && !p.contains("..")) MapRoute.ASSET else MapRoute.BLOCK
            MapConfig.OSM_HOST ->
                if ((m == "GET" || m == "OPTIONS") && OSM_PATH.matches(p)) MapRoute.OSM_TILE else MapRoute.BLOCK
            MapConfig.TERRAIN_HOST ->
                if (m == "GET" && TERRAIN_PATH.matches(p)) MapRoute.TERRAIN_TILE else MapRoute.BLOCK
            else -> MapRoute.BLOCK
        }
    }
}
