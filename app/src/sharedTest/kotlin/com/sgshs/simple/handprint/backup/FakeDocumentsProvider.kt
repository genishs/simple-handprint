package com.sgshs.simple.handprint.backup

import android.content.ContentResolver
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import androidx.annotation.RequiresApi
import java.io.File
import java.io.FileNotFoundException
import java.io.RandomAccessFile
import java.util.UUID

/**
 * 오류를 흉내 내는 문서 제공자(백업 만들기·되살리기·입구 시험용). 문서는 [dir] 안의 진짜 파일이라 `ParcelFileDescriptor` 를 그대로 거친다.
 * manifest 에 올리지 않고 [create] 가 `ContentResolver.wrap` 으로 감싼 resolver 를 돌려준다(API 29 이상, Robolectric 과 에뮬레이터 둘 다 된다).
 * **Robolectric 에서는 `ContentResolver.openInputStream` 이 제공자에 닿지 않는 가짜를 준다** — 읽는 코드는 `openAssetFileDescriptor(uri, "r")` 를 써야
 * 이 제공자에 닿는다(안드로이드에서는 둘이 같다).
 *
 * 켜는 고장은 아래 필드다. 기본은 모두 꺼져 있어 정상 제공자처럼 움직인다. `w` 는 진짜 안드로이드처럼 **비우지 않고** 덮어쓴다.
 */
class FakeDocumentsProvider : DocumentsProvider() {
    private lateinit var dir: File

    /** 쓰기 통로가 읽기 전용이다: 열리지만 쓰는 순간 오류가 난다. */
    var writeFails = false

    /** `wt` 로 여는 것을 거절한다. */
    var refuseWt = false

    /** 어떤 방식의 쓰기 열기도 거절한다. */
    var refuseWrite = false

    /** 조용히 잘린 쓰기: 쓴 뒤 처음 읽으려 할 때 뒤 절반이 없다. */
    var truncateWrites = false

    /** 쓴 뒤 처음 읽으려 할 때 가운데 한 바이트가 바뀌어 있다(길이는 같다). */
    var corruptWrites = false

    /** 한 번이라도 쓴 문서는 다시 읽기로 열 수 없다. */
    var refuseReopen = false

    /** 언제나 읽기를 거절한다. */
    var refuseRead = false

    /** 크기를 알린다. */
    var reportSize = true

    /** 지우기를 거절한다. */
    var refuseDelete = false

    /** 받은 열기 방식(순서대로). */
    val openModes = ArrayList<String>()

    private val written = HashSet<String>()

    private fun file(id: String) = File(dir, id)

    /** 문서 하나를 만든다. [existing] 을 주면 처음부터 내용이 있는 문서다. */
    fun createFile(existing: ByteArray? = null): Uri {
        val id = UUID.randomUUID().toString()
        file(id).writeBytes(existing ?: ByteArray(0))
        return DocumentsContract.buildDocumentUri(AUTHORITY, id)
    }

    /** 문서의 내용. 지워졌으면 `null`. */
    fun bytes(uri: Uri): ByteArray? = file(DocumentsContract.getDocumentId(uri)).takeIf { it.isFile }?.readBytes()

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(projection ?: arrayOf())

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor =
        MatrixCursor(projection ?: COLUMNS)

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val f = file(documentId)
        if (!f.isFile) throw FileNotFoundException("missing")
        val c = MatrixCursor(projection ?: COLUMNS)
        c.newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, documentId)
            add(Document.COLUMN_DISPLAY_NAME, "synthetic")
            add(Document.COLUMN_MIME_TYPE, "application/octet-stream")
            add(Document.COLUMN_FLAGS, Document.FLAG_SUPPORTS_WRITE or Document.FLAG_SUPPORTS_DELETE)
            add(Document.COLUMN_SIZE, if (reportSize) f.length() else null)
        }
        return c
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        openModes.add(mode)
        val f = file(documentId)
        if (!f.isFile) throw FileNotFoundException("missing")
        if (!mode.startsWith("w")) {
            if (refuseRead || (refuseReopen && documentId in written)) throw FileNotFoundException("refused")
            if (documentId in written) damage(f)
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        if (refuseWrite || (refuseWt && mode == "wt")) throw UnsupportedOperationException("refused")
        if (writeFails) return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        written.add(documentId)
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(mode))
    }

    private fun damage(f: File) {
        if (truncateWrites) RandomAccessFile(f, "rw").use { it.setLength(it.length() / 2) }
        if (corruptWrites) {
            RandomAccessFile(f, "rw").use {
                val at = it.length() / 2
                it.seek(at)
                val b = it.read()
                it.seek(at)
                it.write(b xor 0x5a)
            }
        }
        truncateWrites = false
        corruptWrites = false
    }

    override fun deleteDocument(documentId: String) {
        if (refuseDelete) throw UnsupportedOperationException("refused")
        if (!file(documentId).delete()) throw FileNotFoundException("missing")
    }

    companion object {
        const val AUTHORITY = "com.sgshs.simple.handprint.test.fakedocs"
        private val COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_FLAGS, Document.COLUMN_SIZE,
        )

        /** 제공자 하나와, 그 제공자에만 닿는 resolver. */
        @RequiresApi(29)
        fun create(context: Context, dir: File): Pair<FakeDocumentsProvider, ContentResolver> {
            val provider = FakeDocumentsProvider()
            provider.dir = dir.also { it.mkdirs() }
            // DocumentsProvider.attachInfo 는 manifest 와 같은 설정이 아니면 거절한다.
            provider.attachInfo(
                context,
                ProviderInfo().apply {
                    authority = AUTHORITY
                    exported = true
                    grantUriPermissions = true
                    readPermission = "android.permission.MANAGE_DOCUMENTS"
                    writePermission = "android.permission.MANAGE_DOCUMENTS"
                },
            )
            return provider to ContentResolver.wrap(provider)
        }
    }
}
