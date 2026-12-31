package com.sgshs.simple.handprint.importer

import android.content.Context
import androidx.room.Room
import com.sgshs.simple.handprint.core.parse.Activity
import com.sgshs.simple.handprint.core.parse.PathPoint
import com.sgshs.simple.handprint.core.parse.Visit
import com.sgshs.simple.handprint.core.synthetic.SyntheticConfig
import com.sgshs.simple.handprint.core.synthetic.SyntheticExport
import com.sgshs.simple.handprint.core.synthetic.SyntheticStats
import com.sgshs.simple.handprint.data.AppDatabase
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID

/** 가져오기 시험의 공통 도구(JVM 단위 시험과 에뮬레이터 계측 시험이 같은 소스를 쓴다). 값은 전부 합성이다. */

/** 합성 파일을 메모리에 만든다. 같은 설정이면 바이트까지 같다. */
internal fun synthBytes(cfg: SyntheticConfig): Pair<ByteArray, SyntheticStats> {
    val out = ByteArrayOutputStream()
    val stats = SyntheticExport(cfg).write(out)
    return out.toByteArray() to stats
}

internal fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** 고정 표본(`:core` 의 `src/test/resources/fixtures`)을 클래스패스에서 읽는다. JVM 과 계측 시험 둘 다 된다. */
internal fun fixtureBytes(name: String): ByteArray =
    object {}.javaClass.getResourceAsStream("/fixtures/$name.fixture.json")!!.use { it.readBytes() }

/** 시험용 [ImportSource]. [onRead] 는 읽을 때마다 지금까지 읽은 바이트 수와 함께 불린다(가져오는 도중에 끼어드는 시험용). */
internal class BytesSource(
    private val bytes: ByteArray,
    override val displayName: String? = "synthetic.json",
    private val reportSize: Boolean = true,
    private val onRead: ((readSoFar: Long) -> Unit)? = null,
) : ImportSource {
    override val sizeBytes: Long? get() = if (reportSize) bytes.size.toLong() else null
    var opened = 0
        private set

    override fun open(): InputStream {
        opened++
        val base = ByteArrayInputStream(bytes)
        val hook = onRead ?: return base
        return object : FilterInputStream(base) {
            var total = 0L
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                // 한 번에 조금씩만 준다 — 파서가 구간마다 취소를 확인하는 사이에 훅이 끼어들 수 있게.
                val n = super.read(b, off, minOf(len, 8192))
                if (n > 0) {
                    total += n
                    hook(total)
                }
                return n
            }
        }
    }
}

/** 기록 테이블(place·visit·activity·path_point)의 통째 모양. 변화 0 을 비교하는 데 쓴다(값 없는 `toString` 이라 실패 메시지에도 값이 안 나온다). */
internal class TableSnapshot(
    val places: List<Any>,
    val visits: List<Any>,
    val activities: List<Any>,
    val points: List<Any>,
) {
    override fun equals(other: Any?) = other is TableSnapshot && places == other.places && visits == other.visits && activities == other.activities && points == other.points
    override fun hashCode() = listOf(places, visits, activities, points).hashCode()
    override fun toString() = "TableSnapshot(places=${places.size}, visits=${visits.size}, activities=${activities.size}, points=${points.size})"
    val isEmpty: Boolean get() = places.isEmpty() && visits.isEmpty() && activities.isEmpty() && points.isEmpty()
}

internal fun AppDatabase.snapshot() = TableSnapshot(placeDao().all(), visitDao().all(), activityDao().all(), pathPointDao().all())

/** 메모리 DB(또는 [dbName] 의 파일 DB)와 임시 폴더, 앱 범위 대신 쓰는 코루틴 범위를 묶은 시험 환경. */
internal class ImportEnv(
    context: Context,
    keep: Int = OriginalCopies.DEFAULT_KEEP,
    batchSize: Int = 500,
    inTransactionHook: () -> Unit = {},
    maxBytes: Long = ImportLimits.MAX_BYTES,
    recoverHook: () -> Unit = {},
    beforePathDatesHook: () -> Unit = {},
    private val dbName: String? = null,
) {
    private val appContext = context
    val db: AppDatabase = (if (dbName == null) Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java) else Room.databaseBuilder(context, AppDatabase::class.java, dbName))
        .allowMainThreadQueries().build()
    val dir = File(context.cacheDir, "import-test-" + UUID.randomUUID()).also { it.mkdirs() }
    val copies = OriginalCopies(File(dir, "originals"), keep)
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    private var clockMs = 1_000_000L
    val runner = ImportRunner(db, copies, scope, clock = { clockMs++ }, batchSize = batchSize, inTransactionHook = inTransactionHook, maxBytes = maxBytes, recoverHook = recoverHook, beforePathDatesHook = beforePathDatesHook)

    /** 가져오기 하나를 시작해 끝날 때까지 기다린다. */
    fun importAndWait(source: ImportSource): ImportOutcome = kotlinx.coroutines.runBlocking { runner.start(source).await() }

    /** 임시 파일(`.part`)과 확정된 사본 이름. */
    fun partFiles(): List<String> = File(dir, "originals").listFiles { f -> f.name.endsWith(OriginalCopies.PART_SUFFIX) }?.map { it.name }?.sorted() ?: emptyList()

    fun close() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        db.close()
        if (dbName != null) appContext.deleteDatabase(dbName)
        dir.deleteRecursively()
    }
}

// 합치기 결과 비교용(차분 시험): 파서가 내는 값 모양으로 되살린 행
internal fun visitOf(v: com.sgshs.simple.handprint.data.VisitEntity, googlePlaceId: String?) = Visit(
    v.startUtcMs, v.endUtcMs, v.startOffsetMin, v.endOffsetMin, v.startLocalDate, v.endLocalDate, v.hierarchyLevel,
    googlePlaceId, v.latE7, v.lngE7, v.semanticType, v.probability, v.candidateProbability,
)

internal fun activityOf(a: com.sgshs.simple.handprint.data.ActivityEntity) = Activity(
    a.startUtcMs, a.endUtcMs, a.startOffsetMin, a.endOffsetMin, a.startLocalDate, a.endLocalDate,
    a.startLatE7, a.startLngE7, a.endLatE7, a.endLngE7, a.distanceMeters, a.mode, a.modeProbability, a.probability,
    a.parkingLatE7, a.parkingLngE7, a.parkingUtcMs,
)

internal fun pointOf(p: com.sgshs.simple.handprint.data.PathPointEntity) = PathPoint(p.timeUtcMs, p.latE7, p.lngE7, p.offsetMin, p.localDate)
