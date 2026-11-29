package com.sgshs.simple.handprint.core.synthetic

import java.io.OutputStream
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Random

/**
 * 손으로 짠 작은 고정 표본. 모든 값은 지어낸 것이다(서울시청 둘레, 장소 ID 는 `SYNTH…`).
 * 생성기와 같은 출력기·세는 코드를 써서, 파일과 기대 건수가 어긋나지 않는다.
 */
object SyntheticSamples {
    private const val OFFSET = 540
    private val DAY0 = LocalDate.of(2025, 3, 10).atStartOfDay().toEpochSecond(ZoneOffset.ofTotalSeconds(OFFSET * 60)) * 1000L

    /** 가상의 하루(현지 0시 기준)의 시각(UTC 밀리초). */
    private fun at(h: Int, m: Int, s: Int = 0, ms: Int = 0): Long = DAY0 + h * 3_600_000L + m * 60_000L + s * 1000L + ms

    private val CITY_HALL = Pt(375_663_000, 1_269_779_000)

    private fun visit(
        start: Long,
        end: Long,
        level: Int?,
        placeId: String,
        loc: Pt = CITY_HALL,
        type: String = "UNKNOWN",
    ) = VisitSpec(start, end, OFFSET, OFFSET, level, 0.9, placeId, type, 0.8, loc)

    private fun activity(
        start: Long,
        end: Long,
        type: String,
        distance: Double,
        from: Pt = CITY_HALL,
        to: Pt = Pt(375_700_000, 1_269_900_000),
    ) = ActivitySpec(start, end, OFFSET, OFFSET, from, to, distance, type, 0.85, null, null)

    private class Ctx(val j: JsonOut, val st: SyntheticStats, val em: SegmentEmitter)

    private fun begin(out: OutputStream): Ctx {
        val st = SyntheticStats()
        val j = JsonOut(out)
        val em = SegmentEmitter(j, st, OFFSET)
        j.beginObject()
        j.name("semanticSegments")
        j.beginArray()
        return Ctx(j, st, em)
    }

    private fun finish(c: Ctx, seed: Long, rawCount: Int): SyntheticStats {
        val j = c.j
        j.endArray()
        j.name("rawSignals")
        j.beginArray()
        RawSignals(Random(seed), j, c.st, SyntheticConfig(startDate = LocalDate.of(2025, 3, 10))).write(rawCount) { false }
        j.endArray()
        j.name("userLocationProfile")
        UserProfile(Random(seed + 1), j).write()
        j.endObject()
        j.flush()
        c.st.bytes = j.bytes
        return c.st
    }

    /** 구간 종류마다 하나씩, 가장 작은 정상 파일(시각 순). */
    fun minimal(out: OutputStream): SyntheticStats {
        val ids = Random(101L)
        val c = begin(out)
        c.em.visit(visit(at(8, 0), at(9, 0), 0, synthId(ids), type = "HOME"))
        c.em.activity(activity(at(9, 0, 0, 500), at(9, 15, 0, 250), "IN_SUBWAY", 4200.5))
        c.em.path(
            at(9, 0, 0, 500),
            at(9, 15, 0, 250),
            listOf(
                PathPt(at(9, 1), Pt(375_664_000, 1_269_790_000)),
                PathPt(at(9, 5), Pt(375_680_000, 1_269_850_000)),
                PathPt(at(9, 10), Pt(375_690_000, 1_269_880_000)),
            ),
        )
        c.em.memory(at(9, 20), at(9, 20) + 2 * DAY_MS, OFFSET, OFFSET, listOf(synthId(ids)), 321)
        return finish(c, 101L, 3)
    }

    /**
     * **키 겹침 표본**(0.1-plan.md T3, 대형 파일에는 넣지 않는다). 한 파일 안에서:
     * ① 값까지 똑같은 visit 두 번 ② 키는 같고 `placeId` 가 다른 visit 두 번 ③ 키는 같고 거리가 다른 activity 두 번
     * ④ `hierarchyLevel` 이 없는 visit. 그리고 계획서 밖에 둘을 더 둔다:
     * ⑤ 값까지 똑같은 activity 두 번(활동의 「파일 내 중복」), ⑥ 경로 점: 같은 분·같은 좌표의 되풀이와 이웃 경로 구간에 걸친 같은 점
     * (같은 분·다른 좌표는 겹침이 아니다). 같은 시작·끝의 `hierarchyLevel` 0/1 방문 쌍도 하나 넣었다(키가 다르니 겹침이 아니다).
     */
    fun keyOverlap(out: OutputStream): SyntheticStats {
        val ids = Random(202L)
        val c = begin(out)
        val em = c.em
        val p1 = synthId(ids)
        val p2a = synthId(ids)
        val p2b = synthId(ids)
        val p3 = synthId(ids)
        val p4a = synthId(ids)
        val p4b = synthId(ids)

        // ① 값까지 같은 visit 두 번
        val v1 = visit(at(8, 0), at(9, 0), 0, p1, type = "HOME")
        em.visit(v1)
        em.visit(v1)
        // ② 키(시작·끝·단계)는 같고 placeId 만 다른 visit
        em.visit(visit(at(9, 10), at(10, 0), 0, p2a))
        em.visit(visit(at(9, 10), at(10, 0), 0, p2b))
        // ⑤ 값까지 같은 activity 두 번
        val a1 = activity(at(10, 0, 0, 250), at(10, 20, 0, 750), "WALKING", 1500.5)
        em.activity(a1)
        em.activity(a1)
        // ③ 키(시작·끝)는 같고 거리가 다른 activity
        em.activity(activity(at(10, 20, 30, 100), at(10, 40, 30, 900), "IN_SUBWAY", 8000.25))
        em.activity(activity(at(10, 20, 30, 100), at(10, 40, 30, 900), "IN_SUBWAY", 8100.75))
        // ④ hierarchyLevel 이 없는 visit
        em.visit(visit(at(10, 41), at(12, 0), null, p3))
        // 같은 시작·끝, 단계 0/1 (키가 다르니 겹침이 아니다)
        em.visit(visit(at(12, 10), at(13, 0), 0, p4a))
        em.visit(visit(at(12, 10), at(13, 0), 1, p4b, loc = Pt(375_663_400, 1_269_779_400)))
        // ⑥ 경로: 같은 분·다른 좌표, 같은 분·같은 좌표 되풀이, 이웃 구간에 걸친 같은 점
        val c0 = Pt(375_663_000, 1_269_779_000)
        val c1 = Pt(375_664_000, 1_269_780_000)
        val c1b = Pt(375_664_300, 1_269_780_300) // 같은 분, 다른 좌표
        val c2 = Pt(375_665_000, 1_269_781_000)
        val c3 = Pt(375_666_000, 1_269_782_000)
        val c4 = Pt(375_667_000, 1_269_783_000)
        em.path(
            at(13, 0, 10, 0),
            at(13, 5, 20, 0),
            listOf(
                PathPt(at(13, 1), c0),
                PathPt(at(13, 2), c1),
                PathPt(at(13, 2), c1b),
                PathPt(at(13, 3), c2),
                PathPt(at(13, 3), c2), // 같은 분·같은 좌표의 되풀이
            ),
        )
        em.path(
            at(13, 2, 58, 0),
            at(13, 7, 10, 0),
            listOf(PathPt(at(13, 3), c2), PathPt(at(13, 4), c3), PathPt(at(13, 5), c4)), // c2 는 앞 구간의 마지막 점과 같다
        )
        return finish(c, 202L, 3)
    }
}
