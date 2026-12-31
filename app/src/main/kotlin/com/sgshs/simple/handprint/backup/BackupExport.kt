package com.sgshs.simple.handprint.backup

import com.sgshs.simple.handprint.core.backup.BackupActivity
import com.sgshs.simple.handprint.core.backup.BackupCounts
import com.sgshs.simple.handprint.core.backup.BackupImport
import com.sgshs.simple.handprint.core.backup.BackupPathPoint
import com.sgshs.simple.handprint.core.backup.BackupPlace
import com.sgshs.simple.handprint.core.backup.BackupRecordWriter
import com.sgshs.simple.handprint.core.backup.BackupVisit
import com.sgshs.simple.handprint.data.ActivityEntity
import com.sgshs.simple.handprint.data.AppDatabase
import com.sgshs.simple.handprint.data.ImportRecordEntity
import com.sgshs.simple.handprint.data.PathPointEntity
import com.sgshs.simple.handprint.data.PlaceEntity
import com.sgshs.simple.handprint.data.VisitEntity

/*
 * DB 의 다섯 표를 백업 형식의 순서대로 흘려 넣는다. 지움 표시가 있는 행도 모두 담는다.
 * **부르는 쪽이 한 트랜잭션을 연 채 부른다**: 그래야 파일 안이 한 순간의 모습이다.
 * 표는 rowid 로 [pageSize] 행씩 끊어 읽는다(경로 점의 순서가 곧 rowid 순서다).
 */
internal fun AppDatabase.exportRecords(out: BackupRecordWriter, pageSize: Int, afterPage: () -> Unit) {
    paged(pageSize, { importRecordDao().pageAfter(it, pageSize) }, { it.rowId }) { page ->
        out.imports(page.map { it.row.toBackup() })
        afterPage()
    }
    paged(pageSize, { placeDao().pageAfter(it, pageSize) }, { it.rowId }) { page ->
        out.places(page.map { it.row.toBackup() })
        afterPage()
    }
    paged(pageSize, { visitDao().pageAfter(it, pageSize) }, { it.rowId }) { page ->
        out.visits(page.map { it.row.toBackup() })
        afterPage()
    }
    paged(pageSize, { activityDao().pageAfter(it, pageSize) }, { it.rowId }) { page ->
        out.activities(page.map { it.row.toBackup() })
        afterPage()
    }
    paged(pageSize, { pathPointDao().pageAfter(it, pageSize) }, { it.rowId }) { page ->
        out.pathPoints(page.map { it.row.toBackup() })
        afterPage()
    }
}

/**
 * 파일에 있어야 하는 것을 DB 에 물은 값. manifest 의 건수는 쓰는 쪽이 **받은 것**을 센 값이라, 끊어 읽기가 행을 빠뜨려도 파일 검사는 통과한다.
 * 그래서 [exportRecords] 와 **같은 트랜잭션 안에서** 구해 견준다.
 */
internal class ExpectedRecords(val counts: BackupCounts, val visitsWithPlace: Long)

internal fun AppDatabase.expectedRecords() = ExpectedRecords(
    BackupCounts(
        imports = importRecordDao().count(),
        places = placeDao().count(),
        visits = visitDao().count(),
        activities = activityDao().count(),
        pathPoints = pathPointDao().count(),
    ),
    visitsWithPlace = visitDao().countWithPlace(),
)

private inline fun <T> paged(pageSize: Int, load: (after: Long) -> List<T>, rowId: (T) -> Long, deliver: (List<T>) -> Unit) {
    var after = Long.MIN_VALUE
    while (true) {
        val page = load(after)
        if (page.isEmpty()) return
        deliver(page)
        if (page.size < pageSize) return
        after = rowId(page.last())
    }
}

// 이름 붙인 인자로 옮긴다: core 의 생성자에는 기본값이 없어 빠뜨리면 컴파일이 안 된다.

private fun ImportRecordEntity.toBackup() = BackupImport(
    id = id, startedAt = startedAt, finishedAt = finishedAt, status = status, sourceName = sourceName, sizeBytes = sizeBytes,
    sha256 = sha256, formatKind = formatKind, rangeStartUtcMs = rangeStartUtcMs, rangeEndUtcMs = rangeEndUtcMs,
    visitsNew = visitsNew, visitsUpdated = visitsUpdated, visitsUnchanged = visitsUnchanged,
    visitsInFileDup = visitsInFileDup, visitsKeyConflict = visitsKeyConflict,
    activitiesNew = activitiesNew, activitiesUpdated = activitiesUpdated, activitiesUnchanged = activitiesUnchanged,
    activitiesInFileDup = activitiesInFileDup, activitiesKeyConflict = activitiesKeyConflict,
    pathPointsNew = pathPointsNew, pathPointsUpdated = pathPointsUpdated, pathPointsUnchanged = pathPointsUnchanged,
    pathPointsInFileDup = pathPointsInFileDup,
    visitsNoLevel = visitsNoLevel, skippedSegments = skippedSegments, unknownKinds = unknownKinds, memoriesSeen = memoriesSeen,
)

private fun PlaceEntity.toBackup() = BackupPlace(
    id = id, googlePlaceId = googlePlaceId, latE7 = latE7, lngE7 = lngE7, userLabel = userLabel, isSensitive = isSensitive,
    sigunguCode = sigunguCode, dongCode = dongCode, boundaryVersion = boundaryVersion,
    createdAt = createdAt, updatedAt = updatedAt, deletedAt = deletedAt,
)

private fun VisitEntity.toBackup() = BackupVisit(
    id = id, startUtcMs = startUtcMs, endUtcMs = endUtcMs, hierarchyLevel = hierarchyLevel,
    startOffsetMin = startOffsetMin, endOffsetMin = endOffsetMin, placeRef = placeRef, latE7 = latE7, lngE7 = lngE7,
    semanticType = semanticType, probability = probability, candidateProbability = candidateProbability,
    visibility = visibility, locationPrecision = locationPrecision,
    sigunguCode = sigunguCode, dongCode = dongCode, boundaryVersion = boundaryVersion,
    firstImportId = firstImportId, lastImportId = lastImportId, createdAt = createdAt, updatedAt = updatedAt, deletedAt = deletedAt,
)

private fun ActivityEntity.toBackup() = BackupActivity(
    id = id, startUtcMs = startUtcMs, endUtcMs = endUtcMs, startOffsetMin = startOffsetMin, endOffsetMin = endOffsetMin,
    startLatE7 = startLatE7, startLngE7 = startLngE7, endLatE7 = endLatE7, endLngE7 = endLngE7,
    distanceMeters = distanceMeters, mode = mode, modeProbability = modeProbability, probability = probability,
    parkingLatE7 = parkingLatE7, parkingLngE7 = parkingLngE7, parkingUtcMs = parkingUtcMs,
    visibility = visibility, locationPrecision = locationPrecision,
    firstImportId = firstImportId, lastImportId = lastImportId, createdAt = createdAt, updatedAt = updatedAt, deletedAt = deletedAt,
)

private fun PathPointEntity.toBackup() = BackupPathPoint(
    timeUtcMs = timeUtcMs, latE7 = latE7, lngE7 = lngE7, offsetMin = offsetMin, lastImportId = lastImportId,
)
