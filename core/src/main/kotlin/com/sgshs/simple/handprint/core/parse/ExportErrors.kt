package com.sgshs.simple.handprint.core.parse

enum class ExportErrorKind {
    /** 입력이 비어 있다. */
    EMPTY,

    /** JSON 문법이 틀렸다. 중간에 잘린 파일도 여기로 온다(끝나지 않은 글자열 등). */
    SYNTAX,

    /** 값 없이 입력이 끝났다(닫히지 않은 객체·배열). */
    TRUNCATED,

    /** 문법은 맞지만 구조를 읽을 수 없다(너무 깊게 중첩 등). */
    STRUCTURE,

    /** 입력을 읽다 실패했다(파일을 열 수 없음 등). */
    IO,
}

/**
 * 파일을 읽을 수 없을 때. **값은 싣지 않는다** — 종류·JSON 경로·바이트 위치뿐이다(decisions.md 3절).
 * 라이브러리 예외의 메시지에는 문제가 된 값이 섞일 수 있어서, 메시지를 가져오지도 원인으로 이어 두지도 않는다.
 *
 * 바이트 위치는 입력 스트림에서 가져간 양이라 실제 오류 위치보다 몇 KB 앞설 수 있다.
 * 경로의 글자는 `A-Z a-z 0-9 _ $ . [ ]` 만 남기고 나머지는 `?` 로 바꾼다.
 */
class ExportParseException(
    val kind: ExportErrorKind,
    val jsonPath: String,
    val bytePosition: Long,
) : Exception("$kind at $jsonPath (byte $bytePosition)")

/** 호출한 쪽이 취소해서 읽기를 멈췄다. */
class ExportCancelledException : RuntimeException("cancelled")
