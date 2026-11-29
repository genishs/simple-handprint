package com.sgshs.simple.handprint.core.tools

import com.sgshs.simple.handprint.core.parse.Activity
import com.sgshs.simple.handprint.core.parse.ExportSink
import com.sgshs.simple.handprint.core.parse.PathPoint
import com.sgshs.simple.handprint.core.parse.Visit
import java.util.Arrays

/**
 * 한 파일 안에서 합치기 키가 겹치는 기록의 수를 센다(진단 전용, decisions.md 6절 규칙 6).
 * 앱의 가져오기는 이걸 쓰지 않는다 — 앱은 DB 의 `lastImportId` 로 센다.
 *
 * 키(와 값)를 **64비트 해시**로만 모은다. 기록 하나에 8~16바이트라 수백만 건도 작은 힙에 들어간다.
 * 해시 충돌로 서로 다른 키를 같다고 셀 확률은 1천만 건에서도 1e-5 쯤이라 진단에는 무시한다.
 *
 * - 「같은 값」 겹침: 먼저 나온 것과 값까지 같은 것의 수. 「다른 값」 겹침(키 충돌): 값이 다른 것의 수.
 *   둘 다 **먼저 나온 것을 뺀** 나머지 수다(합성 생성기의 정의와 같다).
 * - 경로 점은 키가 곧 내용이라 겹침은 늘 「같은 값」이다.
 * - 값은 출력하지 않는다. 결과는 건수뿐이다.
 */
class KeyOverlapCounter : ExportSink {
    class Result(
        val visitSame: Long,
        val visitDifferent: Long,
        val activitySame: Long,
        val activityDifferent: Long,
        val pathPointSame: Long,
    )

    private val visitKeys = Pairs()
    private val activityKeys = Pairs()
    private var pointKeys = LongArray(1024)
    private var pointCount = 0

    override fun onVisits(batch: List<Visit>) {
        for (v in batch) {
            val key = mix(mix(mix(SEED_VISIT, v.startUtcMs), v.endUtcMs), v.hierarchyLevel.toLong())
            var value = mix(SEED_VALUE, v.startOffsetMinutes.toLong())
            value = mix(value, v.endOffsetMinutes.toLong())
            value = mix(value, hashString(v.placeId))
            value = mix(value, hashString(v.semanticType))
            value = mix(value, (v.latE7.toLong() shl 32) xor (v.lngE7.toLong() and 0xFFFF_FFFFL))
            value = mix(value, bits(v.probability))
            value = mix(value, bits(v.candidateProbability))
            visitKeys.add(key, value)
        }
    }

    override fun onActivities(batch: List<Activity>) {
        for (a in batch) {
            val key = mix(mix(SEED_ACTIVITY, a.startUtcMs), a.endUtcMs)
            var value = mix(SEED_VALUE, a.startOffsetMinutes.toLong())
            value = mix(value, a.endOffsetMinutes.toLong())
            value = mix(value, (a.startLatE7.toLong() shl 32) xor (a.startLngE7.toLong() and 0xFFFF_FFFFL))
            value = mix(value, (a.endLatE7.toLong() shl 32) xor (a.endLngE7.toLong() and 0xFFFF_FFFFL))
            value = mix(value, bits(a.distanceMeters))
            value = mix(value, hashString(a.mode))
            value = mix(value, bits(a.modeProbability))
            value = mix(value, bits(a.probability))
            value = mix(value, a.parkingLatE7?.toLong() ?: Long.MIN_VALUE)
            value = mix(value, a.parkingLngE7?.toLong() ?: Long.MIN_VALUE)
            value = mix(value, a.parkingUtcMs ?: Long.MIN_VALUE)
            activityKeys.add(key, value)
        }
    }

    override fun onPathPoints(batch: List<PathPoint>) {
        for (p in batch) {
            if (pointCount == pointKeys.size) pointKeys = Arrays.copyOf(pointKeys, pointKeys.size + pointKeys.size / 2)
            pointKeys[pointCount++] = mix(mix(mix(SEED_POINT, p.timeUtcMs), p.latE7.toLong()), p.lngE7.toLong())
        }
    }

    /** 다 읽은 뒤 한 번 부른다. 모은 해시를 정렬하므로 호출 뒤에는 더 받지 않는다. */
    fun result(): Result {
        val (visitSame, visitDifferent) = visitKeys.overlaps()
        val (activitySame, activityDifferent) = activityKeys.overlaps()
        Arrays.sort(pointKeys, 0, pointCount)
        var same = 0L
        for (i in 1 until pointCount) if (pointKeys[i] == pointKeys[i - 1]) same++
        return Result(visitSame, visitDifferent, activitySame, activityDifferent, same)
    }

    /** (키 해시, 값 해시) 쌍을 순서대로 쌓는다. 정렬은 색인(IntArray)만 옮긴다. */
    private class Pairs {
        private var keys = LongArray(1024)
        private var values = LongArray(1024)
        private var n = 0

        fun add(key: Long, value: Long) {
            if (n == keys.size) {
                val size = keys.size + keys.size / 2
                keys = Arrays.copyOf(keys, size)
                values = Arrays.copyOf(values, size)
            }
            keys[n] = key
            values[n] = value
            n++
        }

        /** (같은 값 겹침, 다른 값 겹침). 같은 키 안에서 먼저 나온 것(작은 번호)을 기준으로 삼는다. */
        fun overlaps(): Pair<Long, Long> {
            val order = sortedOrder()
            var same = 0L
            var different = 0L
            var i = 0
            while (i < n) {
                val first = order[i]
                var j = i + 1
                while (j < n && keys[order[j]] == keys[first]) {
                    if (values[order[j]] == values[first]) same++ else different++
                    j++
                }
                i = j
            }
            return same to different
        }

        /** 키 순, 같은 키면 번호 순(먼저 나온 것이 앞)인 번호 배열. 바닥부터 합치는 정렬이라 안정적이고 객체를 만들지 않는다. */
        private fun sortedOrder(): IntArray {
            var src = IntArray(n) { it }
            var dst = IntArray(n)
            var width = 1
            while (width < n) {
                var lo = 0
                while (lo < n) {
                    val mid = minOf(lo + width, n)
                    val hi = minOf(lo + 2 * width, n)
                    var a = lo
                    var b = mid
                    var k = lo
                    while (a < mid && b < hi) {
                        // 같은 키면 왼쪽(번호가 작은) 쪽이 먼저: 안정 정렬
                        dst[k++] = if (keys[src[b]] < keys[src[a]]) src[b++] else src[a++]
                    }
                    while (a < mid) dst[k++] = src[a++]
                    while (b < hi) dst[k++] = src[b++]
                    lo = hi
                }
                val t = src
                src = dst
                dst = t
                width *= 2
            }
            return src
        }
    }

    private companion object {
        const val SEED_VISIT = 0x5649_5349_5400_0001L
        const val SEED_ACTIVITY = 0x4143_5449_5600_0002L
        const val SEED_POINT = 0x5054_0000_0000_0003L
        const val SEED_VALUE = 0x5641_4C55_4500_0004L

        /** splitmix64 마무리 함수로 섞는다. */
        fun mix(h: Long, v: Long): Long {
            var z = (h xor v) + -7046029254386353131L
            z = (z xor (z ushr 30)) * -4658895280553007687L
            z = (z xor (z ushr 27)) * -7723592293110705685L
            return z xor (z ushr 31)
        }

        fun bits(d: Double?): Long = java.lang.Double.doubleToLongBits(d ?: Double.NaN)

        /** FNV-1a 64 비트에 길이를 섞는다. 없으면 상수. */
        fun hashString(s: String?): Long {
            if (s == null) return 0x1234_5678_9ABC_DEF0L
            var h = -3750763034362895579L
            for (c in s) {
                h = (h xor c.code.toLong()) * 1099511628211L
            }
            return mix(h, s.length.toLong())
        }
    }
}
