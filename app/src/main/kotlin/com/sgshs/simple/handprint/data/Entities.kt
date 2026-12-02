package com.sgshs.simple.handprint.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 로컬 DB 스키마 — DB 버전 1 (docs/tech/decisions.md 5절).
 *
 * - 좌표는 도 × 10⁷ 정수(`latE7`·`lngE7`), 순간은 UTC 밀리초, 현지 날짜는 `yyyyMMdd` 정수다.
 * - 합치기 키는 UNIQUE 색인이다(6절). `hierarchyLevel` 은 NOT NULL 이고 파일에 없으면 -1 이다(SQLite 의 UNIQUE 는 NULL 끼리 다르다).
 * - `lastImportId` 는 「이 행을 마지막으로 본 가져오기」다. 값이 안 바뀌어도 고친다(같은 파일 안 키 겹침 판정, 6절).
 * - 삭제는 지움 표시(`deletedAt`)다. 다시 가져와도 되살리지 않는다.
 * - 좌표·장소 ID 를 가진 행(place·visit·activity·path_point)은 `toString` 이 값을 싣지 않는다(11절, 로그·예외 메시지로 새지 않게).
 */

/** 설치 때 만든 값 보관소. `ownerId`(UUID v7), `dbCreatedAt`. */
@Entity(tableName = "meta")
data class MetaEntity(
    @PrimaryKey val key: String,
    val value: String,
)

@Entity(tableName = "import_record")
data class ImportRecordEntity(
    @PrimaryKey val id: String,
    val startedAt: Long,
    val finishedAt: Long?,
    /** [ImportStatus] 의 이름. */
    val status: String,
    val sourceName: String?,
    val sizeBytes: Long?,
    val sha256: String?,
    val formatKind: String?,
    val rangeStartUtcMs: Long?,
    val rangeEndUtcMs: Long?,
    val visitsNew: Long = 0,
    val visitsUpdated: Long = 0,
    val visitsUnchanged: Long = 0,
    val visitsInFileDup: Long = 0,
    val visitsKeyConflict: Long = 0,
    val activitiesNew: Long = 0,
    val activitiesUpdated: Long = 0,
    val activitiesUnchanged: Long = 0,
    val activitiesInFileDup: Long = 0,
    val activitiesKeyConflict: Long = 0,
    val pathPointsNew: Long = 0,
    val pathPointsUpdated: Long = 0,
    val pathPointsUnchanged: Long = 0,
    val pathPointsInFileDup: Long = 0,
    val visitsNoLevel: Long = 0,
    val skippedSegments: Long = 0,
    val unknownKinds: Long = 0,
    val memoriesSeen: Long = 0,
    val originalCopyName: String? = null,
)

enum class ImportStatus { DONE, FAILED, CANCELLED }

@Entity(
    tableName = "place",
    indices = [Index(value = ["googlePlaceId"], unique = true)],
)
data class PlaceEntity(
    @PrimaryKey val id: String,
    val googlePlaceId: String,
    /** 마지막으로 본 대표 좌표. */
    val latE7: Int,
    val lngE7: Int,
    val userLabel: String? = null,
    val isSensitive: Boolean = false,
    val sigunguCode: String? = null,
    val dongCode: String? = null,
    val boundaryVersion: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
) {
    override fun toString(): String = "Place(<redacted>)"
}

@Entity(
    tableName = "visit",
    indices = [
        Index(value = ["startUtcMs", "endUtcMs", "hierarchyLevel"], unique = true),
        Index(value = ["startLocalDate"]),
        Index(value = ["endLocalDate"]),
        Index(value = ["placeRef"]),
    ],
)
data class VisitEntity(
    @PrimaryKey val id: String,
    val startUtcMs: Long,
    val endUtcMs: Long,
    val hierarchyLevel: Int,
    val startOffsetMin: Int,
    val endOffsetMin: Int,
    val startLocalDate: Int,
    val endLocalDate: Int,
    /** → `place.id`. 장소 ID 가 없는 방문은 `null`. */
    val placeRef: String?,
    /** 이 방문 때의 좌표. */
    val latE7: Int,
    val lngE7: Int,
    val semanticType: String?,
    val probability: Double?,
    val candidateProbability: Double?,
    /** 항상 `private`. 다른 값을 읽어도 비공개로 취급한다. */
    val visibility: String = VISIBILITY_PRIVATE,
    /** 항상 `exact`. 나중 값: `dong`·`sigungu`·`hidden`. */
    val locationPrecision: String = PRECISION_EXACT,
    val sigunguCode: String? = null,
    val dongCode: String? = null,
    val boundaryVersion: String? = null,
    val firstImportId: String,
    val lastImportId: String,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
) {
    override fun toString(): String = "Visit(<redacted>)"
}

@Entity(
    tableName = "activity",
    indices = [
        Index(value = ["startUtcMs", "endUtcMs"], unique = true),
        Index(value = ["startLocalDate"]),
        Index(value = ["endLocalDate"]),
    ],
)
data class ActivityEntity(
    @PrimaryKey val id: String,
    val startUtcMs: Long,
    val endUtcMs: Long,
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
    val visibility: String = VISIBILITY_PRIVATE,
    val locationPrecision: String = PRECISION_EXACT,
    val firstImportId: String,
    val lastImportId: String,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
) {
    override fun toString(): String = "Activity(<redacted>)"
}

/**
 * 경로 점. 기본 키가 곧 합치기 키다(`WITHOUT ROWID` 가 아니다 — rowid 가 「처음 넣은 순서」를 지킨다, 5절).
 * 점에는 `id` 도 `deletedAt` 도 없다: 점은 개별로 지우지 않고, 「기기 안 데이터 전부 지우기」로만 사라진다.
 */
@Entity(
    tableName = "path_point",
    primaryKeys = ["timeUtcMs", "latE7", "lngE7"],
    indices = [Index(value = ["localDate"])],
)
data class PathPointEntity(
    val timeUtcMs: Long,
    val latE7: Int,
    val lngE7: Int,
    val offsetMin: Int,
    val localDate: Int,
    val lastImportId: String,
) {
    override fun toString(): String = "PathPoint(<redacted>)"
}

const val VISIBILITY_PRIVATE = "private"
const val PRECISION_EXACT = "exact"
