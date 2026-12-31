package com.sgshs.simple.handprint.backup

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import androidx.annotation.RequiresApi
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.FileNotFoundException
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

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

    /** [reportSize] 일 때 실제 크기 대신 알리는 값(틀린 크기를 알리는 제공자). */
    var reportedSize: Long? = null

    /** 지우기를 거절한다. */
    var refuseDelete = false

    /** 쓴 뒤 처음 이 횟수만큼은 덜 저장된 것(앞 절반)을 읽어 준다. 그다음부터는 온전하다(늦게 저장). */
    var staleReads = 0

    /** 쓴 뒤 처음 이 횟수만큼은 다시 열기를 거절한다. */
    var refuseReopenTimes = 0

    /**
     * 통로(reliable pipe)로 받는다. **진짜 통로가 있는 기기·에뮬레이터에서만** 쓴다(Robolectric 의 통로는 파일이라 다르게 움직인다).
     */
    var pipe: Pipe? = null

    /** [Pipe.LATE] 에서 다 받고 나서 저장하기까지 걸리는 시간. */
    var pipeDelayMs = 700L

    /** 읽을 때 통로로 주고, 절반만 준 뒤 오류로 끝낸다(내려받기 실패). 쓰기 전의 읽기에도 적용된다. */
    var readEndsInError = false

    enum class Pipe {
        /** 다 받고 늦게 저장한다. 결국 같아진다. */
        LATE,

        /** 다 받고 다른 내용(앞 절반)을 저장한다. */
        STORES_HALF,

        /** 다 받고 버린다. 문서는 그대로다. */
        ABANDONS,

        /** 받지 않고 오류로 닫는다: 쓰는 쪽에서 쓰기가 깨진다. */
        REFUSES_BYTES,

        /** 바이트는 다 받아 가지만 오류를 알린다: 쓰기 자체는 성공해 `checkError` 로만 드러난다. */
        REPORTS_ERROR,

        /** 통로를 떼어 내어(`detachFd`) 받는다. 고장이 아니다. */
        DETACHES,
    }

    /** 걸어 두면 쓰기 열기가 풀릴 때까지 돌아오지 않는다(응답 없이 멈춘 제공자 — 취소가 닿지 않는다). */
    @Volatile
    var hang: CountDownLatch? = null

    /** [hang] 에 걸려 서 있는 쓰기 열기가 있었다. 「멈춘 뒤에」 무엇을 하려는 시험이 기다린다. */
    @Volatile
    var hanging = false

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

    /**
     * 문서의 내용. 지워졌으면 `null`. 시험이 앱이 지우는 것을 기다리며 부르므로 「있는지 보고 읽기」로 나누지 않는다
     * (본 것과 읽는 것 사이에 지워지면 읽다 죽는다). 바로 읽고, 없어서 못 연 것만 `null` 이다.
     */
    fun bytes(uri: Uri): ByteArray? {
        val file = file(DocumentsContract.getDocumentId(uri))
        return try {
            file.readBytes()
        } catch (e: FileNotFoundException) {
            if (file.exists()) throw e
            null
        }
    }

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
            add(Document.COLUMN_SIZE, if (reportSize) reportedSize ?: f.length() else null)
        }
        return c
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        openModes.add(mode)
        val f = file(documentId)
        if (!f.isFile) throw FileNotFoundException("missing")
        if (!mode.startsWith("w")) {
            if (refuseRead || (refuseReopen && documentId in written)) throw FileNotFoundException("refused")
            if (documentId in written) {
                if (refuseReopenTimes > 0) {
                    refuseReopenTimes--
                    throw FileNotFoundException("refused")
                }
                damage(f)
                if (staleReads > 0) {
                    staleReads--
                    val stale = File(dir, "$documentId.stale").apply { writeBytes(f.readBytes().let { it.copyOf(it.size / 2) }) }
                    return ParcelFileDescriptor.open(stale, ParcelFileDescriptor.MODE_READ_ONLY)
                }
            }
            if (readEndsInError) return failingSource(f)
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        hang?.let {
            hanging = true
            it.await(20, TimeUnit.SECONDS)
        }
        if (refuseWrite || (refuseWt && mode == "wt")) throw UnsupportedOperationException("refused")
        if (writeFails) return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        written.add(documentId)
        pipe?.let { return sink(f, it) }
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(mode))
    }

    /** 쓰는 쪽에 줄 통로. 받는 쪽은 다른 스레드에서 [kind] 대로 움직인다. */
    private fun sink(f: File, kind: Pipe): ParcelFileDescriptor {
        val (read, write) = ParcelFileDescriptor.createReliablePipe()
        var source = read
        when (kind) {
            Pipe.REFUSES_BYTES -> {
                read.closeWithError("synthetic")
                return write
            }

            Pipe.REPORTS_ERROR -> {
                // 알림 통로가 없는 복사본을 남겨 바이트는 계속 받는다. 알림은 지금 바로 간다.
                source = read.dup()
                read.closeWithError("synthetic")
            }

            Pipe.DETACHES -> source = ParcelFileDescriptor.adoptFd(read.detachFd())

            else -> Unit
        }
        thread(isDaemon = true) {
            try {
                val bytes = ParcelFileDescriptor.AutoCloseInputStream(source).use { it.readBytes() }
                when (kind) {
                    Pipe.LATE -> {
                        Thread.sleep(pipeDelayMs)
                        f.writeBytes(bytes)
                    }

                    Pipe.STORES_HALF -> f.writeBytes(bytes.copyOf(bytes.size / 2))
                    Pipe.DETACHES -> f.writeBytes(bytes)
                    else -> Unit
                }
            } catch (_: IOException) {
                // 시험이 끝나 문서 폴더가 지워진 뒤에야 저장하려 한 경우.
            }
        }
        return write
    }

    private fun failingSource(f: File): ParcelFileDescriptor {
        val (read, write) = ParcelFileDescriptor.createReliablePipe()
        thread(isDaemon = true) {
            val bytes = f.readBytes()
            val out = FileOutputStream(write.fileDescriptor)
            try {
                out.write(bytes, 0, bytes.size / 2)
                write.closeWithError("synthetic")
            } catch (_: IOException) {
                // 읽는 쪽이 먼저 닫았다.
            }
        }
        return read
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
            registerForRobolectricQuery(provider)
            return provider to ContentResolver.wrap(provider)
        }

        /**
         * Robolectric 은 `ContentResolver.query` 를 자기 등록부에서 찾아, `wrap` 만 해서는 null 이 온다(크기를 모르는 제공자처럼 보인다).
         * 같은 제공자를 등록부에도 올린다. 기기에는 그 클래스가 없고 `wrap` 만으로 닿는다.
         */
        private fun registerForRobolectricQuery(provider: FakeDocumentsProvider) {
            if (Build.FINGERPRINT != "robolectric") return
            Class.forName("org.robolectric.shadows.ShadowContentResolver")
                .getMethod("registerProviderInternal", String::class.java, ContentProvider::class.java)
                .invoke(null, AUTHORITY, provider)
        }
    }
}
