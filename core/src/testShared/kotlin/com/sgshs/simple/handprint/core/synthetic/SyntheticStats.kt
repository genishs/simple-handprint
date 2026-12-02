package com.sgshs.simple.handprint.core.synthetic

/**
 * 생성기가 쓴 파일의 **기대 건수**. 생성기 자신이 센다(0.1-plan.md T3 완료 기준).
 * 파서(T4)·합치기(T5)·가져오기(T6) 시험이 이 값과 자기 결과를 맞춰 본다.
 *
 * 용어(decisions.md 6절):
 * - 파일 내 중복 = 같은 키가 파일에 또 나왔고 **값까지 같은** 것. 처음 것을 뺀 나머지 수.
 * - 키 충돌 = 같은 키가 또 나왔는데 **값이 다른** 것(visit·activity 만). 처음 것을 뺀 나머지 수.
 * - 경로 점은 키가 (시각, 위도, 경도) 라 값이 따로 없다. 같은 키는 늘 중복이다.
 */
class SyntheticStats {
    /** semanticSegments 원소 수(파일 내 중복·충돌로 겹친 것 포함). */
    var segments = 0

    var visits = 0
    var activities = 0

    /** `timelinePath` 구간 수. */
    var paths = 0

    /** `timelineMemory` 구간 수(0.1 은 세기만 한다). */
    var memories = 0

    /** 경로 점 수(같은 키의 되풀이 포함). */
    var pathPoints = 0

    /** `hierarchyLevel` 이 없는 방문 수. */
    var visitsNoLevel = 0
    var visitDuplicates = 0
    var visitKeyConflicts = 0
    var activityDuplicates = 0
    var activityKeyConflicts = 0
    var pathPointDuplicates = 0

    /** 같은 시작·끝에 `hierarchyLevel` 이 다른 방문 쌍 수. */
    var hierarchyPairs = 0

    /** 시작·끝의 현지 날짜(오프셋 필드로 본)가 다른 방문·이동 수(자정 걸침). */
    var midnightSpans = 0

    /** 24시간을 넘긴 방문 수. */
    var longVisits = 0

    /** 구간의 현지 오프셋 필드에 나온 서로 다른 값(분), 오름차순. */
    val offsetFieldValues = sortedSetOf<Int>()

    /** 시작 오프셋과 끝 오프셋 필드가 서로 다른 구간 수(비행 등). */
    var segmentsStartEndOffsetDiffer = 0

    /** 오프셋 필드 없는 `timelineMemory` 수(경로처럼 필드가 없는 구간). */
    var memoriesWithoutOffsetFields = 0

    /** semanticSegments 안 좌표 숫자(위도·경도 각각)의 소수 자릿수별 개수. 인덱스 1~7(0 은 안 씀). */
    val coordDigits = IntArray(8)

    var rawPositions = 0
    var rawActivityRecords = 0
    var rawWifiScans = 0

    /** 파일 바이트 수. */
    var bytes = 0L

    val uniqueVisits: Int get() = visits - visitDuplicates - visitKeyConflicts
    val uniqueActivities: Int get() = activities - activityDuplicates - activityKeyConflicts
    val uniquePathPoints: Int get() = pathPoints - pathPointDuplicates

    /** 사이드카(`*.expected.json`)에 쓰는 글자. 사람이 읽을 수 있게 들여쓴다. 키 순서는 고정이다. */
    fun toJson(): String {
        val sb = StringBuilder()
        sb.append("{\n")
        fun field(name: String, value: Any, last: Boolean = false) {
            sb.append("  \"").append(name).append("\": ").append(value).append(if (last) "\n" else ",\n")
        }
        field("segments", segments)
        field("visits", visits)
        field("activities", activities)
        field("paths", paths)
        field("memories", memories)
        field("pathPoints", pathPoints)
        field("visitsNoLevel", visitsNoLevel)
        field("visitDuplicates", visitDuplicates)
        field("visitKeyConflicts", visitKeyConflicts)
        field("activityDuplicates", activityDuplicates)
        field("activityKeyConflicts", activityKeyConflicts)
        field("pathPointDuplicates", pathPointDuplicates)
        field("uniqueVisits", uniqueVisits)
        field("uniqueActivities", uniqueActivities)
        field("uniquePathPoints", uniquePathPoints)
        field("hierarchyPairs", hierarchyPairs)
        field("midnightSpans", midnightSpans)
        field("longVisits", longVisits)
        field("offsetFieldValues", offsetFieldValues.joinToString(", ", "[", "]"))
        field("segmentsStartEndOffsetDiffer", segmentsStartEndOffsetDiffer)
        field("memoriesWithoutOffsetFields", memoriesWithoutOffsetFields)
        field("coordDigits", (1..7).joinToString(", ", "[", "]") { coordDigits[it].toString() })
        field("rawPositions", rawPositions)
        field("rawActivityRecords", rawActivityRecords)
        field("rawWifiScans", rawWifiScans)
        field("bytes", bytes, last = true)
        sb.append("}\n")
        return sb.toString()
    }
}
