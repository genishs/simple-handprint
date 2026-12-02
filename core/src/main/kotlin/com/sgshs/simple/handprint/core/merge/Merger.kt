package com.sgshs.simple.handprint.core.merge

import com.sgshs.simple.handprint.core.parse.Activity
import com.sgshs.simple.handprint.core.parse.ExportSink
import com.sgshs.simple.handprint.core.parse.PathPoint
import com.sgshs.simple.handprint.core.parse.Visit

enum class MergeOutcome { NEW, UPDATED, UNCHANGED, IN_FILE_DUP, KEY_CONFLICT }

/** 한 종류의 합치기 결과 건수. 기록 하나는 정확히 한 칸에 들어간다. */
class KindCounts {
    var new = 0L
        private set
    var updated = 0L
        private set
    var unchanged = 0L
        private set
    var inFileDup = 0L
        private set
    var keyConflict = 0L
        private set

    val total: Long get() = new + updated + unchanged + inFileDup + keyConflict

    internal fun add(outcome: MergeOutcome) {
        when (outcome) {
            MergeOutcome.NEW -> new++
            MergeOutcome.UPDATED -> updated++
            MergeOutcome.UNCHANGED -> unchanged++
            MergeOutcome.IN_FILE_DUP -> inFileDup++
            MergeOutcome.KEY_CONFLICT -> keyConflict++
        }
    }

    override fun toString() = "KindCounts(new=$new, updated=$updated, unchanged=$unchanged, inFileDup=$inFileDup, keyConflict=$keyConflict)"
}

/** 종류별 규칙. 다른 것은 「같은 파일에서 키는 같고 값이 다른」 기록을 어떻게 세느냐와 값 비교뿐이다. */
class MergeRules<T : Any>(
    /** 같은 파일 안 키 겹침에서 값이 다르면 「키 충돌」로 센다. `false` 면 늘 「파일 내 중복」이다(경로 점: 키가 곧 내용). */
    val valueDifferenceIsConflict: Boolean,
    val sameValue: (T, T) -> Boolean,
) {
    companion object {
        val VISIT = MergeRules<Visit>(true) { a, b -> a.sameValue(b) }
        val ACTIVITY = MergeRules<Activity>(true) { a, b -> a.sameValue(b) }
        val PATH_POINT = MergeRules<PathPoint>(false) { a, b -> a.sameValue(b) }
    }
}

/**
 * 한 번의 가져오기를 DB 에 합친다(decisions.md 6절 규칙 1~6). 규칙은 여기 한 곳에 있고, 저장소는 [MergeTable] 로 갈아 끼운다.
 *
 * 기록 하나마다:
 * 1. [MergeTable.insertIfAbsent] 가 `true` → **새로**.
 * 2. 아니면 기존 행을 찾는다.
 * 3. 기존 행의 `lastImportId` 가 **이번 가져오기**면 같은 파일 안에서 이미 본 키다(규칙 6): 쓰지 않고, 값까지 같으면 **파일 내 중복**, 다르면 **키 충돌**
 *    (경로 점은 늘 파일 내 중복). 먼저 나온 것이 이기므로 같은 파일을 다시 넣어도 결과가 같다.
 * 4. 아니면 이전 가져오기에서 온 행이다. 삭제 표시(`deletedAt`)가 있으면 **되살리지 않는다**(규칙 4): `lastImportId` 만 고치고 **변화 없음**으로 센다
 *    (값이 달라도 갱신으로 세지 않는다 — 고친 것이 없다). 값이 같으면 `lastImportId` 만 고치고 **변화 없음**. 다르면 값을 고쳐 **갱신**(`id` 유지).
 *
 * 삭제 표시 행도 `lastImportId` 는 고치므로, 같은 파일에서 그 키를 또 만나면 일반 행과 같은 길(3번)로 센다. 이때 값은 저장된 값과 견준다.
 * 호출하는 쪽이 트랜잭션을 연다: 한 파일 = 한 트랜잭션. 이 객체는 한 가져오기마다 새로 만든다. 스레드 안전하지 않다.
 */
class Merger(
    private val importId: String,
    private val visitTable: MergeTable<Visit>,
    private val activityTable: MergeTable<Activity>,
    private val pathPointTable: MergeTable<PathPoint>,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val visits = KindCounts()
    val activities = KindCounts()
    val pathPoints = KindCounts()

    fun mergeVisits(batch: List<Visit>) {
        for (v in batch) visits.add(mergeOne(visitTable, MergeRules.VISIT, v))
    }

    fun mergeActivities(batch: List<Activity>) {
        for (a in batch) activities.add(mergeOne(activityTable, MergeRules.ACTIVITY, a))
    }

    fun mergePathPoints(batch: List<PathPoint>) {
        for (p in batch) pathPoints.add(mergeOne(pathPointTable, MergeRules.PATH_POINT, p))
    }

    /** 파서([ExportSink])에 바로 꽂는다. 호출하는 쪽이 트랜잭션 안에서 파서를 돌려야 한다. */
    fun asSink(): ExportSink = object : ExportSink {
        override fun onVisits(batch: List<Visit>) = mergeVisits(batch)
        override fun onActivities(batch: List<Activity>) = mergeActivities(batch)
        override fun onPathPoints(batch: List<PathPoint>) = mergePathPoints(batch)
    }

    private fun <T : Any> mergeOne(table: MergeTable<T>, rules: MergeRules<T>, item: T): MergeOutcome {
        val now = clock()
        if (table.insertIfAbsent(item, importId, now)) return MergeOutcome.NEW
        // 값은 메시지에 싣지 않는다.
        val existing = table.find(item) ?: throw IllegalStateException("키가 겹쳐 무시됐는데 기존 행을 찾지 못했다")
        if (existing.lastImportId == importId) {
            return if (rules.valueDifferenceIsConflict && !rules.sameValue(existing.value, item)) MergeOutcome.KEY_CONFLICT else MergeOutcome.IN_FILE_DUP
        }
        if (existing.deleted || rules.sameValue(existing.value, item)) {
            table.touch(item, importId)
            return MergeOutcome.UNCHANGED
        }
        table.update(item, importId, now)
        return MergeOutcome.UPDATED
    }
}
