package com.sgshs.simple.handprint.data

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.sgshs.simple.handprint.core.parse.Activity
import com.sgshs.simple.handprint.core.parse.PathPoint
import com.sgshs.simple.handprint.core.parse.Visit
import com.sgshs.simple.handprint.importer.BACKUP_FORMAT_KIND

/*
 * DAO 는 일부러 blocking 이다: 합치기는 한 트랜잭션 안에서 행마다 동기로 돈다(decisions.md 6절 「구현」).
 * 호출하는 쪽(T6)이 백그라운드 스레드에서 `AppDatabase.runInTransaction` 안에 부른다.
 * `INSERT OR IGNORE` 는 들어갔으면 rowid, 키가 겹쳐 무시됐으면 -1 을 돌려 준다.
 */

/*
 * 백업이 표를 rowid 로 끊어 읽을 때의 한 행(`pageAfter`): [rowId] 는 다음 묶음의 시작점이다.
 * 표 전체를 리스트로 올리는 `all()` 은 큰 자료에서 힙을 넘긴다.
 */
class ImportRecordRow(val rowId: Long, @Embedded val row: ImportRecordEntity)

class PlaceRow(val rowId: Long, @Embedded val row: PlaceEntity)

class VisitRow(val rowId: Long, @Embedded val row: VisitEntity)

class ActivityRow(val rowId: Long, @Embedded val row: ActivityEntity)

class PathPointRow(val rowId: Long, @Embedded val row: PathPointEntity)

@Dao
interface MetaDao {
    @Query("SELECT value FROM meta WHERE `key` = :key")
    fun get(key: String): String?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun putIfAbsent(row: MetaEntity): Long

    /** 있으면 값을 바꾼다. `meta` 는 키·값뿐이라 지웠다 다시 넣어도 잃는 것이 없다. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun put(row: MetaEntity)

    @Query("DELETE FROM meta WHERE `key` = :key")
    fun delete(key: String)

    @Query("SELECT COUNT(*) FROM meta")
    fun count(): Long
}

@Dao
interface ImportRecordDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    fun insert(row: ImportRecordEntity)

    @androidx.room.Update
    fun update(row: ImportRecordEntity)

    @Query("SELECT * FROM import_record WHERE id = :id")
    fun get(id: String): ImportRecordEntity?

    @Query("SELECT * FROM import_record ORDER BY startedAt, rowid")
    fun all(): List<ImportRecordEntity>

    /** 같은 내용의 파일을 이미 가져온 적이 있는가(DONE 만). 결과 화면의 「이미 가져온 적 있는 파일」(decisions.md 8절). */
    @Query("SELECT EXISTS(SELECT 1 FROM import_record WHERE sha256 = :sha256 AND status = 'DONE')")
    fun hasDoneWithHash(sha256: String): Boolean

    /**
     * 가장 최근에 끝난(DONE) 가져오기. 결과 화면의 기간 알림이 비교하는 대상.
     * **백업 되살리기의 이력은 뺀다**: 넣으면 다음 타임라인 파일의 기간을 백업의 기간과 견주게 된다.
     */
    @Query(
        """SELECT * FROM import_record WHERE status = 'DONE' AND (formatKind IS NULL OR formatKind != '$BACKUP_FORMAT_KIND')
           ORDER BY finishedAt DESC, rowid DESC LIMIT 1""",
    )
    fun lastDone(): ImportRecordEntity?


    @Query("SELECT EXISTS(SELECT 1 FROM import_record WHERE id = :id AND status = 'DONE')")
    fun isDone(id: String): Boolean

    /** 지워진 사본 이름을 기록에서 비운다. */
    @Query("UPDATE import_record SET originalCopyName = NULL WHERE originalCopyName = :name")
    fun clearOriginalCopyName(name: String)

    @Query("SELECT COUNT(*) FROM import_record")
    fun count(): Long

    @Query("SELECT rowid AS rowId, * FROM import_record WHERE rowid > :afterRowId ORDER BY rowid LIMIT :limit")
    fun pageAfter(afterRowId: Long, limit: Int): List<ImportRecordRow>

    /** 가져오기 이력(화면): 최근 것이 먼저. 같은 시각이면 나중에 쓴 것이 먼저. */
    @Query("SELECT * FROM import_record ORDER BY startedAt DESC, rowid DESC")
    fun newestFirst(): List<ImportRecordEntity>
}

/** 날짜 범위(`yyyyMMdd` 두 개). 달력이 「기록이 있는 날」을 찾는 데 쓴다. */
class DateSpan(val startDate: Int, val endDate: Int) {
    override fun toString() = "DateSpan(<redacted>)"
}

/** 경로 점의 날짜를 다시 계산할 때 읽는 구간 한 줄([VisitDao.segmentsAfter]·[ActivityDao.segmentsAfter]). */
class SegmentRow(val rowId: Long, val startUtcMs: Long, val endUtcMs: Long, val startOffsetMin: Int, val endOffsetMin: Int) {
    override fun toString() = "SegmentRow(<redacted>)"
}

/** 경로 점의 날짜를 다시 계산할 때 읽는 점 한 줄([PathPointDao.pageByTime]). */
class PointDateRow(val rowId: Long, val timeUtcMs: Long, val offsetMin: Int, val localDate: Int) {
    override fun toString() = "PointDateRow(<redacted>)"
}

@Dao
interface PlaceDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertIgnore(row: PlaceEntity): Long

    @Query("SELECT id FROM place WHERE googlePlaceId = :googlePlaceId")
    fun idOf(googlePlaceId: String): String?

    @Query("SELECT * FROM place WHERE googlePlaceId = :googlePlaceId")
    fun byGoogleId(googlePlaceId: String): PlaceEntity?

    @Query("SELECT * FROM place WHERE id = :id")
    fun byId(id: String): PlaceEntity?

    /** 사용자가 붙인 이름을 쓰거나 지운다(`null`). 부르는 쪽이 규칙([com.sgshs.simple.handprint.core.place.PlaceName])을 거친 값을 준다. */
    @Query("UPDATE place SET userLabel = :label, updatedAt = :now WHERE id = :id")
    fun setLabel(id: String, label: String?, now: Long): Int

    /** 되살리기: **이름이 비어 있을 때만** 채운다. */
    @Query("UPDATE place SET userLabel = :label, updatedAt = :now WHERE id = :id AND (userLabel IS NULL OR userLabel = '')")
    fun fillLabel(id: String, label: String, now: Long): Int

    /** 이름이 붙은 장소. 사용자가 붙인 것만이라 수가 적다. */
    @Query("SELECT googlePlaceId, userLabel FROM place WHERE userLabel IS NOT NULL AND userLabel <> ''")
    fun named(): List<NamedPlace>

    @Query("UPDATE place SET latE7 = :latE7, lngE7 = :lngE7, updatedAt = :now WHERE id = :id")
    fun updateCoords(id: String, latE7: Int, lngE7: Int, now: Long)

    @Query("SELECT rowid AS rowId, * FROM place WHERE rowid > :afterRowId ORDER BY rowid LIMIT :limit")
    fun pageAfter(afterRowId: Long, limit: Int): List<PlaceRow>

    @Query("SELECT * FROM place ORDER BY rowid")
    fun all(): List<PlaceEntity>

    @Query("SELECT COUNT(*) FROM place")
    fun count(): Long
}

/** [PlaceDao.named] 의 결과. */
class NamedPlace(val googlePlaceId: String, val userLabel: String) {
    override fun toString() = "NamedPlace(<redacted>)"
}

/** [VisitDao.withPlaceByRowId] 의 결과: 방문의 모든 열과 그 방문이 가리키는 장소의 `googlePlaceId`. */
class VisitWithPlace(@Embedded val visit: VisitEntity, val googlePlaceId: String?) {
    override fun toString() = "VisitWithPlace(<redacted>)"
}

/** [VisitDao.find] 의 결과: 값 비교에 필요한 열과 `lastImportId`·`deletedAt`. `placeId` 는 `place.googlePlaceId` 다. */
class VisitFound(
    val lastImportId: String,
    val deletedAt: Long?,
    val startOffsetMin: Int,
    val endOffsetMin: Int,
    val startLocalDate: Int,
    val endLocalDate: Int,
    val placeId: String?,
    val latE7: Int,
    val lngE7: Int,
    val semanticType: String?,
    val probability: Double?,
    val candidateProbability: Double?,
) {
    /** 키(시각 둘·단계)는 호출한 쪽이 이미 안다. 파서가 내는 모양으로 되살린다. */
    fun toVisit(key: Visit) = Visit(
        key.startUtcMs, key.endUtcMs, startOffsetMin, endOffsetMin, startLocalDate, endLocalDate, key.hierarchyLevel,
        placeId, latE7, lngE7, semanticType, probability, candidateProbability,
    )

    override fun toString() = "VisitFound(<redacted>)"
}

@Dao
interface VisitDao {
    @Query("SELECT rowid AS rowId, * FROM visit WHERE rowid > :afterRowId ORDER BY rowid LIMIT :limit")
    fun pageAfter(afterRowId: Long, limit: Int): List<VisitRow>

    /** 있는 장소를 가리키는 방문 수. 백업에서 `placeRef` 가 빠지지 않았는지 견준다. */
    @Query("SELECT COUNT(*) FROM visit WHERE placeRef IN (SELECT id FROM place)")
    fun countWithPlace(): Long

    /** 방문 삽입 전 선검사: 키가 이미 있으면 `place` 행을 만들지 않고 돌아간다(orphan place 방지). [insertIgnore] 의 IGNORE 는 이것을 빠져나온 경우를 위한 안전망이다. */
    @Query("SELECT EXISTS(SELECT 1 FROM visit WHERE startUtcMs = :s AND endUtcMs = :e AND hierarchyLevel = :level)")
    fun exists(s: Long, e: Long, level: Int): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertIgnore(row: VisitEntity): Long

    @Query(
        """SELECT v.lastImportId AS lastImportId, v.deletedAt AS deletedAt,
                  v.startOffsetMin AS startOffsetMin, v.endOffsetMin AS endOffsetMin,
                  v.startLocalDate AS startLocalDate, v.endLocalDate AS endLocalDate,
                  p.googlePlaceId AS placeId, v.latE7 AS latE7, v.lngE7 AS lngE7,
                  v.semanticType AS semanticType, v.probability AS probability, v.candidateProbability AS candidateProbability
           FROM visit v LEFT JOIN place p ON p.id = v.placeRef
           WHERE v.startUtcMs = :s AND v.endUtcMs = :e AND v.hierarchyLevel = :level""",
    )
    fun find(s: Long, e: Long, level: Int): VisitFound?

    /** 합치기 키로 행의 `rowid` 를 찾는다(백업 확인·되살리기: 「이 폰에 있는가」). */
    @Query("SELECT rowid FROM visit WHERE startUtcMs = :s AND endUtcMs = :e AND hierarchyLevel = :level")
    fun rowIdOf(s: Long, e: Long, level: Int): Long?

    /** [rowIdOf] 로 찾은 행 전부(백업의 값과 견준다). */
    @Query("SELECT v.*, p.googlePlaceId AS googlePlaceId FROM visit v LEFT JOIN place p ON p.id = v.placeRef WHERE v.rowid = :rowId")
    fun withPlaceByRowId(rowId: Long): VisitWithPlace?

    @Query("SELECT MAX(rowid) FROM visit")
    fun maxRowId(): Long?

    @Query("UPDATE visit SET lastImportId = :importId WHERE startUtcMs = :s AND endUtcMs = :e AND hierarchyLevel = :level")
    fun touch(s: Long, e: Long, level: Int, importId: String)

    @Query(
        """UPDATE visit SET startOffsetMin = :startOffsetMin, endOffsetMin = :endOffsetMin,
                  startLocalDate = :startLocalDate, endLocalDate = :endLocalDate, placeRef = :placeRef,
                  latE7 = :latE7, lngE7 = :lngE7, semanticType = :semanticType,
                  probability = :probability, candidateProbability = :candidateProbability,
                  lastImportId = :importId, updatedAt = :now
           WHERE startUtcMs = :s AND endUtcMs = :e AND hierarchyLevel = :level""",
    )
    fun updateValues(
        s: Long, e: Long, level: Int,
        startOffsetMin: Int, endOffsetMin: Int, startLocalDate: Int, endLocalDate: Int, placeRef: String?,
        latE7: Int, lngE7: Int, semanticType: String?, probability: Double?, candidateProbability: Double?,
        importId: String, now: Long,
    )

    /** 앱 안에서 지움(지움 표시). 다시 가져와도 되살아나지 않는다. */
    @Query("UPDATE visit SET deletedAt = :now WHERE id = :id")
    fun markDeleted(id: String, now: Long)

    /**
     * 하루 화면: 시작 날과 끝 날 **사이**의 모든 날(자정을 넘기는 구간은 양쪽 날에 나온다, decisions.md 7절). 지운 것은 뺀다.
     * 날짜변경선을 넘으면 끝 날이 시작 날보다 앞설 수 있어, 두 날의 작은 쪽~큰 쪽으로 본다(둘 중 하나는 D 이하이고 하나는 D 이상).
     * 같은 시작에서는 단계 0(큰 단위)이 먼저다.
     */
    @Query(
        """SELECT * FROM visit WHERE deletedAt IS NULL AND (startLocalDate <= :date OR endLocalDate <= :date)
               AND (startLocalDate >= :date OR endLocalDate >= :date) ORDER BY startUtcMs, hierarchyLevel, endUtcMs""",
    )
    fun onDate(date: Int): List<VisitEntity>

    @Query("SELECT * FROM visit ORDER BY rowid")
    fun all(): List<VisitEntity>

    @Query("SELECT COUNT(*) FROM visit")
    fun count(): Long

    /** 화면에 보이는 방문 수(지운 것 제외). */
    @Query("SELECT COUNT(*) FROM visit WHERE deletedAt IS NULL")
    fun countVisible(): Long

    /** 가장 이른 날. 끝 날이 시작 날보다 앞설 수 있어 두 열을 다 본다(따로 물어 각각의 색인을 쓴다). */
    @Query(
        """SELECT MIN(d) FROM (SELECT MIN(startLocalDate) AS d FROM visit WHERE deletedAt IS NULL
               UNION ALL SELECT MIN(endLocalDate) FROM visit WHERE deletedAt IS NULL)""",
    )
    fun firstDate(): Int?

    @Query(
        """SELECT MAX(d) FROM (SELECT MAX(startLocalDate) AS d FROM visit WHERE deletedAt IS NULL
               UNION ALL SELECT MAX(endLocalDate) FROM visit WHERE deletedAt IS NULL)""",
    )
    fun lastDate(): Int?

    /** 달력: `[from, to]`(`yyyyMMdd`)와 겹치는 방문의 (시작 날, 끝 날) 쌍. 같은 쌍은 한 번만 나온다(수만 건이어도 날수만큼이다). 끝 날이 앞설 수 있다. */
    @Query(
        """SELECT DISTINCT startLocalDate AS startDate, endLocalDate AS endDate FROM visit WHERE deletedAt IS NULL
               AND (startLocalDate <= :to OR endLocalDate <= :to) AND (startLocalDate >= :from OR endLocalDate >= :from)""",
    )
    fun spansOverlapping(from: Int, to: Int): List<DateSpan>

    /** 지운 것까지 모든 방문의 시각·오프셋을 `rowid` 로 끊어 읽는다(경로 점의 날짜 계산). */
    @Query("SELECT rowid AS rowId, startUtcMs, endUtcMs, startOffsetMin, endOffsetMin FROM visit WHERE rowid > :afterRowId ORDER BY rowid LIMIT :limit")
    fun segmentsAfter(afterRowId: Long, limit: Int): List<SegmentRow>
}

class ActivityFound(
    val lastImportId: String,
    val deletedAt: Long?,
    val startOffsetMin: Int,
    val endOffsetMin: Int,
    val startLocalDate: Int,
    val endLocalDate: Int,
    val startLatE7: Int,
    val startLngE7: Int,
    val endLatE7: Int,
    val endLngE7: Int,
    val distanceMeters: Double?,
    val mode: String?,
    val modeProbability: Double?,
    val probability: Double?,
    val parkingLatE7: Int?,
    val parkingLngE7: Int?,
    val parkingUtcMs: Long?,
) {
    fun toActivity(key: Activity) = Activity(
        key.startUtcMs, key.endUtcMs, startOffsetMin, endOffsetMin, startLocalDate, endLocalDate,
        startLatE7, startLngE7, endLatE7, endLngE7, distanceMeters, mode, modeProbability, probability,
        parkingLatE7, parkingLngE7, parkingUtcMs,
    )

    override fun toString() = "ActivityFound(<redacted>)"
}

@Dao
interface ActivityDao {
    @Query("SELECT rowid AS rowId, * FROM activity WHERE rowid > :afterRowId ORDER BY rowid LIMIT :limit")
    fun pageAfter(afterRowId: Long, limit: Int): List<ActivityRow>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertIgnore(row: ActivityEntity): Long

    @Query(
        """SELECT lastImportId, deletedAt, startOffsetMin, endOffsetMin, startLocalDate, endLocalDate,
                  startLatE7, startLngE7, endLatE7, endLngE7, distanceMeters, mode, modeProbability, probability,
                  parkingLatE7, parkingLngE7, parkingUtcMs
           FROM activity WHERE startUtcMs = :s AND endUtcMs = :e""",
    )
    fun find(s: Long, e: Long): ActivityFound?

    /** [VisitDao.rowIdOf] 와 같다. */
    @Query("SELECT rowid FROM activity WHERE startUtcMs = :s AND endUtcMs = :e")
    fun rowIdOf(s: Long, e: Long): Long?

    @Query("SELECT * FROM activity WHERE rowid = :rowId")
    fun byRowId(rowId: Long): ActivityEntity?

    @Query("SELECT MAX(rowid) FROM activity")
    fun maxRowId(): Long?

    @Query("UPDATE activity SET lastImportId = :importId WHERE startUtcMs = :s AND endUtcMs = :e")
    fun touch(s: Long, e: Long, importId: String)

    @Query(
        """UPDATE activity SET startOffsetMin = :startOffsetMin, endOffsetMin = :endOffsetMin,
                  startLocalDate = :startLocalDate, endLocalDate = :endLocalDate,
                  startLatE7 = :startLatE7, startLngE7 = :startLngE7, endLatE7 = :endLatE7, endLngE7 = :endLngE7,
                  distanceMeters = :distanceMeters, mode = :mode, modeProbability = :modeProbability, probability = :probability,
                  parkingLatE7 = :parkingLatE7, parkingLngE7 = :parkingLngE7, parkingUtcMs = :parkingUtcMs,
                  lastImportId = :importId, updatedAt = :now
           WHERE startUtcMs = :s AND endUtcMs = :e""",
    )
    fun updateValues(
        s: Long, e: Long,
        startOffsetMin: Int, endOffsetMin: Int, startLocalDate: Int, endLocalDate: Int,
        startLatE7: Int, startLngE7: Int, endLatE7: Int, endLngE7: Int,
        distanceMeters: Double?, mode: String?, modeProbability: Double?, probability: Double?,
        parkingLatE7: Int?, parkingLngE7: Int?, parkingUtcMs: Long?,
        importId: String, now: Long,
    )

    @Query("UPDATE activity SET deletedAt = :now WHERE id = :id")
    fun markDeleted(id: String, now: Long)

    /** [VisitDao.onDate] 와 같은 날짜 규칙. */
    @Query(
        """SELECT * FROM activity WHERE deletedAt IS NULL AND (startLocalDate <= :date OR endLocalDate <= :date)
               AND (startLocalDate >= :date OR endLocalDate >= :date) ORDER BY startUtcMs, endUtcMs""",
    )
    fun onDate(date: Int): List<ActivityEntity>

    @Query("SELECT * FROM activity ORDER BY rowid")
    fun all(): List<ActivityEntity>

    @Query("SELECT COUNT(*) FROM activity")
    fun count(): Long

    @Query("SELECT COUNT(*) FROM activity WHERE deletedAt IS NULL")
    fun countVisible(): Long

    @Query(
        """SELECT MIN(d) FROM (SELECT MIN(startLocalDate) AS d FROM activity WHERE deletedAt IS NULL
               UNION ALL SELECT MIN(endLocalDate) FROM activity WHERE deletedAt IS NULL)""",
    )
    fun firstDate(): Int?

    @Query(
        """SELECT MAX(d) FROM (SELECT MAX(startLocalDate) AS d FROM activity WHERE deletedAt IS NULL
               UNION ALL SELECT MAX(endLocalDate) FROM activity WHERE deletedAt IS NULL)""",
    )
    fun lastDate(): Int?

    @Query(
        """SELECT DISTINCT startLocalDate AS startDate, endLocalDate AS endDate FROM activity WHERE deletedAt IS NULL
               AND (startLocalDate <= :to OR endLocalDate <= :to) AND (startLocalDate >= :from OR endLocalDate >= :from)""",
    )
    fun spansOverlapping(from: Int, to: Int): List<DateSpan>

    @Query("SELECT rowid AS rowId, startUtcMs, endUtcMs, startOffsetMin, endOffsetMin FROM activity WHERE rowid > :afterRowId ORDER BY rowid LIMIT :limit")
    fun segmentsAfter(afterRowId: Long, limit: Int): List<SegmentRow>
}

class PathPointFound(val lastImportId: String, val offsetMin: Int, val localDate: Int) {
    fun toPathPoint(key: PathPoint) = PathPoint(key.timeUtcMs, key.latE7, key.lngE7, offsetMin, localDate)

    override fun toString() = "PathPointFound(<redacted>)"
}

@Dao
interface PathPointDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertIgnore(row: PathPointEntity): Long

    @Query("SELECT lastImportId, offsetMin, localDate FROM path_point WHERE timeUtcMs = :time AND latE7 = :latE7 AND lngE7 = :lngE7")
    fun find(time: Long, latE7: Int, lngE7: Int): PathPointFound?

    /** [VisitDao.rowIdOf] 와 같다. */
    @Query("SELECT rowid FROM path_point WHERE timeUtcMs = :time AND latE7 = :latE7 AND lngE7 = :lngE7")
    fun rowIdOf(time: Long, latE7: Int, lngE7: Int): Long?

    @Query("SELECT MAX(rowid) FROM path_point")
    fun maxRowId(): Long?

    @Query("UPDATE path_point SET lastImportId = :importId WHERE timeUtcMs = :time AND latE7 = :latE7 AND lngE7 = :lngE7")
    fun touch(time: Long, latE7: Int, lngE7: Int, importId: String)

    @Query(
        """UPDATE path_point SET offsetMin = :offsetMin, localDate = :localDate, lastImportId = :importId
           WHERE timeUtcMs = :time AND latE7 = :latE7 AND lngE7 = :lngE7""",
    )
    fun updateValues(time: Long, latE7: Int, lngE7: Int, offsetMin: Int, localDate: Int, importId: String)

    /**
     * 하루의 경로. **같은 분 안의 점 순서는 `rowid`(= 처음 넣은 순서)**다. 점 시각이 분 단위라 시각만으로는 순서가 정해지지 않는다(decisions.md 5절).
     * 한 파일 안의 순서는 보장되지만, 여러 파일에 걸친 같은 분의 점은 「처음 가져온 파일에 나온 순서」다(알려진 제약, 6절).
     */
    @Query("SELECT timeUtcMs, latE7, lngE7, offsetMin AS offsetMinutes, localDate FROM path_point WHERE localDate = :date ORDER BY timeUtcMs, rowid")
    fun onDate(date: Int): List<PathPoint>

    @Query("SELECT rowid AS rowId, * FROM path_point WHERE rowid > :afterRowId ORDER BY rowid LIMIT :limit")
    fun pageAfter(afterRowId: Long, limit: Int): List<PathPointRow>

    @Query("SELECT * FROM path_point ORDER BY rowid")
    fun all(): List<PathPointEntity>

    @Query("SELECT COUNT(*) FROM path_point")
    fun count(): Long

    /** 그날의 경로 점 수(하루 화면의 요약). */
    @Query("SELECT COUNT(*) FROM path_point WHERE localDate = :date")
    fun countOn(date: Int): Long

    @Query("SELECT MIN(localDate) FROM path_point")
    fun firstDate(): Int?

    @Query("SELECT MAX(localDate) FROM path_point")
    fun lastDate(): Int?

    /** 달력: `[from, to]` 안에서 경로 점이 있는 날. */
    @Query("SELECT DISTINCT localDate FROM path_point WHERE localDate BETWEEN :from AND :to")
    fun datesIn(from: Int, to: Int): List<Int>

    /**
     * 모든 점을 시각순(같은 시각은 `rowid` 순)으로 끊어 읽는다: `(afterTime, afterRowId)` 다음부터 [limit] 개.
     * 시각은 합치기 키의 색인을 타고, `timeUtcMs >= :afterTime` 이 색인의 시작 자리를 정한다.
     */
    @Query(
        """SELECT rowid AS rowId, timeUtcMs, offsetMin, localDate FROM path_point
           WHERE timeUtcMs >= :afterTime AND (timeUtcMs > :afterTime OR rowid > :afterRowId)
           ORDER BY timeUtcMs, rowid LIMIT :limit""",
    )
    fun pageByTime(afterTime: Long, afterRowId: Long, limit: Int): List<PointDateRow>

    /** 오프셋·날짜만 고친다. 행을 지웠다 다시 넣지 않아 `rowid` 순서가 그대로다. */
    @Query("UPDATE path_point SET offsetMin = :offsetMin, localDate = :localDate WHERE rowid = :rowId")
    fun updateDate(rowId: Long, offsetMin: Int, localDate: Int)
}
