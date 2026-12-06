package com.sgshs.simple.handprint.inbox

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Process
import java.io.FileOutputStream

/**
 * 시험용 「쓰는 앱」. 구글 지도의 내보내기가 하는 일을 흉내 낸다: 시스템 저장 화면([Intent.ACTION_CREATE_DOCUMENT])을 띄우고,
 * 사용자가 저장하면 돌아온 주소에 파일을 쓴다. 시험 APK(`:writer` 프로세스)에 있어 앱과 다른 패키지·프로세스다.
 *
 * [EXTRA_MODE] 가 쓰는 방식을 정한다. 값은 전부 합성이다.
 * - [MODE_COMPLETE]: [EXTRA_PAYLOAD] 를 쓰고 정상으로 닫는다.
 * - [MODE_ERROR]: 반쯤 쓰고 `closeWithError` 로 닫는다(쓰는 쪽이 오류를 알리며 닫음).
 * - [MODE_DIE]: 반쯤 쓰고 **프로세스를 죽인다**(쓰는 앱이 도중에 죽음).
 * - [MODE_BIG]: [EXTRA_BIG_MIB] MiB 의 0 을 쓴다(크기 상한 시험).
 */
class WriterActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val save = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json")
            .putExtra(Intent.EXTRA_TITLE, intent.getStringExtra(EXTRA_NAME) ?: "Timeline.json")
        startActivityForResult(save, REQUEST_SAVE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data
        if (requestCode != REQUEST_SAVE || resultCode != RESULT_OK || uri == null) {
            finish() // 사용자가 저장 화면을 닫았다
            return
        }
        val mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_COMPLETE
        val payload = intent.getByteArrayExtra(EXTRA_PAYLOAD) ?: ByteArray(0)
        val bigMib = intent.getIntExtra(EXTRA_BIG_MIB, 0)
        // 디스크를 쓰는 일은 메인 스레드 밖에서 한다.
        Thread {
            try {
                when (mode) {
                    MODE_COMPLETE -> contentResolver.openOutputStream(uri)!!.use { it.write(payload) }
                    MODE_ERROR -> contentResolver.openFileDescriptor(uri, "w")!!.let { pfd ->
                        FileOutputStream(pfd.fileDescriptor).use { it.write(payload, 0, payload.size / 2) }
                        pfd.closeWithError("synthetic writer failure")
                    }
                    MODE_DIE -> {
                        val pfd = contentResolver.openFileDescriptor(uri, "w")!!
                        FileOutputStream(pfd.fileDescriptor).also { it.write(payload, 0, payload.size / 2); it.flush() }
                        Process.killProcess(Process.myPid()) // 닫지 않고 죽는다
                    }
                    MODE_BIG -> contentResolver.openOutputStream(uri)!!.use { out ->
                        val chunk = ByteArray(1 shl 20)
                        try {
                            repeat(bigMib) { out.write(chunk) }
                        } catch (_: java.io.IOException) {
                            // 제공자가 상한을 넘은 쪽을 막는 경우도 있다 — 시험은 끝난 뒤의 상태만 본다.
                        }
                    }
                }
            } finally {
                runOnUiThread { finish() }
            }
        }.start()
    }

    companion object {
        const val EXTRA_MODE = "mode"
        const val EXTRA_NAME = "name"
        const val EXTRA_PAYLOAD = "payload"
        const val EXTRA_BIG_MIB = "bigMib"
        const val MODE_COMPLETE = "complete"
        const val MODE_ERROR = "error"
        const val MODE_DIE = "die"
        const val MODE_BIG = "big"
        private const val REQUEST_SAVE = 1
    }
}
