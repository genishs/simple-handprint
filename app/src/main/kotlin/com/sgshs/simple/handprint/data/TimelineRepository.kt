package com.sgshs.simple.handprint.data

import com.sgshs.simple.handprint.core.time.LocalDates
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 화면이 기록을 읽는 곳(0.1-plan.md T8). DAO 는 일부러 blocking 이라 여기서 IO 로 감싼다(메인 스레드에서 DB 를 읽지 않는다).
 *
 * **화면에 가는 모델에는 좌표·장소 ID 가 없다.** 하루 목록은 장소 종류·시각·머문 시간·이동 수단·거리만 보인다(장소 이름이 없다 — decisions.md 4절).
 * 좌표는 지도(T9)가 따로 읽는다. 모든 모델의 `toString` 은 값을 싣지 않는다(로그·예외 메시지로 새지 않게, decisions.md 11절).
 */
class TimelineRepository(private val db: AppDatabase, private val io: CoroutineDispatcher = Dispatchers.IO) {

    suspend fun overview(): Overview = withContext(io) { overviewBlocking() }

    suspend fun monthMarks(year: Int, month: Int): Set<Int> = withContext(io) { monthMarksBlocking(year, month) }

    suspend fun day(date: Int): DayData = withContext(io) { dayBlocking(date) }

    suspend fun history(): List<ImportRecordEntity> = withContext(io) { db.importRecordDao().newestFirst() }

    // ---- blocking 본체(시험·측정이 직접 부른다) ----

    fun overviewBlocking(): Overview {
        val v = db.visitDao()
        val a = db.activityDao()
        val p = db.pathPointDao()
        val first = listOfNotNull(v.firstDate(), a.firstDate(), p.firstDate()).minOrNull()
        val last = listOfNotNull(v.lastDate(), a.lastDate(), p.lastDate()).maxOrNull()
        return Overview(
            visits = v.countVisible(), activities = a.countVisible(), pathPoints = p.count(),
            firstDate = first, lastDate = last, lastImport = db.importRecordDao().lastDone(),
        )
    }

    /**
     * 달 `[year, month]` 에서 기록이 있는 날(`yyyyMMdd`). 하루를 넘기는 구간은 걸친 날 모두에 나온다(decisions.md 7절). 지운 기록은 뺀다.
     * 수만 건이어도 「서로 다른 (시작 날, 끝 날) 쌍」만 읽어 날수만큼의 행만 다룬다.
     */
    fun monthMarksBlocking(year: Int, month: Int): Set<Int> {
        val from = year * 10_000 + month * 100 + 1
        val to = year * 10_000 + month * 100 + LocalDates.daysInMonth(year, month)
        val marks = HashSet<Int>()
        val spans = db.visitDao().spansOverlapping(from, to) + db.activityDao().spansOverlapping(from, to)
        for (span in spans) {
            // 둘 다 같은 달 안으로 줄이면 날짜 정수가 하루씩 이어진다.
            for (d in maxOf(span.startDate, from)..minOf(span.endDate, to)) marks += d
        }
        marks += db.pathPointDao().datesIn(from, to)
        return marks
    }

    fun dayBlocking(date: Int): DayData {
        val visits = db.visitDao().onDate(date).map {
            VisitItem(
                it.startUtcMs, it.endUtcMs, it.startOffsetMin, it.endOffsetMin, it.startLocalDate, it.endLocalDate,
                hierarchyLevel = it.hierarchyLevel, semanticType = it.semanticType,
            )
        }
        val activities = db.activityDao().onDate(date).map {
            ActivityItem(
                it.startUtcMs, it.endUtcMs, it.startOffsetMin, it.endOffsetMin, it.startLocalDate, it.endLocalDate,
                mode = it.mode, distanceMeters = it.distanceMeters,
            )
        }
        // 시간순. 시작이 같으면 방문이 먼저(이미 단계 0 → 1 순으로 정렬돼 온다).
        val merged = ArrayList<DayItem>(visits.size + activities.size)
        var i = 0
        var j = 0
        while (i < visits.size || j < activities.size) {
            val takeVisit = j >= activities.size || (i < visits.size && visits[i].startUtcMs <= activities[j].startUtcMs)
            if (takeVisit) merged += visits[i++] else merged += activities[j++]
        }
        return DayData(date, merged, db.pathPointDao().countOn(date))
    }
}

/** 홈 화면 요약. 기간은 기록이 가진 현지 날짜(`yyyyMMdd`)다. */
data class Overview(
    val visits: Long,
    val activities: Long,
    val pathPoints: Long,
    val firstDate: Int?,
    val lastDate: Int?,
    val lastImport: ImportRecordEntity?,
) {
    val isEmpty: Boolean get() = visits + activities + pathPoints == 0L

    override fun toString() = "Overview(visits=$visits, activities=$activities, pathPoints=$pathPoints)"
}

/** 하루 목록의 항목 하나. 시각은 UTC 밀리초 + 그 기록의 현지 오프셋(분)이고, 현지 날짜는 `yyyyMMdd` 다. */
sealed interface DayItem {
    val startUtcMs: Long
    val endUtcMs: Long
    val startOffsetMin: Int
    val endOffsetMin: Int
    val startLocalDate: Int
    val endLocalDate: Int
}

/** 방문. [hierarchyLevel] 은 `-1` 이면 「모름」이다(decisions.md 6절). [semanticType] 은 받은 문자열 그대로다. */
data class VisitItem(
    override val startUtcMs: Long,
    override val endUtcMs: Long,
    override val startOffsetMin: Int,
    override val endOffsetMin: Int,
    override val startLocalDate: Int,
    override val endLocalDate: Int,
    val hierarchyLevel: Int,
    val semanticType: String?,
) : DayItem {
    override fun toString() = "VisitItem(<redacted>)"
}

/** 이동. [mode] 는 받은 문자열 그대로다. */
data class ActivityItem(
    override val startUtcMs: Long,
    override val endUtcMs: Long,
    override val startOffsetMin: Int,
    override val endOffsetMin: Int,
    override val startLocalDate: Int,
    override val endLocalDate: Int,
    val mode: String?,
    val distanceMeters: Double?,
) : DayItem {
    override fun toString() = "ActivityItem(<redacted>)"
}

data class DayData(val date: Int, val items: List<DayItem>, val pathPointCount: Long) {
    val visitCount: Int get() = items.count { it is VisitItem }
    val activityCount: Int get() = items.count { it is ActivityItem }

    override fun toString() = "DayData(items=${items.size}, pathPoints=$pathPointCount)"
}
