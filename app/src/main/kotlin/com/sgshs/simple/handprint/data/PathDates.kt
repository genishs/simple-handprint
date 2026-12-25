package com.sgshs.simple.handprint.data

import com.sgshs.simple.handprint.core.time.LocalDates
import com.sgshs.simple.handprint.core.time.OffsetSegment
import com.sgshs.simple.handprint.core.time.PathOffsets
import java.util.concurrent.Callable

/*
 * 저장된 경로 점의 오프셋·날짜를 다시 계산하는 절차(decisions.md 7절). 규칙은 core 의 PathOffsets 에 있고 여기는 읽고 쓰기만 한다.
 * DB 에 있는 값만 쓴다(원본 파일이 필요 없다). path_point 의 `offsetMin`·`localDate` 말고는 아무것도 바꾸지 않는다.
 */

/** `meta.pathOffsetRule` 의 값. 규칙 1 은 0.1 의 「앞 구간에서 물려받기」이고 저장된 적이 없다. */
const val PATH_OFFSET_RULE_VERSION = "2"

private const val PATH_DATES_BATCH = 5_000

/**
 * 모든 경로 점을 다시 계산하고 `meta.pathOffsetRule` 을 적는다(점이 하나도 없으면 아무것도 쓰지 않는다 — 비운 DB 는 새로 설치한 것과 같다).
 * **한 트랜잭션**이고, 이미 트랜잭션 안에서 부르면 그 트랜잭션의 일부가 된다
 * (가져오기·되살리기는 기록을 넣은 뒤 같은 트랜잭션에서 부른다). 백그라운드 스레드에서 부른다. 돌려 주는 값은 바꾼 점의 수다.
 *
 * @param checkCancelled 묶음마다 불린다. 여기서 던지면 트랜잭션이 통째로 되돌아간다(취소).
 */
fun AppDatabase.recalculatePathDates(checkCancelled: () -> Unit = {}, batchSize: Int = PATH_DATES_BATCH): Long = runInTransaction(
    Callable {
        val segments = ArrayList<OffsetSegment>()
        readSegments(segments, isActivity = false, checkCancelled, batchSize, visitDao()::segmentsAfter)
        readSegments(segments, isActivity = true, checkCancelled, batchSize, activityDao()::segmentsAfter)
        val offsets = PathOffsets(segments)

        val points = pathPointDao()
        var changed = 0L
        var afterTime = Long.MIN_VALUE
        var afterRowId = Long.MIN_VALUE
        while (true) {
            checkCancelled()
            val page = points.pageByTime(afterTime, afterRowId, batchSize)
            for (p in page) {
                val offset = offsets.offsetAt(p.timeUtcMs, p.offsetMin)
                val date = LocalDates.fromInstant(p.timeUtcMs, offset)
                if (offset != p.offsetMin || date != p.localDate) {
                    points.updateDate(p.rowId, offset, date)
                    changed++
                }
            }
            if (page.size < batchSize) break
            afterTime = page.last().timeUtcMs
            afterRowId = page.last().rowId
        }
        if (points.count() > 0) MetaStore(this).put(MetaStore.PATH_OFFSET_RULE, PATH_OFFSET_RULE_VERSION)
        changed
    },
)

/**
 * 아직 지금 규칙을 적용하지 않은 DB 면 [recalculatePathDates] 를 한 번 돌린다(앱을 시작할 때). 적용돼 있거나 점이 없으면 아무것도 하지 않고 `null`.
 * 확인과 계산이 한 트랜잭션이라 도중에 죽으면 표시도 남지 않는다.
 */
fun AppDatabase.recalculatePathDatesOnce(batchSize: Int = PATH_DATES_BATCH): Long? = runInTransaction(
    Callable<Long?> {
        val done = MetaStore(this).pathOffsetRule() == PATH_OFFSET_RULE_VERSION || pathPointDao().count() == 0L
        if (done) null else recalculatePathDates(batchSize = batchSize)
    },
)

private fun readSegments(
    into: MutableList<OffsetSegment>,
    isActivity: Boolean,
    checkCancelled: () -> Unit,
    batchSize: Int,
    read: (afterRowId: Long, limit: Int) -> List<SegmentRow>,
) {
    var after = Long.MIN_VALUE
    while (true) {
        checkCancelled()
        val page = read(after, batchSize)
        for (s in page) into.add(OffsetSegment(s.startUtcMs, s.endUtcMs, s.startOffsetMin, s.endOffsetMin, isActivity))
        if (page.size < batchSize) return
        after = page.last().rowId
    }
}
