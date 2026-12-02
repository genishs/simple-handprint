package com.sgshs.simple.handprint.importer

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 공유·「다른 앱으로 열기」로 들어온 인텐트를 믿지 않는다(0.1-plan.md T7). JVM(Robolectric) 시험이다. URI 는 합성이다.
 */
@RunWith(AndroidJUnit4::class)
class IncomingIntentTest {
    private val good = Uri.parse("content://com.example.files/doc/1")

    private fun view(uri: Uri?) = Intent(Intent.ACTION_VIEW).setData(uri)

    private fun send(uri: Uri?) = Intent(Intent.ACTION_SEND).setType("application/json").apply { if (uri != null) putExtra(Intent.EXTRA_STREAM, uri) }

    @Test
    fun aContentUriFromViewOrSendIsTaken() {
        assertEquals(good, IncomingIntent.uriOf(view(good)))
        assertEquals(good, IncomingIntent.uriOf(send(good)))
    }

    @Test
    fun theClipDataIsUsedWhenTheStreamExtraIsMissing() {
        val i = Intent(Intent.ACTION_SEND).setType("application/json")
        i.clipData = ClipData.newRawUri("x", good)
        assertEquals(good, IncomingIntent.uriOf(i))
    }

    @Test
    fun onlyTheContentSchemeIsAccepted() {
        for (bad in listOf(
            "file:///data/data/com.sgshs.simple.handprint/databases/handprint.db",
            "file:///sdcard/Download/a.json",
            "http://example.com/a.json",
            "https://example.com/a.json",
            "ftp://example.com/a.json",
            "android.resource://com.sgshs.simple.handprint/raw/x",
            "intent://x#Intent;end",
            "javascript:alert(1)",
            "CONTENT-ish://x/y",
        )) {
            assertNull(bad, IncomingIntent.uriOf(view(Uri.parse(bad))))
            assertNull(bad, IncomingIntent.uriOf(send(Uri.parse(bad))))
        }
    }

    @Test
    fun aContentUriWithoutAnAuthorityIsRejected() {
        assertNull(IncomingIntent.uriOf(view(Uri.parse("content:///x"))))
        assertNull(IncomingIntent.uriOf(view(Uri.parse("content:x"))))
    }

    @Test
    fun otherActionsAndMissingDataGiveNothing() {
        assertNull(IncomingIntent.uriOf(null))
        assertNull(IncomingIntent.uriOf(Intent(Intent.ACTION_MAIN)))
        assertNull(IncomingIntent.uriOf(Intent(Intent.ACTION_SEND_MULTIPLE).putExtra(Intent.EXTRA_STREAM, arrayListOf(good))))
        assertNull(IncomingIntent.uriOf(Intent(Intent.ACTION_EDIT).setData(good)))
        assertNull(IncomingIntent.uriOf(Intent(Intent.ACTION_DELETE).setData(good)))
        assertNull(IncomingIntent.uriOf(view(null)))
        assertNull(IncomingIntent.uriOf(send(null)))
        // 글 공유(파일 아님)
        assertNull(IncomingIntent.uriOf(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "content://com.example.files/doc/1")))
    }

    @Test
    fun aWronglyTypedStreamExtraDoesNotCrash() {
        // EXTRA_STREAM 에 Uri 가 아닌 것을 넣은 인텐트(악의적 앱)
        val strings = Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, "content://com.example.files/doc/1")
        assertNull(IncomingIntent.uriOf(strings))
        val ints = Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, 7)
        assertNull(IncomingIntent.uriOf(ints))
    }

    @Test
    fun onlyTheFirstClipItemIsConsidered() {
        val clip = ClipData.newRawUri("x", Uri.parse("file:///sdcard/a.json"))
        clip.addItem(ClipData.Item(good))
        val i = Intent(Intent.ACTION_SEND).setType("application/json")
        i.clipData = clip
        assertNull("첫 항목이 안전하지 않으면 뒤의 것으로 건너가지 않는다", IncomingIntent.uriOf(i))
    }

    @Test
    fun displayNamesFromProvidersAreCleaned() {
        // 이름 정리: 제어 문자를 빼고 길이를 자른다(제공자가 주는 값을 믿지 않는다).
        assertEquals("a.json", sanitizeDisplayName("a\u0000.json\u0007"))
        assertEquals("ab", sanitizeDisplayName("a\nb"))
        assertNull(sanitizeDisplayName("\u0000\u0001"))
        assertNull(sanitizeDisplayName(null))
        assertEquals(MAX_NAME_CHARS, sanitizeDisplayName("x".repeat(5000))!!.length)
    }
}
