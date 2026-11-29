package com.sgshs.simple.handprint.core.id

import java.security.SecureRandom
import java.util.Random
import java.util.UUID

/**
 * UUID v7 생성기(RFC 9562). 앞 48비트 = 현재 시각(UNIX 밀리초), 그다음 버전 비트 `0111`, 12비트 카운터, 변형 비트 `10`, 62비트 난수.
 *
 * 같은 밀리초에 여러 개를 만들어도 **문자열 순서가 늘어난다**: 12비트 자리를 카운터로 쓰고(시작은 난수의 11비트만 써서 여유를 둔다),
 * 4096 개를 넘기면 시각을 1ms 앞으로 당긴다. 시계가 뒤로 가도 앞서 낸 시각 밑으로 내려가지 않는다.
 * 스레드 안전하다(동기화).
 *
 * 안드로이드 표준 라이브러리에 v7 이 없어 직접 만든다(decisions.md 5절 「UUID v7」).
 * 시험에서 시계·난수를 바꿔 끼울 수 있게 [clock]·[random] 을 받는다.
 */
class UuidV7(
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: Random = SecureRandom(),
) {
    private var lastMs = Long.MIN_VALUE
    private var counter = 0

    @Synchronized
    fun next(): UUID {
        val now = clock()
        if (now > lastMs) {
            lastMs = now
            counter = random.nextInt(1 shl 11)
        } else {
            counter++
            if (counter > 0xFFF) {
                lastMs++
                counter = random.nextInt(1 shl 11)
            }
        }
        val high = ((lastMs and 0xFFFF_FFFF_FFFFL) shl 16) or (0x7L shl 12) or counter.toLong()
        val low = (random.nextLong() and 0x3FFF_FFFF_FFFF_FFFFL) or (0x2L shl 62)
        return UUID(high, low)
    }

    companion object {
        /** 앱 전체가 같이 쓰는 생성기(한 곳에서 만들어야 같은 밀리초 안의 순서가 이어진다). */
        val shared = UuidV7()
    }
}
