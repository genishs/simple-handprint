package com.sgshs.simple.handprint.backup

import com.sgshs.simple.handprint.core.backup.BackupActivity
import com.sgshs.simple.handprint.core.backup.BackupErrorKind
import com.sgshs.simple.handprint.core.backup.BackupException
import com.sgshs.simple.handprint.core.backup.BackupImport
import com.sgshs.simple.handprint.core.backup.BackupPathPoint
import com.sgshs.simple.handprint.core.backup.BackupPlace
import com.sgshs.simple.handprint.core.backup.BackupSink
import com.sgshs.simple.handprint.core.backup.BackupVisit
import com.sgshs.simple.handprint.core.merge.sameValue
import com.sgshs.simple.handprint.core.parse.Activity
import com.sgshs.simple.handprint.core.parse.Visit
import com.sgshs.simple.handprint.core.time.LocalDates
import com.sgshs.simple.handprint.data.ActivityEntity
import com.sgshs.simple.handprint.data.AppDatabase
import com.sgshs.simple.handprint.data.ImportRecordEntity
import com.sgshs.simple.handprint.data.PathPointEntity
import com.sgshs.simple.handprint.data.PlaceEntity
import com.sgshs.simple.handprint.data.VisitEntity

/**
 * 백업 파일의 기록을 훑으며 폰의 기록과 **합치기 키**로 맞춰 본다. [apply] 면 폰에 없는 것을 넣는다.
 * 미리 보기와 되살리기가 같은 코드를 써서 「더해지는 것」·「폰에만 있는 것」의 판정이 어긋나지 않는다.
 *
 * - **이미 있는 행은 읽기만 한다.** `UPDATE`·`REPLACE`·삭제가 여기에는 없다.
 * - `INSERT OR IGNORE` 의 -1 은 키 겹침일 수도 `id` 겹침일 수도 있다: 키로 다시 찾아 있으면 「이미 있음」, 없으면 [BackupErrorKind.BROKEN].
 *   그냥 넘기면 기록이 소리 없이 빠진다.
 * - 「폰에만 있는 기록」은 `처음의 행 수 − 파일의 키가 닿은 행 수`다. 닿은 행은 `rowid` 로 **한 번만** 센다
 *   (파일에 같은 키가 두 번 있어도 다른 행이 「파일에 있음」이 되지 않는다).
 * - **앱이 다시 읽을 수 없는 행은 받지 않는다**([requireReadable]).
 *
 * **한 트랜잭션 안에서** 만들고 쓴다(처음의 행 수와 뒤의 조회가 같은 순간이어야 한다).
 */
internal class RestoreWalk(
    private val db: AppDatabase,
    private val apply: Boolean,
    /** 묶음을 받을 때마다 먼저 불린다(시험용). */
    private val onBatch: () -> Unit = {},
) : BackupSink {
    private val visitsBefore = db.visitDao().count()
    private val activitiesBefore = db.activityDao().count()
    private val pointsBefore = db.pathPointDao().count()

    // 이 번호보다 큰 rowid 는 이번에 넣은 행이다(파일 안 키 겹침). 「원래 있던 행」으로 세지 않는다.
    private val lastVisitRow = db.visitDao().maxRowId() ?: Long.MIN_VALUE
    private val lastActivityRow = db.activityDao().maxRowId() ?: Long.MIN_VALUE
    private val lastPointRow = db.pathPointDao().maxRowId() ?: Long.MIN_VALUE

    private val matchedVisits = RowIdSet()
    private val matchedActivities = RowIdSet()
    private val matchedPoints = RowIdSet()

    /** 파일의 장소 id → `googlePlaceId`. */
    private val googleIds = HashMap<String, String>()

    /** 파일의 장소 id → 이 폰의 장소 id([apply] 일 때만). */
    private val localPlaceIds = HashMap<String, String>()

    private var visitsAdded = 0L
    private var activitiesAdded = 0L
    private var pointsAdded = 0L
    private var visitsThere = 0L
    private var activitiesThere = 0L
    private var pointsThere = 0L
    private var changed = 0L

    /** 시작할 때 폰에 방문·이동·경로 점이 하나도 없었다. */
    val phoneWasEmpty: Boolean get() = visitsBefore + activitiesBefore + pointsBefore == 0L

    /** 폰에 없던 것([apply] 면 넣은 것). */
    fun added() = RecordCounts(visitsAdded, activitiesAdded, pointsAdded)

    fun alreadyThere() = RecordCounts(visitsThere, activitiesThere, pointsThere)

    /** 파일을 끝까지 훑은 뒤에만 뜻이 있다. */
    fun onlyOnPhone() = RecordCounts(
        visitsBefore - matchedVisits.size,
        activitiesBefore - matchedActivities.size,
        pointsBefore - matchedPoints.size,
    )

    fun comparison() = RestoreComparison(added(), onlyOnPhone(), changed)

    override fun onImports(batch: List<BackupImport>) {
        onBatch()
        for (r in batch) requireReadable(r.id, r.status, r.sourceName, r.sha256, r.formatKind)
        if (!apply) return
        val dao = db.importRecordDao()
        for (r in batch) if (dao.get(r.id) == null) dao.insert(r.toEntity())
    }

    override fun onPlaces(batch: List<BackupPlace>) {
        onBatch()
        val dao = db.placeDao()
        for (p in batch) {
            requireReadable(p.id, p.googlePlaceId, p.userLabel, p.sigunguCode, p.dongCode, p.boundaryVersion)
            googleIds[p.id] = p.googlePlaceId
            if (!apply) continue
            val local = dao.idOf(p.googlePlaceId)
                ?: if (dao.insertIgnore(p.toEntity()) != -1L) p.id else dao.idOf(p.googlePlaceId) ?: broken()
            localPlaceIds[p.id] = local
        }
    }

    override fun onVisits(batch: List<BackupVisit>) {
        onBatch()
        val dao = db.visitDao()
        for (v in batch) {
            requireReadable(
                v.id, v.placeRef, v.semanticType, v.visibility, v.locationPrecision, v.sigunguCode, v.dongCode, v.boundaryVersion,
                v.firstImportId, v.lastImportId,
            )
            val row: Long? = if (apply) {
                val entity = v.toEntity(v.placeRef?.let { localPlaceIds[it] ?: broken() })
                if (dao.insertIgnore(entity) != -1L) null else dao.rowIdOf(v.startUtcMs, v.endUtcMs, v.hierarchyLevel) ?: broken()
            } else {
                if (visitsBefore == 0L) null else dao.rowIdOf(v.startUtcMs, v.endUtcMs, v.hierarchyLevel)
            }
            if (row == null) {
                visitsAdded++
                continue
            }
            visitsThere++
            if (row > lastVisitRow) continue
            val found = dao.find(v.startUtcMs, v.endUtcMs, v.hierarchyLevel) ?: broken()
            // 폰에는 보이는데 파일에는 지운 것으로 있으면, 이 파일로는 되살려도 안 보인다 → 「파일에 있음」으로 치지 않는다.
            if (found.deletedAt != null || v.deletedAt == null) matchedVisits.add(row)
            if (!apply) {
                val file = Visit(
                    v.startUtcMs, v.endUtcMs, v.startOffsetMin, v.endOffsetMin, found.startLocalDate, found.endLocalDate, v.hierarchyLevel,
                    v.placeRef?.let { googleIds[it] }, v.latE7, v.lngE7, v.semanticType, v.probability, v.candidateProbability,
                )
                if (!found.toVisit(file).sameValue(file)) changed++
            }
        }
    }

    override fun onActivities(batch: List<BackupActivity>) {
        onBatch()
        val dao = db.activityDao()
        for (a in batch) {
            requireReadable(a.id, a.mode, a.visibility, a.locationPrecision, a.firstImportId, a.lastImportId)
            val row: Long? = if (apply) {
                if (dao.insertIgnore(a.toEntity()) != -1L) null else dao.rowIdOf(a.startUtcMs, a.endUtcMs) ?: broken()
            } else {
                if (activitiesBefore == 0L) null else dao.rowIdOf(a.startUtcMs, a.endUtcMs)
            }
            if (row == null) {
                activitiesAdded++
                continue
            }
            activitiesThere++
            if (row > lastActivityRow) continue
            val found = dao.find(a.startUtcMs, a.endUtcMs) ?: broken()
            if (found.deletedAt != null || a.deletedAt == null) matchedActivities.add(row)
            if (!apply) {
                val file = Activity(
                    a.startUtcMs, a.endUtcMs, a.startOffsetMin, a.endOffsetMin, found.startLocalDate, found.endLocalDate,
                    a.startLatE7, a.startLngE7, a.endLatE7, a.endLngE7, a.distanceMeters, a.mode, a.modeProbability, a.probability,
                    a.parkingLatE7, a.parkingLngE7, a.parkingUtcMs,
                )
                if (!found.toActivity(file).sameValue(file)) changed++
            }
        }
    }

    override fun onPathPoints(batch: List<BackupPathPoint>) {
        onBatch()
        val dao = db.pathPointDao()
        for (p in batch) {
            requireReadable(p.lastImportId)
            val row: Long? = if (apply) {
                if (dao.insertIgnore(p.toEntity()) != -1L) null else dao.rowIdOf(p.timeUtcMs, p.latE7, p.lngE7) ?: broken()
            } else {
                if (pointsBefore == 0L) null else dao.rowIdOf(p.timeUtcMs, p.latE7, p.lngE7)
            }
            if (row == null) {
                pointsAdded++
                continue
            }
            pointsThere++
            if (row <= lastPointRow) matchedPoints.add(row)
        }
    }

    /**
     * 안드로이드의 커서 창(2MB)보다 큰 행은 **넣을 수는 있어도 읽을 때 죽는다**(하루 화면·가져오기 이력·백업 만들기).
     * 읽는 쪽의 상한(기록당 4MiB)은 그보다 커서 조작한 파일이 그런 행을 만들 수 있다. 상한은 **앱이 못 읽는 크기 쪽**에 둔다:
     * 더 낮추면 「만들기」는 되는데 되살릴 수 없는 백업이 생긴다. 방문을 읽을 때 장소와 이어 읽으므로 두 행을 더해도 창에 들어가게 잡았다.
     */
    private fun requireReadable(vararg texts: String?) {
        var chars = 0L
        for (t in texts) chars += t?.length ?: 0
        if (chars * 3 <= MAX_ROW_TEXT_BYTES) return // UTF-16 한 단위는 UTF-8 로 3바이트 이하다.
        var bytes = 0L
        for (t in texts) if (t != null) for (c in t) bytes += if (c < '\u0080') 1 else if (c < '\u0800' || c.isSurrogate()) 2 else 3
        if (bytes > MAX_ROW_TEXT_BYTES) broken()
    }

    private fun broken(): Nothing = throw BackupException(BackupErrorKind.BROKEN)

    internal companion object {
        /** 기록 하나의 글자 열을 UTF-8 로 더한 바이트의 상한. */
        const val MAX_ROW_TEXT_BYTES = 960L * 1024
    }
}

/** `rowid` 의 집합. 값 64개를 비트 하나씩으로 접어 담는다(점 30만 개가 낱말 5천 개 안팎). */
internal class RowIdSet {
    private val words = HashMap<Long, Long>()

    var size = 0L
        private set

    fun add(rowId: Long) {
        val key = rowId shr 6
        val bit = 1L shl (rowId and 63L).toInt()
        val old = words[key] ?: 0L
        if (old and bit != 0L) return
        words[key] = old or bit
        size++
    }
}

// ---- 파일의 기록 → DB 행. 모든 열을 옮긴다. 파일에 없는 열(현지 날짜·원본 사본 이름)은 여기서 만든다. ----

private fun BackupImport.toEntity() = ImportRecordEntity(
    id = id, startedAt = startedAt, finishedAt = finishedAt, status = status, sourceName = sourceName, sizeBytes = sizeBytes,
    sha256 = sha256, formatKind = formatKind, rangeStartUtcMs = rangeStartUtcMs, rangeEndUtcMs = rangeEndUtcMs,
    visitsNew = visitsNew, visitsUpdated = visitsUpdated, visitsUnchanged = visitsUnchanged,
    visitsInFileDup = visitsInFileDup, visitsKeyConflict = visitsKeyConflict,
    activitiesNew = activitiesNew, activitiesUpdated = activitiesUpdated, activitiesUnchanged = activitiesUnchanged,
    activitiesInFileDup = activitiesInFileDup, activitiesKeyConflict = activitiesKeyConflict,
    pathPointsNew = pathPointsNew, pathPointsUpdated = pathPointsUpdated, pathPointsUnchanged = pathPointsUnchanged,
    pathPointsInFileDup = pathPointsInFileDup, visitsNoLevel = visitsNoLevel, skippedSegments = skippedSegments,
    unknownKinds = unknownKinds, memoriesSeen = memoriesSeen,
    originalCopyName = null, // 원본 사본은 옮기지 않으므로 이 폰에는 없다.
)

private fun BackupPlace.toEntity() = PlaceEntity(
    id = id, googlePlaceId = googlePlaceId, latE7 = latE7, lngE7 = lngE7, userLabel = userLabel, isSensitive = isSensitive,
    sigunguCode = sigunguCode, dongCode = dongCode, boundaryVersion = boundaryVersion,
    createdAt = createdAt, updatedAt = updatedAt, deletedAt = deletedAt,
)

private fun BackupVisit.toEntity(localPlaceRef: String?) = VisitEntity(
    id = id, startUtcMs = startUtcMs, endUtcMs = endUtcMs, hierarchyLevel = hierarchyLevel,
    startOffsetMin = startOffsetMin, endOffsetMin = endOffsetMin,
    startLocalDate = LocalDates.fromInstant(startUtcMs, startOffsetMin), endLocalDate = LocalDates.fromInstant(endUtcMs, endOffsetMin),
    placeRef = localPlaceRef, latE7 = latE7, lngE7 = lngE7, semanticType = semanticType,
    probability = probability, candidateProbability = candidateProbability,
    visibility = visibility, locationPrecision = locationPrecision,
    sigunguCode = sigunguCode, dongCode = dongCode, boundaryVersion = boundaryVersion,
    firstImportId = firstImportId, lastImportId = lastImportId, createdAt = createdAt, updatedAt = updatedAt, deletedAt = deletedAt,
)

private fun BackupActivity.toEntity() = ActivityEntity(
    id = id, startUtcMs = startUtcMs, endUtcMs = endUtcMs, startOffsetMin = startOffsetMin, endOffsetMin = endOffsetMin,
    startLocalDate = LocalDates.fromInstant(startUtcMs, startOffsetMin), endLocalDate = LocalDates.fromInstant(endUtcMs, endOffsetMin),
    startLatE7 = startLatE7, startLngE7 = startLngE7, endLatE7 = endLatE7, endLngE7 = endLngE7,
    distanceMeters = distanceMeters, mode = mode, modeProbability = modeProbability, probability = probability,
    parkingLatE7 = parkingLatE7, parkingLngE7 = parkingLngE7, parkingUtcMs = parkingUtcMs,
    visibility = visibility, locationPrecision = locationPrecision,
    firstImportId = firstImportId, lastImportId = lastImportId, createdAt = createdAt, updatedAt = updatedAt, deletedAt = deletedAt,
)

private fun BackupPathPoint.toEntity() = PathPointEntity(
    timeUtcMs = timeUtcMs, latE7 = latE7, lngE7 = lngE7, offsetMin = offsetMin,
    localDate = LocalDates.fromInstant(timeUtcMs, offsetMin),
    lastImportId = lastImportId ?: "", // 열은 NOT NULL 이다. 빈 값은 다시 내보낼 때 -1 이 된다.
)
