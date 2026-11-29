package com.sgshs.simple.handprint.core.synthetic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * 커밋된 고정 표본(`core/src/test/resources/fixtures/`)이 ① 생성기가 지금 만드는 것과 바이트까지 같고 ② 사이드카의 기대 건수가
 * 다시 센 값과 같고 ③ 계획서가 정한 특징을 갖췄는지 본다. 표본이 어긋나면 이렇게 다시 쓴다:
 * `./gradlew :core:generateSynthetic -Pfixtures=core/src/test/resources/fixtures`
 */
class SyntheticFixturesTest {
    private val dir: File = File(SyntheticFixturesTest::class.java.getResource("/fixtures")!!.toURI())

    private fun committed(name: String): ByteArray = File(dir, "$name.fixture.json").readBytes()

    private fun regenerated(name: String): Pair<ByteArray, SyntheticStats> {
        val bos = ByteArrayOutputStream()
        val st = SyntheticMain.generateFixture(name, bos)
        return bos.toByteArray() to st
    }

    private fun stats(name: String): SyntheticStats = regenerated(name).second

    private val hint = "고정 표본이 생성기와 다르다. ./gradlew :core:generateSynthetic -Pfixtures=core/src/test/resources/fixtures 로 다시 쓴다"

    @Test
    fun committedFixturesAreByteIdenticalToWhatTheGeneratorWritesNow() {
        for (name in SyntheticMain.FIXTURE_NAMES) {
            val (bytes, st) = regenerated(name)
            assertTrue("$name: $hint", bytes.contentEquals(committed(name)))
            val sidecar = File(dir, "$name.fixture.expected.json").readText()
            assertEquals("$name 사이드카: $hint", st.toJson(), sidecar)
        }
    }

    @Test
    fun theFixtureSetIsComplete() {
        val onDisk = dir.listFiles()!!.map { it.name }.toSet()
        val expected = SyntheticMain.FIXTURE_NAMES.flatMap { listOf("$it.fixture.json", "$it.fixture.expected.json") }.toSet()
        assertEquals("fixtures 폴더에 표본 외의 파일이 있거나 빠졌다", expected, onDisk)
    }

    @Test
    fun expectedCountsEqualAnIndependentRecount() {
        for (name in SyntheticMain.FIXTURE_NAMES) {
            val bytes = committed(name)
            val recount = ExportAnalyzer.analyze(bytes)
            assertEquals("$name: 생성기가 센 값과 다시 센 값이 다르다", stats(name).toJson(), recount.toJson())
        }
    }

    @Test
    fun fixtureFileNamesAvoidTheBlockedPatterns() {
        // .gitignore 와 pre-commit 훅이 막는 이름이면 커밋이 안 된다(CONTRIBUTING.md).
        for (f in dir.listFiles()!!) {
            val lower = f.name.lowercase()
            assertTrue(f.name, !lower.contains("timeline"))
            assertTrue(f.name, !lower.startsWith("records.json"))
            assertTrue(f.name, !lower.startsWith("location-history"))
            assertTrue(f.name, !lower.endsWith(".json.gz"))
        }
    }

    // ---- 키 겹침 표본: 계획서의 ①~④ 와 덧붙인 것 ----------------------------------------------------------------

    @Test
    fun keyOverlapSampleHasTheDocumentedOverlaps() {
        val st = stats("key-overlap")
        assertEquals("① 값까지 같은 visit", 1, st.visitDuplicates)
        assertEquals("② 키는 같고 placeId 가 다른 visit", 1, st.visitKeyConflicts)
        assertEquals("③ 키는 같고 거리가 다른 activity", 1, st.activityKeyConflicts)
        assertEquals("④ hierarchyLevel 없는 visit", 1, st.visitsNoLevel)
        assertEquals("⑤ 값까지 같은 activity", 1, st.activityDuplicates)
        assertEquals("⑥ 경로 점: 같은 분·같은 좌표 되풀이 + 이웃 구간에 걸친 점", 2, st.pathPointDuplicates)
        assertEquals("단계 0/1 쌍은 겹침이 아니다", 1, st.hierarchyPairs)
        assertEquals(7, st.visits)
        assertEquals(4, st.activities)
        assertEquals(2, st.paths)
        assertEquals(8, st.pathPoints)
        // 처음 것만 남는다: 고유 키 수
        assertEquals(5, st.uniqueVisits)
        assertEquals(2, st.uniqueActivities)
        assertEquals(6, st.uniquePathPoints)
    }

    @Test
    fun minimalSampleHasOneOfEachKind() {
        val st = stats("segments-minimal")
        assertEquals(1, st.visits)
        assertEquals(1, st.activities)
        assertEquals(1, st.paths)
        assertEquals(1, st.memories)
        assertEquals(3, st.pathPoints)
        assertEquals(0, st.visitDuplicates + st.visitKeyConflicts + st.activityDuplicates + st.activityKeyConflicts + st.pathPointDuplicates)
        assertEquals(3, st.rawPositions + st.rawActivityRecords + st.rawWifiScans)
    }

    // ---- 기본 표본이 흉내 내는 특징(0.1-plan.md T3) -------------------------------------------------------------

    @Test
    fun basicSampleCoversTheDocumentedFeatures() {
        val st = stats("segments-basic")
        assertTrue("네 종류가 다 있다", st.visits > 0 && st.activities > 0 && st.paths > 0 && st.memories > 0)
        assertTrue("rawSignals 가 위치·활동·Wi-Fi 로 섞여 있다", st.rawPositions > 0 && st.rawActivityRecords > 0 && st.rawWifiScans > 0)
        assertTrue("같은 시작·끝의 hierarchyLevel 0/1 쌍", st.hierarchyPairs > 0)
        assertTrue("자정 걸침", st.midnightSpans > 0)
        assertTrue("하루 넘는 방문", st.longVisits > 0)
        assertTrue("다른 시간대 구간(서울 540 말고 둘 이상)", st.offsetFieldValues.size >= 3 && st.offsetFieldValues.contains(540))
        assertTrue("시작·끝 오프셋이 다른 구간(비행)", st.segmentsStartEndOffsetDiffer > 0)
        assertTrue("오프셋 필드가 없는 timelineMemory", st.memoriesWithoutOffsetFields > 0)
        assertTrue("같은 분·같은 좌표 되풀이 또는 이웃 구간에 걸친 점", st.pathPointDuplicates > 0)
        for (d in 1..7) assertTrue("좌표 소수 ${d}자리가 있다", st.coordDigits[d] > 0)
        assertTrue("방문·이동·경로 비율이 한쪽으로 쏠리지 않는다", st.paths > st.activities / 2 && st.visits > st.activities / 2)
        // 이 표본에는 키 겹침이 없다(그건 key-overlap 표본의 몫이다)
        assertEquals(0, st.visitDuplicates + st.visitKeyConflicts + st.activityDuplicates + st.activityKeyConflicts + st.visitsNoLevel)
    }

    @Test
    fun basicSampleHasOverlappingSegments() {
        // 이동이 앞 방문이 끝나기 전에 시작하는 곳이 있다(겹치는 구간)
        val text = String(committed("segments-basic"), Charsets.UTF_8)
        @Suppress("UNCHECKED_CAST")
        val segs = (MiniJson.parse(text) as Map<String, Any?>)["semanticSegments"] as List<Map<String, Any?>>
        fun ms(s: String) = java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli()
        var lastVisitEnd = Long.MIN_VALUE
        var overlaps = 0
        for (s in segs) {
            if (s.containsKey("visit")) lastVisitEnd = maxOf(lastVisitEnd, ms(s["endTime"] as String))
            if (s.containsKey("activity") && ms(s["startTime"] as String) < lastVisitEnd) overlaps++
        }
        assertTrue("겹치는 구간이 있다", overlaps > 0)
    }

    @Test
    fun timezonesSampleHasDateLineAndHalfHourOffsets() {
        val st = stats("segments-timezones")
        for (off in listOf(330, 345, 720, 780)) assertTrue("오프셋 $off 분 구간이 있다", st.offsetFieldValues.contains(off))
        assertTrue(st.offsetFieldValues.contains(540))
        assertTrue("오프셋이 바뀌는 비행 구간", st.segmentsStartEndOffsetDiffer >= 2)
        assertTrue("다른 시간대에서 찍힌 경로가 있다(경로에는 오프셋 필드가 없다)", st.paths > 0)
    }
}
