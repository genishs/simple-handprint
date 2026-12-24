package com.sgshs.simple.handprint.inbox;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.Process;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * 시험용 「쓰는 앱」. 구글 지도의 내보내기가 하는 일을 흉내 낸다: 시스템 저장 화면({@link Intent#ACTION_CREATE_DOCUMENT})을 띄우고,
 * 사용자가 저장하면 돌아온 주소에 파일을 쓴다. 시험 APK(`:writer` 프로세스)에 있어 앱과 다른 패키지·프로세스다.
 *
 * <p>**Java 로 쓴 까닭:** `:writer` 프로세스는 앱의 Kotlin 표준 라이브러리를 싣지 않는다(시험 APK 의 dex 에는 시험 코드만 있고, 앱 코드는 앱의 프로세스에서만 보인다).
 * Kotlin 으로 쓰면 이 프로세스에서 `kotlin.jvm.internal.Intrinsics` 를 못 찾아 죽는다.
 *
 * <p>{@link #EXTRA_MODE} 가 쓰는 방식을 정한다. 값은 전부 합성이다.
 * <ul>
 *   <li>{@link #MODE_COMPLETE}: {@link #EXTRA_PAYLOAD} 를 쓰고 정상으로 닫는다.</li>
 *   <li>{@link #MODE_ERROR}: 반쯤 쓰고 {@code closeWithError} 로 닫는다(쓰는 쪽이 오류를 알리며 닫음).</li>
 *   <li>{@link #MODE_DIE}: 반쯤 쓰고 <b>프로세스를 죽인다</b>(쓰는 앱이 도중에 죽음).</li>
 *   <li>{@link #MODE_BIG}: {@link #EXTRA_BIG_MIB} MiB 의 0 을 쓴다(크기 상한 시험).</li>
 * </ul>
 */
public class WriterActivity extends Activity {
    public static final String EXTRA_MODE = "mode";
    public static final String EXTRA_NAME = "name";
    public static final String EXTRA_PAYLOAD = "payload";
    public static final String EXTRA_BIG_MIB = "bigMib";
    public static final String MODE_COMPLETE = "complete";
    public static final String MODE_ERROR = "error";
    public static final String MODE_DIE = "die";
    public static final String MODE_BIG = "big";
    private static final int REQUEST_SAVE = 1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) return;
        String name = getIntent().getStringExtra(EXTRA_NAME);
        Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json")
                .putExtra(Intent.EXTRA_TITLE, name != null ? name : "Timeline.json");
        startActivityForResult(save, REQUEST_SAVE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        final Uri uri = data != null ? data.getData() : null;
        if (requestCode != REQUEST_SAVE || resultCode != RESULT_OK || uri == null) {
            finish(); // 사용자가 저장 화면을 닫았다
            return;
        }
        String m = getIntent().getStringExtra(EXTRA_MODE);
        final String mode = m != null ? m : MODE_COMPLETE;
        byte[] p = getIntent().getByteArrayExtra(EXTRA_PAYLOAD);
        final byte[] payload = p != null ? p : new byte[0];
        final int bigMib = getIntent().getIntExtra(EXTRA_BIG_MIB, 0);
        // 디스크를 쓰는 일은 메인 스레드 밖에서 한다.
        new Thread(() -> {
            try {
                write(uri, mode, payload, bigMib);
            } catch (IOException ignored) {
                // 제공자가 막은 쪽의 오류 — 시험은 끝난 뒤의 상태만 본다.
            } finally {
                runOnUiThread(this::finish);
            }
        }).start();
    }

    private void write(Uri uri, String mode, byte[] payload, int bigMib) throws IOException {
        switch (mode) {
            case MODE_COMPLETE:
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    out.write(payload);
                }
                break;
            case MODE_ERROR: {
                ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(uri, "w");
                try (FileOutputStream out = new FileOutputStream(pfd.getFileDescriptor())) {
                    out.write(payload, 0, payload.length / 2);
                }
                pfd.closeWithError("synthetic writer failure");
                break;
            }
            case MODE_DIE: {
                ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(uri, "w");
                FileOutputStream out = new FileOutputStream(pfd.getFileDescriptor());
                out.write(payload, 0, payload.length / 2);
                out.flush();
                Process.killProcess(Process.myPid()); // 닫지 않고 죽는다
                break;
            }
            case MODE_BIG:
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    byte[] chunk = new byte[1 << 20];
                    for (int i = 0; i < bigMib; i++) out.write(chunk);
                }
                break;
            default:
                break;
        }
    }
}
