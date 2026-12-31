package com.sgshs.simple.handprint.importer

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.GZIPOutputStream

/**
 * 가져온 원본 파일의 gzip 사본(decisions.md 8절). 앱 전용 저장소에만 두고 **최근 [keep] 개**까지 남긴다.
 * 파서를 고친 뒤 다시 읽거나, 스토어 등록 뒤 드라이브에 올릴 원본이 된다.
 *
 * 규칙(0.1-plan.md T6):
 * - 읽는 동안에는 **임시 이름**(`<가져오기id>.json.gz.part`)으로 쓴다.
 * - **트랜잭션이 커밋된 뒤에만** 사본 이름(`<가져오기id>.json.gz`)으로 바꾼다([commit]). 실패·취소면 임시 파일을 지운다([Pending.discard]).
 * - 앱이 죽어 남은 임시 파일은 다음 실행 때 정리한다([recover]): 그 가져오기가 DONE 으로 커밋됐으면 이름을 바꿔 살리고, 아니면 지운다.
 *   (커밋 직후 이름을 바꾸기 전에 죽는 틈이 있어서다. gzip 은 커밋 전에 끝까지 쓰고 닫아 두므로 살려도 온전하다.)
 *
 * 가져오기 id 는 UUID v7 이라 이름순이 곧 시간순이다. 사용자 파일 이름은 사본 이름에 쓰지 않는다.
 */
class OriginalCopies(
    private val dir: File,
    private val keep: Int = DEFAULT_KEEP,
    /** 시험용. 압축한 바이트가 파일로 가는 길에 끼어든다(공간 부족처럼 쓰기가 실패하는 일). */
    private val sink: (FileOutputStream) -> OutputStream = { it },
) {
    init {
        require(keep >= 1) { "keep >= 1" }
    }

    /** 쓰는 중인 사본. [out] 에 원본 바이트를 쓴다(gzip 으로 눌러 쓴다). */
    class Pending internal constructor(val importId: String, internal val part: File, private val file: FileOutputStream, val out: GZIPOutputStream) {
        private var closed = false

        /** 압축을 끝까지 쓰고 디스크에 밀어 넣은 뒤 닫는다. 커밋 **전에** 부른다([OriginalCopies.seal]). */
        internal fun seal() {
            if (closed) return
            out.finish() // 압축 마무리(아래 스트림은 아직 열려 있다)
            out.flush()
            file.fd.sync()
            closed = true
            out.close()
        }

        /** 쓰다 만 임시 파일을 지운다. 여러 번 불러도 된다. */
        fun discard() {
            if (!closed) {
                closed = true
                try {
                    out.close()
                } catch (_: IOException) {
                }
            }
            part.delete()
        }
    }

    /** 속도를 우선하는 gzip(수준 1). 150MB 를 눌러 쓰는 시간이 가져오기 시간을 먹지 않게 한다. */
    private class FastGzipOutputStream(out: OutputStream) : GZIPOutputStream(out, BUFFER_BYTES) {
        init {
            def.setLevel(Deflater.BEST_SPEED)
        }
    }

    fun finalName(importId: String) = "$importId$SUFFIX"

    fun begin(importId: String): Pending {
        dir.mkdirs()
        val part = File(dir, finalName(importId) + PART_SUFFIX)
        val fos = FileOutputStream(part)
        val gzip = try {
            FastGzipOutputStream(sink(fos)) // 여는 것만으로 머리말을 쓴다.
        } catch (e: IOException) {
            fos.close()
            part.delete()
            throw e
        }
        return Pending(importId, part, fos, gzip)
    }

    /** 사본을 두는 저장공간의 빈 바이트. 폴더가 아직 없으면(만들 자리가 없어도) 있는 윗 폴더에 묻는다. */
    fun usableSpace(): Long = generateSequence(dir.absoluteFile) { it.parentFile }.firstOrNull { it.exists() }?.usableSpace ?: 0L

    /**
     * 임시 파일을 마무리한다(압축을 끝까지 쓰고 디스크에 밀어 넣는다). **커밋 전에** 부른다.
     * 이 뒤에 실패해도 [Pending.discard] 로 정리하면 된다.
     */
    fun seal(p: Pending) = p.seal()

    /** 커밋된 가져오기의 사본 이름을 확정하고 오래된 사본을 지운다. 돌려주는 값은 지운 사본 이름들이다(DB 기록에서 비울 것). */
    fun commit(p: Pending): List<String> {
        val target = File(dir, finalName(p.importId))
        if (!p.part.renameTo(target)) {
            // 같은 폴더 안 이름 바꾸기가 안 되는 일은 거의 없지만, 되지 않으면 임시 파일을 남겨 둔다(다음 실행 때 [recover] 가 살린다).
            throw IOException("사본 이름을 바꾸지 못했다")
        }
        return prune()
    }

    /** 최근 [keep] 개만 남기고 지운다. 지운 이름들을 돌려준다. */
    fun prune(): List<String> {
        val all = list()
        val removed = all.dropLast(keep)
        for (name in removed) File(dir, name).delete()
        return removed
    }

    /** 확정된 사본 이름들(오래된 것부터). */
    fun list(): List<String> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(SUFFIX) }?.map { it.name }?.sorted() ?: emptyList()

    fun file(name: String): File = File(dir, name)

    /**
     * 앱이 시작될 때 부른다: 남은 임시 파일을 정리한다. [isDone]: 그 가져오기가 DONE 으로 커밋돼 있는가. 돌려주는 값은 살린 사본의 이름들이다.
     * 살린 사본 때문에 최근 [keep] 개를 넘어 치운 사본이 있으면 그 이름을 [onPruned] 로 하나씩 알린다(DB 기록의 `originalCopyName` 을 비울 것).
     */
    fun recover(isDone: (importId: String) -> Boolean, onPruned: (name: String) -> Unit = {}): List<String> {
        val parts = dir.listFiles { f -> f.isFile && f.name.endsWith(PART_SUFFIX) } ?: return emptyList()
        val revived = ArrayList<String>()
        for (part in parts) {
            val finalName = part.name.removeSuffix(PART_SUFFIX)
            val importId = finalName.removeSuffix(SUFFIX)
            if (isDone(importId) && part.renameTo(File(dir, finalName))) revived += finalName else part.delete()
        }
        if (revived.isNotEmpty()) prune().forEach(onPruned)
        return revived
    }

    /** 사본 폴더에 남은 파일 수(확정된 사본과 임시 파일). 「전부 지우기」가 지운 뒤 확인하는 데 쓴다. */
    fun fileCount(): Int = dir.listFiles()?.size ?: 0

    /** 사본을 전부 지운다(「기기 안 데이터 전부 지우기」, 인수 기준 14). */
    fun deleteAll() {
        dir.listFiles()?.forEach { it.delete() }
    }

    companion object {
        const val DEFAULT_KEEP = 3
        const val SUFFIX = ".json.gz"
        const val PART_SUFFIX = ".part"
        private const val BUFFER_BYTES = 64 * 1024
    }
}
