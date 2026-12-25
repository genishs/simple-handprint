package com.sgshs.simple.handprint.core.backup

/**
 * 백업 파일 형식의 고정 값(docs/tech/0.2-plan.md 「파일 형식」).
 * **한 번 나간 파일이 있으므로 [FORMAT_ID] 는 바꾸지 않는다.** 화면의 앱 이름이나 applicationId 에서 만들지 않는다.
 *
 * 파일은 ZIP 하나에 [RECORDS_ENTRY](기록 전체, UTF-8 JSON, Deflate)와 [MANIFEST_ENTRY](형식 번호·건수·SHA-256, [MAX_MANIFEST_BYTES] 이하)다.
 * 해시는 사고로 깨진 것을 알아보는 장치이지 누가 고쳤는지 막는 장치가 아니다.
 */
object BackupFormat {
    const val FORMAT_ID = "com.sgshs.simple.handprint.backup"

    /** 이 코드가 쓰는 형식 번호. DB 스키마 버전과 따로 센다. 이보다 큰 번호의 파일은 전체를 거절한다([BackupErrorKind.TOO_NEW]). */
    const val SCHEMA_VERSION = 1

    /** 점을 포함한다. 파일 이름은 믿지 않는다(내용으로 알아본다). */
    const val FILE_EXTENSION = ".handprint"

    const val MIME_TYPE = "application/octet-stream"

    const val RECORDS_ENTRY = "records.json"
    const val MANIFEST_ENTRY = "manifest.json"

    const val MAX_MANIFEST_BYTES = 64 * 1024

    /** 백업 파일 크기와, 압축을 푼 `records.json` 크기의 상한. 가져오기의 상한(`ImportLimits.MAX_BYTES`)과 같다. */
    const val MAX_BYTES = 2L * 1024 * 1024 * 1024

    /** `visibility` 가 이 값이면 파일에 적지 않는다. 읽을 때 없으면 이 값이다. */
    const val DEFAULT_VISIBILITY = "private"

    /** `locationPrecision` 이 이 값이면 파일에 적지 않는다. 읽을 때 없으면 이 값이다. */
    const val DEFAULT_LOCATION_PRECISION = "exact"
}

/** 백업 파일을 읽거나 쓸 수 없는 이유. 값 없는 분류만 있다. */
enum class BackupErrorKind {
    /** 이 앱의 백업 파일이 아니다(manifest 가 없거나 너무 크거나 `format` 이 다르다). */
    NOT_OURS,

    /** 더 새로운 형식 번호다. 앱을 업데이트해야 한다. */
    TOO_NEW,

    /** 온전하지 않다(잘림·깨짐·해시나 건수 불일치·필수 값 없음 등). 쓰기에서는 파일에 적을 수 없는 값(`NaN`·무한대)이 있다. */
    BROKEN,

    /** 파일이나 압축을 푼 기록이 상한([BackupFormat.MAX_BYTES])을 넘는다. */
    TOO_LARGE,

    /** 파일을 읽거나 쓰다 실패했다(없는 파일, 공간 부족 등). */
    IO,
}

/** **값·파일 이름·경로를 싣지 않는다**(decisions.md 11절). 그래서 라이브러리 예외를 원인으로 잇지 않는다. */
class BackupException(val kind: BackupErrorKind) : Exception(kind.name)

/** 호출한 쪽이 취소해서 멈췄다. */
class BackupCancelledException : RuntimeException("cancelled")

/**
 * 진행률. [recordsDone] 은 다섯 종류를 합친 기록 수이고 줄지 않는다.
 * [recordsTotal] 은 읽을 때는 manifest 의 건수 합이고, **쓸 때는 `null`** 이다(쓰는 쪽은 전체를 모른다 — 호출한 쪽이 DB 에서 센다).
 */
fun interface BackupProgressListener {
    fun onProgress(recordsDone: Long, recordsTotal: Long?)
}
