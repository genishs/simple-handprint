package com.sgshs.simple.handprint.inbox

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import com.sgshs.simple.handprint.HandprintApp
import com.sgshs.simple.handprint.R
import java.io.File
import java.io.FileNotFoundException

/**
 * 시스템 저장 화면(`ACTION_CREATE_DOCUMENT`)의 저장 위치 목록에 「이 앱」을 올린다.
 * 구글 타임라인 내보내기에서 저장 위치로 이 앱을 고르면 파일이 곧바로 앱 전용 폴더([Inbox])에 쓰이고, 앱을 열면 가져오기 확인 화면이 뜬다.
 *
 * **밖에 보이는 것은 「받은 파일」 폴더 하나뿐이고 그 안은 언제나 비어 보인다.** 이미 가져온 기록·원본 사본·DB 는 이 제공자에 닿지 않는다.
 * - 이 제공자를 부를 수 있는 것은 시스템 문서 화면과 그것이 권한을 넘겨준 쓰는 앱뿐이다(`MANAGE_DOCUMENTS`, 서명 권한 — manifest).
 * - 문서 ID 는 폴더([DIR_ID]) 아니면 [Inbox] 가 만든 무작위 32자 16진 ID 뿐이다. 그 밖의 값(`..`·경로·다른 ID)은 [FileNotFoundException].
 * - **읽기는 열어 주지 않는다**: `r` 만 요청하면 거절한다. 쓰기 통로로는 방금 만든 `.part` 하나만 열린다. 다 쓰고 닫힌 파일은 다시 열 수 없다 —
 *   확인과 열기가 [Inbox.openStaged] 의 한 번의 잠금 안이고 열 때 새 파일을 만들지 않아서, 닫히는 순간에 끼어도 빈 `.part` 가 생겨 `.ready` 를 덮어쓰지 못한다.
 * - 크기 상한은 [Inbox] 가 지킨다(쓰는 중 주기 점검 + 닫을 때 최종 확인). 상한을 넘으면 파일을 지운다.
 * - 다 쓰고 닫혀도 **가져오기를 시작하지 않는다.** 앱이 열릴 때 확인 화면에 올라가고 사용자가 「가져오기」를 눌러야 시작한다.
 * - 로그를 남기지 않는다. 예외 메시지에도 이름·크기가 없다.
 * - **폴더 만들기는 거절한다**(`MIME_TYPE_DIR` → [FileNotFoundException]). 저장 화면의 「새 폴더」 단추는 가릴 수 없다: 같은 신호([Document.FLAG_DIR_SUPPORTS_CREATE])가
 *   「이 폴더에 저장할 수 있다」도 뜻해서 빼면 저장 단추도 꺼진다(에뮬레이터 확인, decisions.md 14절). 그래서 단추는 두고 요청을 정중히 거절한다 — 시스템이 한 줄 안내만 보인다.
 * - `rw`·`rwt` 모드도 받는다(쓰는 앱 중에 그렇게 여는 것이 있다). 그 통로로 읽어도 되돌아오는 것은 **그 앱이 방금 쓴 내용**뿐이다 —
 *   처음부터 비어 있는 `.part` 하나에만 열리고, 다 쓰고 닫힌 뒤에는 열리지 않는다.
 */
class HandprintDocumentsProvider : DocumentsProvider() {
    private val inbox: Inbox get() = (context!!.applicationContext as HandprintApp).inbox

    override fun onCreate(): Boolean = true

    /**
     * 쓰기 통로를 실제로 여는 호출. 운영 코드는 바꾸지 않는다. 시험이 감싸서 **넘어간 방식 비트**를 본다
     * (JVM 의 가짜 `ParcelFileDescriptor` 는 `MODE_CREATE` 가 없어도 파일을 만들어, 결과만 봐서는 비트를 알 수 없다).
     */
    internal var openFile: (File, Int, Handler, ParcelFileDescriptor.OnCloseListener) -> ParcelFileDescriptor =
        { file, mode, handler, listener -> ParcelFileDescriptor.open(file, mode, handler, listener) }

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val c = MatrixCursor(projection ?: DEFAULT_ROOT_PROJECTION)
        val ctx = context!!
        c.newRow().apply {
            add(Root.COLUMN_ROOT_ID, ROOT_ID)
            // 만들기만 지원한다(보기·검색·최근 목록은 아니다). 내 폰 안 저장소라 [FLAG_LOCAL_ONLY].
            add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE or Root.FLAG_LOCAL_ONLY)
            add(Root.COLUMN_TITLE, ctx.getString(R.string.app_name))
            add(Root.COLUMN_SUMMARY, ctx.getString(R.string.docs_root_summary))
            add(Root.COLUMN_DOCUMENT_ID, DIR_ID)
            add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
            add(Root.COLUMN_AVAILABLE_BYTES, ctx.noBackupFilesDir.usableSpace)
        }
        return c
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val c = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        if (documentId == DIR_ID) {
            c.newRow().apply {
                add(Document.COLUMN_DOCUMENT_ID, DIR_ID)
                add(Document.COLUMN_DISPLAY_NAME, context!!.getString(R.string.docs_dir_name))
                add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR)
                add(Document.COLUMN_FLAGS, Document.FLAG_DIR_SUPPORTS_CREATE)
                add(Document.COLUMN_SIZE, null)
                add(Document.COLUMN_LAST_MODIFIED, null)
            }
            return c
        }
        val file = inbox.fileOf(documentId) ?: throw FileNotFoundException("없는 문서입니다")
        val writable = inbox.stagedFile(documentId) != null
        c.newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, documentId)
            add(Document.COLUMN_DISPLAY_NAME, inbox.nameOf(documentId) ?: DEFAULT_NAME)
            add(Document.COLUMN_MIME_TYPE, MIME_JSON)
            add(Document.COLUMN_FLAGS, if (writable) Document.FLAG_SUPPORTS_WRITE or Document.FLAG_SUPPORTS_DELETE else Document.FLAG_SUPPORTS_DELETE)
            add(Document.COLUMN_SIZE, file.length())
            add(Document.COLUMN_LAST_MODIFIED, file.lastModified())
        }
        return c
    }

    /** 폴더의 목록은 **언제나 비어 있다**(쓰는 중인 것도 받아 둔 것도 보이지 않는다). */
    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor {
        if (parentDocumentId != DIR_ID) throw FileNotFoundException("없는 폴더입니다")
        return MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean =
        parentDocumentId == DIR_ID && inbox.exists(documentId)

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        if (parentDocumentId != DIR_ID) throw FileNotFoundException("여기에는 만들 수 없습니다")
        if (mimeType == Document.MIME_TYPE_DIR) throw FileNotFoundException("폴더는 만들 수 없습니다")
        return inbox.createStaged(displayName)
    }

    override fun deleteDocument(documentId: String) {
        // 폴더는 지울 수 없다. 파일은 [Inbox] 가 만든 것(쓰는 중이든 마쳤든)만 지운다.
        if (!inbox.exists(documentId)) throw FileNotFoundException("없는 문서입니다")
        inbox.release(documentId)
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        val flags = try {
            ParcelFileDescriptor.parseMode(mode)
        } catch (_: IllegalArgumentException) {
            throw SecurityException("지원하지 않는 방식입니다")
        }
        // 쓰기 비트가 없으면(읽기만) 거절한다 — 이 제공자는 무엇도 읽어 주지 않는다.
        if ((flags and ParcelFileDescriptor.MODE_WRITE_ONLY) == 0) { // MODE_READ_WRITE 도 이 비트를 가진다.
            throw SecurityException("읽을 수 없습니다")
        }
        val box = inbox
        // 확인·통로 세기·열기를 [Inbox] 의 잠금 안에서 한꺼번에 하고, 파일을 **새로 만들지 않는다**(MODE_CREATE 를 뺀다).
        // 다른 통로가 닫히며 `.ready` 로 바뀌는 순간에 끼어도 빈 `.part` 가 새로 생겨 `.ready` 를 덮어쓰지 못한다.
        val open = withoutCreate(flags)
        val pfd = box.openStaged(documentId) { file ->
            openFile(file, open, closeHandler) { error -> onClosed(box, documentId, error == null) }
        }
        scheduleCapCheck(box, documentId)
        return pfd
    }

    private fun onClosed(box: Inbox, id: String, ok: Boolean) {
        box.writeClosed(id, ok)
    }

    /** 쓰는 동안 몇 초마다 크기 상한을 본다. 통로가 모두 닫히면 멈춘다. */
    private fun scheduleCapCheck(box: Inbox, id: String) {
        val tick = object : Runnable {
            override fun run() {
                if (box.stagedFile(id) == null) return // 닫혔거나 지워졌다.
                box.enforceCap(id)
                closeHandler.postDelayed(this, CAP_CHECK_MS)
            }
        }
        closeHandler.postDelayed(tick, CAP_CHECK_MS)
    }

    companion object {
        const val ROOT_ID = "inbox-root"
        const val DIR_ID = "inbox"
        const val MIME_JSON = "application/json"
        private const val DEFAULT_NAME = "Timeline.json"
        private const val CAP_CHECK_MS = 2_000L

        /** 열기 방식에서 「없으면 만든다」(`MODE_CREATE`)만 뺀다. 쓰기·덧붙이기·비우기 비트는 그대로. */
        internal fun withoutCreate(flags: Int): Int = flags and ParcelFileDescriptor.MODE_CREATE.inv()

        private val DEFAULT_ROOT_PROJECTION = arrayOf(
            Root.COLUMN_ROOT_ID, Root.COLUMN_FLAGS, Root.COLUMN_ICON, Root.COLUMN_TITLE,
            Root.COLUMN_SUMMARY, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_AVAILABLE_BYTES,
        )
        private val DEFAULT_DOCUMENT_PROJECTION = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS, Document.COLUMN_SIZE,
        )

        /** 쓰는 쪽이 통로를 닫는 것을 받는 전용 스레드(메인 스레드에서 디스크를 만지지 않는다). 프로세스와 같이 산다. */
        private val closeHandler: Handler by lazy {
            val t = HandlerThread("inbox-close").apply { start() }
            Handler(t.looper)
        }
    }
}
