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
