package com.sgshs.simple.handprint.inbox

import com.sgshs.simple.handprint.importer.ImportSource
import java.io.FileNotFoundException
import java.io.InputStream

/**
 * 받은 파일함([Inbox])의 다 쓰인 파일 하나를 가져오기에 넘기는 소스. 끝나면([release]) 파일을 지운다.
 * 이름은 저장할 때 시스템이 알려 준 값을 다듬은 것이라 `toString`·로그에 싣지 않는다(이 클래스는 `toString` 을 두지 않는다).
 */
class InboxImportSource(private val inbox: Inbox, private val entry: Inbox.Entry) : ImportSource {
    override val displayName: String? get() = entry.displayName
    override val sizeBytes: Long? get() = entry.file.length().takeIf { it > 0 }
    override val savedInApp: Boolean get() = true

    override fun open(): InputStream = try {
        entry.file.inputStream()
    } catch (_: FileNotFoundException) {
        throw FileNotFoundException("열 수 없는 파일")
    }

    override fun release() = inbox.release(entry.id)

    override fun abandon() = inbox.unclaim(entry.id)
}
