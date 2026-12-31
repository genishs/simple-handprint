package com.sgshs.simple.handprint.data

import android.database.Cursor
import com.sgshs.simple.handprint.core.place.PlaceName
import com.sgshs.simple.handprint.core.summary.Summarizer
import com.sgshs.simple.handprint.core.summary.Summary
import com.sgshs.simple.handprint.core.summary.SummaryActivity
import com.sgshs.simple.handprint.core.summary.SummaryInput
import com.sgshs.simple.handprint.core.summary.SummaryPeriod
import com.sgshs.simple.handprint.core.summary.SummaryVisit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * 요약·장소 화면이 읽는 곳(0.3-plan.md T2). IO 에서 읽고 `:core` 의 [Summarizer] 로 계산한다. 저장해 두는 것은 없다.
 *
 * - **한 번의 요약은 한 시점의 자료다.** 읽기 전용(DEFERRED) 트랜잭션 하나에서 모두 읽는다. 쓰기를 막지 않고,
 *   가져오기가 도는 중이면 그 앞의 자료를 읽는다.
 * - **취소된다.** 부른 코루틴이 취소되면 행을 옮기다가 멈춘다.
 * - 화면에 가는 모델에는 좌표와 구글의 장소 ID 가 없다. `toString` 은 값을 싣지 않는다.
 *
 * [checkpoint] 는 취소를 살피는 자리마다 불린다(시험이 그 사이에 끼어든다).
 */
class SummaryRepository(
    private val db: AppDatabase,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val checkpoint: () -> Unit = {},
) {
    /** 한 기간의 요약. 「처음 보일 달」은 [TimelineRepository.overview] 의 `lastDate` 로 정한다. */
    suspend fun summary(period: SummaryPeriod): SummaryData = withContext(io) {
        val check = {
            checkpoint()
            coroutineContext.ensureActive()
        }
        // 트랜잭션은 스레드에 묶인다 — 안에서 멈춤 함수를 부르지 않는다.
        val (input, summary, top) = snapshot {
            val input = read(period, check)
            val summary = Summarizer.summarize(input, period)
            check()
            val top = summary.places.take(TOP_PLACES).map {
                RankedPlace(it.placeKey, it.days, it.stayMs, it.lastDate, userLabel(it.placeKey), placeType(it.placeKey))
            }
            Triple(input, summary, top)
        }
        check()
        val monthDays = if (period is SummaryPeriod.Year) Summarizer.monthDayCounts(input, period.year) else emptyList()
        SummaryData(period, summary, top, monthDays)
    }

    /**
     * 한 장소의 날 목록과 머문 시간. [placeKey] 는 `place.id` 다. 그런 장소가 없으면(전부 지운 뒤 등) `null`.
     * 기간 안에 간 날이 없으면 날 목록이 빈다.
     */
    suspend fun place(placeKey: String, period: SummaryPeriod = SummaryPeriod.All): PlaceData? = withContext(io) {
        val check = {
            checkpoint()
            coroutineContext.ensureActive()
        }
        snapshot {
            if (!db.summaryDao().placeLabel(placeKey).use { it.moveToFirst() }) return@snapshot null
            val dao = db.summaryDao()
            val visits = ArrayList<SummaryVisit>()
            dao.visitsOfPlace(placeKey).readVisits(visits, check)
            // 작은 방문이 있으면, 그것을 가릴 수 있는 큰 방문(다른 장소의 것)도 있어야 요약과 같은 숫자가 된다.
            val small = visits.filter { it.hierarchyLevel >= 1 }
            if (small.isNotEmpty()) {
                val first = small.minOf { minOf(it.startLocalDate, it.endLocalDate) }
                val last = small.maxOf { maxOf(it.startLocalDate, it.endLocalDate) }
                // 그 날들이 든 달의 첫날~끝날에 읽는 여유를 더한 범위면 넉넉하다.
                val from = SummaryPeriod.Month(first / 10_000, first / 100 % 100).readFrom
                val to = SummaryPeriod.Month(last / 10_000, last / 100 % 100).readTo
                val big = ArrayList<SummaryVisit>()
                dao.bigVisitsIn(from, to).readVisits(big, check)
                // 이 장소 자신의 큰 방문은 위에서 이미 읽었다.
                big.filterTo(visits) { it.placeKey != placeKey }
            }
            val days = Summarizer.placeDays(visits, placeKey, period)
            PlaceData(placeKey, userLabel(placeKey), placeType(placeKey), days.days, days.stayMs)
        }
    }

    private inline fun <T> snapshot(block: () -> T): T {
        val sql = db.openHelper.writableDatabase
        // DEFERRED 읽기 트랜잭션. 안 되는 기기에서는 보통 트랜잭션이 되어, 시점은 같고 쓰기를 잠깐 기다리게 한다.
        sql.beginTransactionReadOnly()
        try {
            return block()
        } finally {
            sql.endTransaction()
        }
    }

    /** 기간을 계산하는 데 필요한 행. 시험이 달력과 견줄 때도 부른다. */
    internal fun read(period: SummaryPeriod, check: () -> Unit = {}): SummaryInput {
        val dao = db.summaryDao()
        val all = period == SummaryPeriod.All
        val visits = ArrayList<SummaryVisit>()
        (if (all) dao.allVisits() else dao.visitsIn(period.readFrom, period.readTo)).readVisits(visits, check)
        val activities = ArrayList<SummaryActivity>()
        (if (all) dao.allActivities() else dao.activitiesIn(period.readFrom, period.readTo)).each(check) {
            activities += SummaryActivity(
                startUtcMs = it.getLong(0),
                endUtcMs = it.getLong(1),
                startLocalDate = it.getInt(2),
                endLocalDate = it.getInt(3),
                distanceMeters = if (it.isNull(4)) null else it.getDouble(4),
                mode = it.getString(5),
            )
        }
        val dates = ArrayList<Int>()
        // 경로 점은 그날이 있는지만 쓴다. 기간 밖의 날은 요약에 들지 않으므로 여유 없이 읽는다.
        (if (all) dao.allPathDates() else dao.pathDatesIn(period.from, period.to)).each(check) { dates += it.getInt(0) }
        return SummaryInput(visits, activities, dates)
    }

    private fun Cursor.readVisits(into: MutableList<SummaryVisit>, check: () -> Unit) = each(check) {
        into += SummaryVisit(
            startUtcMs = it.getLong(0),
            endUtcMs = it.getLong(1),
            startOffsetMin = it.getInt(2),
            startLocalDate = it.getInt(3),
            endLocalDate = it.getInt(4),
            hierarchyLevel = it.getInt(5),
            placeKey = it.getString(6),
        )
    }

    /** 처음과 [CHECK_EVERY] 행마다, 그리고 끝에 [check] 를 부른다. */
    private inline fun Cursor.each(check: () -> Unit, row: (Cursor) -> Unit) = use {
        var n = 0
        check()
        while (moveToNext()) {
            row(this)
            if (++n % CHECK_EVERY == 0) check()
        }
        check()
    }

    private fun userLabel(placeKey: String): String? = db.shownPlaceName(placeKey)

    private fun placeType(placeKey: String): String? = db.summaryDao().placeType(placeKey).firstString()

    private fun Cursor.firstString(): String? = use { if (moveToFirst()) getString(0) else null }

    companion object {
        /** 「자주 간 곳」에 보이는 수. 이름 표시용 값은 이만큼만 읽는다. */
        const val TOP_PLACES = 10

        private const val CHECK_EVERY = 512
    }
}

/**
 * 화면에 보일 붙인 이름. 저장할 때 규칙을 거치지만, 백업 파일에서 새 장소와 함께 들어온 이름은 파일에 적힌 그대로라
 * (조작한 파일이면 아주 길 수 있다) 보일 때도 [PlaceName.normalize] 를 거친다. 백그라운드 스레드에서 부른다.
 */
internal fun AppDatabase.shownPlaceName(placeId: String): String? =
    summaryDao().placeLabel(placeId).use { if (it.moveToFirst()) PlaceName.normalize(it.getString(0)) else null }

/** 요약 화면 한 벌. */
data class SummaryData(
    val period: SummaryPeriod,
    /** 숫자 카드의 값과 곳의 수. `recordDays == 0` 이면 「기록이 없습니다」. */
    val summary: Summary,
    /** 자주 간 곳, 순서대로 [SummaryRepository.TOP_PLACES] 곳까지. */
    val topPlaces: List<RankedPlace>,
    /** 해를 볼 때만 열두 달의 「기록이 있는 날」 수. 아니면 비어 있다. */
    val monthDays: List<Int>,
) {
    override fun toString() = "SummaryData(<redacted>)"
}

/**
 * 자주 간 곳 한 줄. 이름은 [userLabel] → [semanticType](`HOME`·`WORK`·`INFERRED_HOME`·`INFERRED_WORK` 만, 화면이 글로 바꾼다) →
 * 둘 다 없으면 「이름 없는 곳」이다.
 */
data class RankedPlace(
    val placeKey: String,
    val days: Int,
    val stayMs: Long,
    val lastDate: Int,
    val userLabel: String?,
    val semanticType: String?,
) {
    override fun toString() = "RankedPlace(<redacted>)"
}

/** 장소 화면 한 벌. [days] 는 최근 날부터다. */
data class PlaceData(
    val placeKey: String,
    val userLabel: String?,
    val semanticType: String?,
    val days: List<Int>,
    val stayMs: Long,
) {
    override fun toString() = "PlaceData(<redacted>)"
}
