package com.sgshs.simple.handprint.core.summary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** docs/tech/0.3-plan.md 「계산 규칙」 표의 행마다 하나 이상. 순서도 표를 따른다. */
class SummaryRulesTest {
    private val march = SummaryPeriod.Month(2025, 3)
    private val april = SummaryPeriod.Month(2025, 4)

    private fun of(
        period: SummaryPeriod,
        visits: List<SummaryVisit> = emptyList(),
        rides: List<SummaryActivity> = emptyList(),
        pathDates: List<Int> = emptyList(),
    ) = Summarizer.summarize(SummaryInput(visits, rides, pathDates), period)

    private fun Summary.stayOf(key: String) = places.single { it.placeKey == key }.stayMs

    private fun Summary.keys() = places.map { it.placeKey }

    // ---- 날짜 ----

    @Test
    fun theDateIsTheLocalDateOfThePlaceNotTheUtcDate() {
        // +14:00 의 4월 1일 01:00 은 UTC 로 3월 31일이다.
        val v = visit("2025-04-01T01:00", "2025-04-01T02:00", offset = 840)
        assertEquals(0, of(march, listOf(v)).recordDays)
        assertEquals(1, of(april, listOf(v)).recordDays)
        assertEquals(HOUR, of(april, listOf(v)).stayOf("a"))
    }

    // ---- 기록이 있는 날 ----

    @Test
    fun recordDaysAreEveryDayTouchedByVisitsRidesAndPathPoints() {
        val input = SummaryInput(
            visits = listOf(visit("2025-03-01T22:00", "2025-03-03T01:00", place = null)),
            activities = listOf(ride("2025-03-10T23:00", "2025-03-11T01:00", meters = null)),
            pathDates = listOf(20250320, 20250320, 20250302, 20250401),
        )
        assertEquals(listOf(20250301, 20250302, 20250303, 20250310, 20250311, 20250320), Summarizer.recordDays(input, march))
        assertEquals(6, Summarizer.summarize(input, march).recordDays)
    }

    @Test
    fun recordsLeftOutOfOtherNumbersStillMarkTheirDays() {
        val input = SummaryInput(
            visits = listOf(
                visit("2025-03-01T00:00", "2025-03-01T23:00"),
                // 큰 장소에 덮였지만 오프셋이 달라 날짜가 다르다.
                visit("2025-03-02T01:00", "2025-03-02T01:30", place = "b", level = 1, offset = 840),
            ),
            activities = listOf(ride("2025-03-05T10:00", "2025-03-05T12:00"), ride("2025-03-05T10:30", "2025-03-05T11:00")),
        )
        assertEquals(listOf(20250301, 20250302, 20250305), Summarizer.recordDays(input, march))
    }

    // ---- 자정을 넘는 방문 ----

    @Test
    fun aVisitOverMidnightCountsBothDaysAndIsCutAtLocalMidnight() {
        val v = visit("2025-03-31T22:00", "2025-04-01T07:00")
        val m = of(march, listOf(v))
        val a = of(april, listOf(v))
        assertEquals(2 * HOUR, m.stayOf("a"))
        assertEquals(7 * HOUR, a.stayOf("a"))
        assertEquals(20250331, m.places.single().lastDate)
        assertEquals(1, m.places.single().days)
        assertEquals(1, a.places.single().days)
        val all = of(SummaryPeriod.All, listOf(v))
        assertEquals(2, all.places.single().days)
        assertEquals(9 * HOUR, all.stayOf("a"))
    }

    @Test
    fun aVisitOverNewYearIsSplitBetweenTheYears() {
        val v = visit("2024-12-31T20:00", "2025-01-02T06:00")
        assertEquals(4 * HOUR, of(SummaryPeriod.Year(2024), listOf(v)).stayOf("a"))
        assertEquals(30 * HOUR, of(SummaryPeriod.Year(2025), listOf(v)).stayOf("a"))
        assertEquals(2, of(SummaryPeriod.Year(2025), listOf(v)).places.single().days)
        assertEquals(34 * HOUR, of(SummaryPeriod.All, listOf(v)).stayOf("a"))
    }

    // ---- 서머타임·시간대가 바뀐 날 ----

    @Test
    fun midnightFollowsTheStartOffsetOnADaylightSavingNight() {
        // +01:00 에서 +02:00 으로 바뀌는 밤. 실제로 흐른 시간은 10시간이다.
        val v = visit("2025-03-29T23:00", "2025-03-30T10:00", offset = 60, endOffset = 120)
        val input = SummaryInput(listOf(v))
        assertEquals(listOf(20250329, 20250330), Summarizer.recordDays(input, march))
        val days = Summarizer.placeDays(listOf(v), "a")
        assertEquals(10 * HOUR, days.stayMs)
        val nextMonth = visit("2025-03-31T23:00", "2025-04-01T10:00", offset = 60, endOffset = 120)
        assertEquals(1 * HOUR, of(march, listOf(nextMonth)).stayOf("a"))
        assertEquals(9 * HOUR, of(april, listOf(nextMonth)).stayOf("a"))
    }

    @Test
    fun timeIsNeverPutOnADayTheVisitDoesNotMark() {
        // 시작 오프셋의 시계로는 4월 1일 00:30 에 끝나지만, 이 방문의 날짜는 3월 31일뿐이다.
        val west = visit("2025-03-31T20:00", "2025-03-31T23:30", offset = 600, endOffset = 540)
        assertEquals(HOUR * 9 / 2, of(march, listOf(west)).stayOf("a"))
        assertEquals(emptyList<String>(), of(april, listOf(west)).keys())
        // 반대로 시작 오프셋의 시계로는 3월 31일에 끝나도 4월 1일은 「간 날」이다. 머문 시간은 0.
        val east = visit("2025-03-31T10:00", "2025-04-01T00:30", offset = 540, endOffset = 600)
        assertEquals(HOUR * 27 / 2, of(march, listOf(east)).stayOf("a"))
        assertEquals(PlaceSummary("a", 1, 0, 20250401), of(april, listOf(east)).places.single())
    }

    // ---- 자정을 넘는 이동 ----

    @Test
    fun theDistanceOfARideOverMidnightBelongsToThePeriodItStartsIn() {
        val r = ride("2025-03-31T23:30", "2025-04-01T00:30", meters = 5000.0)
        assertEquals(5000, of(march, rides = listOf(r)).distanceMeters)
        assertEquals(0, of(april, rides = listOf(r)).distanceMeters)
        assertEquals(1, of(april, rides = listOf(r)).recordDays)
        assertEquals(5000, of(SummaryPeriod.All, rides = listOf(r)).distanceMeters)
    }

    @Test
    fun theTwelveMonthsAddUpToTheYear() {
        val rides = (1..12).flatMap { m ->
            listOf(
                ride("2025-%02d-02T00:00".format(m), "2025-%02d-02T01:00".format(m), meters = m * 10.4),
                ride("2025-%02d-28T23:00".format(m), "2025-%02d-28T23:59".format(m), meters = m * 100.6),
            )
        } + ride("2024-12-31T23:00", "2025-01-01T01:00", meters = 7.0) + ride("2025-12-31T23:00", "2026-01-01T01:00", meters = 9.0)
        val months = (1..12).sumOf { of(SummaryPeriod.Month(2025, it), rides = rides).distanceMeters }
        assertEquals(of(SummaryPeriod.Year(2025), rides = rides).distanceMeters, months)
        assertEquals((1..12).sumOf { Math.round(it * 10.4) + Math.round(it * 100.6) } + 9, months)
    }

    // ---- 끝 날이 시작 날보다 앞선 구간 ----

    @Test
    fun anEndDateBeforeTheStartDateMarksBothAndTheTimeGoesToTheStartDate() {
        // 날짜변경선을 동쪽으로 넘어 4월 1일에 출발해 3월 31일에 닿는다.
        val r = ride("2025-04-01T00:30", "2025-03-31T03:00", meters = 100.0, mode = "IN_FERRY", offset = 720, endOffset = -600)
        assertEquals(20250401, r.startLocalDate)
        assertEquals(20250331, r.endLocalDate)
        assertEquals(1, of(march, rides = listOf(r)).recordDays)
        assertEquals(1, of(april, rides = listOf(r)).recordDays)
        assertEquals(0, of(march, rides = listOf(r)).distanceMeters)
        assertEquals(100, of(april, rides = listOf(r)).distanceMeters)

        val v = visit("2025-04-01T00:30", "2025-03-31T03:00", offset = 720, endOffset = -600)
        assertEquals(2, of(SummaryPeriod.All, listOf(v)).places.single().days)
        assertEquals(HOUR / 2, of(april, listOf(v)).stayOf("a"))
        assertEquals(0, of(march, listOf(v)).stayOf("a"))
    }

    // ---- 큰 장소 안의 작은 장소 ----

    @Test
    fun aSmallPlaceCoveredByABigOneIsNotCounted() {
        for (bigLevel in listOf(0, -1)) {
            val big = visit("2025-03-01T10:00", "2025-03-01T12:00", place = "big", level = bigLevel)
            val twin = visit("2025-03-01T10:00", "2025-03-01T12:00", place = "twin", level = 1)
            val inside = visit("2025-03-01T10:30", "2025-03-01T11:00", place = "inside", level = 2)
            val unknown = visit("2025-03-01T11:00", "2025-03-01T11:30", place = null, level = 1)
            for (visits in listOf(listOf(big, twin, inside, unknown), listOf(unknown, inside, twin, big))) {
                val s = of(march, visits)
                assertEquals(listOf("big"), s.keys())
                assertEquals(0, s.unknownPlaceVisits)
            }
        }
    }

    @Test
    fun aSmallPlaceWithNoBigOneCoveringItIsCounted() {
        val orphan = visit("2025-03-01T10:00", "2025-03-01T11:00", place = "orphan", level = 1)
        val underSmall = visit("2025-03-01T10:00", "2025-03-01T10:30", place = "under", level = 2)
        assertEquals(listOf("orphan", "under"), of(march, listOf(orphan, underSmall)).keys())

        // 큰 장소가 일부만 덮거나, 둘이 나눠 덮으면 덮은 것이 아니다.
        val partial = visit("2025-03-02T10:00", "2025-03-02T12:00", place = "partial", level = 1)
        val first = visit("2025-03-02T09:00", "2025-03-02T11:00", place = "big")
        val second = visit("2025-03-02T11:00", "2025-03-02T13:00", place = "big")
        assertEquals(listOf("big", "partial"), of(march, listOf(first, second, partial)).keys())
    }

    @Test
    fun aBigVisitWithNoPlaceDoesNotHideAKnownSmallPlace() {
        val big = visit("2025-03-01T10:00", "2025-03-01T12:00", place = null)
        val known = visit("2025-03-01T10:00", "2025-03-01T12:00", place = "small", level = 1)
        val unknown = visit("2025-03-01T10:30", "2025-03-01T11:00", place = null, level = 1)
        val s = of(march, listOf(known, unknown, big))
        assertEquals(listOf("small"), s.keys())
        assertEquals(2 * HOUR, s.stayOf("small"))
        assertEquals("큰 방문만 센다. 그 안의 모르는 작은 방문은 가려진다", 1, s.unknownPlaceVisits)
        assertEquals(2 * HOUR, Summarizer.placeDays(listOf(known, unknown, big), "small").stayMs)
    }

    @Test
    fun oneKnownBigVisitIsEnoughToHideASmallPlace() {
        val unknownBig = visit("2025-03-01T09:00", "2025-03-01T13:00", place = null)
        val knownBig = visit("2025-03-01T10:00", "2025-03-01T12:00", place = "big")
        val small = visit("2025-03-01T10:00", "2025-03-01T11:00", place = "small", level = 1)
        assertEquals(listOf("big"), of(march, listOf(small, knownBig, unknownBig)).keys())
        // 아는 큰 방문이 일부만 덮고 모르는 큰 방문이 전부 덮으면 센다.
        val longer = visit("2025-03-01T10:00", "2025-03-01T12:30", place = "small", level = 1)
        assertEquals(listOf("small", "big"), of(march, listOf(longer, knownBig, unknownBig)).keys())
    }

    @Test
    fun aDeletedBigPlaceCoversNothing() {
        val big = visit("2025-03-01T10:00", "2025-03-01T12:00", place = "big", deleted = true)
        val small = visit("2025-03-01T10:00", "2025-03-01T12:00", place = "small", level = 1)
        assertEquals(listOf("small"), of(march, listOf(big, small)).keys())
    }

    // ---- 같은 장소의 겹치는 방문 ----

    @Test
    fun overlappingVisitsOfOnePlaceAreAUnion() {
        val visits = listOf(
            visit("2025-03-01T10:00", "2025-03-01T12:00"),
            visit("2025-03-01T11:00", "2025-03-01T13:00"),
            visit("2025-03-01T11:30", "2025-03-01T11:45", level = -1),
            visit("2025-03-01T14:00", "2025-03-01T15:00"),
            visit("2025-03-01T10:00", "2025-03-01T11:00", place = "b"),
        )
        val s = of(march, visits)
        assertEquals(4 * HOUR, s.stayOf("a"))
        assertEquals(HOUR, s.stayOf("b"))
        assertEquals(1, s.places.first().days)
    }

    // ---- 서로 겹치는 이동 ----

    @Test
    fun aRideInsideAnotherIsLeftOutAndAPartialOverlapIsNot() {
        val outer = ride("2025-03-01T10:00", "2025-03-01T12:00", meters = 1000.0)
        val inner = ride("2025-03-01T10:30", "2025-03-01T11:00", meters = 200.0)
        val sameStart = ride("2025-03-01T10:00", "2025-03-01T10:10", meters = 30.0)
        val sameEnd = ride("2025-03-01T11:50", "2025-03-01T12:00", meters = 40.0)
        val partial = ride("2025-03-01T11:00", "2025-03-01T13:00", meters = 500.0)
        val s = of(march, rides = listOf(inner, partial, sameEnd, outer, sameStart))
        assertEquals(1500, s.distanceMeters)
    }

    @Test
    fun aRideIsLeftOutEvenWhenTheOneAroundItHasNoDistanceOrIsAFlight() {
        val noDistance = ride("2025-03-01T10:00", "2025-03-01T12:00", meters = null)
        val flight = ride("2025-03-02T10:00", "2025-03-02T12:00", meters = 9000.0, mode = "FLYING")
        val inner = listOf(ride("2025-03-01T10:30", "2025-03-01T11:00"), ride("2025-03-02T10:30", "2025-03-02T11:00"))
        val s = of(march, rides = inner + noDistance + flight)
        assertEquals(0, s.distanceMeters)
        assertEquals(9000, s.flightMeters)
    }

    @Test
    fun ofRidesWithExactlyTheSameTimeOnlyTheLongestCounts() {
        val a = ride("2025-03-01T10:00", "2025-03-01T11:00", meters = 100.0, mode = "IN_BUS")
        val b = ride("2025-03-01T10:00", "2025-03-01T11:00", meters = 300.0, mode = "WALKING")
        val c = ride("2025-03-01T10:00", "2025-03-01T11:00", meters = null)
        for (rides in listOf(listOf(a, b, c), listOf(c, b, a), listOf(b, a, c))) {
            val s = of(march, rides = rides)
            assertEquals(300, s.distanceMeters)
            assertEquals(listOf(ModeDistance(TravelMode.WALKING, 300)), s.modes)
        }
    }

    @Test
    fun aRideLongerThanThreeDaysWrapsNothingButIsCountedItself() {
        val inner = ride("2025-03-02T10:00", "2025-03-02T11:00", meters = 70.0)
        val exactly = ride("2025-03-01T00:00", "2025-03-04T00:00", meters = 1000.0)
        assertEquals("정확히 72시간은 감싼다", 1000, of(march, rides = listOf(inner, exactly)).distanceMeters)
        val longer = ride("2025-03-01T00:00", "2025-03-04T00:01", meters = 1000.0)
        assertEquals(1070, of(march, rides = listOf(inner, longer)).distanceMeters)
        val years = ride("2023-01-01T00:00", "2028-01-01T00:00", meters = 5.0)
        assertEquals(70, of(march, rides = listOf(inner, years)).distanceMeters)
        assertEquals(75, of(SummaryPeriod.All, rides = listOf(inner, years)).distanceMeters)
        // 긴 이동 안에서도 짧은 이동끼리는 그대로 감싼다.
        val outer = ride("2025-03-02T09:00", "2025-03-02T12:00", meters = 300.0)
        assertEquals(1300, of(march, rides = listOf(inner, outer, longer)).distanceMeters)
    }

    @Test
    fun longRidesWithExactlyTheSameTimeStillCountOnce() {
        val a = ride("2025-03-01T00:00", "2025-03-10T00:00", meters = 100.0)
        val b = ride("2025-03-01T00:00", "2025-03-10T00:00", meters = 300.0)
        assertEquals(300, of(march, rides = listOf(a, b)).distanceMeters)
    }

    @Test
    fun theReadRangeStillHoldsTheRideThatWrapsOneAtTheEdge() {
        // 3월 1일에 시작하는 이동을 2월에 시작한 72시간 이동이 감싼다.
        val wrapper = ride("2025-02-26T02:00", "2025-03-01T02:00", meters = 1000.0)
        val inner = ride("2025-03-01T00:30", "2025-03-01T01:00", meters = 70.0)
        assertTrue(wrapper.endLocalDate >= march.readFrom)
        assertEquals(0, of(march, rides = listOf(wrapper, inner)).distanceMeters)
    }

    // ---- 거리 ----

    @Test
    fun distancesThatAreNotDistancesAreLeftOut() {
        val values = listOf(null, -1.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 1e300, 1e9 + 1, -0.0, 10.5, 10.4)
        val rides = values.mapIndexed { i, m -> ride("2025-03-%02dT10:00".format(i + 1), "2025-03-%02dT11:00".format(i + 1), meters = m) }
        val s = of(march, rides = rides)
        assertEquals("이동 하나마다 m 로 반올림한다", 21, s.distanceMeters)
        assertEquals(10, s.recordDays)
    }

    @Test
    fun flyingIsShownApartFromTheDistance() {
        val s = of(
            march,
            rides = listOf(
                ride("2025-03-01T10:00", "2025-03-01T11:00", meters = 800_000.0, mode = "FLYING"),
                ride("2025-03-02T10:00", "2025-03-02T11:00", meters = 1200.0),
                ride("2025-03-03T10:00", "2025-03-03T11:00", meters = 30_000.0, mode = "IN_PASSENGER_VEHICLE"),
                ride("2025-03-04T10:00", "2025-03-04T11:00", meters = 0.0, mode = "IN_TRAIN"),
            ),
        )
        assertEquals(31_200, s.distanceMeters)
        assertEquals(800_000, s.flightMeters)
        assertEquals(listOf(ModeDistance(TravelMode.IN_PASSENGER_VEHICLE, 30_000), ModeDistance(TravelMode.WALKING, 1200)), s.modes)
    }

    // ---- 모르는 이동 수단 ----

    @Test
    fun unknownModesAreGroupedAsOther() {
        val modes = listOf(null, "UNKNOWN_ACTIVITY_TYPE", "A_NEW_KIND", "OTHER", "walking")
        val rides = modes.mapIndexed { i, m -> ride("2025-03-%02dT10:00".format(i + 1), "2025-03-%02dT11:00".format(i + 1), mode = m) }
        val s = of(march, rides = rides)
        assertEquals(5000, s.distanceMeters)
        assertEquals(listOf(ModeDistance(TravelMode.OTHER, 5000)), s.modes)
    }

    // ---- 지운 기록 ----

    @Test
    fun deletedRecordsAreCountedNowhere() {
        val s = of(
            march,
            visits = listOf(
                visit("2025-03-01T10:00", "2025-03-01T11:00", deleted = true),
                visit("2025-03-02T10:00", "2025-03-02T11:00", place = null, deleted = true),
            ),
            rides = listOf(
                ride("2025-03-03T10:00", "2025-03-03T12:00", deleted = true),
                // 지운 이동은 다른 이동을 감싸지도 못한다.
                ride("2025-03-03T10:30", "2025-03-03T11:00", meters = 70.0),
            ),
        )
        assertEquals(1, s.recordDays)
        assertEquals(70, s.distanceMeters)
        assertEquals(emptyList<PlaceSummary>(), s.places)
        assertEquals(0, s.unknownPlaceVisits)
    }

    // ---- 확률이 낮은 방문·이동 ----

    @Test
    fun theInputCarriesNoProbabilitySoNothingCanBeFilteredByIt() {
        for (type in listOf(SummaryVisit::class.java, SummaryActivity::class.java)) {
            assertTrue(type.declaredFields.none { it.name.contains("probab", ignoreCase = true) })
        }
    }

    // ---- 장소가 없는 방문 ----

    @Test
    fun visitsWithNoPlaceAreCountedApartInThePeriodTheyStartIn() {
        val visits = listOf(
            visit("2025-03-31T23:00", "2025-04-01T01:00", place = null),
            visit("2025-03-05T10:00", "2025-03-05T11:00", place = null, level = 1),
            visit("2025-03-05T12:00", "2025-03-05T13:00"),
        )
        assertEquals(2, of(march, visits).unknownPlaceVisits)
        assertEquals(0, of(april, visits).unknownPlaceVisits)
        assertEquals(1, of(april, visits).recordDays)
        assertEquals(2, of(SummaryPeriod.All, visits).unknownPlaceVisits)
        assertEquals(listOf("a"), of(march, visits).keys())
    }

    // ---- 간 곳·자주 간 곳의 순서 ----

    @Test
    fun placeCountIsTheNumberOfDifferentPlaces() {
        val visits = listOf("a", "b", "a", "c").mapIndexed { i, key -> visit("2025-03-0${i + 1}T10:00", "2025-03-0${i + 1}T11:00", place = key) }
        assertEquals(3, of(march, visits).placeCount)
        assertEquals(0, of(april, visits).placeCount)
    }

    @Test
    fun placesAreOrderedByDaysThenStayThenLastDayThenKey() {
        val visits = listOf(
            // 날 수 2
            visit("2025-03-01T10:00", "2025-03-01T10:01", place = "twoDays"),
            visit("2025-03-02T10:00", "2025-03-02T10:01", place = "twoDays"),
            // 날 수 1, 방문 셋(횟수는 쓰지 않는다)
            visit("2025-03-03T10:00", "2025-03-03T10:10", place = "short"),
            visit("2025-03-03T11:00", "2025-03-03T11:10", place = "short"),
            visit("2025-03-03T12:00", "2025-03-03T12:10", place = "short"),
            visit("2025-03-04T10:00", "2025-03-04T15:00", place = "long"),
            visit("2025-03-09T10:00", "2025-03-09T11:00", place = "late"),
            visit("2025-03-08T10:00", "2025-03-08T11:00", place = "early"),
            visit("2025-03-08T10:00", "2025-03-08T11:00", place = "also"),
        )
        val expected = listOf("twoDays", "long", "late", "also", "early", "short")
        assertEquals(expected, of(march, visits).keys())
        assertEquals(expected, of(march, visits.reversed()).keys())
    }

    // ---- 여러 해에 걸친 잘못된 구간 ----

    @Test(timeout = 5_000)
    fun aWrongSegmentSpanningThousandsOfYearsCostsNoMoreThanAShortOne() {
        val visits = List(2_000) { visit("0001-01-01T00:00", "9999-12-31T00:00", place = "p${it % 5}") }
        val rides = List(2_000) { ride("0001-01-01T00:00", "9999-12-31T00:00") }
        val input = SummaryInput(visits, rides)
        assertEquals(31, Summarizer.summarize(input, march).recordDays)
        assertEquals(31 * 24 * HOUR, Summarizer.summarize(input, march).stayOf("p0"))
        assertEquals(List(12) { SummaryPeriod.Month(2025, it + 1).to % 100 }, Summarizer.monthDayCounts(input, 2025))
        val all = Summarizer.summarize(input, SummaryPeriod.All)
        assertEquals(3_652_059, all.recordDays)
        val days = Summarizer.placeDays(visits, "p0")
        assertEquals(3_652_059, days.days.size)
        assertEquals(listOf(99991231, 99991230), days.days.take(2))
        assertEquals(10101, days.days.last())
    }

    // ---- 달별 날 수·장소의 날 목록 ----

    @Test
    fun monthDayCountsAndPlaceDaysFollowTheSameRules() {
        val visits = listOf(
            visit("2024-02-28T23:00", "2024-03-01T01:00"),
            visit("2024-05-05T10:00", "2024-05-05T12:00"),
            visit("2024-05-05T10:00", "2024-05-05T12:00", place = "b", level = 1),
            visit("2025-01-01T10:00", "2025-01-01T12:00"),
        )
        val input = SummaryInput(visits, pathDates = listOf(20241231))
        assertEquals(listOf(0, 2, 1, 0, 1, 0, 0, 0, 0, 0, 0, 1), Summarizer.monthDayCounts(input, 2024))
        val a = Summarizer.placeDays(visits, "a")
        assertEquals(listOf(20250101, 20240505, 20240301, 20240229, 20240228), a.days)
        assertEquals(30 * HOUR, a.stayMs)
        assertEquals(listOf(20240229, 20240228), Summarizer.placeDays(visits, "a", SummaryPeriod.Month(2024, 2)).days)
        assertEquals(emptyList<Int>(), Summarizer.placeDays(visits, "b").days)
        assertEquals(emptyList<Int>(), Summarizer.placeDays(visits, "none").days)
    }

    // ---- 읽는 범위 ----

    @Test
    fun theRangeToReadIsTwoDaysWiderThanThePeriod() {
        assertEquals(20250227, march.readFrom)
        assertEquals(20250402, march.readTo)
        assertEquals(20231230, SummaryPeriod.Year(2024).readFrom)
        assertEquals(20250102, SummaryPeriod.Year(2024).readTo)
        assertEquals(Int.MIN_VALUE, SummaryPeriod.All.readFrom)
        assertEquals(Int.MAX_VALUE, SummaryPeriod.All.readTo)
    }

    @Test
    fun anEmptyPeriodHasNothing() {
        assertEquals(Summary(0, 0, 0, emptyList(), emptyList(), 0), of(march))
    }

    @Test
    fun aRecordThatEndsBeforeItStartsAddsNoTime() {
        val wrong = visit("2025-03-01T12:00", "2025-03-01T10:00")
        val right = visit("2025-03-01T10:00", "2025-03-01T11:00")
        assertEquals(HOUR, of(march, listOf(wrong, right)).stayOf("a"))
        val small = visit("2025-03-01T11:00", "2025-03-01T10:00", place = "b", level = 1)
        val big = visit("2025-03-01T10:00", "2025-03-01T11:00")
        assertEquals("겹침은 이른 시각~늦은 시각으로 본다", listOf("a"), of(march, listOf(small, big)).keys())
    }

    @Test
    fun noValueIsPrinted() {
        val v = visit("2025-03-01T10:00", "2025-03-01T11:00", place = "secret-key")
        val input = SummaryInput(listOf(v), listOf(ride("2025-03-01T10:00", "2025-03-01T11:00")))
        val s = Summarizer.summarize(input, march)
        val days = Summarizer.placeDays(listOf(v), "secret-key")
        val text = "$v $input $s ${s.places} $days ${days.days} ${input.activities}"
        assertTrue(listOf("secret", "2025", "1000").none { it in text })
    }
}
