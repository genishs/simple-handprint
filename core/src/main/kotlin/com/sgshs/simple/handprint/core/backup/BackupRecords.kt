package com.sgshs.simple.handprint.core.backup

/*
 * 백업 파일이 담는 기록. **필드 이름은 DB 열 이름 그대로**이고 파일의 키 이름도 같다(docs/tech/0.2-plan.md 「records.json」).
 * 열을 빠뜨린 채 옮기면 컴파일이 안 되도록 생성자에 기본값을 두지 않는다. 파일에 일부러 넣지 않는 열은 [BackupColumns.EXCLUDED] 에 있다.
 *
 * 좌표·장소 ID·시각·파일 이름이 로그·예외 메시지로 새지 않게 모든 `toString` 은 값을 싣지 않는다(decisions.md 11절).
 */

/** `import_record` 한 행. `originalCopyName` 은 없다(원본 사본을 옮기지 않는다). */
data class BackupImport(
    val id: String,
    val startedAt: Long,
    val finishedAt: Long?,
    val status: String,
    val sourceName: String?,
    val sizeBytes: Long?,
    val sha256: String?,
    val formatKind: String?,
    val rangeStartUtcMs: Long?,
    val rangeEndUtcMs: Long?,
    val visitsNew: Long,
    val visitsUpdated: Long,
    val visitsUnchanged: Long,
    val visitsInFileDup: Long,
    val visitsKeyConflict: Long,
    val activitiesNew: Long,
    val activitiesUpdated: Long,
    val activitiesUnchanged: Long,
    val activitiesInFileDup: Long,
    val activitiesKeyConflict: Long,
    val pathPointsNew: Long,
    val pathPointsUpdated: Long,
    val pathPointsUnchanged: Long,
    val pathPointsInFileDup: Long,
    val visitsNoLevel: Long,
    val skippedSegments: Long,
    val unknownKinds: Long,
    val memoriesSeen: Long,
) {
    override fun toString(): String = "BackupImport(<redacted>)"
}

/** `place` 한 행. */
data class BackupPlace(
    val id: String,
    val googlePlaceId: String,
    val latE7: Int,
    val lngE7: Int,
    val userLabel: String?,
    val isSensitive: Boolean,
    val sigunguCode: String?,
    val dongCode: String?,
    val boundaryVersion: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long?,
) {
    override fun toString(): String = "BackupPlace(<redacted>)"
}

/** `visit` 한 행. `startLocalDate`·`endLocalDate` 는 없다(순간과 오프셋에서 다시 계산한다). */
data class BackupVisit(
    val id: String,
    val startUtcMs: Long,
    val endUtcMs: Long,
    val hierarchyLevel: Int,
    val startOffsetMin: Int,
    val endOffsetMin: Int,
    /** → [BackupPlace.id]. 쓰는 쪽은 장소 목록에 없는 값을 빼고 적는다. 읽은 값은 늘 파일의 장소를 가리키거나 `null` 이다. */
    val placeRef: String?,
    val latE7: Int,
    val lngE7: Int,
    val semanticType: String?,
    val probability: Double?,
    val candidateProbability: Double?,
    val visibility: String,
    val locationPrecision: String,
    val sigunguCode: String?,
    val dongCode: String?,
    val boundaryVersion: String?,
    val firstImportId: String,
    val lastImportId: String,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long?,
) {
    override fun toString(): String = "BackupVisit(<redacted>)"
}

/** `activity` 한 행. `startLocalDate`·`endLocalDate` 는 없다. */
data class BackupActivity(
    val id: String,
    val startUtcMs: Long,
    val endUtcMs: Long,
    val startOffsetMin: Int,
    val endOffsetMin: Int,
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
    val visibility: String,
    val locationPrecision: String,
    val firstImportId: String,
    val lastImportId: String,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long?,
) {
    override fun toString(): String = "BackupActivity(<redacted>)"
}

/**
 * `path_point` 한 행. `localDate` 는 없다.
 * **넘기는 순서가 곧 `rowid` 순서**여야 하고(같은 분 안의 점 순서), 읽는 쪽도 그 순서로 받는다.
 */
data class BackupPathPoint(
    val timeUtcMs: Long,
    val latE7: Int,
    val lngE7: Int,
    val offsetMin: Int,
    /**
     * 파일에는 `imports` 배열에서의 자리(0부터)로 적는다. 그 바꿈은 쓰는 쪽·읽는 쪽이 한다.
     * 쓸 때 목록에 없는 id 이거나 `null` 이면 `-1` 이 되고, `-1` 을 읽으면 `null` 이다.
     */
    val lastImportId: String?,
) {
    override fun toString(): String = "BackupPathPoint(<redacted>)"
}

/** 종류별 기록 수. 지움 표시가 있는 것도 센다. */
data class BackupCounts(
    val imports: Long,
    val places: Long,
    val visits: Long,
    val activities: Long,
    val pathPoints: Long,
) {
    val total: Long get() = imports + places + visits + activities + pathPoints
}

/** 방문·이동의 처음과 끝 순간(UTC 밀리초). 지움 표시가 있는 것도 포함한다. */
data class BackupRange(val startUtcMs: Long, val endUtcMs: Long) {
    override fun toString(): String = "BackupRange(<redacted>)"
}

/** `manifest.json`. [BackupWriter.write] 가 돌려주는 값과, 그 파일을 [BackupReader.read] 한 값은 `==` 로 같다. */
data class BackupManifest(
    val schemaVersion: Int,
    val createdAtUtcMs: Long,
    /** 보여 주기용이다. 판단에 쓰지 않는다. */
    val appVersion: String?,
    val ownerId: String?,
    /** 압축을 푼 `records.json` 바이트의 SHA-256(16진 소문자). */
    val recordsSha256: String,
    val recordsBytes: Long,
    val counts: BackupCounts,
    /** 방문·이동이 하나도 없으면 `null`. */
    val range: BackupRange?,
) {
    override fun toString(): String = "BackupManifest(schemaVersion=$schemaVersion, recordsBytes=$recordsBytes, counts=$counts)"
}

/** [BackupWriter] 에 호출한 쪽이 주는 값. 나머지(해시·건수·기간)는 쓰면서 구한다. */
data class BackupHeader(
    val createdAtUtcMs: Long,
    val appVersion: String,
    val ownerId: String,
) {
    override fun toString(): String = "BackupHeader(<redacted>)"
}

/**
 * DB 표의 열 가운데 파일에 담는 것과 일부러 뺀 것. 표 이름은 DB 의 것이다. `meta` 표는 `ownerId` 만 manifest 에 간다.
 * 스키마에 열이 늘면 시험이 깨져, 이 목록과 [BackupWriter]·[BackupReader] 를 함께 고치게 한다.
 */
object BackupColumns {
    /** `records.json` 에 담는 열. 경로 점은 배열의 자리 순서다(`lastImportId` 는 `imports` 안의 자리 번호로 적는다). */
    val FILE: Map<String, List<String>> = mapOf(
        "import_record" to listOf(
            "id", "startedAt", "finishedAt", "status", "sourceName", "sizeBytes", "sha256", "formatKind", "rangeStartUtcMs", "rangeEndUtcMs",
            "visitsNew", "visitsUpdated", "visitsUnchanged", "visitsInFileDup", "visitsKeyConflict",
            "activitiesNew", "activitiesUpdated", "activitiesUnchanged", "activitiesInFileDup", "activitiesKeyConflict",
            "pathPointsNew", "pathPointsUpdated", "pathPointsUnchanged", "pathPointsInFileDup",
            "visitsNoLevel", "skippedSegments", "unknownKinds", "memoriesSeen",
        ),
        "place" to listOf(
            "id", "googlePlaceId", "latE7", "lngE7", "userLabel", "isSensitive", "sigunguCode", "dongCode", "boundaryVersion",
            "createdAt", "updatedAt", "deletedAt",
        ),
        "visit" to listOf(
            "id", "startUtcMs", "endUtcMs", "hierarchyLevel", "startOffsetMin", "endOffsetMin", "placeRef", "latE7", "lngE7",
            "semanticType", "probability", "candidateProbability", "visibility", "locationPrecision",
            "sigunguCode", "dongCode", "boundaryVersion", "firstImportId", "lastImportId", "createdAt", "updatedAt", "deletedAt",
        ),
        "activity" to listOf(
            "id", "startUtcMs", "endUtcMs", "startOffsetMin", "endOffsetMin", "startLatE7", "startLngE7", "endLatE7", "endLngE7",
            "distanceMeters", "mode", "modeProbability", "probability", "parkingLatE7", "parkingLngE7", "parkingUtcMs",
            "visibility", "locationPrecision", "firstImportId", "lastImportId", "createdAt", "updatedAt", "deletedAt",
        ),
        "path_point" to listOf("timeUtcMs", "latE7", "lngE7", "offsetMin", "lastImportId"),
    )

    /** 파일에 일부러 넣지 않는 열: 다시 계산하는 날짜와, 되살린 폰에는 없는 원본 사본의 이름. */
    val EXCLUDED: Map<String, Set<String>> = mapOf(
        "import_record" to setOf("originalCopyName"),
        "place" to emptySet(),
        "visit" to setOf("startLocalDate", "endLocalDate"),
        "activity" to setOf("startLocalDate", "endLocalDate"),
        "path_point" to setOf("localDate"),
    )
}
