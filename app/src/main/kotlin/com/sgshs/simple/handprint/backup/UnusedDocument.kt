package com.sgshs.simple.handprint.backup

import android.content.ContentResolver
import android.net.Uri

/**
 * 저장 화면이 만들어 준 문서를 **쓰지 않게 됐을 때**(그 사이에 다른 일이 시작됐다) 치운다. 규칙은 [BackupRunner] 의 실패 뒷정리와 같다:
 * 빈 문서임이 확인된 것만 지우고, 내용이 있거나 알 수 없는 문서는 그대로 둔다. 이 앱의 받은 파일함은 읽을 수 없으므로 내용이 있다고 알린 것만 남긴다.
 * IO 스레드에서 부른다.
 */
internal fun discardUnusedDocument(resolver: ContentResolver, uri: Uri, ownAuthority: String) {
    val document = ResolverBackupDocument(resolver, uri)
    val state = document.contentState()
    val unused = state == BackupDocument.ContentState.EMPTY ||
        (document.authority == ownAuthority && state != BackupDocument.ContentState.HAS_CONTENT)
    if (unused) document.delete()
}
