package com.sgshs.simple.handprint.backup

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri

/**
 * 저장 화면이 준 주소의 권한을 일이 끝날 때까지 잡아 둔다(docs/tech/0.2-plan.md T5). 저장 화면을 받은 Activity 가 끝나면 권한이 회수되어,
 * 앱 범위에서 도는 백업이 실패하고 빈 파일이 남는다.
 */
fun interface UriGrants {
    /** 잡는다. 돌려준 것을 부르면 놓는다. 제공자가 지속 권한을 주지 않으면 아무것도 안 잡고 일은 그대로 진행한다. */
    fun hold(uri: Uri): () -> Unit
}

/**
 * `takePersistableUriPermission` 으로 잡는다. **이 앱이 지속 권한을 쓰는 곳은 백업 만들기뿐이다**: 그래서 [releaseLeftovers] 는
 * 지금 쥐고 있지 않은 것을 모두 놓는다. 지속 권한을 다른 데 쓰게 되면 여기를 함께 고친다.
 */
class PersistedUriGrants(private val resolver: ContentResolver) : UriGrants {
    private val lock = Any()
    private val held = HashSet<Uri>()

    override fun hold(uri: Uri): () -> Unit {
        val taken = synchronized(lock) {
            // 하나만 주는 제공자도 있어 따로 잡는다.
            FLAGS.filter { flag -> runCatching { resolver.takePersistableUriPermission(uri, flag) }.isSuccess }
                .also { if (it.isNotEmpty()) held.add(uri) }
        }
        if (taken.isEmpty()) return {}
        return {
            synchronized(lock) {
                for (flag in taken) runCatching { resolver.releasePersistableUriPermission(uri, flag) }
                held.remove(uri)
            }
        }
    }

    /** 앱이 시작될 때 부른다. 백업 중에 프로세스가 죽어 놓지 못한 권한을 놓는다. 그 사이에 시작한 백업의 것은 건드리지 않는다. */
    fun releaseLeftovers() {
        synchronized(lock) {
            // 돌면서 놓으므로 사본을 돈다. 받은 목록이 살아 있는 목록이면 놓을 때 함께 바뀐다(ConcurrentModificationException).
            val persisted = runCatching { resolver.persistedUriPermissions.toList() }.getOrNull() ?: return
            for (p in persisted) {
                if (p.uri in held) continue
                if (p.isReadPermission) runCatching { resolver.releasePersistableUriPermission(p.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                if (p.isWritePermission) runCatching { resolver.releasePersistableUriPermission(p.uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            }
        }
    }

    private companion object {
        val FLAGS = listOf(Intent.FLAG_GRANT_READ_URI_PERMISSION, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }
}
