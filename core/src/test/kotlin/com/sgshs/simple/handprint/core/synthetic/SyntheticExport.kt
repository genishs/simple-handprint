package com.sgshs.simple.handprint.core.synthetic

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Random

/**
 * 합성 내보내기 파일 생성기 설정. **값은 전부 지어낸 것**이다(0.1-plan.md T3).
 * 같은 설정이면 바이트까지 같은 파일이 나온다(난수는 `java.util.Random` 하나, 삼각함수는 `StrictMath`).
 */
data class SyntheticConfig(
    val seed: Long = 20260101L,
    /** 가상 기간의 첫날(현지). 실제 기록과 무관한 고정 날짜다. */
    val startDate: LocalDate = LocalDate.of(2025, 3, 3),
    /** [targetBytes] 가 0 일 때 시뮬레이션하는 날 수. */
    val days: Int = 6,
    /** 0 보다 크면 파일이 이 크기쯤 되도록 쓴다(`days` 는 무시). 큰 파일 시험용. */
    val targetBytes: Long = 0,
    /** 구간 하나당 `rawSignals` 항목 수(날 수로 정할 때). 크기로 정할 때는 크기를 채울 만큼 쓴다. */
    val rawSignalsPerSegment: Double = 0.3,
    /** 파일 전체의 시각 문자열 오프셋(분). 실제 파일은 내보낸 기기의 시간대 한 가지다. */
    val fileOffsetMinutes: Int = 540,
    /** 해외 구간(다른 시간대)이 끼는 간격(일). 0 이면 없음. */
    val tripEveryDays: Int = 60,
    /** 첫 해외 구간의 목적지 번호(목적지 목록에서). 이후는 차례로 돈다. */
    val firstDestination: Int = 0,
    /** 이 에피소드마다 `timelineMemory` 하나(0 이면 없음). */
    val memoryEveryEpisodes: Int = 400,
    /** 이 에피소드마다 집·숙소 체류를 하루 넘게 늘린다(0 이면 없음). */
    val longStayEveryEpisodes: Int = 60,
    /** 방문이 같은 시작·끝의 `hierarchyLevel` 0/1 쌍이 될 확률(%). */
    val twinChancePercent: Int = 12,
    /** 이동이 앞 방문 끝보다 몇 분 일찍 시작해 겹칠 확률(%). */
    val overlapChancePercent: Int = 8,
    /** 경로 점이 없는 이동의 확률(%). */
    val noPathChancePercent: Int = 8,
) {
    companion object {
        /**
         * 작은 고정 표본 `segments-basic` 의 설정. 짧은 기간에 위 특징이 전부 들어가도록 자주 일으킨다
         * (해외 구간 둘, 요약, 하루 넘는 체류, 쌍·겹침이 모두 있어야 한다 — 시험이 확인한다).
         */
        fun basicFixture() = SyntheticConfig(
            seed = 20260101L, days = 7, rawSignalsPerSegment = 0.3, tripEveryDays = 3,
            memoryEveryEpisodes = 8, longStayEveryEpisodes = 11, twinChancePercent = 15, overlapChancePercent = 12,
        )

        /**
         * 작은 고정 표본 : 날짜변경선 근처(+13:00)와 30·45분 단위 오프셋(+05:30·+05:45) 같은 다른 시간대 구간이
         * 연달아 나온다. 하루 화면의 날짜 판정(인수 기준 9)을 시험하려는 표본이다.
         */
        fun timezonesFixture() = SyntheticConfig(
            seed = 20260202L, days = 9, rawSignalsPerSegment = 0.05, tripEveryDays = 2, firstDestination = 3,
            memoryEveryEpisodes = 0, longStayEveryEpisodes = 0, twinChancePercent = 5, overlapChancePercent = 5,
        )
    }
}

/**
 * 합성 구글 타임라인 내보내기 파일을 **스트리밍으로** 쓴다. 메모리는 파일 크기와 무관하다(구간 하나와 키 묶음 하나).
 *
 * 흉내 내는 구조는 decisions.md 4절(값 없이 확인한 실제 구조)이다:
 * 최상위 `semanticSegments` → `rawSignals` → `userLocationProfile`, 네 종류 구간, 경로 구간엔 오프셋 필드 없음·2시간 이하,
 * 경로 점 시각은 분 단위(같은 분에 좌표가 다른 점·같은 점의 되풀이·이웃 구간에 걸친 점), 시각 문자열 오프셋은 파일 전체 한 가지,
 * 일부 구간만 다른 시간대, 같은 시작·끝의 `hierarchyLevel` 0/1 방문 쌍, 겹치는 구간, 자정 걸침, 하루 넘는 방문, 좌표 소수 1~7자리.
 */
class SyntheticExport(private val cfg: SyntheticConfig) {
    private val rnd = Random(cfg.seed)

    fun write(out: OutputStream): SyntheticStats {
        val st = SyntheticStats()
        val j = JsonOut(out)
        val em = SegmentEmitter(j, st, cfg.fileOffsetMinutes)
        j.beginObject()

        j.name("semanticSegments")
        j.beginArray()
        // 크기로 정하면 구간에 전체의 이만큼을 쓰고 나머지를 rawSignals 로 채운다(설계값: rawSignals 가 큰 덩어리가 되게 한다).
        val segmentBudget = if (cfg.targetBytes > 0) (cfg.targetBytes * 0.65).toLong() else Long.MAX_VALUE
        Simulation(cfg, rnd, j, em, st).run { j.bytes >= segmentBudget }
        j.endArray()

        j.name("rawSignals")
        j.beginArray()
        val rawCount = if (cfg.targetBytes > 0) Int.MAX_VALUE else Math.round(st.segments * cfg.rawSignalsPerSegment).toInt()
        val profileReserve = 4_096L
        RawSignals(rnd, j, st, cfg).write(rawCount) { cfg.targetBytes > 0 && j.bytes >= cfg.targetBytes - profileReserve }
        j.endArray()

        j.name("userLocationProfile")
        UserProfile(rnd, j).write()

        j.endObject()
        j.flush()
        st.bytes = j.bytes
        return st
    }

    /** 시험용: 메모리에 통째로. 작은 표본에만 쓴다. */
    fun toBytes(): Pair<ByteArray, SyntheticStats> {
        val bos = ByteArrayOutputStream()
        val st = write(bos)
        return bos.toByteArray() to st
    }
}

internal const val DAY_MS = 86_400_000L
internal const val MIN_MS = 60_000L

private val ID_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-"

/** `SYNTH` 로 시작하는 27자 장소 ID. 실제 장소 ID 가 아니라는 표시다. */
internal fun synthId(rnd: Random): String {
    val sb = StringBuilder(27).append("SYNTH")
    repeat(22) { sb.append(ID_ALPHABET[rnd.nextInt(ID_ALPHABET.length)]) }
    return sb.toString()
}

private class Place(val id: String, val pt: Pt, val offsetMin: Int, val type: String, val sleep: Boolean)

private class City(val places: List<Place>, val offsetMin: Int) {
    val sleepPlace: Place get() = places[0]
}

/** 해외의 잘 알려진 공공 장소(좌표 ×10⁷)와 그곳의 시각 오프셋(분). 날짜변경선 근처(+13:00)와 30·45분 단위 오프셋을 포함한다. */
private class Destination(val pt: Pt, val offsetMin: Int)

private val DESTINATIONS = listOf(
    Destination(Pt(407_580_000, -739_855_000), -300), // 뉴욕 타임스스퀘어
    Destination(Pt(488_584_000, 22_945_000), 60), // 파리 에펠탑
    Destination(Pt(-338_568_000, 1_512_153_000), 600), // 시드니 오페라하우스
    Destination(Pt(286_129_000, 772_295_000), 330), // 뉴델리 인디아 게이트
    Destination(Pt(277_048_000, 853_076_000), 345), // 카트만두 두르바르 광장
    Destination(Pt(-368_485_000, 1_747_633_000), 720), // 오클랜드 스카이타워
    Destination(Pt(-211_393_000, -1_752_049_000), 780), // 누쿠알로파 왕궁(+13:00)
)

/** 서울시청. 집·직장·동네 장소는 이 둘레에서 지어낸다. */
private val SEOUL_CITY_HALL = Pt(375_663_000, 1_269_779_000)
private const val SEOUL_OFFSET = 540

private class Simulation(
    private val cfg: SyntheticConfig,
    private val rnd: Random,
    private val j: JsonOut,
    private val em: SegmentEmitter,
    private val st: SyntheticStats,
) {
    private val homeCity = buildHomeCity()
    private var city = homeCity
    private var inTrip = false
    private var tripNo = 0
    private var returnAtMs = 0L
    private var pointCounter = 0L

    private val startMs: Long = cfg.startDate.atStartOfDay().toEpochSecond(ZoneOffset.ofTotalSeconds(SEOUL_OFFSET * 60)) * 1000L

    fun run(done: () -> Boolean) {
        var t = startMs + 7 * 3_600_000L // 현지 07:00 에 집에서 시작
        var place = homeCity.sleepPlace
        var episode = 0
        var longStayPending = false
        val endMs = startMs + cfg.days * DAY_MS
        while (true) {
            if (cfg.targetBytes > 0) {
                if (done()) break
            } else if (t >= endMs) {
                break
            }
            episode++
            if (cfg.memoryEveryEpisodes > 0 && episode % cfg.memoryEveryEpisodes == 0) emitMemory(t, place, episode)

            var stay = stayMs(place, t)
            if (cfg.longStayEveryEpisodes > 0 && episode % cfg.longStayEveryEpisodes == 0) longStayPending = true
            if (longStayPending && place.sleep && stay > 3_600_000L * 6) {
                // 다음 밤샘 체류를 하루 넘게 늘린다
                stay += DAY_MS + rnd.nextInt(6 * 60) * MIN_MS
                longStayPending = false
            }
            val visitEnd = t + stay
            emitVisits(place, t, visitEnd)

            val next = chooseNext(place, visitEnd)
            // 해외 장소의 시간대는 서울과 늘 다르다. 오프셋이 바뀌는 이동이 곧 비행이다.
            val flight = next.offsetMin != place.offsetMin
            t = emitMove(place, next, visitEnd, flight)
            place = next
            j.flushIfLarge()
        }
    }

    // ---- 도시·장소 -----------------------------------------------------------------------------------------

    private fun buildHomeCity(): City {
        val digitCycle = intArrayOf(7, 6, 5, 4, 3, 2, 1, 7)
        val types = arrayOf("HOME", "WORK", "UNKNOWN", "UNKNOWN", "INFERRED_WORK", "SEARCHED_ADDRESS", "UNKNOWN", "INFERRED_HOME")
        val places = (0 until 8).map { k ->
            val pt = Pt(
                roundDigits(SEOUL_CITY_HALL.latE7 + rnd.nextInt(600_001) - 300_000, digitCycle[k]),
                roundDigits(SEOUL_CITY_HALL.lngE7 + rnd.nextInt(700_001) - 350_000, digitCycle[k]),
            )
            Place(synthId(rnd), pt, SEOUL_OFFSET, types[k], sleep = k == 0)
        }
        return City(places, SEOUL_OFFSET)
    }

    private fun buildTripCity(d: Destination): City {
        val digitCycle = intArrayOf(7, 5, 3)
        val places = (0 until 3).map { k ->
            val pt = Pt(
                roundDigits(clampLat(d.pt.latE7 + rnd.nextInt(240_001) - 120_000), digitCycle[k]),
                roundDigits(wrapLng(d.pt.lngE7.toLong() + rnd.nextInt(240_001) - 120_000), digitCycle[k]),
            )
            Place(synthId(rnd), pt, d.offsetMin, "UNKNOWN", sleep = k == 0)
        }
        return City(places, d.offsetMin)
    }

    // ---- 체류·다음 장소 ------------------------------------------------------------------------------------

    private fun localMinuteOfDay(utcMs: Long, offsetMin: Int): Int = Math.floorMod(Math.floorDiv(utcMs, MIN_MS) + offsetMin, 1440L).toInt()

    private fun stayMs(p: Place, t: Long): Long {
        val localMin = localMinuteOfDay(t, p.offsetMin)
        val hour = localMin / 60
        if (p.sleep) {
            if (hour >= 19 || hour < 5) {
                val target = 390 + rnd.nextInt(120) // 현지 06:30~08:30 에 나선다
                var wait = target - localMin
                if (wait <= 0) wait += 1440
                return wait * MIN_MS
            }
            return (20 + rnd.nextInt(70)) * MIN_MS
        }
        if (p.type == "WORK" || p.type == "INFERRED_WORK") return (180 + rnd.nextInt(360)) * MIN_MS
        return (20 + rnd.nextInt(110)) * MIN_MS
    }

    private fun chooseNext(p: Place, endMs: Long): Place {
        // 여행 출발·귀환
        if (!inTrip && cfg.tripEveryDays > 0 && p.offsetMin == SEOUL_OFFSET && tripDue(endMs)) {
            val dest = DESTINATIONS[(cfg.firstDestination + tripNo) % DESTINATIONS.size]
            city = buildTripCity(dest)
            inTrip = true
            returnAtMs = endMs + (1 + rnd.nextInt(2)) * DAY_MS
            return city.sleepPlace
        }
        if (inTrip && endMs >= returnAtMs && p.offsetMin != SEOUL_OFFSET) {
            inTrip = false
            tripNo++
            city = homeCity
            return homeCity.sleepPlace
        }
        val here = if (inTrip) city else homeCity
        val localHour = localMinuteOfDay(endMs, p.offsetMin) / 60
        val others = here.places.filter { it !== p }
        if (localHour >= 21 || localHour < 5) {
            return if (p.sleep) others[rnd.nextInt(others.size)] else here.sleepPlace
        }
        val roll = rnd.nextInt(100)
        val pick = when {
            p.sleep -> if (!inTrip && roll < 75) here.places[1] else others[rnd.nextInt(others.size)]
            p.type == "WORK" -> if (roll < 65) here.sleepPlace else others[rnd.nextInt(others.size)]
            else -> if (roll < 55) here.sleepPlace else others[rnd.nextInt(others.size)]
        }
        return if (pick === p) others[rnd.nextInt(others.size)] else pick
    }

    private fun tripDue(endMs: Long): Boolean {
        val day = Math.floorDiv(endMs - startMs, DAY_MS)
        val firstDay = Math.max(1, cfg.tripEveryDays / 2).toLong()
        return day >= firstDay + tripNo.toLong() * cfg.tripEveryDays
    }

    // ---- 방문·이동 쓰기 ------------------------------------------------------------------------------------

    private fun emitVisits(p: Place, startMs: Long, endMs: Long) {
        val twin = rnd.nextInt(100) < cfg.twinChancePercent
        val first = visitSpec(p.id, p.type, p.pt, p.offsetMin, startMs, endMs, if (twin) rnd.nextInt(2) else 0)
        em.visit(first)
        if (twin) {
            // 큰 장소 안의 작은 장소: 같은 시작·끝, 다른 단계, 다른 장소 ID, 가까운 좌표
            val sub = Pt(
                clampLat(p.pt.latE7 + rnd.nextInt(801) - 400),
                wrapLng(p.pt.lngE7.toLong() + rnd.nextInt(801) - 400),
            )
            em.visit(visitSpec(synthId(rnd), "UNKNOWN", sub, p.offsetMin, startMs, endMs, 1 - (first.level ?: 0)))
        }
    }

    private fun visitSpec(id: String, type: String, loc: Pt, off: Int, startMs: Long, endMs: Long, level: Int) =
        VisitSpec(startMs, endMs, off, off, level, prob(0.6, 0.99), id, type, prob(0.5, 0.99), loc)

    private fun prob(lo: Double, hi: Double): Double = lo + (hi - lo) * rnd.nextDouble()

    private fun emitMemory(t: Long, p: Place, episode: Int) {
        val ids = List(1 + rnd.nextInt(3)) { synthId(rnd) }
        // 셋째마다 오프셋 필드가 없는 요약(decisions.md 4절: 드물게 있는 구조)
        val withFields = (episode / Math.max(1, cfg.memoryEveryEpisodes)) % 3 != 0
        em.memory(
            t, t + (1 + rnd.nextInt(3)) * DAY_MS,
            if (withFields) p.offsetMin else null, if (withFields) p.offsetMin else null,
            ids, 5 + rnd.nextInt(9000),
        )
    }

    /** 이동(+경로)을 쓰고, 다음 방문의 시작 순간(초 단위로 올림)을 돌려준다. */
    private fun emitMove(from: Place, to: Place, visitEndMs: Long, flight: Boolean): Long {
        val dist = haversineMeters(from.pt, to.pt)
        val type = if (flight) "FLYING" else activityType(dist)
        val speed = speedMps(type)
        var durMs = ((dist / speed) * 1000.0 * (1.0 + 0.3 * rnd.nextDouble())).toLong()
        if (flight) durMs += 90 * MIN_MS
        durMs = Math.max(durMs, 2 * MIN_MS)

        var startMs = visitEndMs
        if (rnd.nextInt(100) < cfg.overlapChancePercent) startMs -= (1 + rnd.nextInt(4)) * MIN_MS // 앞 방문과 겹친다
        startMs += rnd.nextInt(1000) // 이동 시각에는 밀리초가 있다
        val endMs = startMs + durMs

        val parking = if (type == "IN_PASSENGER_VEHICLE" && rnd.nextInt(100) < 6) {
            ParkingSpec(
                Pt(clampLat(to.pt.latE7 + rnd.nextInt(401) - 200), wrapLng(to.pt.lngE7.toLong() + rnd.nextInt(401) - 200)),
                endMs - (1 + rnd.nextInt(3)) * MIN_MS,
            )
        } else {
            null
        }
        em.activity(
            ActivitySpec(
                startMs, endMs, from.offsetMin, to.offsetMin, from.pt, to.pt, dist, type,
                prob(0.5, 0.99), if (rnd.nextInt(100) < 22) prob(0.5, 0.99) else null, parking,
            ),
        )
        if (rnd.nextInt(100) >= cfg.noPathChancePercent) emitPath(from.pt, to.pt, startMs, endMs, flight)
        return (endMs + 999) / 1000 * 1000
    }

    private fun emitPath(a: Pt, b: Pt, startMs: Long, endMs: Long, flight: Boolean) {
        val pts = pathPoints(a, b, startMs, endMs, flight)
        if (pts.isEmpty()) return
        // 구간은 2시간 이하로 자른다. 점이 구간 시간 안에 들도록 창을 100분으로 둔다(마지막 점~끝 사이 여유 포함).
        val windowMs = 100 * MIN_MS
        var s = 0
        while (s < pts.size) {
            val cs = pts[s].timeMs
            var e = s
            while (e + 1 < pts.size && pts[e + 1].timeMs - cs <= windowMs) e++
            val last = e == pts.size - 1
            val segStart = if (s == 0) startMs else cs - rnd.nextInt(59_000)
            val segEnd = if (last) endMs else pts[e].timeMs + rnd.nextInt(59_000)
            em.path(segStart, segEnd, pts.subList(s, e + 1))
            // 이웃 구간에 같은 분의 점이 걸치는 일: 마지막 점을 다음 구간 첫 점으로 되풀이한다.
            s = if (!last && e > s && rnd.nextInt(100) < 30) e else e + 1
        }
    }

    private fun pathPoints(a: Pt, b: Pt, startMs: Long, endMs: Long, flight: Boolean): List<PathPt> {
        val out = ArrayList<PathPt>()
        val baseStep = if (flight) 10 else 1 + rnd.nextInt(4)
        var tm = (startMs + MIN_MS - 1) / MIN_MS * MIN_MS // 분 단위로 올림
        val total = (endMs - startMs).toDouble()
        while (tm <= endMs) {
            val f = (tm - startMs) / total
            val p = interpolate(a, b, f, flight)
            out.add(PathPt(tm, p))
            val roll = rnd.nextInt(100)
            if (roll < 4) {
                // 같은 분, 다른 좌표(3~40m 떨어진 점)
                out.add(PathPt(tm, Pt(clampLat(p.latE7 + 300 + rnd.nextInt(3_700)), wrapLng(p.lngE7.toLong() + 300 + rnd.nextInt(3_700)))))
            } else if (roll < 7) {
                out.add(PathPt(tm, p)) // 같은 분, 같은 좌표가 되풀이된다
            }
            tm += (baseStep + (if (rnd.nextInt(100) < 30) 1 else 0)) * MIN_MS
        }
        return out
    }

    private fun interpolate(a: Pt, b: Pt, f: Double, flight: Boolean): Pt {
        val dLng = shortestLngDelta(a.lngE7, b.lngE7)
        var lat = a.latE7 + (b.latE7 - a.latE7) * f
        var lng = a.lngE7 + dLng * f
        if (!flight) {
            lat += rnd.nextGaussian() * 1_500.0
            lng += rnd.nextGaussian() * 1_500.0
        }
        var latI = clampLat(Math.round(lat).toInt())
        var lngI = wrapLng(Math.round(lng))
        // 좌표 소수 자릿수 변형(decisions.md 4절: 소수 1~7자리가 섞인다). 일부 점을 1~6자리로 깎아 순환시키고, 깎지 않은 점은 7자리다.
        pointCounter++
        if (pointCounter % 20L == 0L) {
            val digits = 1 + (pointCounter / 20 % 6).toInt()
            latI = roundDigits(latI, digits)
            lngI = roundDigits(lngI, digits)
        }
        return Pt(latI, lngI)
    }

    // ---- 이동 수단·거리 ------------------------------------------------------------------------------------

    private fun activityType(distM: Double): String {
        val r = rnd.nextInt(100)
        return when {
            distM < 1_200 -> if (r < 85) "WALKING" else "CYCLING"
            distM < 15_000 -> when {
                r < 30 -> "IN_SUBWAY"
                r < 50 -> "IN_BUS"
                r < 92 -> "IN_PASSENGER_VEHICLE"
                else -> "CYCLING"
            }
            distM < 800_000 -> if (r < 60) "IN_PASSENGER_VEHICLE" else "IN_TRAIN"
            else -> "IN_TRAIN"
        }
    }

    private fun speedMps(type: String): Double = when (type) {
        "WALKING" -> 1.3
        "CYCLING" -> 4.0
        "IN_SUBWAY" -> 9.0
        "IN_BUS" -> 6.0
        "IN_TRAIN" -> 30.0
        "FLYING" -> 220.0
        else -> 10.0
    }
}

// ---- 좌표 도우미(결정적이어야 해서 StrictMath) ------------------------------------------------------------

private fun clampLat(v: Int): Int = Math.max(-900_000_000, Math.min(900_000_000, v))

private fun wrapLng(v: Long): Int {
    var x = v
    while (x > 1_800_000_000L) x -= 3_600_000_000L
    while (x < -1_800_000_000L) x += 3_600_000_000L
    return x.toInt()
}

private fun shortestLngDelta(from: Int, to: Int): Double {
    var d = (to - from).toDouble()
    if (d > 1_800_000_000.0) d -= 3_600_000_000.0
    if (d < -1_800_000_000.0) d += 3_600_000_000.0
    return d
}

/** 소수 [digits] 자리로 반올림(0 에서 먼 쪽으로 절반 올림). */
private fun roundDigits(v: Int, digits: Int): Int {
    if (digits >= 7) return v
    var unit = 1L
    repeat(7 - digits) { unit *= 10 }
    val a = Math.abs(v.toLong())
    val r = (a + unit / 2) / unit * unit
    val signed = if (v < 0) -r else r
    return Math.max(-1_800_000_000L, Math.min(1_800_000_000L, signed)).toInt()
}

private fun haversineMeters(a: Pt, b: Pt): Double {
    val r = 6_371_000.0
    val lat1 = StrictMath.toRadians(a.latE7 / 1e7)
    val lat2 = StrictMath.toRadians(b.latE7 / 1e7)
    val dLat = lat2 - lat1
    val dLng = StrictMath.toRadians(shortestLngDelta(a.lngE7, b.lngE7) / 1e7)
    val h = StrictMath.sin(dLat / 2) * StrictMath.sin(dLat / 2) +
        StrictMath.cos(lat1) * StrictMath.cos(lat2) * StrictMath.sin(dLng / 2) * StrictMath.sin(dLng / 2)
    return 2 * r * StrictMath.asin(StrictMath.min(1.0, StrictMath.sqrt(h)))
}

// ---- rawSignals · userLocationProfile ----------------------------------------------------------------------

/**
 * `rawSignals`: 위치·활동 기록·Wi-Fi 스캔을 섞은 큰 덩어리. 파서가 **읽지 않고 건너뛰는지** 보려는 것이라 구조만 실제를 닮고 값은 지어낸다.
 * (Wi-Fi 기기 식별자는 실제와 무관한 난수 정수다.)
 */
internal class RawSignals(
    private val rnd: Random,
    private val j: JsonOut,
    private val st: SyntheticStats,
    private val cfg: SyntheticConfig,
) {
    private val ACTIVITIES = arrayOf("STILL", "ON_FOOT", "WALKING", "IN_VEHICLE", "ON_BICYCLE", "TILTING", "UNKNOWN", "IN_RAIL_VEHICLE")
    private val SOURCES = arrayOf("GPS", "WIFI", "CELL")

    fun write(count: Int, stop: () -> Boolean) {
        val startMs = cfg.startDate.atStartOfDay().toEpochSecond(ZoneOffset.ofTotalSeconds(SEOUL_OFFSET * 60)) * 1000L
        var tm = startMs
        var i = 0
        while (i < count && !stop()) {
            tm += (20 + rnd.nextInt(280)) * 1000L
            when (val r = rnd.nextInt(100)) {
                in 0 until 27 -> position(tm)
                in 27 until 57 -> activityRecord(tm)
                else -> wifiScan(tm, r)
            }
            i++
            j.flushIfLarge()
        }
    }

    private fun ts(ms: Long) = Fmt.time(ms, cfg.fileOffsetMinutes)

    private fun position(tm: Long) {
        j.beginObject()
        j.name("position")
        j.beginObject()
        val p = Pt(SEOUL_CITY_HALL.latE7 + rnd.nextInt(1_000_001) - 500_000, SEOUL_CITY_HALL.lngE7 + rnd.nextInt(1_000_001) - 500_000)
        j.name("LatLng"); j.value(Fmt.latLng(p)) // rawSignals 안의 좌표는 소수 자릿수 통계에서 뺀다
        j.name("accuracyMeters"); j.value(3 + rnd.nextInt(60))
        j.name("altitudeMeters"); j.number(Fmt.fixed(-5.0 + 130.0 * rnd.nextDouble(), 3))
        j.name("source"); j.value(SOURCES[rnd.nextInt(SOURCES.size)])
        j.name("timestamp"); j.value(ts(tm))
        j.name("speedMetersPerSecond"); j.number(Fmt.fixed(rnd.nextDouble() * 12.0, 3))
        j.endObject()
        j.endObject()
        st.rawPositions++
    }

    private fun activityRecord(tm: Long) {
        j.beginObject()
        j.name("activityRecord")
        j.beginObject()
        j.name("probableActivities")
        j.beginArray()
        val n = when (rnd.nextInt(100)) {
            in 0 until 58 -> 5
            in 58 until 82 -> 1
            in 82 until 94 -> 2
            else -> 4
        }
        for (k in 0 until n) {
            j.beginObject()
            j.name("type"); j.value(ACTIVITIES[rnd.nextInt(ACTIVITIES.size)])
            j.name("confidence"); j.number(Fmt.fixed(rnd.nextDouble(), 4))
            j.endObject()
        }
        j.endArray()
        j.name("timestamp"); j.value(ts(tm))
        j.endObject()
        j.endObject()
        st.rawActivityRecords++
    }

    private fun wifiScan(tm: Long, r: Int) {
        j.beginObject()
        j.name("wifiScan")
        j.beginObject()
        j.name("deliveryTime"); j.value(ts(tm))
        j.name("devicesRecords")
        j.beginArray()
        val n = if (r < 71) 0 else if (r < 96) 5 else 3
        for (k in 0 until n) {
            j.beginObject()
            j.name("mac"); j.value(rnd.nextLong() and 0xFFFF_FFFF_FFFFL) // 지어낸 48비트 정수
            j.name("rawRssi"); j.value(-(35 + rnd.nextInt(60)))
            j.endObject()
        }
        j.endArray()
        j.endObject()
        j.endObject()
        st.rawWifiScans++
    }
}

internal class UserProfile(private val rnd: Random, private val j: JsonOut) {
    private val MODES = arrayOf("WALKING", "IN_PASSENGER_VEHICLE", "IN_SUBWAY", "IN_BUS", "CYCLING")

    fun write() {
        j.beginObject()
        j.name("frequentPlaces")
        j.beginArray()
        val labels = arrayOf("HOME", "WORK", "UNKNOWN")
        val ids = List(10) { synthId(rnd) }
        for (k in 0 until 10) {
            j.beginObject()
            j.name("placeId"); j.value(ids[k])
            val p = Pt(SEOUL_CITY_HALL.latE7 + rnd.nextInt(600_001) - 300_000, SEOUL_CITY_HALL.lngE7 + rnd.nextInt(600_001) - 300_000)
            j.name("placeLocation"); j.value(Fmt.latLng(p)) // 여기서는 객체가 아니라 문자열이다(decisions.md 4절)
            j.name("label"); j.value(labels[if (k < 2) k else 2])
            j.endObject()
        }
        j.endArray()
        j.name("frequentTrips")
        j.beginArray()
        for (k in 0 until 10) {
            j.beginObject()
            j.name("waypointIds")
            j.beginArray()
            for (w in 0 until 2) j.value(ids[(k + w) % 10])
            j.endArray()
            j.name("modeDistribution")
            j.beginArray()
            for (m in 0 until 2) {
                j.beginObject()
                j.name("mode"); j.value(MODES[(k + m) % MODES.size])
                j.name("rate"); j.number(if (m == 0) "0.7" else "0.3")
                j.endObject()
            }
            j.endArray()
            j.name("startTimeMinutes"); j.value(420 + rnd.nextInt(120))
            j.name("endTimeMinutes"); j.value(480 + rnd.nextInt(120))
            j.name("durationMinutes"); j.value(20 + rnd.nextInt(60))
            j.name("confidence"); j.number(Fmt.fixed(rnd.nextDouble(), 4))
            j.name("commuteDirection"); j.value(if (k % 2 == 0) "HOME_TO_WORK" else "WORK_TO_HOME")
            j.endObject()
        }
        j.endArray()
        j.name("persona")
        j.beginObject()
        j.name("travelModeAffinities")
        j.beginArray()
        for (m in MODES) {
            j.beginObject()
            j.name("mode"); j.value(m)
            j.name("affinity"); j.number(Fmt.fixed(rnd.nextDouble(), 4))
            j.endObject()
        }
        j.endArray()
        j.endObject()
        j.endObject()
    }
}
