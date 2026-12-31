package com.sgshs.simple.handprint.importer

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/**
 * 읽히는 바이트를 해시([digest])와 사본([copy])에 **똑같이 흘려 넣는** 입력 스트림. 파서가 파일을 읽는 한 번으로
 * SHA-256 계산·바이트 세기·gzip 사본 쓰기가 같이 된다(decisions.md 8절 「한 번 읽어 네 가지를 한다」).
 *
 * 건너뛰기(`skip`)도 읽어서 버린다 — 건너뛴 바이트가 해시·사본에서 빠지면 안 된다. `mark`/`reset` 은 지원하지 않는다.
 */
internal class TeeInputStream(
    input: InputStream,
    private val digest: MessageDigest,
    private val copy: OutputStream,
    /** 읽을 수 있는 바이트 상한. 넘게 읽히는 순간 [IOException] 으로 멈추고 [exceeded] 가 참이 된다(0.1-plan.md T8, T7 검증 nit 3). */
    private val maxBytes: Long = Long.MAX_VALUE,
) : FilterInputStream(input) {
    /** 지금까지 읽은 바이트 수(해시에 들어간 양과 같다). */
    var bytes = 0L
        private set

    /** 상한을 넘겨 멈췄는가. */
    var exceeded = false
        private set

    /** 사본([copy])을 **쓰다** 난 오류. 읽기 오류와 가르려고 남긴다(파서는 둘을 같은 입출력 오류로 본다). */
    var copyFailure: IOException? = null
        private set

    private inline fun toCopy(write: () -> Unit) {
        try {
            write()
        } catch (e: IOException) {
            copyFailure = e
            throw e
        }
    }

    private fun check(n: Int) {
        if (bytes + n > maxBytes) {
            exceeded = true
            throw IOException("크기 상한을 넘었다")
        }
    }

    override fun read(): Int {
        val b = super.read()
        if (b >= 0) {
            check(1)
            digest.update(b.toByte())
            toCopy { copy.write(b) }
            bytes++
        }
        return b
    }

    override fun read(buf: ByteArray, off: Int, len: Int): Int {
        val n = super.read(buf, off, len)
        if (n > 0) {
            check(n)
            digest.update(buf, off, n)
            toCopy { copy.write(buf, off, n) }
            bytes += n
        }
        return n
    }

    override fun skip(n: Long): Long {
        if (n <= 0) return 0
        val scratch = ByteArray(minOf(n, SCRATCH.toLong()).toInt())
        var left = n
        while (left > 0) {
            val r = read(scratch, 0, minOf(left, scratch.size.toLong()).toInt())
            if (r < 0) break
            left -= r
        }
        return n - left
    }

    override fun markSupported() = false

    override fun mark(readlimit: Int) {}

    override fun reset() = throw IOException("mark/reset 미지원")

    /** 남은 바이트를 끝까지 읽어 해시·사본에 넣는다. [stop] 이 참이 되면 `false` 로 멈춘다(취소). 파서가 문서 끝에서 멈춰 남긴 뒷부분을 위해서다. */
    fun drain(stop: () -> Boolean): Boolean {
        val buf = ByteArray(SCRATCH)
        while (true) {
            if (stop()) return false
            if (read(buf, 0, buf.size) < 0) return true
        }
    }

    private companion object {
        const val SCRATCH = 64 * 1024
    }
}
