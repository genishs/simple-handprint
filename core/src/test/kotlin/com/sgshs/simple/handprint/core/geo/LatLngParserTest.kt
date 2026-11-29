package com.sgshs.simple.handprint.core.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Random

/** 좌표 문자열 해석(0.1-plan.md T2). 값은 전부 지어낸 것(서울시청 근처·해외 공공 장소)이다. */
class LatLngParserTest {
    private fun ok(text: String, lat: Int, lng: Int) {
        val r = LatLngParser.parse(text)
        assertNotNull("해석돼야 함(자릿수 ${text.length})", r)
        assertEquals("위도", lat, r!!.latE7)
        assertEquals("경도", lng, r.lngE7)
    }

    private fun bad(text: String) {
        assertNull("값 없는 오류여야 함(길이 ${text.length})", LatLngParser.parse(text))
    }

    @Test
    fun decimalDigitsFromOneToSeven() {
        ok("37.5°, 127.0°", 375_000_000, 1_270_000_000)
        ok("37.56°, 126.97°", 375_600_000, 1_269_700_000)
        ok("37.566°, 126.978°", 375_660_000, 1_269_780_000)
        ok("37.5665°, 126.9779°", 375_665_000, 1_269_779_000)
        ok("37.56651°, 126.97791°", 375_665_100, 1_269_779_100)
        ok("37.566512°, 126.977912°", 375_665_120, 1_269_779_120)
        ok("37.5665123°, 126.9779123°", 375_665_123, 1_269_779_123)
    }

    @Test
    fun integerOnlyAndOneSidedDigits() {
        ok("37°, 127°", 370_000_000, 1_270_000_000)
        ok("37.5°, 127°", 375_000_000, 1_270_000_000)
        ok("0°, 0°", 0, 0)
    }

    @Test
    fun negativeValues() {
        ok("-33.8568°, 151.2153°", -338_568_000, 1_512_153_000)
        ok("40.758°, -73.9855°", 407_580_000, -739_855_000)
        ok("-0.5°, -0.0000001°", -5_000_000, -1)
        ok("-90°, -180°", -900_000_000, -1_800_000_000)
        ok("−1.5°, 2°", -15_000_000, 20_000_000) // 유니코드 마이너스
    }

    @Test
    fun negativeZeroIsZero() {
        ok("-0°, -0.00000000°", 0, 0)
    }

    @Test
    fun zeroPaddedForms() {
        ok("37.5000000°, 127.0000000°", 375_000_000, 1_270_000_000)
        ok("037.5°, 0127.5°", 375_000_000, 1_275_000_000)
        ok("00.0000001°, 000.1°", 1, 1_000_000)
        ok("+37.5°, +127.5°", 375_000_000, 1_275_000_000)
    }

    @Test
    fun eightOrMoreDigitsRoundHalfAwayFromZero() {
        ok("37.56651234°, 126.97791235°", 375_665_123, 1_269_779_124) // 4 내림, 5 올림
        ok("37.56651235°, 126.97791234°", 375_665_124, 1_269_779_123)
        ok("-37.56651235°, -126.97791235°", -375_665_124, -1_269_779_124) // 음수도 0 에서 먼 쪽으로
        ok("37.123456749999°, 1.1234567500°", 371_234_567, 11_234_568) // 8번째 자리만 본다
        ok("0.00000005°, -0.00000004°", 1, 0)
        ok("37.99999995°, 1.00000004°", 380_000_000, 10_000_000) // 올림이 정수부로 넘어감
    }

    @Test
    fun spacingVariants() {
        ok("37.5°,127.5°", 375_000_000, 1_275_000_000)
        ok("37.5° ,127.5°", 375_000_000, 1_275_000_000)
        ok("  37.5°  ,   127.5°  ", 375_000_000, 1_275_000_000)
        ok("\t37.5°,\t127.5°\n", 375_000_000, 1_275_000_000)
        ok("37.5 °, 127.5°", 375_000_000, 1_275_000_000) // 줄바꿈 없는 공백
        ok("-37.5°, 127.5°", -375_000_000, 1_275_000_000)
    }

    @Test
    fun degreeSignIsOptional() {
        ok("37.5, 127.5", 375_000_000, 1_275_000_000)
        ok("37.5°, 127.5", 375_000_000, 1_275_000_000)
        ok("37.5, 127.5°", 375_000_000, 1_275_000_000)
        ok("37.5,127.5", 375_000_000, 1_275_000_000)
    }

    @Test
    fun boundaryValues() {
        ok("90°, 180°", 900_000_000, 1_800_000_000)
        ok("90.00000004°, 180.0000000°", 900_000_000, 1_800_000_000) // 반올림 뒤에 범위를 본다
        bad("90.0000001°, 0°")
        bad("0°, 180.0000001°")
        bad("91°, 0°")
        bad("0°, 181°")
        bad("-90.0000001°, 0°")
    }

    @Test
    fun invalidStringsAreNullNotThrown() {
        bad("")
        bad(" ")
        bad("°")
        bad(",")
        bad("37.5°")
        bad("37.5° 127.5°") // 쉼표 없음
        bad("37.5°; 127.5°")
        bad("37.5°, ")
        bad(", 127.5°")
        bad("37.5°, 127.5°, 10°") // 값이 셋
        bad("37.5°, 127.5° x")
        bad("37.5°°, 127.5°")
        bad("abc°, def°")
        bad("37.5a°, 127.5°")
        bad("37..5°, 127.5°")
        bad("37.°, 127.5°") // 소수점 뒤에 숫자 없음
        bad(".5°, 127.5°") // 정수부 없음
        bad("--37.5°, 127.5°")
        bad("+-37.5°, 127.5°")
        bad("-°, 127.5°")
        bad("3 7.5°, 127.5°")
        bad("1e2°, 5°")
        bad("NaN°, Infinity°")
        bad("37,5°, 127,5°")
        bad("99999999999999999999°, 5°") // 자릿수 폭주
        bad("0." + "9".repeat(1000) + "x°, 5°")
    }

    @Test
    fun veryLongButValidDigitsAreAccepted() {
        ok("37." + "0".repeat(500) + "°, 127.5°", 370_000_000, 1_275_000_000)
        ok("00000000000000000037.5°, 1°", 375_000_000, 10_000_000)
    }

    @Test
    fun errorsCarryNoInputText() {
        // 해석기는 예외를 던지지 않고 null 만 낸다. 입력이 어디에도 실려 나가지 않는다.
        val secret = "SYNTH-NOT-A-COORDINATE"
        assertNull(LatLngParser.parse(secret))
    }

    @Test
    fun randomRoundTripAgainstIndependentFormatting() {
        // 정수(E7) → 문자열(자릿수·끝 0 변형·공백·° 유무 섞기) → 해석, 원래 값이 나와야 한다.
        val rnd = Random(20260101L)
        repeat(20_000) {
            val lat = rnd.nextInt(1_800_000_001) - 900_000_000
            val lng = rnd.nextInt(1_800_000_001) * (if (rnd.nextBoolean()) 1 else -1)
            val text = fmt(lat, rnd) + sep(rnd) + fmt(lng, rnd)
            val r = LatLngParser.parse(text)
            assertNotNull("해석 실패(길이 ${text.length})", r)
            assertEquals(lat, r!!.latE7)
            assertEquals(lng, r.lngE7)
        }
    }

    private fun sep(rnd: Random): String = listOf(", ", ",", " , ", ",  ")[rnd.nextInt(4)]

    private fun fmt(e7: Int, rnd: Random): String {
        val neg = e7 < 0
        val abs = Math.abs(e7.toLong())
        val intPart = abs / 10_000_000L
        val frac = (abs % 10_000_000L).toString().padStart(7, '0')
        // 끝의 0 을 0~7개 남기거나 떼어 본다(소수 자릿수 변형). 값은 같다.
        val keep = 1 + rnd.nextInt(7)
        val trimmed = frac.trimEnd('0').padEnd(keep, '0')
        val deg = if (rnd.nextBoolean()) "°" else ""
        return (if (neg) "-" else "") + intPart + "." + trimmed + deg
    }
}
