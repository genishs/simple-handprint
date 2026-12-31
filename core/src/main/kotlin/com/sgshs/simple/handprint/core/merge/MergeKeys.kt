package com.sgshs.simple.handprint.core.merge

import com.sgshs.simple.handprint.core.parse.Activity
import com.sgshs.simple.handprint.core.parse.PathPoint
import com.sgshs.simple.handprint.core.parse.Visit

/**
 * 합치기 키(decisions.md 6절). 시각은 문자열이 아니라 **순간(UTC 밀리초)**이라 다른 시간대에서 내보낸 같은 순간이 같은 키가 된다.
 * DB 의 UNIQUE 제약과 같은 열 구성이다. 값(좌표·확률 등)은 키가 아니다.
 */
data class VisitKey(val startUtcMs: Long, val endUtcMs: Long, val hierarchyLevel: Int)

data class ActivityKey(val startUtcMs: Long, val endUtcMs: Long)

data class PathPointKey(val timeUtcMs: Long, val latE7: Int, val lngE7: Int)

/** `placeId` 는 키가 아니다: 구글이 같은 방문의 장소 추정을 바꾸면 새 값으로 바뀌어야지 두 줄이 되면 안 된다. 파일에 단계가 없으면 `-1`([Visit.NO_LEVEL]). */
fun Visit.mergeKey() = VisitKey(startUtcMs, endUtcMs, hierarchyLevel)

fun Activity.mergeKey() = ActivityKey(startUtcMs, endUtcMs)

fun PathPoint.mergeKey() = PathPointKey(timeUtcMs, latE7, lngE7)

// ---- 값 비교: 키가 같을 때만 부른다. 「같은 값」이면 DB 를 고치지 않는다(규칙 2). ----

/** 실수는 크기로 비교한다(`-0.0` 과 `0.0` 은 같다: SQLite 가 정수꼴 실수를 정수로 저장해 부호를 잃는다). */
private fun same(a: Double?, b: Double?): Boolean = if (a == null || b == null) a == null && b == null else a.toDouble() == b.toDouble()

fun Visit.sameValue(o: Visit): Boolean =
    startOffsetMinutes == o.startOffsetMinutes && endOffsetMinutes == o.endOffsetMinutes &&
        startLocalDate == o.startLocalDate && endLocalDate == o.endLocalDate &&
        placeId == o.placeId && latE7 == o.latE7 && lngE7 == o.lngE7 && semanticType == o.semanticType &&
        same(probability, o.probability) && same(candidateProbability, o.candidateProbability)

fun Activity.sameValue(o: Activity): Boolean =
    startOffsetMinutes == o.startOffsetMinutes && endOffsetMinutes == o.endOffsetMinutes &&
        startLocalDate == o.startLocalDate && endLocalDate == o.endLocalDate &&
        startLatE7 == o.startLatE7 && startLngE7 == o.startLngE7 && endLatE7 == o.endLatE7 && endLngE7 == o.endLngE7 &&
        same(distanceMeters, o.distanceMeters) && mode == o.mode &&
        same(modeProbability, o.modeProbability) && same(probability, o.probability) &&
        parkingLatE7 == o.parkingLatE7 && parkingLngE7 == o.parkingLngE7 && parkingUtcMs == o.parkingUtcMs

/**
 * 키(시각·좌표)가 같으면 같은 점이다 — **늘 참**(6절). 키 밖에 남는 오프셋·현지 날짜는 파일의 값이 아니라 합친 뒤에 다시 계산하는 값이라
 * (7절, [com.sgshs.simple.handprint.core.time.PathOffsets]), 견주면 같은 파일을 다시 가져올 때마다 「갱신」이 생긴다.
 */
@Suppress("UNUSED_PARAMETER")
fun PathPoint.sameValue(o: PathPoint): Boolean = true
