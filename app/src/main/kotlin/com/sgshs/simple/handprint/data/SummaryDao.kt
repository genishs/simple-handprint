package com.sgshs.simple.handprint.data

import android.database.Cursor
import androidx.room.Dao
import androidx.room.Query

/*
 * 요약이 읽는 조회(0.3-plan.md 「읽는 방법과 성능」). **필요한 열만** 읽는다 — 좌표와 구글의 장소 ID 는 조회에도 없다.
 * 결과를 [Cursor] 로 받는 까닭: 행을 하나씩 옮기며 취소를 살피고, 중간 목록을 만들지 않는다. 닫는 것은 부른 쪽이다.
 * SQL 을 상수로 둔 것은 시험이 같은 글로 `EXPLAIN QUERY PLAN` 을 보기 때문이다.
 */

private const val VISIT_COLUMNS = "startUtcMs, endUtcMs, startOffsetMin, startLocalDate, endLocalDate, hierarchyLevel, placeRef"
private const val ACTIVITY_COLUMNS = "startUtcMs, endUtcMs, startLocalDate, endLocalDate, distanceMeters, mode"

/** 날짜 `[:from, :to]` 에 걸친 구간. 달력(`spansOverlapping`)과 같은 조건이다: 끝 날이 앞설 수 있어 두 열을 다 본다. */
private const val OVERLAPS =
    "(startLocalDate <= :to OR endLocalDate <= :to) AND (startLocalDate >= :from OR endLocalDate >= :from)"

internal const val SUMMARY_VISITS_IN = "SELECT $VISIT_COLUMNS FROM visit WHERE deletedAt IS NULL AND $OVERLAPS"
internal const val SUMMARY_VISITS_ALL = "SELECT $VISIT_COLUMNS FROM visit WHERE deletedAt IS NULL"
internal const val SUMMARY_ACTIVITIES_IN = "SELECT $ACTIVITY_COLUMNS FROM activity WHERE deletedAt IS NULL AND $OVERLAPS"
internal const val SUMMARY_ACTIVITIES_ALL = "SELECT $ACTIVITY_COLUMNS FROM activity WHERE deletedAt IS NULL"
internal const val SUMMARY_PATH_DATES_IN = "SELECT DISTINCT localDate FROM path_point WHERE localDate BETWEEN :from AND :to"
internal const val SUMMARY_PATH_DATES_ALL = "SELECT DISTINCT localDate FROM path_point"
internal const val SUMMARY_VISITS_OF_PLACE = "SELECT $VISIT_COLUMNS FROM visit WHERE placeRef = :placeRef AND deletedAt IS NULL"

/** 작은 장소를 가릴 수 있는 방문(장소를 아는 큰 방문)만. */
internal const val SUMMARY_BIG_VISITS_IN =
    "SELECT $VISIT_COLUMNS FROM visit WHERE deletedAt IS NULL AND hierarchyLevel < 1 AND placeRef IS NOT NULL AND $OVERLAPS"

/** 그 장소의 가장 최근 「집·직장」 표시. 같은 시각이면 큰 방문의 것. */
internal const val SUMMARY_PLACE_TYPE =
    """SELECT semanticType FROM visit WHERE placeRef = :placeRef AND deletedAt IS NULL
       AND semanticType IN ('HOME', 'WORK', 'INFERRED_HOME', 'INFERRED_WORK')
       ORDER BY startUtcMs DESC, hierarchyLevel, endUtcMs, semanticType LIMIT 1"""
internal const val SUMMARY_PLACE_LABEL = "SELECT userLabel FROM place WHERE id = :id"

@Dao
interface SummaryDao {
    @Query(SUMMARY_VISITS_IN)
    fun visitsIn(from: Int, to: Int): Cursor

    @Query(SUMMARY_VISITS_ALL)
    fun allVisits(): Cursor

    @Query(SUMMARY_ACTIVITIES_IN)
    fun activitiesIn(from: Int, to: Int): Cursor

    @Query(SUMMARY_ACTIVITIES_ALL)
    fun allActivities(): Cursor

    @Query(SUMMARY_PATH_DATES_IN)
    fun pathDatesIn(from: Int, to: Int): Cursor

    @Query(SUMMARY_PATH_DATES_ALL)
    fun allPathDates(): Cursor

    @Query(SUMMARY_VISITS_OF_PLACE)
    fun visitsOfPlace(placeRef: String): Cursor

    @Query(SUMMARY_BIG_VISITS_IN)
    fun bigVisitsIn(from: Int, to: Int): Cursor

    @Query(SUMMARY_PLACE_TYPE)
    fun placeType(placeRef: String): Cursor

    @Query(SUMMARY_PLACE_LABEL)
    fun placeLabel(id: String): Cursor
}
