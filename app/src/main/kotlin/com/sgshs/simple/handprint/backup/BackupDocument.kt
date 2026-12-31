package com.sgshs.simple.handprint.backup

import android.content.ContentResolver
import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** 백업 파일을 쓸 곳(사용자가 시스템 저장 화면에서 고른 문서). 운영 구현은 [ResolverBackupDocument] 하나다. */
internal interface BackupDocument {
    /** 문서 제공자. 이 앱의 받은 파일함인지, 이 폰의 저장소인지 가르는 데 쓴다. */
    val authority: String?

    /** 지금 들어 있는 것. **쓰기 전에** 본다(실패했을 때 지워도 되는 문서인지 정한다). 예외를 던지지 않는다. */
    fun contentState(): ContentState

    /**
     * 내용을 비우고 [block] 이 쓰게 한 뒤 닫는다. 어느 단계든 실패하면 예외가 나온다.
     * 보통 파일로 썼으면 디스크에 밀어 넣고 `true` 다. 통로(pipe)·소켓이면 `false` 다: **닫은 뒤에도 받는 쪽이 아직 처리 중일 수 있다.**
     */
    fun write(block: (OutputStream) -> Unit): Boolean

    /** 다시 읽기. 열 수 없으면 예외. 주는 쪽이 도중에 실패했다고 알리면 끝(EOF) 대신 예외가 나온다. */
    fun openRead(): InputStream

    /** 지웠으면 `true`. 지원하지 않거나 실패하면 `false`. 예외를 던지지 않는다. */
    fun delete(): Boolean

    enum class ContentState {
        /** 비어 있다(저장 화면이 방금 만든 문서). 크기가 0 이라고 알렸고 읽어도 바로 끝일 때만이다. */
        EMPTY,

        /** 이미 내용이 있다. **지우지 않는다.** */
        HAS_CONTENT,

        /** 알 수 없다. 지우지 않는다. */
        UNKNOWN,
    }
}

internal class ResolverBackupDocument(private val resolver: ContentResolver, private val uri: Uri) : BackupDocument {
    override val authority: String? get() = uri.authority?.substringAfterLast('@')

    override fun contentState(): BackupDocument.ContentState {
        val size = try {
            // `Bundle` 을 받는 query 를 부른다(다섯 인자 query 도 안에서 이것이 된다). Robolectric 의 다섯 인자 query 는 문서 제공자가 거절하는 옛 길로 간다.
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null as Bundle?, null)?.use { c ->
                val column = c.getColumnIndex(OpenableColumns.SIZE)
                if (column >= 0 && c.moveToFirst() && !c.isNull(column)) c.getLong(column) else null
            }
        } catch (_: Exception) {
            null
        }
        if (size != null && size > 0) return BackupDocument.ContentState.HAS_CONTENT
        // 알린 크기가 0 이하거나 없으면 한 바이트를 읽어 본다. 지워도 되는 것은 크기와 읽기가 둘 다 「비었다」고 할 때뿐이다.
        val first = try {
            openRead().use { it.read() }
        } catch (_: Exception) {
            null
        }
        return when {
            first != null && first >= 0 -> BackupDocument.ContentState.HAS_CONTENT
            first == -1 && size == 0L -> BackupDocument.ContentState.EMPTY
            else -> BackupDocument.ContentState.UNKNOWN
        }
    }

    override fun write(block: (OutputStream) -> Unit): Boolean =
        openForWrite().use { descriptor ->
            descriptor.createOutputStream().use { out ->
                block(out)
                out.flush()
                val target = descriptor.parcelFileDescriptor
                // 닫기 전에 본다(닫고 나면 알 수 없다). 보통 파일은 크기가 0 이상이고, 통로는 -1 이며 sync 할 수 없다. 여기서 나는 오류는 쓰기 실패다.
                val plainFile = target.statSize >= 0
                if (plainFile) out.fd.sync() else target.throwIfPeerFailed()
                plainFile
            }
        }

    /** `wt`(비우고 쓰기)를 먼저 쓰고, 제공자가 거절하면 `w`. `w` 가 비우지 않아 남는 찌꺼기는 다시 읽기에서 걸린다. */
    private fun openForWrite(): AssetFileDescriptor {
        try {
            resolver.openAssetFileDescriptor(uri, "wt")?.let { return it }
        } catch (_: Exception) {
        }
        return resolver.openAssetFileDescriptor(uri, "w") ?: throw IOException("cannot open")
    }

    // `openInputStream` 이 안에서 하는 일과 같다. 쓰기와 같은 길로 여는 까닭은 하나 더 있다: Robolectric 의 `openInputStream` 은 제공자에 닿지 않는 가짜를 준다.
    override fun openRead(): InputStream {
        val descriptor = resolver.openAssetFileDescriptor(uri, "r") ?: throw IOException("cannot open")
        val source = descriptor.parcelFileDescriptor
        // 통로로 주는 제공자가 도중에 실패해도 끝(EOF)처럼 보인다. 오류로 바꿔야 「내용이 다르다」나 「비어 있다」로 잘못 읽지 않는다.
        // API 36 의 `createInputStream` 은 끝에서 같은 검사를 스스로 한다. 공개 문서에 없는 동작이라 여기서도 부른다.
        return object : FilterInputStream(descriptor.createInputStream()) {
            override fun read(): Int = super.read().also { if (it < 0) source.throwIfPeerFailed() }

            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it < 0) source.throwIfPeerFailed() }
        }
    }

    override fun delete(): Boolean = try {
        DocumentsContract.deleteDocument(resolver, uri)
    } catch (_: Exception) {
        false
    }
}

/**
 * 통로 반대쪽(문서 제공자)이 오류로 끝냈거나 죽었다고 **이미** 알려 왔으면 예외. 알릴 길이 없는 통로면 아무 일도 없다
 * (`ParcelFileDescriptor.checkError` 의 설명). 아직 알려 오지 않은 것은 기다리지 않는다.
 * 상대가 `detachFd()` 한 것도 예외로 오지만 고장이 아니라 「더는 알릴 수 없다」는 뜻이라 넘긴다.
 */
private fun ParcelFileDescriptor.throwIfPeerFailed() {
    if (!canDetectErrors()) return
    try {
        checkError()
    } catch (_: ParcelFileDescriptor.FileDescriptorDetachedException) {
    }
}
