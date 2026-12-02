package com.sgshs.simple.handprint.importer

import com.sgshs.simple.handprint.data.ImportRecordEntity

/**
 * 가져오기 하나가 만든 건수 묶음(방문·이동·경로 점과 건너뛴 것). 결과 화면과 가져오기 이력이 같이 쓴다. 값(좌표·시각)은 없다.
 * 합계는 방문·이동·경로 점을 더한 값이다.
 */
data class ImportCounts(
    val visits: MergeCounts,
    val activities: MergeCounts,
    val pathPoints: MergeCounts,
    /** `hierarchyLevel` 이 없어 「모름」(-1)으로 넣은 방문 수(decisions.md 6절). */
    val visitsNoLevel: Long,
    val skippedSegments: Long,
    val unknownKinds: Long,
    val memoriesSeen: Long,
) {
    val added: Long get() = visits.new + activities.new + pathPoints.new
    val updated: Long get() = visits.updated + activities.updated + pathPoints.updated
    val unchanged: Long get() = visits.unchanged + activities.unchanged + pathPoints.unchanged

    /** 파일 안에서 키가 겹쳐 뒤의 것을 넣지 않은 수(값이 같았던 것). 0 이 아닐 때만 화면에 보인다. */
    val inFileDup: Long get() = visits.inFileDup + activities.inFileDup + pathPoints.inFileDup

    /** 파일 안에서 키가 겹치고 값이 달라 뒤의 것을 넣지 않은 수. 0 이 아닐 때만 화면에 보인다. */
    val keyConflict: Long get() = visits.keyConflict + activities.keyConflict

    companion object {
        /** `import_record` 한 줄에서(가져오기 이력). */
        fun of(r: ImportRecordEntity) = ImportCounts(
            visits = MergeCounts(r.visitsNew, r.visitsUpdated, r.visitsUnchanged, r.visitsInFileDup, r.visitsKeyConflict),
            activities = MergeCounts(r.activitiesNew, r.activitiesUpdated, r.activitiesUnchanged, r.activitiesInFileDup, r.activitiesKeyConflict),
            pathPoints = MergeCounts(r.pathPointsNew, r.pathPointsUpdated, r.pathPointsUnchanged, r.pathPointsInFileDup, 0),
            visitsNoLevel = r.visitsNoLevel,
            skippedSegments = r.skippedSegments,
            unknownKinds = r.unknownKinds,
            memoriesSeen = r.memoriesSeen,
        )

        /** 방금 끝난 가져오기에서. */
        fun of(r: ImportResult) = ImportCounts(
            visits = r.visits, activities = r.activities, pathPoints = r.pathPoints,
            visitsNoLevel = r.summary.visitsNoLevel, skippedSegments = r.summary.skippedSegments,
            unknownKinds = r.summary.unknownKinds, memoriesSeen = r.summary.memories,
        )
    }
}

/** 잘 끝난 가져오기를 결과 화면에 보이려고 줄인 모양. 좌표·장소 ID 가 없고 `toString` 에 기간이 안 나온다. */
data class ImportDoneSummary(
    val counts: ImportCounts,
    /** 같은 내용(SHA-256)의 파일을 이미 가져온 적이 있다. 합치기는 그대로 탔으니 늘어난 기록은 없다. */
    val alreadyImported: Boolean,
    /** 이번 파일의 기간. 가져올 구간이 하나도 없었으면 `null`. */
    val range: UtcRange?,
    /** 직전 DONE 가져오기의 기간. 없으면 `null`. */
    val previousRange: UtcRange?,
    val sizeBytes: Long,
    val elapsedMs: Long,
) {
    /**
     * **지난번보다 기간이 줄었는가**(0.1-plan.md T8, 인수 기준 3). 이번 파일이 지난번 가져온 기간의 앞이나 뒤를 덮지 못하면 참이다.
     * 구글이 오래된 기록을 지운 뒤에 내보낸 파일일 수 있다는 뜻이다 — 이 앱의 기록은 지우지 않으므로 기존 기록은 그대로다(decisions.md 6절 규칙 3).
     * 이번 파일에 가져올 구간이 없었는데 지난번 기록이 있으면(기간이 아예 없음) 줄었다고 본다. 처음 가져오는 것이면 거짓이다.
     */
    val periodShrank: Boolean
        get() {
            val prev = previousRange ?: return false
            val now = range ?: return true
            return now.startUtcMs > prev.startUtcMs || now.endUtcMs < prev.endUtcMs
        }

    companion object {
        fun of(r: ImportResult) = ImportDoneSummary(
            counts = ImportCounts.of(r), alreadyImported = r.alreadyImported, range = r.range, previousRange = r.previousRange,
            sizeBytes = r.sizeBytes, elapsedMs = r.elapsedMs,
        )
    }
}
