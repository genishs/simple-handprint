package com.sgshs.simple.handprint.core.summary

import com.sgshs.simple.handprint.core.time.LocalDates

/**
 * 날짜 구간을 모아 겹치지 않게 합친다. **날을 하나씩 펼치지 않는다** — 수백 년에 걸친 잘못된 구간 하나도 구간 하나 값이다.
 * 구간 하나를 `Long` 하나(시작·끝 epoch day)에 담아 원시 배열로 정렬한다.
 */
internal class DaySpans {
    private var packed = LongArray(8)
    private var size = 0

    /** `yyyyMMdd` [first]~[last](양 끝 포함, `first <= last`). */
    fun add(first: Int, last: Int) {
        val lo = epochDayOf(first)
        val hi = if (last == first) lo else epochDayOf(last)
        val value = ((lo + BIAS) shl 32) or (hi + BIAS)
        if (size > 0 && packed[size - 1] == value) return
        if (size == packed.size) packed = packed.copyOf(size * 2)
        packed[size++] = value
    }

    fun merge(): MergedDays {
        packed.sort(0, size)
        val los = IntArray(size)
        val his = IntArray(size)
        var n = 0
        for (i in 0 until size) {
            val lo = ((packed[i] ushr 32) - BIAS).toInt()
            val hi = ((packed[i] and 0xffff_ffffL) - BIAS).toInt()
            if (n > 0 && lo <= his[n - 1] + 1) {
                if (hi > his[n - 1]) his[n - 1] = hi
            } else {
                los[n] = lo
                his[n] = hi
                n++
            }
        }
        return MergedDays(los, his, n)
    }

    private companion object {
        /** 0000년 이전으로 조금 나가도 음수가 되지 않게 더하는 값. */
        const val BIAS = 10_000_000L
    }
}

/** 겹치지 않고 오름차순인 날짜 구간들(epoch day). */
internal class MergedDays(private val los: IntArray, private val his: IntArray, private val n: Int) {
    val count: Int = run {
        var sum = 0
        for (i in 0 until n) sum += his[i] - los[i] + 1
        sum
    }

    /** 마지막 날(`yyyyMMdd`). [count] 가 0 이 아닐 때만 부른다. */
    val last: Int get() = LocalDates.fromEpochDay(his[n - 1].toLong())

    /** `yyyyMMdd` [first]~[lastDate] 안의 날 수. */
    fun countIn(first: Int, lastDate: Int): Int {
        val a = epochDayOf(first)
        val b = epochDayOf(lastDate)
        var sum = 0
        for (i in 0 until n) {
            val overlap = minOf(b, his[i].toLong()) - maxOf(a, los[i].toLong()) + 1
            if (overlap > 0) sum += overlap.toInt()
        }
        return sum
    }

    fun dates(descending: Boolean): List<Int> = DateList(descending)

    /** 읽을 때만 날짜를 만드는 목록. */
    private inner class DateList(private val descending: Boolean) : AbstractList<Int>(), RandomAccess {
        private val before = IntArray(n).also { before ->
            for (i in 1 until n) before[i] = before[i - 1] + his[i - 1] - los[i - 1] + 1
        }

        override val size: Int get() = count

        override fun get(index: Int): Int {
            if (index < 0 || index >= count) throw IndexOutOfBoundsException()
            val at = if (descending) count - 1 - index else index
            val found = before.binarySearch(at)
            val span = if (found >= 0) found else -found - 2
            return LocalDates.fromEpochDay((los[span] + at - before[span]).toLong())
        }

        override fun toString() = "DateList(<redacted>)"
    }
}
