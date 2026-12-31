package com.sgshs.simple.handprint.backup

import com.sgshs.simple.handprint.core.backup.BackupActivity
import com.sgshs.simple.handprint.core.backup.BackupErrorKind
import com.sgshs.simple.handprint.core.backup.BackupException
import com.sgshs.simple.handprint.core.backup.BackupImport
import com.sgshs.simple.handprint.core.backup.BackupPathPoint
import com.sgshs.simple.handprint.core.backup.BackupPlace
import com.sgshs.simple.handprint.core.backup.BackupSink
import com.sgshs.simple.handprint.core.backup.BackupVisit
import com.sgshs.simple.handprint.core.place.PlaceName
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
 * - **「바뀐 기록」**: 시작할 때 폰에 있던 방문·이동 가운데 파일에도 키가 있는데 [content] 가 다른 것. 방문은 가리키는 장소
 *   (`googlePlaceId`)와 그 장소의 [content] 도 본다. [apply] 여도 센다(「마지막 백업」 날짜를 적을지가 여기에 달렸다).
 * - **이미 있는 행은 읽기만 한다.** `REPLACE`·삭제는 없고, `UPDATE` 는 하나뿐이다: 폰의 장소에 **이름이 비어 있을 때만** 파일의 이름을 채운다
 *   (0.3-plan.md 「장소에 이름 붙이기」). 파일의 이름은 [PlaceName.normalize] 를 거친다.
 * - **붙인 이름**은 방문과 따로 견준다: 방문이 가리키지 않는 장소의 이름도 잃으면 안 되고, 이름 하나를 방문 수백 건으로 세지 않는다.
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
    private val clock: () -> Long = System::currentTimeMillis,
    /** 묶음을 받을 때마다 먼저 불린다(시험용). */
    private val onBatch: () -> Unit = {},
) : BackupSink {
    private val visitsBefore = db.visitDao().count()
    private val activitiesBefore = db.activityDao().count()
    private val pointsBefore = db.pathPointDao().count()
    private val placesBefore = db.placeDao().count()

    /** 시작할 때 폰에서 이름이 붙어 있던 장소: `googlePlaceId` → 이름. */
    private val phoneNames: Map<String, String> = db.placeDao().named().associate { it.googlePlaceId to it.userLabel }

    /** [phoneNames] 가운데 파일에 같은 이름이 있는 것. */
    private val keptNames = HashSet<String>()

    /** 파일의 이름이 채워지는(채워진) 폰 장소의 `googlePlaceId`. */
    private val filledNames = HashSet<String>()

    /** 이번에 넣은 장소의 `googlePlaceId`. 파일에 같은 장소가 두 번 있어도 새 장소를 「채움」으로 세지 않는다. */
    private val insertedPlaces = HashSet<String>()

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

    // 「바뀐 기록」. 파일에 같은 키가 두 번 있어도 한 행은 한 번만 센다.
    private val changedVisits = RowIdSet()
    private val changedActivities = RowIdSet()

    /** 폰의 장소와 [content] 가 다른 파일의 장소 id. */
    private val changedPlaces = HashSet<String>()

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

    fun comparison() = RestoreComparison(
        added(), onlyOnPhone(), changedVisits.size + changedActivities.size,
        namesNotInFile = (phoneNames.size - keptNames.size).toLong(),
    )

    /** 폰의 빈 이름 가운데 파일의 것이 채워지는 곳의 수([apply] 면 채운 수). */
    fun namesFilled() = filledNames.size.toLong()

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
            // 장소가 하나도 없는 폰의 확인에서는 장소를 찾을 일이 없다.
            val mine = if (apply || placesBefore > 0L) dao.byGoogleId(p.googlePlaceId) else null
            if (mine != null && mine.content() != p.toEntity().content()) changedPlaces.add(p.id)
            compareName(p, mine)
            if (!apply) continue
            var local = mine?.id
            if (local == null) {
                if (dao.insertIgnore(p.toEntity()) != -1L) {
                    local = p.id
                    insertedPlaces.add(p.googlePlaceId)
                } else {
                    local = dao.idOf(p.googlePlaceId) ?: broken()
                }
            }
            localPlaceIds[p.id] = local
        }
    }

    /** 붙인 이름을 견주고, [apply] 면 폰의 빈 이름을 채운다. [mine] 은 폰의 같은 장소다. */
    private fun compareName(p: BackupPlace, mine: PlaceEntity?) {
        val fileName = PlaceName.normalize(p.userLabel)
        val phoneName = phoneNames[p.googlePlaceId]
        if (phoneName != null) {
            // 둘 다 있고 다르면 폰의 것을 둔다.
            if (PlaceName.normalize(phoneName) == fileName) keptNames.add(p.googlePlaceId)
            return
        }
        if (fileName == null || mine == null || p.googlePlaceId in insertedPlaces) return
        if (filledNames.add(p.googlePlaceId) && apply) db.placeDao().fillLabel(mine.id, fileName, clock())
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
            val mine = dao.withPlaceByRowId(row) ?: broken()
            // 폰에는 보이는데 파일에는 지운 것으로 있으면, 이 파일로는 되살려도 안 보인다 → 「파일에 있음」으로 치지 않는다(「폰에만 있음」).
            if (mine.visit.deletedAt == null && v.deletedAt != null) continue
            matchedVisits.add(row)
            // 장소는 행의 id 가 설치마다 다를 수 있어 `googlePlaceId` 로 견준다. 그래서 `placeRef` 열은 폰의 것으로 맞춰 놓고 본다.
            val samePlace = mine.googlePlaceId == v.placeRef?.let { googleIds[it] } && v.placeRef !in changedPlaces
            if (!samePlace || mine.visit.content() != v.toEntity(mine.visit.placeRef).content()) changedVisits.add(row)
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
            val mine = dao.byRowId(row) ?: broken()
            if (mine.deletedAt == null && a.deletedAt != null) continue
            matchedActivities.add(row)
            if (mine.content() != a.toEntity().content()) changedActivities.add(row)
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

// ---- 「값이 같은가」 ----
// 행을 통째로 견주고, 보지 않는 열만 같게 만든다: 열이 늘면 따로 고치지 않아도 「다름」에 든다(지운 뒤 되살렸을 때 잃는 것이 없는 쪽).
// 보지 않는 것은 행의 이름표(`id`)·가져오기 번호·만든/고친 시각·다시 계산하는 현지 날짜다. 지움 표시는 **지웠는가**만 본다.
// 실수의 `+ 0.0` 은 `-0.0` 을 `0.0` 으로 본다(SQLite 는 정수꼴 실수의 부호를 잃는다).

private fun VisitEntity.content() = copy(
    id = "", firstImportId = "", lastImportId = "", createdAt = 0, updatedAt = 0, startLocalDate = 0, endLocalDate = 0,
    deletedAt = deletedAt?.let { 0L }, probability = probability?.plus(0.0), candidateProbability = candidateProbability?.plus(0.0),
)

private fun ActivityEntity.content() = copy(
    id = "", firstImportId = "", lastImportId = "", createdAt = 0, updatedAt = 0, startLocalDate = 0, endLocalDate = 0,
    deletedAt = deletedAt?.let { 0L }, distanceMeters = distanceMeters?.plus(0.0),
    modeProbability = modeProbability?.plus(0.0), probability = probability?.plus(0.0),
)

/**
 * 장소의 대표 좌표는 「마지막으로 본 방문의 좌표」라 보지 않는다(방문의 좌표는 방문에서 견준다).
 * 붙인 이름도 여기서는 보지 않는다 — [RestoreWalk] 가 장소마다 따로 센다.
 */
private fun PlaceEntity.content() =
    copy(id = "", latE7 = 0, lngE7 = 0, userLabel = null, createdAt = 0, updatedAt = 0, deletedAt = deletedAt?.let { 0L })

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
