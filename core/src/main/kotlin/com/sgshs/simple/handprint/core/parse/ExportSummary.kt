package com.sgshs.simple.handprint.core.parse

import com.sgshs.simple.handprint.core.time.LocalDates

/** 첫 값과 최상위 키로 판별한 파일 형식(decisions.md 3절). */
enum class ExportFormat {
    /** 기기 내보내기(현행): 최상위 객체에 `semanticSegments`. 0.1 이 가져오는 형식. */
    DEVICE_EXPORT,

    /** 옛 Takeout `Records.json`: 최상위 객체에 `locations`. */
    TAKEOUT_RECORDS,

    /** 옛 Takeout 월별 Semantic: 최상위 객체에 `timelineObjects`. */
    TAKEOUT_SEMANTIC,

    /** 아이폰 내보내기: 최상위가 배열. */
    IPHONE,

    /** 읽을 수 있는 JSON 이지만 타임라인 파일이 아닌 것. */
    UNKNOWN,
    ;

    /** 0.1 이 가져오는 형식인가. */
    val isSupported: Boolean get() = this == DEVICE_EXPORT
}

/**
 * 파일 하나를 끝까지 읽은 결과. **건수와 기간뿐**이고 좌표·장소 ID 같은 값은 없다.
 *
 * - [segments]: `semanticSegments` 원소 수(건너뛴 것 포함).
 * - [visits]·[activities]·[paths]: 필수 필드가 다 있어 내보낸 구간 수. [pathPoints]: 내보낸 경로 점 수(되풀이 포함).
 * - [skippedSegments]: 종류는 알지만 필수 필드가 빠졌거나 경로 점이 상한([ExportReader.DEFAULT_MAX_POINTS_PER_SEGMENT])을 넘어 건너뛴 구간. [unknownKinds]: 아는 종류가 하나도 없는 구간.
 * - [skippedPathPoints]: 점 하나가 빠져서 건너뛴 경로 점(구간 자체를 건너뛴 경우의 점은 세지 않는다).
 * - [unknownFields]: 구조 안에서 만난 모르는 키의 수(`rawSignals`·`userLocationProfile` 안쪽은 읽지 않아 세지 않는다).
 * - [droppedValues]: 「없음」으로 본 값의 수 — 너무 길어 담지 않고 흘려보낸 문자열, 무한대가 되는 숫자(`1e999`). 그 값이 속한 구간은 다른 필드가 멀쩡하면 그대로 내보낸다.
 * - [visitsNoLevel]: `hierarchyLevel` 이 없는 방문(내보낸 것 중).
 * - 기간: 내보낸 방문·이동·경로 구간의 시작·끝 순간(UTC 밀리초)과 현지 날짜(`yyyyMMdd`)의 최솟값·최댓값. 내보낸 구간이 없으면 `null`.
 *   **기간은 `toString` 에 나오지 않는다**(로그로 새지 않게).
 */
data class ExportSummary(
    val format: ExportFormat,
    val segments: Long,
    val visits: Long,
    val activities: Long,
    val paths: Long,
    val pathPoints: Long,
    val memories: Long,
    val visitsNoLevel: Long,
    val skippedSegments: Long,
    val unknownKinds: Long,
    val skippedPathPoints: Long,
    val unknownFields: Long,
    val droppedValues: Long,
    val rangeStartUtcMs: Long?,
    val rangeEndUtcMs: Long?,
    val firstLocalDate: Int?,
    val lastLocalDate: Int?,
    val bytesRead: Long,
) {
    /** 첫날부터 끝날까지의 일수(양 끝 포함). 기간이 없으면 `null`. */
    val spanDays: Long?
        get() {
            val a = firstLocalDate ?: return null
            val b = lastLocalDate ?: return null
            return dayNumber(b) - dayNumber(a) + 1
        }

    private fun dayNumber(yyyymmdd: Int): Long =
        LocalDates.daysFromCivil(yyyymmdd / 10_000, yyyymmdd / 100 % 100, yyyymmdd % 100)

    /**
     * 로그·예외 메시지에 찍혀도 되는 모양: **건수만** 싣는다. 기간(첫·끝 순간, 현지 날짜)은 사용자가 언제 어디 있었는지를 드러내므로 싣지 않고,
     * 있는지 없는지와 일수([spanDays])만 싣는다(decisions.md 11절). data class 가 만드는 기본 `toString` 은 모든 필드를 그대로 찍는다.
     */
    override fun toString(): String =
        "ExportSummary(format=$format, segments=$segments, visits=$visits, activities=$activities, paths=$paths, pathPoints=$pathPoints, " +
            "memories=$memories, visitsNoLevel=$visitsNoLevel, skippedSegments=$skippedSegments, unknownKinds=$unknownKinds, " +
            "skippedPathPoints=$skippedPathPoints, unknownFields=$unknownFields, droppedValues=$droppedValues, " +
            "spanDays=${spanDays ?: "none"}, bytesRead=$bytesRead)"
}
