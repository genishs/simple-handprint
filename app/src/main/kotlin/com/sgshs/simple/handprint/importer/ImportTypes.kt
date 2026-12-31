package com.sgshs.simple.handprint.importer

import com.sgshs.simple.handprint.core.merge.KindCounts
import com.sgshs.simple.handprint.core.parse.ExportErrorKind
import com.sgshs.simple.handprint.core.parse.ExportFormat
import com.sgshs.simple.handprint.core.parse.ExportSummary

/**
 * 가져오는 중의 진행 상태. 화면(T8)이 구독한다.
 *
 * [totalBytes] 를 알면 [fraction] 이 0 에서 1 까지 줄지 않고 오른다. 모르면(`null`) 읽는 동안 [fraction] 도 `null` 이고 화면은 [segmentsRead] 로 건수를 보인다.
 * 값(좌표·시각 등)은 없다 — 바이트와 건수뿐이다.
 *
 * 단계별로 [fraction] 은 이렇다: [Phase.STARTING] 은 항상 0(아직 읽기 전이고, 크기는 IO 쪽에서 알아내므로 이때 모를 수 있다) /
 * [Phase.READING] 은 비율 또는 `null`(크기 모름) / [Phase.FINISHED] 는 항상 1 — **실패·취소로 끝나도 1 이다.** 끝났다는 뜻일 뿐 잘 끝났다는 뜻이 아니다.
 * 화면(T8)은 잘 끝났는지를 비율이 아니라 [ImportOutcome] 의 종류로 판단한다.
 */
data class ImportProgress(
    val phase: Phase,
    val bytesRead: Long,
    val totalBytes: Long?,
    val segmentsRead: Long,
) {
    enum class Phase { STARTING, READING, FINISHED }

    /** 0.0~1.0. 읽는 중에 크기를 모르면 `null`. STARTING 은 0, FINISHED 는 1(실패·취소여도). 위 설명을 본다. */
    val fraction: Float?
        get() = when {
            phase == Phase.FINISHED -> 1f
            phase == Phase.STARTING -> 0f
            totalBytes == null || totalBytes <= 0 -> null
            else -> (bytesRead.toDouble() / totalBytes).coerceIn(0.0, 1.0).toFloat()
        }
}

/** 파일 하나의 합치기 결과 건수(decisions.md 6절). [KindCounts] 의 읽기 전용 복사본이다. */
data class MergeCounts(val new: Long, val updated: Long, val unchanged: Long, val inFileDup: Long, val keyConflict: Long) {
    val total: Long get() = new + updated + unchanged + inFileDup + keyConflict

    companion object {
        fun of(c: KindCounts) = MergeCounts(c.new, c.updated, c.unchanged, c.inFileDup, c.keyConflict)
    }
}

/** 기록의 기간(첫·끝 순간, UTC 밀리초). `toString` 이 값을 싣지 않는다. */
data class UtcRange(val startUtcMs: Long, val endUtcMs: Long) {
    override fun toString() = "UtcRange(<redacted>)"
}

/** 잘 끝난 가져오기의 결과. 결과 화면(T8)이 이것을 보인다. 좌표·장소 ID 는 없다. */
data class ImportResult(
    val importId: String,
    val summary: ExportSummary,
    val visits: MergeCounts,
    val activities: MergeCounts,
    val pathPoints: MergeCounts,
    val sha256: String,
    val sizeBytes: Long,
    /** 같은 내용(SHA-256)의 파일이 이미 DONE 으로 가져와져 있었다. 합치기는 그대로 탔다 — 건수 불변은 합치기가 보장한다(decisions.md 8절). */
    val alreadyImported: Boolean,
    /** 이 가져오기 직전의 마지막 DONE 가져오기가 본 기간. 없으면 `null`. 이번 기간이 이보다 줄었는지는 화면이 견준다(T8). */
    val previousRange: UtcRange?,
    /** 이번 파일의 기간. 내보낸 구간이 없으면 `null`. */
    val range: UtcRange?,
    val originalCopyName: String?,
    val elapsedMs: Long,
)

/** 실패한 이유의 종류. 값 없는 분류만 있다. */
enum class FailureKind {
    /** 입력이 비어 있다. */
    EMPTY,

    /** JSON 문법이 틀렸다(깨진 파일). */
    SYNTAX,

    /** 중간에 잘린 파일. */
    TRUNCATED,

    /** 구조를 읽을 수 없다. */
    STRUCTURE,

    /** 파일을 읽다 실패했다(파일을 열 수 없음·사본을 쓸 수 없음 등). */
    IO,

    /** 그 밖의 오류(DB 오류·메모리 부족 등). */
    OTHER,

    /** 저장공간이 찼다: 합치는 도중의 `SQLITE_FULL`, 원본 사본을 쓰다 만난 `ENOSPC`. */
    NO_SPACE,

    /** 읽은 바이트가 [ImportLimits.MAX_BYTES] 를 넘었다(제공자가 알린 크기와 상관없이 실제로 읽은 양으로 막는다). */
    TOO_LARGE,
    ;

    companion object {
        fun of(kind: ExportErrorKind): FailureKind = when (kind) {
            ExportErrorKind.EMPTY -> EMPTY
            ExportErrorKind.SYNTAX -> SYNTAX
            ExportErrorKind.TRUNCATED -> TRUNCATED
            ExportErrorKind.STRUCTURE -> STRUCTURE
            ExportErrorKind.IO -> IO
        }
    }
}

/**
 * 백업 파일 되살리기의 `import_record.formatKind`(docs/tech/0.2-plan.md 「되살리기 규칙」). 타임라인 형식([ExportFormat])이 아니다.
 * 저장되는 값이라 바꾸지 않는다.
 */
const val BACKUP_FORMAT_KIND = "HANDPRINT_BACKUP"

/**
 * 가져오기 크기 상한(0.1-plan.md T8, T7 검증 nit 3). 한 파일은 **2GiB** 까지만 받는다.
 *
 * 근거: ① 합성 150MB 파일이 DB 71MB·gzip 사본 18MB·가져오기 중 WAL 최고 71MB 였다(T6 측정). 상한 2GiB 면 최악에 DB 약 1GB + WAL 약 1GB + 사본이 한꺼번에 필요해
 * 폰 저장공간을 끝까지 쓸 수 있는 크기의 위쪽 끝이다. ② 실제 내보내기는 이보다 훨씬 작다(100MB 안팎이 오래 쓴 계정의 규모로 알려져 있고, 여러 해 분량이어도 그 몇 배를 넘기 어렵다).
 * 그러니 2GiB 는 정상 파일을 막지 않으면서, 외부 앱이 끝없는 JSON 을 흘려 한 트랜잭션·gzip 사본을 무한히 키우는 길은 막는다.
 * 크기를 알면 열기 전에 안내하고, 모르거나 거짓이면 읽은 바이트가 넘는 순간 멈춘다([TeeInputStream]).
 */
object ImportLimits {
    const val MAX_BYTES: Long = 2L * 1024 * 1024 * 1024
}

/**
 * 가져오기 하나의 끝. 어느 쪽이든 **기록 테이블(place·visit·activity·path_point)은 손대지 않았거나 통째로 들어갔다** — 반쯤 들어간 상태가 없다.
 * [Done] 이 아니면 `import_record` 한 줄(FAILED/CANCELLED)만 따로 남는다(decisions.md 6절).
 */
sealed interface ImportOutcome {
    val importId: String

    data class Done(val result: ImportResult) : ImportOutcome {
        override val importId: String get() = result.importId
    }

    /** 지원하지 않는 형식(옛 Takeout·아이폰) 또는 타임라인 파일이 아님. 안내만 한다. FAILED 로 기록한다(formatKind 가 남는다). */
    data class UnsupportedFormat(override val importId: String, val format: ExportFormat) : ImportOutcome

    /** [jsonPath]·[bytePosition] 은 값 없는 위치다(파서가 가린 경로). 파서 밖의 오류면 `null`. */
    data class Failed(override val importId: String, val kind: FailureKind, val jsonPath: String?, val bytePosition: Long?) : ImportOutcome

    data class Cancelled(override val importId: String) : ImportOutcome
}
