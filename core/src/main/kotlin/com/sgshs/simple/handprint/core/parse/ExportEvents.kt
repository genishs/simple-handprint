package com.sgshs.simple.handprint.core.parse

/**
 * 파서가 흘려보내는 기록. 좌표는 도 × 10⁷ 정수, 순간은 UTC 밀리초, 현지 날짜는 `yyyyMMdd` 정수다(decisions.md 5·7절).
 * 값 그대로의 문자열(열거값)은 받은 대로 들고 있다. 모르는 값이 와도 버리지 않는다.
 */
data class Visit(
    val startUtcMs: Long,
    val endUtcMs: Long,
    val startOffsetMinutes: Int,
    val endOffsetMinutes: Int,
    val startLocalDate: Int,
    val endLocalDate: Int,
    /** 파일에 없으면 [NO_LEVEL] (합치기 키에 NULL 을 두지 않으려는 약속, decisions.md 6절). */
    val hierarchyLevel: Int,
    val placeId: String?,
    val latE7: Int,
    val lngE7: Int,
    val semanticType: String?,
    val probability: Double?,
    val candidateProbability: Double?,
) {
    /** 좌표·장소 ID·시각이 로그·예외 메시지로 새지 않게 값을 싣지 않는다(decisions.md 11절). */
    override fun toString(): String = "Visit(<redacted>)"

    companion object {
        const val NO_LEVEL = -1
    }
}

data class Activity(
    val startUtcMs: Long,
    val endUtcMs: Long,
    val startOffsetMinutes: Int,
    val endOffsetMinutes: Int,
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
    /** [Visit.toString] 과 같은 이유로 값을 싣지 않는다. */
    override fun toString(): String = "Activity(<redacted>)"
}

/**
 * 경로 점 하나. 파서가 매기는 오프셋은 **임시값**이다(앞에 나온 구간에서 물려받은 값, 없으면 점 시각 문자열의 오프셋).
 * 저장하는 쪽이 합친 뒤에 방문·이동의 시각으로 다시 계산해 확정한다(decisions.md 7절).
 */
data class PathPoint(
    val timeUtcMs: Long,
    val latE7: Int,
    val lngE7: Int,
    val offsetMinutes: Int,
    val localDate: Int,
) {
    /** [Visit.toString] 과 같은 이유로 값을 싣지 않는다. */
    override fun toString(): String = "PathPoint(<redacted>)"
}

/**
 * 읽은 기록을 받는 쪽. 묶음(최대 `batchSize` 건)이 차면, 그리고 끝에 남은 것이 [ExportReader.read] 안에서 불린다.
 * 받은 목록은 읽는 쪽이 다시 쓰지 않으므로 붙들고 있어도 된다. 한 종류 안에서는 파일에 나온 순서대로 온다.
 * 종류 사이의 순서는 정해져 있지 않다.
 */
interface ExportSink {
    fun onVisits(batch: List<Visit>) {}
    fun onActivities(batch: List<Activity>) {}
    fun onPathPoints(batch: List<PathPoint>) {}

    companion object {
        val NONE: ExportSink = object : ExportSink {}
    }
}

/** 진행률 알림. 읽은 바이트 수는 입력 스트림에서 가져간 양이라 앞서 읽은 몇 KB 만큼 실제 처리 위치보다 앞선다. */
fun interface ProgressListener {
    fun onProgress(bytesRead: Long, segmentsRead: Long)
}
