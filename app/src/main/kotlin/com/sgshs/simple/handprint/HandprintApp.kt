package com.sgshs.simple.handprint

import android.app.Application
import com.sgshs.simple.handprint.data.AppDatabase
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

    override fun onCreate() {
        super.onCreate()
        // 가져오는 중 프로세스가 죽어 남은 사본 임시 파일을 정리한다(0.1-plan.md T6).
        appScope.launch(Dispatchers.IO) { importRunner.recoverLeftovers() }
    }
}
