package com.sgshs.simple.handprint.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.merge.InMemoryDb
import com.sgshs.simple.handprint.core.merge.KindCounts
import com.sgshs.simple.handprint.core.merge.Merger
import com.sgshs.simple.handprint.core.parse.Activity
import com.sgshs.simple.handprint.core.parse.PathPoint
import com.sgshs.simple.handprint.core.parse.Visit
import com.sgshs.simple.handprint.importer.activityOf
import com.sgshs.simple.handprint.importer.pointOf
import com.sgshs.simple.handprint.importer.visitOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Random

/**
 * **차분 시험**: 같은 입력을 메모리 표([InMemoryDb], 규칙의 기준 구현)와 Room(진짜 SQLite)에 나란히 넣고, 매번 결과가 같은지 본다.
 * `MergerTest`(메모리)와 `MergeDbTest`(Room)는 각자 정해 둔 시나리오만 본다. 이 시험은 난수로 시나리오를 만들어 **둘이 서로 어긋나는 틈**을 찾는다
 * (T5 검증이 이 방식으로 SQL 쪽 어긋남이 없음을 확인했다).
 *
 * 시나리오(시드마다): 작은 키 풀에서 값 변형이 섞인 기록을 무작위 순서·되풀이로 여러 번 가져온다. 키 겹침(파일 내 중복·키 충돌), 값 갱신,
 * 같은 시작·끝의 단계 0/1·없음(-1) 방문, 사이사이에 앱 안에서 지운 기록(되살리지 않는다)이 다 나온다. 매 가져오기 뒤에 건수 5칸과
 * 표 전체(값·지움 표시·첫/마지막 가져오기 id·**들어간 순서**)와 **장소(`place`) 표**를 견준다. 값은 전부 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class MergeDifferentialTest {
    private lateinit var db: AppDatabase

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() {
        db.close()
    }

    private val t0 = 1_741_564_800_000L
    private val hour = 3_600_000L

    private fun visitAt(rnd: Random): Visit {
        val k = rnd.nextInt(10)
        val level = intArrayOf(0, 1, -1)[k % 3]
        val variant = rnd.nextInt(3)
        return Visit(
            t0 + (k / 3) * 2 * hour, t0 + (k / 3) * 2 * hour + hour, 540, 540, 20250310, 20250310, level,
            if (variant == 2) null else "SYNTH-${rnd.nextInt(3)}", 375_000_000 + variant, 1_269_000_000, "T$variant", 0.5 + variant / 10.0, 0.25,
        )
    }

    private fun activityAt(rnd: Random): Activity {
        val k = rnd.nextInt(6)
        val variant = rnd.nextInt(3)
        return Activity(
            t0 + k * hour, t0 + k * hour + hour / 2, 540, 540, 20250310, 20250310, 375_000_000, 1_269_000_000, 375_100_000, 1_269_100_000,
            100.0 * variant, if (variant == 0) null else "WALKING", 0.7, 0.6, if (variant == 2) 7 else null, if (variant == 2) 8 else null, null,
        )
    }

    private fun pointAt(rnd: Random): PathPoint {
        val k = rnd.nextInt(12)
        val variant = rnd.nextInt(2)
        return PathPoint(t0 + (k / 2) * 60_000L, 375_000_000 + k % 2, 1_269_000_000, 540 + variant * 60, 20250310 + variant)
    }

    private fun counts(c: KindCounts) = listOf(c.new, c.updated, c.unchanged, c.inFileDup, c.keyConflict)

    private fun roomVisits(): List<Any> {
        val googleIds = db.placeDao().all().associate { it.id to it.googlePlaceId }
        return db.visitDao().all().map { listOf(visitOf(it, it.placeRef?.let(googleIds::getValue)), it.deletedAt != null, it.firstImportId, it.lastImportId) }
    }

    private fun roomActivities(): List<Any> = db.activityDao().all().map { listOf(activityOf(it), it.deletedAt != null, it.firstImportId, it.lastImportId) }

    /**
     * 장소 표(T6 검증 nit 9): `place` 는 합치기 규칙(메모리 표)에 없는 SQL 쪽 부수 효과라 표를 직접 견줄 수 없다. 대신 **기준에서 도출한 기대값**과 견준다:
     * 장소 ID 는 방문이 실제로 들어가거나 갱신될 때만 만들어진다 → 기대 집합 = 지금까지 기준 표의 방문 행이 한 번이라도 가졌던 장소 ID(누적).
     * 겹쳐서 버려진 기록(파일 내 중복·키 충돌)의 장소 ID 로 쓸모없는 `place` 행(orphan)이 생기면 그 라운드에서 집합이 어긋난다. 모든 방문의 `placeRef` 는 실제 장소를 가리켜야 한다.
     */
    private fun roomPlaceIds(): Set<String> = db.placeDao().all().map { it.googlePlaceId }.toSet()

    private fun roomPoints(): List<Any> = db.pathPointDao().all().map { listOf(pointOf(it), it.lastImportId) }

    private fun memVisits(m: InMemoryDb): List<Any> = m.visits.rows.values.map { listOf(it.value, it.deletedAt != null, it.firstImportId, it.lastImportId) }
    private fun memActivities(m: InMemoryDb): List<Any> = m.activities.rows.values.map { listOf(it.value, it.deletedAt != null, it.firstImportId, it.lastImportId) }
    private fun memPoints(m: InMemoryDb): List<Any> = m.pathPoints.rows.values.map { listOf(it.value, it.lastImportId) }

    @Test
    fun roomAndTheInMemoryRulesAgreeOnEveryRandomScenario() {
        var conflicts = 0L
        var placeIdsSeen = 0L
        var updates = 0L
        var dups = 0L
        for (seed in 1L..SEEDS) {
            db.clearAllTables()
            val rnd = Random(seed)
            val mem = InMemoryDb()
            val expectedPlaceIds = HashSet<String>()
            var clock = 1_000L
            for (round in 1..ROUNDS) {
                val vs = List(rnd.nextInt(16)) { visitAt(rnd) }
                val acts = List(rnd.nextInt(10)) { activityAt(rnd) }
                val pts = List(rnd.nextInt(30)) { pointAt(rnd) }
                val expected = mem.import { m ->
                    m.mergeVisits(vs); m.mergeActivities(acts); m.mergePathPoints(pts)
                }
                val actual: Merger = db.mergeImport(mem.lastImportId, clock = { clock++ }) { m ->
                    m.mergeVisits(vs); m.mergeActivities(acts); m.mergePathPoints(pts); m
                }
                val where = "seed=$seed round=$round"
                assertEquals("방문 건수 $where", counts(expected.visits), counts(actual.visits))
                assertEquals("이동 건수 $where", counts(expected.activities), counts(actual.activities))
                assertEquals("경로 점 건수 $where", counts(expected.pathPoints), counts(actual.pathPoints))
                assertEquals("방문 표 $where", memVisits(mem), roomVisits())
                assertEquals("이동 표 $where", memActivities(mem), roomActivities())
                assertEquals("경로 점 표(들어간 순서 포함) $where", memPoints(mem), roomPoints())
                mem.visits.rows.values.forEach { r -> r.value.placeId?.let { expectedPlaceIds += it } }
                assertEquals("장소 표(쓸모없는 place 행 없음) $where", expectedPlaceIds, roomPlaceIds())
                assertEquals("장소 행은 장소 ID 마다 하나 $where", expectedPlaceIds.size.toLong(), db.placeDao().count())
                placeIdsSeen += expectedPlaceIds.size
                conflicts += expected.visits.keyConflict + expected.activities.keyConflict
                updates += expected.visits.updated + expected.activities.updated + expected.pathPoints.updated
                dups += expected.visits.inFileDup + expected.pathPoints.inFileDup

                // 앱 안에서 지운 기록: 둘 다에서 같은 행을 지움 표시한다(다음 가져오기가 되살리지 않는지 본다).
                if (rnd.nextInt(3) == 0 && mem.visits.size > 0) {
                    val row = mem.visits.rows.entries.elementAt(rnd.nextInt(mem.visits.size))
                    mem.visits.markDeleted(row.value.value, 5L)
                    val k = row.key
                    db.visitDao().markDeleted(db.visitDao().all().first { it.startUtcMs == k.startUtcMs && it.endUtcMs == k.endUtcMs && it.hierarchyLevel == k.hierarchyLevel }.id, 5L)
                }
                if (rnd.nextInt(3) == 0 && mem.activities.size > 0) {
                    val row = mem.activities.rows.entries.elementAt(rnd.nextInt(mem.activities.size))
                    mem.activities.markDeleted(row.value.value, 5L)
                    val k = row.key
                    db.activityDao().markDeleted(db.activityDao().all().first { it.startUtcMs == k.startUtcMs && it.endUtcMs == k.endUtcMs }.id, 5L)
                }
            }
        }
        // 시나리오가 규칙의 구석을 실제로 건드렸는지(시험이 헛돌지 않는지)
        assertTrue("키 충돌이 나왔다: $conflicts", conflicts > 0)
        assertTrue("갱신이 나왔다: $updates", updates > 0)
        assertTrue("파일 내 중복이 나왔다: $dups", dups > 0)
        assertTrue("장소가 실제로 만들어졌다: $placeIdsSeen", placeIdsSeen > 0)
    }

    private companion object {
        const val SEEDS = 300L
        const val ROUNDS = 6
    }
}
