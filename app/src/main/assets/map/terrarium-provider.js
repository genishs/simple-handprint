/*
 * terrarium-provider.js — CesiumJS terrain provider for the AWS "Terrain Tiles" (Mapzen terrarium PNG).
 * Cesium ion is not used. Plain script: needs the global `Cesium` (Cesium.js is loaded before this file).
 * Copyright (c) simple-handprint contributors. MIT License (see the LICENSE file at the repository root).
 *
 *   var terrain = createTerrariumTerrainProvider({
 *     urlTemplate: '<terrain tile url with {z}/{x}/{y}>',   // the app passes it in (MapConfig.kt is the only place that knows the host)
 *     samples: 65,       // grid points per tile edge (33 = lighter mesh, 65 = Cesium standard)
 *     cacheTiles: 150    // decoded 256x256 Float32 tiles kept in memory (about 262 KB each)
 *   });
 *
 * How it works (docs/tech/decisions.md section 9, "지형: terrarium 해석")
 *  - Terrarium PNG: height(m) = R*256 + G + B/256 - 32768. The tile grid is Web Mercator XYZ (y = 0 is north),
 *    the same as Cesium's WebMercatorTilingScheme, so a Cesium tile (level, x, y) maps 1:1.
 *  - Seams: Cesium heightmap tiles must share their edge samples with their neighbours, but the source PNGs do not
 *    (pixel k covers [k, k+1)). So every grid point is bilinearly interpolated in *global* pixel space at zoom zs, and a point on
 *    a tile edge reads pixels from the neighbour PNG. Both tiles then compute the identical value at the shared edge -> no cracks.
 *    That is why the number of PNG requests is about 3 times the number of heightmaps.
 *  - The source's maximum zoom is 15. Cesium levels above 15 sample zoom-15 pixels (bilinear oversampling).
 *  - A source tile that cannot be fetched becomes a flat 0 m tile; the map as a whole never fails because of it.
 *  - The same PNG is never fetched twice: an LRU cache of decoded tiles plus merging of identical in-flight requests.
 *  - Requests are plain cross-origin fetch() calls without cookies and without a Referer (S3 sends Access-Control-Allow-Origin: *).
 *    Nothing here logs a URL or a coordinate.
 */
(function (global) {
  'use strict';
  var TILE = 256;
  var SRC_MAX_ZOOM = 15;

  function createTerrariumTerrainProvider(opts) {
    var Cesium = global.Cesium;
    var urlTemplate = opts.urlTemplate;
    var N = opts.samples || 65;
    var maxCache = opts.cacheTiles || 150;
    var srcMaxZoom = opts.sourceMaxZoom || SRC_MAX_ZOOM;
    var stats = { fetched: 0, failed: 0, cacheHits: 0, heightmaps: 0 };
    var onFailure = opts.onFailure || function () {};

    var cache = new Map();     // key -> Float32Array(256*256)   (a Map keeps insertion order => LRU)
    var inflight = new Map();  // key -> Promise<Float32Array>

    function key(z, x, y) { return z + '/' + x + '/' + y; }

    function loadTile(z, x, y) {
      var k = key(z, x, y);
      var hit = cache.get(k);
      if (hit) { cache.delete(k); cache.set(k, hit); stats.cacheHits++; return Promise.resolve(hit); }
      var p = inflight.get(k);
      if (p) return p;
      var url = urlTemplate.replace('{z}', z).replace('{x}', x).replace('{y}', y);
      p = fetch(url, { mode: 'cors', credentials: 'omit', referrerPolicy: 'no-referrer' })
        .then(function (r) { if (!r.ok) throw new Error('HTTP ' + r.status); return r.blob(); })
        .then(function (b) {
          return createImageBitmap(b, { premultiplyAlpha: 'none', colorSpaceConversion: 'none' });
        })
        .then(function (bmp) {
          var cv = (typeof OffscreenCanvas !== 'undefined') ? new OffscreenCanvas(TILE, TILE)
                                                            : Object.assign(document.createElement('canvas'), { width: TILE, height: TILE });
          var ctx = cv.getContext('2d', { willReadFrequently: true });
          ctx.drawImage(bmp, 0, 0);
          if (bmp.close) bmp.close();
          var d = ctx.getImageData(0, 0, TILE, TILE).data;
          var h = new Float32Array(TILE * TILE);
          for (var i = 0, j = 0; i < h.length; i++, j += 4) {
            h[i] = d[j] * 256 + d[j + 1] + d[j + 2] / 256 - 32768;
          }
          stats.fetched++;
          return h;
        })
        .catch(function () {
          stats.failed++;
          try { onFailure(stats); } catch (e) { /* the page callback must never break a tile */ }
          return new Float32Array(TILE * TILE);   // flat 0 m
        })
        .then(function (h) {
          inflight.delete(k);
          cache.set(k, h);
          while (cache.size > maxCache) cache.delete(cache.keys().next().value);
          return h;
        });
      inflight.set(k, p);
      return p;
    }

    function callback(cx, cy, level) {
      var zs = Math.min(level, srcMaxZoom);
      var W = TILE * Math.pow(2, zs - level);           // tile width in source pixels (256, or less above zoom 15)
      var gx0 = cx * W, gy0 = cy * W;                   // global pixel origin at zoom zs
      var span = W / (N - 1);
      var nTiles = Math.pow(2, zs);

      // source tiles needed: floor(u - 0.5) and one more, per axis
      function axisTiles(g0) {
        var a = Math.floor(g0 - 0.5), b = Math.floor(g0 + W - 0.5) + 1;
        var lo = Math.floor(a / TILE), hi = Math.floor(b / TILE), out = [];
        for (var t = lo; t <= hi; t++) out.push(t);
        return out;
      }
      var txs = axisTiles(gx0), tys = axisTiles(gy0);
      var jobs = [], index = [];
      txs.forEach(function (tx) {
        tys.forEach(function (ty) {
          var wx = ((tx % nTiles) + nTiles) % nTiles;           // wrap east-west
          var cyy = Math.min(Math.max(ty, 0), nTiles - 1);       // clamp at the poles
          index.push(tx + ',' + ty);
          jobs.push(loadTile(zs, wx, cyy));
        });
      });

      return Promise.all(jobs).then(function (tiles) {
        var map = {};
        for (var i = 0; i < index.length; i++) map[index[i]] = tiles[i];

        function px(gx, gy) {                     // height at a global integer pixel
          var tx = Math.floor(gx / TILE), ty = Math.floor(gy / TILE);
          var t = map[tx + ',' + ty];
          return t[(gy - ty * TILE) * TILE + (gx - tx * TILE)];
        }
        var out = new Float32Array(N * N);
        for (var r = 0; r < N; r++) {
          var fy = gy0 + r * span - 0.5;
          var y0 = Math.floor(fy), wy = fy - y0;
          for (var c = 0; c < N; c++) {
            var fx = gx0 + c * span - 0.5;
            var x0 = Math.floor(fx), wx = fx - x0;
            out[r * N + c] =
              px(x0, y0) * (1 - wx) * (1 - wy) + px(x0 + 1, y0) * wx * (1 - wy) +
              px(x0, y0 + 1) * (1 - wx) * wy + px(x0 + 1, y0 + 1) * wx * wy;
          }
        }
        stats.heightmaps++;
        return out;
      });
    }

    var provider = new Cesium.CustomHeightmapTerrainProvider({
      callback: callback,
      width: N,
      height: N,
      tilingScheme: new Cesium.WebMercatorTilingScheme()
      // No `credit`: the attribution is drawn by the app, over the map (decisions.md section 9, "출처 표시").
    });
    provider.__stats = stats;
    return provider;
  }

  global.createTerrariumTerrainProvider = createTerrariumTerrainProvider;
})(typeof window !== 'undefined' ? window : globalThis);
