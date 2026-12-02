package com.sgshs.simple.handprint

import android.app.Application
import android.content.pm.ApplicationInfo
import android.os.StrictMode
import com.sgshs.simple.handprint.data.AppDatabase
import com.sgshs.simple.handprint.importer.ImportEntry
import com.sgshs.simple.handprint.importer.ImportRunner
import com.sgshs.simple.handprint.importer.OriginalCopies
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * 앱 전체가 같이 쓰는 것을 쥔다. 화면(Activity)보다 오래 살므로 **가져오기가 화면 회전·화면 이동에도 이어진다**(decisions.md 8절 「긴 작업 처리」).
 * 의존성 주입 라이브러리는 쓰지 않는다(필요 없다): 화면은 `(application as HandprintApp)` 으로 꺼내 쓴다.
 */
class HandprintApp : Application() {
    /** 앱 범위 코루틴. 프로세스와 같이 산다. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val database: AppDatabase by lazy { AppDatabase.create(this) }

    /** 원본 gzip 사본이 놓이는 곳. 앱 전용 저장소(`files/originals`)이고 자동 백업에서 빠진다. */
    val originalCopies: OriginalCopies by lazy { OriginalCopies(File(filesDir, "originals")) }

    val importRunner: ImportRunner by lazy { ImportRunner(database, originalCopies, appScope) }

    /** 파일 고르기·공유·「다른 앱으로 열기」가 모두 들어오는 입구(0.1-plan.md T7). 화면은 이것의 상태를 본다. */
    val importEntry: ImportEntry by lazy { ImportEntry(importRunner, appScope) }

    override fun onCreate() {
        super.onCreate()
        enableStrictModeInDebug()
        // 가져오는 중 프로세스가 죽어 남은 사본 임시 파일을 정리한다(0.1-plan.md T6).
        appScope.launch(Dispatchers.IO) { importRunner.recoverLeftovers() }
    }

    /**
     * 디버그 빌드에서만: 메인 스레드의 디스크·네트워크 접근과 닫지 않은 스트림을 StrictMode 가 잡는다(0.1-plan.md T7, T6 검증 nit 1).
     * 기록은 시스템이 logcat 에 남긴다(`StrictMode` 태그 — 스택만 있고 우리 값은 없다). **위반이 나도 죽이지는 않는다**: 가져오기 입구가 메인 스레드에서
     * 디스크를 안 건드리는지 에뮬레이터에서 logcat 으로 확인하는 용도다. 배포 빌드는 켜지 않는다.
     */
    private fun enableStrictModeInDebug() {
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build())
        StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().detectLeakedClosableObjects().detectLeakedSqlLiteObjects().detectActivityLeaks().penaltyLog().build())
    }
}
