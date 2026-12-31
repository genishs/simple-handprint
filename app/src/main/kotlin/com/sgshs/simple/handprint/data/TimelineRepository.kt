package com.sgshs.simple.handprint.data

import com.sgshs.simple.handprint.core.time.LocalDates
import com.sgshs.simple.handprint.map.MapAct
import com.sgshs.simple.handprint.map.MapDay
import com.sgshs.simple.handprint.map.MapLines
import com.sgshs.simple.handprint.map.MapVisit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 화면이 기록을 읽는 곳(0.1-plan.md T8). DAO 는 일부러 blocking 이라 여기서 IO 로 감싼다(메인 스레드에서 DB 를 읽지 않는다).
 *
 * **화면에 가는 모델에는 좌표와 구글의 장소 ID 가 없다.** 하루 목록은 붙인 이름·장소 종류·시각·머문 시간·이동 수단·거리만 보인다
 * (내보내기 파일에는 장소 이름이 없다 — decisions.md 4절). 장소는 앱이 붙인 번호(`place.id`)로만 가리킨다.
 * 좌표는 지도(T9)가 [mapDay] 로 따로 읽는다(`open` 인 것은 시험이 「지도가 꺼져 있으면 부르지 않는다」를 세려고 갈아 끼우기 위해서다). 모든 모델의 `toString` 은 값을 싣지 않는다(로그·예외 메시지로 새지 않게, decisions.md 11절).
 */
open class TimelineRepository(private val db: AppDatabase, private val io: CoroutineDispatcher = Dispatchers.IO) {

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
            // 날짜변경선을 넘으면 끝 날이 앞설 수 있다. 작은 쪽~큰 쪽을 같은 달 안으로 줄이면 날짜 정수가 하루씩 이어진다.
            val first = minOf(span.startDate, span.endDate)
            val last = maxOf(span.startDate, span.endDate)
            for (d in maxOf(first, from)..minOf(last, to)) marks += d
        }
        marks += db.pathPointDao().datesIn(from, to)
        return marks
    }

    fun dayBlocking(date: Int): DayData {
        // 붙인 이름은 그날 나온 장소만, 장소마다 한 번 읽는다.
        val names = HashMap<String, String?>()
        fun nameOf(placeId: String) = if (placeId in names) names[placeId] else db.shownPlaceName(placeId).also { names[placeId] = it }
        val merged = mergedDay(date).map {
            when (it) {
                is VisitEntity -> VisitItem(
                    it.startUtcMs, it.endUtcMs, it.startOffsetMin, it.endOffsetMin, it.startLocalDate, it.endLocalDate,
                    hierarchyLevel = it.hierarchyLevel, semanticType = it.semanticType,
                    placeKey = it.placeRef, userLabel = it.placeRef?.let(::nameOf),
                )
                is ActivityEntity -> ActivityItem(
                    it.startUtcMs, it.endUtcMs, it.startOffsetMin, it.endOffsetMin, it.startLocalDate, it.endLocalDate,
                    mode = it.mode, distanceMeters = it.distanceMeters,
                )
                else -> error("unreachable")
            }
        }
        return DayData(date, merged, db.pathPointDao().countOn(date))
    }

    /**
     * 그날 지도에 그릴 선·점(0.1-plan.md T9). **좌표가 들어 있는 모델이라 화면 모델([DayData])과 따로 읽고, 지도가 켜져 있을 때만 부른다.**
     * 점의 [MapVisit.index]·[MapAct.index] 는 [dayBlocking] 이 돌려주는 목록의 번호와 같다(둘 다 [mergedDay] 의 순서를 쓴다).
     * 선: 그날 경로 점을 시각 순으로 이은 것(30분 넘게 끊기면 끊는다). 경로 점이 하나도 없는 날은 이동마다 시작–끝 직선.
     */
    open suspend fun mapDay(date: Int): MapDay = withContext(io) { mapDayBlocking(date) }

    fun mapDayBlocking(date: Int): MapDay {
        val visits = ArrayList<MapVisit>()
        val acts = ArrayList<MapAct>()
        mergedDay(date).forEachIndexed { index, row ->
            when (row) {
                is VisitEntity -> visits += MapVisit(index, row.lngE7, row.latE7)
                is ActivityEntity -> acts += MapAct(index, row.startLngE7, row.startLatE7, row.endLngE7, row.endLatE7)
            }
        }
        val path = db.pathPointDao().onDate(date)
        val lines = if (path.isNotEmpty()) MapLines.fromPath(path) else MapLines.fromActs(acts)
        return MapDay(MapLines.thin(lines), visits, acts)
    }

    /** 그날의 방문·이동을 시간순으로 합친 행. 시작이 같으면 방문이 먼저(이미 단계 0 → 1 순으로 정렬돼 온다). 목록과 지도가 같은 순서를 쓴다. */
    private fun mergedDay(date: Int): List<Any> {
        val visits = db.visitDao().onDate(date)
        val activities = db.activityDao().onDate(date)
        val merged = ArrayList<Any>(visits.size + activities.size)
        var i = 0
        var j = 0
        while (i < visits.size || j < activities.size) {
            val takeVisit = j >= activities.size || (i < visits.size && visits[i].startUtcMs <= activities[j].startUtcMs)
            if (takeVisit) merged += visits[i++] else merged += activities[j++]
        }
        return merged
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

/**
 * 방문. [hierarchyLevel] 은 `-1` 이면 「모름」이다(decisions.md 6절). [semanticType] 은 받은 문자열 그대로다.
 * [placeKey] 는 앱이 붙인 장소 번호(`place.id`, 장소를 모르면 `null`), [userLabel] 은 그 장소에 붙인 이름이다.
 */
data class VisitItem(
    override val startUtcMs: Long,
    override val endUtcMs: Long,
    override val startOffsetMin: Int,
    override val endOffsetMin: Int,
    override val startLocalDate: Int,
    override val endLocalDate: Int,
    val hierarchyLevel: Int,
    val semanticType: String?,
    val placeKey: String? = null,
    val userLabel: String? = null,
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
