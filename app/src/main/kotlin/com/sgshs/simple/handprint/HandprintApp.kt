package com.sgshs.simple.handprint

import android.app.Application
import android.content.pm.ApplicationInfo
import android.os.StrictMode
import com.sgshs.simple.handprint.backup.BackupRunner
import com.sgshs.simple.handprint.backup.LastBackup
import com.sgshs.simple.handprint.backup.PersistedUriGrants
import com.sgshs.simple.handprint.backup.discardUnusedDocument
import com.sgshs.simple.handprint.backup.readLastBackup
import com.sgshs.simple.handprint.backup.RestoreRunner
import com.sgshs.simple.handprint.data.AppDatabase
import com.sgshs.simple.handprint.data.DataWiper
import com.sgshs.simple.handprint.data.SummaryRepository
import com.sgshs.simple.handprint.data.TimelineRepository
import com.sgshs.simple.handprint.data.recalculatePathDatesOnce
import com.sgshs.simple.handprint.importer.ImportEntry
import com.sgshs.simple.handprint.inbox.Inbox
import com.sgshs.simple.handprint.importer.ImportRunner
import com.sgshs.simple.handprint.importer.OriginalCopies
import com.sgshs.simple.handprint.map.MapCaches
import com.sgshs.simple.handprint.map.MapConfig
import com.sgshs.simple.handprint.map.MapSettings
import com.sgshs.simple.handprint.map.TileProxy
import com.sgshs.simple.handprint.ui.MapEnv
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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

    /**
     * 받은 파일함: 시스템 저장 화면에서 이 앱을 저장 위치로 고른 파일이 쓰이는 곳. `noBackupFilesDir` 라 백업에서 빠진다.
     * [com.sgshs.simple.handprint.inbox.HandprintDocumentsProvider] 가 쓰고 [MainActivity] 가 확인 화면에 올린다.
     */
    val inbox: Inbox by lazy { Inbox(File(noBackupFilesDir, "inbox")) }

    val importRunner: ImportRunner by lazy { ImportRunner(database, originalCopies, appScope) }

    /**
     * 확인·되살리기의 임시 사본이 놓이는 곳. 「만들기」의 `backup-work` 와 **나눈다**: 만들기는 자기 폴더를 통째로 비우므로,
     * 같이 쓰면 미리 보기가 쥐고 있는 사본이 사라질 수 있다.
     */
    val restoreWorkDir: File by lazy { File(noBackupFilesDir, "restore-work") }

    /** 백업 파일 확인하기와 되살리기. */
    val restoreRunner: RestoreRunner by lazy { RestoreRunner(database, restoreWorkDir, appScope, onDataChanged = { _dataVersion.update { it + 1 } }) }

    /**
     * 백업 파일 만들기. 임시 파일(위치 기록 전체)은 `noBackupFilesDir/backup-work` 에만 생기고 끝나면 지운다.
     * [BackupRunner.start] 는 「한 번에 하나」를 쥔 입구에서 부른다(가져오기·지우기와 겹치지 않게).
     */
    val backupRunner: BackupRunner by lazy {
        BackupRunner(
            db = database,
            resolver = contentResolver,
            workDir = File(noBackupFilesDir, "backup-work"),
            ownAuthority = ownAuthority,
            appVersion = { versionName },
            scope = appScope,
        )
    }

    /** 이 앱의 받은 파일함 제공자. manifest 의 authorities 와 같다. */
    private val ownAuthority: String get() = "$packageName.documents"

    /** 저장 화면이 준 주소의 지속 권한. 백업이 도는 동안만 잡는다. */
    private val uriGrants: PersistedUriGrants by lazy { PersistedUriGrants(contentResolver) }

    private val versionName: String by lazy {
        try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (_: Exception) {
            null
        } ?: "0"
    }

    /**
     * 기록이나 「마지막 백업」이 바뀔 수 있을 때마다 하나씩 오른다(가져오기·전부 지우기·백업·되살리기가 끝날 때). 화면은 이 값이 바뀌면 DB 를 다시 읽는다.
     * 화면 회전·화면 이동에도 값이 남는다(앱 범위).
     */
    private val _dataVersion = MutableStateFlow(0)
    val dataVersion: StateFlow<Int> get() = _dataVersion

    /** 파일 고르기·공유·「다른 앱으로 열기」, 백업 만들기와 되살리기가 모두 들어오는 입구(0.1-plan.md T7, 0.2-plan.md T5). 화면은 이것의 상태를 본다. */
    val importEntry: ImportEntry by lazy {
        ImportEntry(
            importRunner,
            appScope,
            onDataChanged = { _dataVersion.update { it + 1 } },
            backups = backupRunner,
            restores = restoreRunner,
            grants = uriGrants,
            discardUnused = { discardUnusedDocument(contentResolver, it, ownAuthority) },
        )
    }

    /** 홈·설정이 보는 「마지막 백업」. [dataVersion] 이 오를 때마다 IO 에서 다시 읽는다. 읽지 못하면 「없음」으로 본다(백업을 권하는 쪽). */
    val lastBackup: Flow<LastBackup>
        get() = dataVersion
            .map {
                try {
                    database.readLastBackup()
                } catch (_: Exception) {
                    LastBackup.Never
                }
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)

    /** 화면이 기록을 읽는 곳. */
    val timeline: TimelineRepository by lazy { TimelineRepository(database) }

    /** 요약·장소 화면이 읽는 곳. 저장해 두는 것이 없다. */
    val summaries: SummaryRepository by lazy { SummaryRepository(database) }

    /** 지도 설정(「지도 표시」 스위치·첫 안내 확인 여부). 기록이 아니라 설정이라 전부 지우기가 지우지 않는다. */
    val mapSettings: MapSettings by lazy { MapSettings(getSharedPreferences(MapSettings.PREFS_NAME, MODE_PRIVATE)) }

    /** 두 제공자에 가는 User-Agent([MapConfig.userAgent]) — 앱 이름·버전과 레포 주소뿐이다. */
    val mapUserAgent: String by lazy { MapConfig.userAgent(versionName) }

    /** 지도 타일(OSM·지형)을 앱이 대신 받는 곳. 디스크 캐시는 앱 캐시 폴더 안이다. */
    val tileProxy: TileProxy by lazy { TileProxy(File(cacheDir, "map-tiles"), mapUserAgent) }

    /** 지도 캐시(타일 디스크 캐시·WebView 캐시와 저장소). 「타일 캐시 지우기」와 전부 지우기가 쓴다. */
    val mapCaches: MapCaches by lazy { MapCaches(this, tileProxy) }

    /** 디버그 빌드 전용 시험 경로: 페이지가 WebGL 을 못 얻은 경우를 흉내 낸다(`MainActivity` 가 디버그 빌드에서만 켠다). */
    @Volatile
    var debugForceNoWebGl: Boolean = false

    /** 하루 화면이 지도에 쓰는 것들. */
    val mapEnv: MapEnv by lazy { MapEnv(mapSettings, tileProxy, mapUserAgent, forceNoWebGl = { debugForceNoWebGl }) }

    /** 「기기 안 데이터 전부 지우기」. DB·원본 사본·지도 캐시(타일 디스크 캐시·WebView 캐시와 저장소)·앱 캐시 폴더·받은 파일함·백업과 되살리기의 임시 폴더를 지운다. */
    val dataWiper: DataWiper by lazy {
        DataWiper(database, originalCopies, listOf(cacheDir, inbox.dir, backupRunner.workDir, restoreWorkDir), mapCaches)
    }

    /** 시작할 때 도는 [fixStoredPathDates]. 시험이 끝나기를 기다린다. */
    internal var pathDatesJob: Job? = null
        private set

    /** [onCreate] 가 백그라운드에 맡긴 일 전부. [onTerminate] 가 끝낸다. */
    internal val startupJobs = ArrayList<Job>()

    private fun atStartup(block: suspend CoroutineScope.() -> Unit): Job = appScope.launch(Dispatchers.IO, block = block).also { startupJobs.add(it) }

    override fun onCreate() {
        super.onCreate()
        enableStrictModeInDebug()
        // 0.1 이 저장한 경로 점의 날짜를 한 번 고친다.
        pathDatesJob = atStartup { fixStoredPathDates() }
        // 가져오는 중 프로세스가 죽어 남은 사본 임시 파일을 정리한다(0.1-plan.md T6).
        atStartup { importRunner.recoverLeftovers() }
        // 받은 파일함: 이전 프로세스가 죽으며 끊긴 쓰다 만 파일과 오래 방치된 것을 치운다.
        atStartup { tidyInbox() }
        // 백업을 만드는 도중 프로세스가 죽어 남은 임시 파일(위치 기록 전체)을 지운다.
        atStartup { backupRunner.clearLeftovers() }
        // 확인·되살리기 중 프로세스가 죽어 남은 백업 사본(기록 전체가 들어 있다)을 지운다.
        atStartup { restoreRunner.purgeLeftovers() }
        // 백업 중 프로세스가 죽어 놓지 못한 저장 주소의 권한을 놓는다(그 사이에 시작한 백업의 것은 두고).
        atStartup { uriGrants.releaseLeftovers() }
        // 지도 설정(SharedPreferences)·캐시 폴더 경로·User-Agent 를 메인 스레드 밖에서 미리 읽어 둔다 — 하루 화면이 처음 열릴 때 메인에서 디스크를 만지지 않게(StrictMode).
        atStartup { mapEnv }
    }

    /**
     * 시작할 때 맡긴 일을 거둔다: 아직 시작 전이면 그만두고, 도는 중이면 끝나기를 기다린다. **실제 기기에서는 불리지 않는다**
     * (프로세스가 그냥 죽는다). 앱을 내렸다 다시 올리는 시험 환경이 부른다 — 기다리지 않으면 내려진 앱의 설정·폴더를 뒤늦게 읽다 죽는다.
     */
    override fun onTerminate() {
        startupJobs.forEach { it.cancel() }
        runBlocking { startupJobs.joinAll() }
        super.onTerminate()
    }

    /**
     * 저장된 경로 점의 날짜를 지금의 규칙으로 **한 번** 고치고 화면이 다시 읽게 한다(decisions.md 7절). 백그라운드에서 부른다.
     * 한 트랜잭션이라 도중에 죽거나 실패하면(공간 부족 등) 아무것도 안 바뀌고 다음 실행 때 다시 한다.
     * **어떤 실패도 앱을 죽이지 않는다**: 그동안 화면은 옛 날짜로 보일 뿐 기록은 그대로다. 값이 섞일 수 있어 로그를 남기지 않는다.
     */
    internal fun fixStoredPathDates() {
        try {
            val changed = database.recalculatePathDatesOnce() ?: return
            _dataVersion.update { it + 1 }
            // 고친 행이 많으면 WAL 이 그만큼 자란다.
            if (changed > 0) database.checkpointTruncate()
        } catch (_: Throwable) {
            // 공간이 모자라 실패했으면 되돌린 뒤에도 자란 WAL 이 남은 공간을 차지하고 있다.
            try {
                database.checkpointTruncate()
            } catch (_: Throwable) {
            }
        }
    }

    /** 시작할 때의 받은 파일함 정리: 새 프로세스에는 열린 통로가 없으니 내용이 쓰인 채 끊긴 `.part` 를 바로 치우고, 오래 방치된 것도 치운다. */
    internal fun tidyInbox() {
        inbox.discardInterrupted()
        inbox.purgeStale()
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
