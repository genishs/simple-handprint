package com.sgshs.simple.handprint.map

/**
 * 지도가 쓰는 호스트·주소 꼴·출처 문구·User-Agent 를 **한 곳에** 둔다(docs/tech/decisions.md 9절). 제공자를 바꿀 때 여기만 고친다.
 * 페이지(assets/map)는 호스트를 모른다: 타일 주소 꼴을 `init` 메시지로 받는다([MapMessages.init]). 페이지에 거는 CSP 도 여기서 만든다.
 */
object MapConfig {
    /** 앱 assets 를 https 출처로 여는 가짜 도메인(`WebViewAssetLoader`). 네트워크로 나가지 않는다. */
    const val ASSET_HOST = "appassets.androidplatform.net"
    const val ASSET_ORIGIN = "https://$ASSET_HOST"
    const val ASSET_PATH_PREFIX = "/assets/"
    const val PAGE_PATH = "/assets/map/index.html"
    const val PAGE_URL = "$ASSET_ORIGIN$PAGE_PATH"

    /** 배경: OpenStreetMap 표준 래스터 타일(앱이 대신 받는다 — [TileProxy]). */
    const val OSM_HOST = "tile.openstreetmap.org"
    const val OSM_TILE_URL = "https://$OSM_HOST/{z}/{x}/{y}.png"
    const val OSM_MAX_LEVEL = 18

    /** 지형 높이: AWS 공개 데이터의 Mapzen terrarium 타일(이것도 앱이 대신 받는다 — [TileProxy]). */
    const val TERRAIN_HOST = "s3.amazonaws.com"
    const val TERRAIN_PATH_PREFIX = "/elevation-tiles-prod/terrarium/"
    const val TERRAIN_TILE_URL = "https://$TERRAIN_HOST${TERRAIN_PATH_PREFIX}{z}/{x}/{y}.png"

    /** 지형 격자 점 수(타일 한 변). 33 이면 더 가볍다. 실기기 성능은 0.1-plan.md T9 의 「실기기 확인 대기」 목록에서 본다. */
    const val TERRAIN_SAMPLES = 65

    /** 좌표 없는 고정 주소만 기기 브라우저로 연다. */
    const val OSM_COPYRIGHT_URL = "https://www.openstreetmap.org/copyright"
    const val OSM_FIXTHEMAP_URL = "https://www.openstreetmap.org/fixthemap"
    const val REPO_URL = "https://github.com/genishs/simple-handprint"

    // 지도 위에 항상 보이는 출처 문구(decisions.md 9절 「출처 표시」)는 화면 문구라 문자열 자원이다:
    // `map_attribution_osm`·`map_attribution_terrain`(res/values/strings.xml). 코드에 한국어·영어 화면 문구를 두지 않는다(decisions.md 12절).

    /**
     * 정보 화면에 싣는 지형 자료 출처 전문(영어 원문 그대로). 근거: tilezen 출처 문서의
     * 「Required attribution when using Mapzen's hosted service」 목록(https://github.com/tilezen/joerd/blob/master/docs/attribution.md).
     */
    val TERRAIN_ATTRIBUTIONS: List<String> = listOf(
        "Mapzen",
        "ArcticDEM terrain data DEM(s) were created from DigitalGlobe, Inc., imagery and funded under National Science Foundation awards 1043681, 1559691, and 1542736;",
        "Australia terrain data © Commonwealth of Australia (Geoscience Australia) 2017;",
        "Austria terrain data © offene Daten Österreichs – Digitales Geländemodell (DGM) Österreich;",
        "Canada terrain data contains information licensed under the Open Government Licence – Canada;",
        "Europe terrain data produced using Copernicus data and information funded by the European Union - EU-DEM layers;",
        "Global ETOPO1 terrain data U.S. National Oceanic and Atmospheric Administration",
        "Mexico terrain data source: INEGI, Continental relief, 2016;",
        "New Zealand terrain data Copyright 2011 Crown copyright (c) Land Information New Zealand and the New Zealand Government (All rights reserved);",
        "Norway terrain data © Kartverket;",
        "United Kingdom terrain data © Environment Agency copyright and/or database right 2015. All rights reserved;",
        "United States 3DEP (formerly NED) and global GMTED2010 and SRTM terrain data courtesy of the U.S. Geological Survey.",
    )

    /**
     * 두 제공자 모두에 가는 User-Agent. 앱 이름·버전과 레포 주소뿐이다 — 기기 모델·안드로이드 판·식별자를 넣지 않는다.
     * OSM 타일 정책은 앱을 밝히는 고유하고 안정된 값을 요구한다(운영 정책 3.1).
     */
    fun userAgent(versionName: String): String = "simple-handprint/$versionName (+$REPO_URL)"

    fun osmTileUrl(z: Int, x: Int, y: Int): String = "https://$OSM_HOST/$z/$x/$y.png"

    /**
     * 페이지에 거는 CSP(HTTP 응답 헤더). 스크립트·스타일은 이 출처(`'self'`)만, 이미지·`fetch` 는 `'self'` 와 두 타일 호스트만.
     * 코드가 실수로 다른 곳을 부르면 WebView 가 막는다. `blob:`·`data:` 는 Cesium 의 작업자·이미지 해석 때문에 필요한 만큼만 연다.
     *
     * `'unsafe-eval'` 이 필요한 까닭(T9 에서 CSP 위반 기록으로 확인): CesiumJS 에 묶인 Knockout 이 시작할 때 `(0,eval)("this")` 를 부른다(엄격 모드라 `this` 가 비어 있다).
     * 이 줄이 막히면 Cesium.js 전체가 로드되지 않는다. 번들을 고쳐 쓰지 않으므로(받은 바이트 그대로 — SHA-256 대조) 이것만 연다.
     * 페이지는 우리 assets 의 스크립트만 불러오고 어떤 입력도 코드로 해석하지 않으므로, 코드의 실수로 다른 호스트를 부르는 것을 막는다는 CSP 의 목적은 `img-src`·`connect-src` 가 그대로 지킨다.
     */
    fun contentSecurityPolicy(): String = listOf(
        "default-src 'none'",
        "script-src 'self' 'unsafe-eval' blob:",
        "style-src 'self' 'unsafe-inline'",
        "img-src 'self' data: blob: https://$OSM_HOST",
        "connect-src 'self' data: blob: https://$OSM_HOST https://$TERRAIN_HOST",
        "worker-src 'self' blob:",
        "font-src 'self'",
        "base-uri 'none'",
        "form-action 'none'",
        "frame-ancestors 'none'",
    ).joinToString("; ")
}
