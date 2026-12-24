package com.sgshs.simple.handprint.importer

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/**
 * 가져올 파일 하나. 파이프라인([ImportRunner])은 이것만 안다 — URI 인지 파일인지 모른다.
 * [open] 은 가져오기 하나에 한 번만 부른다(공유·「다른 앱으로 열기」로 받은 URI 는 그 자리에서 한 번만 읽는다, decisions.md 8절).
 *
 * **이름·URI 를 로그에 찍지 않는다.** 파일 이름은 사용자 데이터다(`import_record.sourceName` 에는 들어가지만 로그에는 안 간다).
 */
interface ImportSource {
    /** 사용자에게 보일 이름. 알 수 없으면 `null`. */
    val displayName: String?

    /** 바이트 크기. 모르면 `null`(진행률이 비율 대신 건수 표시로 바뀐다). */
    val sizeBytes: Long?

    fun open(): InputStream

    /**
     * 사용자가 직접 고르거나 다른 앱이 보낸 것이 아니라, **이 앱을 저장 위치로 골라 저장된** 파일인가(받은 파일함, [com.sgshs.simple.handprint.inbox.Inbox]).
     * 확인 화면의 안내 문구만 달라진다. 확인 단계 자체는 똑같이 거친다.
     */
    val savedInApp: Boolean get() = false

    /**
     * 이 소스를 쓸 일이 **끝났을 때 한 번** 불린다(가져오기가 끝났거나, 확인 화면에서 버려졌거나, 다른 파일로 대체됐을 때 — 성공·실패·취소 모두).
     * 앱이 맡아 둔 파일이면 여기서 지운다. 기본은 아무것도 안 한다. IO 스레드에서 불린다.
     */
    fun release() {}

    /** 확인을 기다리다 **다른 파일로 대체돼** 놓아 줄 때 불린다(지우지 않는다 — [release] 와 다르다). 메모리 안 일만 하고 디스크를 만지지 않는다. 기본은 아무것도 안 한다. */
    fun abandon() {}
}

/**
 * `content://` URI(파일 고르기·공유·다른 앱으로 열기). 이름·크기는 `OpenableColumns` 에서 읽고, 못 읽으면 `null` 이다.
 *
 * **제공자(다른 앱)가 주는 값을 믿지 않는다.** 이름은 [sanitizeDisplayName] 으로 제어 문자를 빼고 길이를 자른다(DB 에 들어가고 화면에 보일 수 있다).
 * 크기는 진행률 표시에만 쓴다 — 실제로 읽는 양은 스트림이 정하므로 거짓 크기가 있어도 진행률이 1 을 넘지 않을 뿐 아무 해가 없다.
 * **이름·크기를 묻는 `ContentResolver.query` 는 디스크·IPC 를 쓴다: 메인 스레드에서 [displayName]·[sizeBytes] 를 읽지 않는다**
 * (파이프라인이 IO 스레드에서 읽는다, [ImportRunner.start]).
 */
class UriImportSource(private val resolver: ContentResolver, private val uri: Uri) : ImportSource {
    private val meta: Pair<String?, Long?> by lazy { queryMeta() }

    override val displayName: String? get() = meta.first
    override val sizeBytes: Long? get() = meta.second

    override fun open(): InputStream = resolver.openInputStream(uri) ?: throw FileNotFoundException("열 수 없는 파일")

    private fun queryMeta(): Pair<String?, Long?> = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null to null
            val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
            val name = if (nameIdx >= 0 && !c.isNull(nameIdx)) sanitizeDisplayName(c.getString(nameIdx)) else null
            // 크기를 모르는 제공자는 SIZE 를 비우거나 0·-1 로 준다 → 「모름」.
            val size = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) c.getLong(sizeIdx).takeIf { it > 0 } else null
            name to size
        } ?: (null to null)
    } catch (_: Exception) {
        // 이름·크기는 보조 정보다. 못 읽어도 가져오기는 간다. (예외 메시지에 URI 가 섞일 수 있어 버린다)
        null to null
    }
}

/**
 * 제공자가 준 파일 이름을 안전하게 다듬는다(화면에 보이고 `import_record` 에 들어간다).
 * - 제어 문자(줄바꿈 포함)와 줄·문단 구분자(U+2028·2029)를 뺀다.
 * - **방향 제어 문자**(U+202A~202E, U+2066~2069, U+200E·200F, U+061C)를 뺀다: 보이는 글자 순서를 뒤집어 `report.json` 이 `nosj.troper` 처럼 거꾸로·다른 확장자처럼 보이게 속이는 데 쓰인다(T7 검증 nit 4).
 * - [MAX_NAME_CHARS] **글자(코드 포인트)** 로 자른다. UTF-16 단위로 자르면 서로게이트 쌍(이모지 등)의 한가운데를 잘라 깨진 글자가 남는다.
 * 비면 `null`.
 */
internal fun sanitizeDisplayName(raw: String?): String? {
    if (raw == null) return null
    val sb = StringBuilder()
    var kept = 0
    var i = 0
    while (i < raw.length && kept < MAX_NAME_CHARS) {
        val cp = raw.codePointAt(i)
        i += Character.charCount(cp)
        if (Character.isISOControl(cp) || cp in BIDI_AND_SEPARATORS) continue
        sb.appendCodePoint(cp)
        kept++
    }
    return sb.toString().trim().ifEmpty { null }
}

private val BIDI_AND_SEPARATORS: Set<Int> = buildSet {
    addAll(0x202A..0x202E)
    addAll(0x2066..0x2069)
    addAll(listOf(0x200E, 0x200F, 0x061C, 0x2028, 0x2029))
}

internal const val MAX_NAME_CHARS = 200

/** 일반 파일. 시험과 성능 측정이 쓴다. [reportSize] 가 `false` 면 크기를 모르는 제공자를 흉내 낸다. */
class FileImportSource(private val file: File, private val reportSize: Boolean = true) : ImportSource {
    override val displayName: String get() = file.name
    override val sizeBytes: Long? get() = if (reportSize) file.length().takeIf { it > 0 } else null

    override fun open(): InputStream = try {
        file.inputStream()
    } catch (e: FileNotFoundException) {
        throw IOException("열 수 없는 파일")
    }
}
