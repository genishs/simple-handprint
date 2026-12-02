package com.sgshs.simple.handprint.data

import com.sgshs.simple.handprint.core.id.UuidV7
import com.sgshs.simple.handprint.core.merge.ExistingRow
import com.sgshs.simple.handprint.core.merge.MergeTable
import com.sgshs.simple.handprint.core.parse.Activity
import com.sgshs.simple.handprint.core.parse.PathPoint
import com.sgshs.simple.handprint.core.parse.Visit

/*
 * 합치기 규칙(core 의 Merger)이 쓰는 저장소의 Room 구현. 규칙은 거기 한 곳에 있고, 여기는 SQL 만 한다.
 * minSdk 26 의 SQLite 는 `INSERT … ON CONFLICT DO UPDATE` 를 모른다(3.24 이상 필요). 그래서 INSERT OR IGNORE → 조회 → 갱신 순서다.
 * `REPLACE` 는 쓰지 않는다: 행을 지웠다 다시 넣어 id 가 바뀐다.
 * 모두 한 트랜잭션 안에서 불린다([AppDatabase.mergeImport]).
 */

class VisitMergeTable(
    private val visits: VisitDao,
    private val places: PlaceDao,
    private val ids: UuidV7,
) : MergeTable<Visit> {
    override fun insertIfAbsent(item: Visit, importId: String, nowMs: Long): Boolean {
        // 키가 이미 있으면 장소도 만들지 않는다(겹친 기록이 쓸모없는 place 행을 남기지 않게 — orphan place 방지).
        // 아래 insertIgnore 의 IGNORE 는 이 선검사를 빠져나온 경우를 위한 안전망일 뿐이다: 선검사가 있어서 IGNORE 를 REPLACE 로 바꿔도
        // 시험이 통과한다. 그래도 REPLACE 는 쓰지 않는다(안전망이 뚫리는 날 행이 지워졌다 다시 들어가 id 가 바뀐다, decisions.md 6절).
        if (visits.exists(item.startUtcMs, item.endUtcMs, item.hierarchyLevel)) return false
        val placeRef = placeRefFor(item, nowMs)
        val row = VisitEntity(
            id = ids.next().toString(),
            startUtcMs = item.startUtcMs, endUtcMs = item.endUtcMs, hierarchyLevel = item.hierarchyLevel,
            startOffsetMin = item.startOffsetMinutes, endOffsetMin = item.endOffsetMinutes,
            startLocalDate = item.startLocalDate, endLocalDate = item.endLocalDate,
            placeRef = placeRef, latE7 = item.latE7, lngE7 = item.lngE7,
            semanticType = item.semanticType, probability = item.probability, candidateProbability = item.candidateProbability,
            firstImportId = importId, lastImportId = importId, createdAt = nowMs, updatedAt = nowMs,
        )
        return visits.insertIgnore(row) != -1L
    }

    override fun find(item: Visit): ExistingRow<Visit>? =
        visits.find(item.startUtcMs, item.endUtcMs, item.hierarchyLevel)?.let { ExistingRow(it.lastImportId, it.deletedAt != null, it.toVisit(item)) }

    override fun touch(item: Visit, importId: String) = visits.touch(item.startUtcMs, item.endUtcMs, item.hierarchyLevel, importId)

    override fun update(item: Visit, importId: String, nowMs: Long) {
        val placeRef = placeRefFor(item, nowMs)
        visits.updateValues(
            item.startUtcMs, item.endUtcMs, item.hierarchyLevel,
            item.startOffsetMinutes, item.endOffsetMinutes, item.startLocalDate, item.endLocalDate, placeRef,
            item.latE7, item.lngE7, item.semanticType, item.probability, item.candidateProbability,
            importId, nowMs,
        )
    }

    /** 장소 ID 가 있으면 `place` 행을 찾거나 만들고(키: `googlePlaceId`), 그 방문의 좌표를 대표 좌표로 적는다. 없으면 `null`. */
    private fun placeRefFor(item: Visit, nowMs: Long): String? {
        val googleId = item.placeId ?: return null
        val existing = places.idOf(googleId)
        if (existing != null) {
            places.updateCoords(existing, item.latE7, item.lngE7, nowMs)
            return existing
        }
        val id = ids.next().toString()
        places.insertIgnore(PlaceEntity(id = id, googlePlaceId = googleId, latE7 = item.latE7, lngE7 = item.lngE7, createdAt = nowMs, updatedAt = nowMs))
        return id
    }
}

class ActivityMergeTable(
    private val activities: ActivityDao,
    private val ids: UuidV7,
) : MergeTable<Activity> {
    override fun insertIfAbsent(item: Activity, importId: String, nowMs: Long): Boolean {
        val row = ActivityEntity(
            id = ids.next().toString(),
            startUtcMs = item.startUtcMs, endUtcMs = item.endUtcMs,
            startOffsetMin = item.startOffsetMinutes, endOffsetMin = item.endOffsetMinutes,
            startLocalDate = item.startLocalDate, endLocalDate = item.endLocalDate,
            startLatE7 = item.startLatE7, startLngE7 = item.startLngE7, endLatE7 = item.endLatE7, endLngE7 = item.endLngE7,
            distanceMeters = item.distanceMeters, mode = item.mode, modeProbability = item.modeProbability, probability = item.probability,
            parkingLatE7 = item.parkingLatE7, parkingLngE7 = item.parkingLngE7, parkingUtcMs = item.parkingUtcMs,
            firstImportId = importId, lastImportId = importId, createdAt = nowMs, updatedAt = nowMs,
        )
        return activities.insertIgnore(row) != -1L
    }

    override fun find(item: Activity): ExistingRow<Activity>? =
        activities.find(item.startUtcMs, item.endUtcMs)?.let { ExistingRow(it.lastImportId, it.deletedAt != null, it.toActivity(item)) }

    override fun touch(item: Activity, importId: String) = activities.touch(item.startUtcMs, item.endUtcMs, importId)

    override fun update(item: Activity, importId: String, nowMs: Long) = activities.updateValues(
        item.startUtcMs, item.endUtcMs,
        item.startOffsetMinutes, item.endOffsetMinutes, item.startLocalDate, item.endLocalDate,
        item.startLatE7, item.startLngE7, item.endLatE7, item.endLngE7,
        item.distanceMeters, item.mode, item.modeProbability, item.probability,
        item.parkingLatE7, item.parkingLngE7, item.parkingUtcMs,
        importId, nowMs,
    )
}

class PathPointMergeTable(private val points: PathPointDao) : MergeTable<PathPoint> {
    override fun insertIfAbsent(item: PathPoint, importId: String, nowMs: Long): Boolean =
        points.insertIgnore(PathPointEntity(item.timeUtcMs, item.latE7, item.lngE7, item.offsetMinutes, item.localDate, importId)) != -1L

    override fun find(item: PathPoint): ExistingRow<PathPoint>? =
        points.find(item.timeUtcMs, item.latE7, item.lngE7)?.let { ExistingRow(it.lastImportId, false, it.toPathPoint(item)) }

    override fun touch(item: PathPoint, importId: String) = points.touch(item.timeUtcMs, item.latE7, item.lngE7, importId)

    override fun update(item: PathPoint, importId: String, nowMs: Long) =
        points.updateValues(item.timeUtcMs, item.latE7, item.lngE7, item.offsetMinutes, item.localDate, importId)
}
