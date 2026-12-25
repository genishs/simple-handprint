/*
 * map.js — 하루 화면의 지도 페이지(CesiumJS). Copyright (c) simple-handprint contributors. MIT License.
 *
 * 앱(Kotlin)과는 WebMessageListener 가 주입한 `window.handprint` 객체로만 주고받는다(MapMessages.kt 가 메시지 형식의 정본).
 *   페이지 → 앱:  {t:'ready'} · {t:'status', s:'drawn'|'webgl'|'terrain-failed'|'terrain-ok'|'error'}   (좌표·주소는 싣지 않는다)
 *   앱 → 페이지:  {t:'init', osm, terrain, osmMaxLevel, samples, noGl?}
 *                 {t:'day', instant, lines:[[lngE7,latE7,...]], visits:[[i,lngE7,latE7]], acts:[[i,slngE7,slatE7,elngE7,elatE7]]}
 *                 {t:'fly', i, instant}
 * 좌표는 이 렌더러 안에서만 쓰인다. 이 파일은 console.* 를 쓰지 않고, 어떤 주소도 만들어 내지 않는다
 * (타일 주소 꼴은 앱이 init 으로 넘긴다 — 호스트를 아는 곳은 MapConfig.kt 하나다).
 * Cesium ion 은 쓰지 않는다: Ion 토큰을 만들지 않고, 기본 배경층·ion 위젯·하늘 상자를 끈다.
 */
(function () {
  'use strict';

  var E7 = 1e7;
  var bridge = window.handprint;

  function post(o) {
    try { bridge.postMessage(JSON.stringify(o)); } catch (e) { /* 앱이 없는 환경(브라우저로 연 경우)에서는 조용히 */ }
  }

  var viewer = null;
  var dayEntities = [];
  var visitEntities = {};   // 목록 항목 번호 -> 방문 점
  var actEnds = {};         // 목록 항목 번호 -> [slng, slat, elng, elat] (E7)
  var selected = null;
  var hasFlown = false;
  var drawnReported = false;
  var terrainFailReported = false;

  var LINE = null, POINT = null, POINT_SELECTED = null;

  // 지도의 시계를 이 시각에 고정한다. Cesium 은 그 시각의 지구 방향 자료(Assets/IAU2006_XYS)를 읽는데 번들에는 _18 하나뿐이라,
  // 오늘 시각을 쓰면 2026-12-22 부터 없는 _19 를 찾는다. 이 지도에는 시각에 따라 달라지는 표현이 없다(햇빛 조명·해·달·별·하늘·시간 애니메이션을 안 쓴다) —
  // 그런 것을 켜려면 이 고정부터 다시 본다. 번들을 바꾸면 이 날짜가 새 파일이 다루는 범위인지 본다.
  var FIXED_TIME = '2025-06-01T00:00:00Z';

  function degreesOf(flatE7) {
    var out = new Array(flatE7.length);
    for (var i = 0; i < flatE7.length; i++) out[i] = flatE7[i] / E7;
    return out;
  }

  function webglAvailable() {
    try {
      var c = document.createElement('canvas');
      return !!(c.getContext('webgl2') || c.getContext('webgl'));
    } catch (e) {
      return false;
    }
  }

  function create(init) {
    if (init.noGl || !webglAvailable()) { post({ t: 'status', s: 'webgl' }); return; }

    // Viewer 를 만들기 전에: ion 로고를 띄우지 않는다(decisions.md 9절 「Cesium ion 로고」). ion 자원은 하나도 쓰지 않는다.
    Cesium.CreditDisplay.cesiumCredit = undefined;

    LINE = Cesium.Color.fromCssColorString('#ff2d55');
    POINT = Cesium.Color.fromCssColorString('#ffd400');
    POINT_SELECTED = Cesium.Color.fromCssColorString('#00e5ff');

    var osm = new Cesium.ImageryLayer(new Cesium.UrlTemplateImageryProvider({
      url: init.osm,
      maximumLevel: init.osmMaxLevel || 18
      // credit 없음: 출처는 앱이 지도 위에 직접 그린다.
    }));
    var terrain = createTerrariumTerrainProvider({
      urlTemplate: init.terrain,
      samples: init.samples || 65,
      onFailure: function (st) {
        if (!terrainFailReported && st.failed >= 3 && st.fetched === 0) {
          terrainFailReported = true;
          post({ t: 'status', s: 'terrain-failed' });
        }
      }
    });

    try {
      var clock = new Cesium.Clock({ currentTime: Cesium.JulianDate.fromIso8601(FIXED_TIME), shouldAnimate: false });
      viewer = new Cesium.Viewer('c', {
        clockViewModel: new Cesium.ClockViewModel(clock),
        baseLayer: osm,
        terrainProvider: terrain,
        baseLayerPicker: false, geocoder: false, homeButton: false, sceneModePicker: false,
        navigationHelpButton: false, animation: false, timeline: false, fullscreenButton: false,
        infoBox: false, selectionIndicator: false, skyBox: false,
        scene3DOnly: true, msaaSamples: 1,
        requestRenderMode: true, maximumRenderTimeChange: Infinity,
        showRenderLoopErrors: false,
        creditContainer: document.createElement('div')   // Cesium 의 출처 영역은 쓰지 않는다
      });
    } catch (e) {
      post({ t: 'status', s: 'webgl' });
      return;
    }

    var scene = viewer.scene, globe = scene.globe;
    globe.depthTestAgainstTerrain = true;
    globe.enableLighting = false;
    globe.showGroundAtmosphere = false;
    globe.baseColor = Cesium.Color.fromCssColorString('#cfd8dc');   // 배경을 못 받아도 선·점이 보이는 지구
    scene.highDynamicRange = false;
    scene.fog.enabled = false;
    if (scene.sun) scene.sun.show = false;
    if (scene.moon) scene.moon.show = false;
    if (scene.skyAtmosphere) scene.skyAtmosphere.show = false;
    scene.backgroundColor = Cesium.Color.fromCssColorString('#1b2733');
    scene.screenSpaceCameraController.minimumZoomDistance = 30;

    var canvas = scene.canvas;
    // 이동 중에 손가락으로 누르면 이동이 그 자리에서 멈춘다(Cesium 은 터치로 이동을 저절로 멈추지 않는다 — decisions.md 9절 「카메라 이동」).
    function stopFlight() { viewer.camera.cancelFlight(); }
    canvas.addEventListener('pointerdown', stopFlight, { capture: true, passive: true });
    canvas.addEventListener('touchstart', stopFlight, { capture: true, passive: true });
    canvas.addEventListener('webglcontextlost', function () { post({ t: 'status', s: 'webgl' }); }, false);
    scene.renderError.addEventListener(function () { post({ t: 'status', s: 'error' }); });

    scene.postRender.addEventListener(function () {
      if (!drawnReported && globe.tilesLoaded) {
        drawnReported = true;
        post({ t: 'status', s: 'drawn' });
      }
      if (terrainFailReported && terrain.__stats.fetched > 0) {
        terrainFailReported = false;
        post({ t: 'status', s: 'terrain-ok' });
      }
    });
  }

  function clearDay() {
    for (var i = 0; i < dayEntities.length; i++) viewer.entities.remove(dayEntities[i]);
    dayEntities = [];
    visitEntities = {};
    actEnds = {};
    selected = null;
  }

  function durationFor(distanceM, instant) {
    if (instant) return 0;
    if (distanceM < 30000) return 1.2;
    if (distanceM < 300000) return 3;
    return 4.5;
  }

  function flyToSphere(sphere, pitchRad, range, instant) {
    var cam = viewer.camera;
    var dist = Cesium.Cartesian3.distance(cam.positionWC, sphere.center);
    cam.flyToBoundingSphere(sphere, {
      duration: durationFor(dist, instant),
      offset: new Cesium.HeadingPitchRange(cam.heading, pitchRad, range),
      easingFunction: Cesium.EasingFunction.QUADRATIC_IN_OUT
    });
    viewer.scene.requestRender();
  }

  function applyDay(m) {
    clearDay();
    var all = [];
    var clampOk = Cesium.GroundPolylinePrimitive.isSupported(viewer.scene);

    (m.lines || []).forEach(function (arr) {
      if (arr.length < 4) return;
      var positions = Cesium.Cartesian3.fromDegreesArray(degreesOf(arr));
      for (var k = 0; k < positions.length; k++) all.push(positions[k]);
      dayEntities.push(viewer.entities.add({
        polyline: clampOk
          ? { positions: positions, width: 4, clampToGround: true, material: LINE }
          : { positions: positions, width: 4, material: LINE, depthFailMaterial: LINE }
      }));
    });

    (m.visits || []).forEach(function (v) {
      var pos = Cesium.Cartesian3.fromDegrees(v[1] / E7, v[2] / E7);
      all.push(pos);
      var ent = viewer.entities.add({
        position: pos,
        point: {
          pixelSize: 11, color: POINT, outlineColor: Cesium.Color.BLACK, outlineWidth: 2,
          heightReference: Cesium.HeightReference.CLAMP_TO_GROUND,
          disableDepthTestDistance: 1e5
        }
      });
      visitEntities[v[0]] = ent;
      dayEntities.push(ent);
    });

    (m.acts || []).forEach(function (a) {
      actEnds[a[0]] = [a[1], a[2], a[3], a[4]];
    });

    if (all.length === 0) { viewer.scene.requestRender(); return; }

    var sphere = Cesium.BoundingSphere.fromPoints(all);
    sphere.radius = Math.max(sphere.radius, 300);
    if (!hasFlown) {
      // 처음 열 때는 지구 전체에서 날아 내려오지 않는다: 그날 위쪽에서 시작해 지나가는 타일을 줄인다
      // (decisions.md 9절 「카메라 이동」 — 미리 받기가 아니라 사용자가 연 그날의 화면이다).
      var start = Math.max(sphere.radius * 6, 15000);
      viewer.camera.lookAt(sphere.center, new Cesium.HeadingPitchRange(0, -Cesium.Math.PI_OVER_TWO, start));
      viewer.camera.lookAtTransform(Cesium.Matrix4.IDENTITY);
      hasFlown = true;
    }
    flyToSphere(sphere, Cesium.Math.toRadians(-45), 0, !!m.instant);
  }

  function select(ent) {
    if (selected) { selected.point.color = POINT; selected.point.pixelSize = 11; }
    selected = ent || null;
    if (selected) { selected.point.color = POINT_SELECTED; selected.point.pixelSize = 17; }
  }

  function flyToItem(m) {
    var i = m.i, sphere;
    if (visitEntities[i]) {
      var ent = visitEntities[i];
      select(ent);
      var p = ent.position.getValue(viewer.clock.currentTime);
      sphere = new Cesium.BoundingSphere(p, 250);
      flyToSphere(sphere, Cesium.Math.toRadians(-45), 1500, !!m.instant);
    } else if (actEnds[i]) {
      select(null);
      var e = actEnds[i];
      sphere = Cesium.BoundingSphere.fromPoints([
        Cesium.Cartesian3.fromDegrees(e[0] / E7, e[1] / E7),
        Cesium.Cartesian3.fromDegrees(e[2] / E7, e[3] / E7)
      ]);
      sphere.radius = Math.max(sphere.radius, 300);
      flyToSphere(sphere, Cesium.Math.toRadians(-45), 0, !!m.instant);
    }
  }

  function onMessage(ev) {
    var m;
    try { m = JSON.parse(ev.data); } catch (e) { return; }
    if (!m || typeof m.t !== 'string') return;
    try {
      if (m.t === 'init') { if (!viewer) create(m); }
      else if (!viewer) return;
      else if (m.t === 'day') applyDay(m);
      else if (m.t === 'fly') flyToItem(m);
    } catch (e) {
      post({ t: 'status', s: 'error' });
    }
  }

  if (bridge) {
    bridge.onmessage = onMessage;
    post({ t: 'ready' });
  }
})();
