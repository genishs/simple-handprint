package com.sgshs.simple.handprint.backup

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 저장 주소의 지속 권한을 잡고 놓는 것(0.2-plan.md T5). Robolectric 의 `ContentResolver` 가 지속 권한 목록을 흉내 낸다.
 * (기기에서는 저장 화면이 준 주소에만 잡을 수 있어 이 시험은 JVM 에만 있다.)
 */
@RunWith(AndroidJUnit4::class)
class UriGrantsTest {
    private val resolver: ContentResolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
    private val grants = PersistedUriGrants(resolver)
    private val a: Uri = Uri.parse("content://com.example.synthetic.documents/document/a")
    private val b: Uri = Uri.parse("content://com.example.synthetic.documents/document/b")

    private fun persisted() = resolver.persistedUriPermissions.filter { it.isReadPermission || it.isWritePermission }.map { it.uri }.toSet()

    @Test
    fun holdingTakesReadAndWriteAndReleasingGivesThemBack() {
        val release = grants.hold(a)
        val taken = resolver.persistedUriPermissions.single { it.uri == a }
        assertEquals(true to true, taken.isReadPermission to taken.isWritePermission)
        release()
        assertEquals(emptySet<Uri>(), persisted())
    }

    @Test
    fun leftoversOfADeadProcessAreReleasedButNotTheOneInUse() {
        PersistedUriGrants(resolver).hold(a) // 놓지 못하고 죽은 지난 프로세스
        val release = grants.hold(b)
        grants.releaseLeftovers()
        assertEquals(setOf(b), persisted())
        release()
        assertEquals(emptySet<Uri>(), persisted())
    }

    /** 놓는 동안 받은 목록이 바뀌어도(Robolectric 의 목록은 살아 있다) 여럿을 모두 놓는다. */
    @Test
    fun severalLeftoversAreAllReleasedEvenWhenTheListIsLive() {
        val dead = PersistedUriGrants(resolver)
        val many = (1..4).map { Uri.parse("content://com.example.synthetic.documents/document/dead$it") }
        many.forEach { dead.hold(it) }
        assertEquals(many.toSet(), persisted())
        grants.releaseLeftovers()
        assertEquals(emptySet<Uri>(), persisted())
    }
}
