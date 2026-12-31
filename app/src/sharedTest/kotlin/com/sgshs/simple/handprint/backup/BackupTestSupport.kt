package com.sgshs.simple.handprint.backup

import com.sgshs.simple.handprint.core.backup.BackupActivity
import com.sgshs.simple.handprint.core.backup.BackupImport
import com.sgshs.simple.handprint.core.backup.BackupManifest
import com.sgshs.simple.handprint.core.backup.BackupPathPoint
import com.sgshs.simple.handprint.core.backup.BackupPlace
import com.sgshs.simple.handprint.core.backup.BackupReader
import com.sgshs.simple.handprint.core.backup.BackupSink
import com.sgshs.simple.handprint.core.backup.BackupVisit
import com.sgshs.simple.handprint.data.ActivityEntity
import com.sgshs.simple.handprint.data.AppDatabase
import com.sgshs.simple.handprint.data.ImportRecordEntity
import com.sgshs.simple.handprint.data.ImportStatus
import com.sgshs.simple.handprint.data.PathPointEntity
import com.sgshs.simple.handprint.data.PlaceEntity
import com.sgshs.simple.handprint.data.VisitEntity
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** 백업 시험의 공통 도구. 값은 전부 합성이다. */

/** 파일 전체를 읽은 것. */
internal class ReadBackup(
    val manifest: BackupManifest,
    val imports: List<BackupImport>,
    val places: List<BackupPlace>,
    val visits: List<BackupVisit>,
    val activities: List<BackupActivity>,
    val points: List<BackupPathPoint>,
)

internal fun readBackup(bytes: ByteArray, workDir: File): ReadBackup {
    val file = File(workDir, "read-back.zip").also { it.writeBytes(bytes) }
    val imports = ArrayList<BackupImport>()
    val places = ArrayList<BackupPlace>()
    val visits = ArrayList<BackupVisit>()
    val activities = ArrayList<BackupActivity>()
    val points = ArrayList<BackupPathPoint>()
    val manifest = BackupReader().read(
        file,
        object : BackupSink {
            override fun onImports(batch: List<BackupImport>) { imports.addAll(batch) }
            override fun onPlaces(batch: List<BackupPlace>) { places.addAll(batch) }
            override fun onVisits(batch: List<BackupVisit>) { visits.addAll(batch) }
            override fun onActivities(batch: List<BackupActivity>) { activities.addAll(batch) }
            override fun onPathPoints(batch: List<BackupPathPoint>) { points.addAll(batch) }
        },
    )
    file.delete()
    return ReadBackup(manifest, imports, places, visits, activities, points)
}

/**
 * 다섯 표에 [n] 행씩 넣는다. 열마다 서로 다른 값이고(열이 뒤바뀌면 드러난다), 홀수 행은 `NULL` 이 될 수 있는 열을 모두 비운다.
 * 시각은 거꾸로 가게 넣어 **rowid 순서와 시각 순서가 다르다.**
 */
internal fun AppDatabase.seedBackupRows(n: Int) = runInTransaction {
    for (i in 0 until n) {
        val empty = i % 2 == 1
        fun <T> opt(value: T): T? = if (empty) null else value
        val t = (n - i) * 10_000_000L
        importRecordDao().insert(
            ImportRecordEntity(
                id = "import-$i", startedAt = t + 1, finishedAt = opt(t + 2), status = ImportStatus.DONE.name,
                sourceName = opt("합성 $i 📍.json"), sizeBytes = opt(t + 3), sha256 = opt("hash-$i"), formatKind = opt("DEVICE_EXPORT"),
                rangeStartUtcMs = opt(t + 4), rangeEndUtcMs = opt(t + 5),
                visitsNew = 101L + i, visitsUpdated = 102L + i, visitsUnchanged = 103L + i, visitsInFileDup = 104L + i, visitsKeyConflict = 105L + i,
                activitiesNew = 106L + i, activitiesUpdated = 107L + i, activitiesUnchanged = 108L + i,
                activitiesInFileDup = 109L + i, activitiesKeyConflict = 110L + i,
                pathPointsNew = 111L + i, pathPointsUpdated = 112L + i, pathPointsUnchanged = 113L + i, pathPointsInFileDup = 114L + i,
                visitsNoLevel = 115L + i, skippedSegments = 116L + i, unknownKinds = 117L + i, memoriesSeen = 118L + i,
                originalCopyName = opt("copy-$i"),
            ),
        )
        placeDao().insertIgnore(
            PlaceEntity(
                id = "place-$i", googlePlaceId = "SYNTH_$i", latE7 = 1_000 + i, lngE7 = -(2_000 + i), userLabel = opt("이름 $i"),
                isSensitive = !empty, sigunguCode = opt("sg$i"), dongCode = opt("dg$i"), boundaryVersion = opt("bv$i"),
                createdAt = t + 6, updatedAt = t + 7, deletedAt = opt(t + 8),
            ),
        )
        visitDao().insertIgnore(
            VisitEntity(
                id = "visit-$i", startUtcMs = t + 9, endUtcMs = t + 10, hierarchyLevel = i % 3, startOffsetMin = 540, endOffsetMin = -300,
                startLocalDate = 20260101, endLocalDate = 20260102, placeRef = opt("place-$i"), latE7 = 3_000 + i, lngE7 = 4_000 + i,
                semanticType = opt("TYPE_$i"), probability = opt(0.1 + i), candidateProbability = opt(1.0 / (i + 3)),
                visibility = if (empty) "private" else "other-v", locationPrecision = if (empty) "exact" else "dong",
                sigunguCode = opt("vsg$i"), dongCode = opt("vdg$i"), boundaryVersion = opt("vbv$i"),
                firstImportId = "import-0", lastImportId = "import-$i", createdAt = t + 11, updatedAt = t + 12, deletedAt = opt(t + 13),
            ),
        )
        activityDao().insertIgnore(
            ActivityEntity(
                id = "activity-$i", startUtcMs = t + 14, endUtcMs = t + 15, startOffsetMin = 60, endOffsetMin = 120,
                startLocalDate = 20260103, endLocalDate = 20260104, startLatE7 = 5_000 + i, startLngE7 = 6_000 + i,
                endLatE7 = -(7_000 + i), endLngE7 = -(8_000 + i), distanceMeters = opt(12.5 + i), mode = opt("MODE_$i"),
                modeProbability = opt(0.25), probability = opt(0.75), parkingLatE7 = opt(9_000 + i), parkingLngE7 = opt(9_500 + i),
                parkingUtcMs = opt(t + 16), visibility = if (empty) "private" else "other-a",
                locationPrecision = if (empty) "exact" else "sigungu",
                firstImportId = "import-$i", lastImportId = "import-0", createdAt = t + 17, updatedAt = t + 18, deletedAt = opt(t + 19),
            ),
        )
        pathPointDao().insertIgnore(PathPointEntity(t + 20, 10_000 + i, -(11_000 + i), 540 - i, 20260105, "import-${n - 1 - i}"))
    }
}

/** 같은 문서를 다른 제공자의 것처럼 보이게 한다(폰 저장소에서만 지우는 규칙을 가짜 제공자로 시험한다). */
internal class NamedDocument(base: BackupDocument, override val authority: String) : BackupDocument by base

internal const val EXTERNAL_STORAGE = "com.android.externalstorage.documents"
internal const val DOWNLOADS = "com.android.providers.downloads.documents"

/** [BackupDocument] 를 감싸 흐름 도중의 고장(쓰다 실패, 읽다 실패)과 끼어들기를 만든다. */
internal class HookedDocument(
    private val base: BackupDocument,
    private val beforeWrite: (bytesSoFar: Int) -> Unit = {},
    private val beforeRead: (bytesSoFar: Int) -> Unit = {},
    /** 다시 읽기를 닫은 뒤. */
    private val afterRead: () -> Unit = {},
    /** 쓰기가 통로였던 것처럼 알린다(Robolectric 에서 통로의 결과 판정을 시험한다). */
    private val asPipe: Boolean = false,
) : BackupDocument by base {
    /** 다시 읽기를 연 횟수. */
    @Volatile
    var opens = 0
        private set

    override fun write(block: (OutputStream) -> Unit): Boolean = base.write { out ->
        block(object : OutputStream() {
            var total = 0

            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

            override fun write(b: ByteArray, off: Int, len: Int) {
                // 조금씩 나눠 써서 「절반 쓰고 실패」가 되게 한다.
                var done = 0
                while (done < len) {
                    val n = minOf(len - done, 64)
                    beforeWrite(total)
                    out.write(b, off + done, n)
                    done += n
                    total += n
                }
            }

            override fun flush() = out.flush()
        })
    } && !asPipe

    override fun openRead(): InputStream {
        opens++
        val input = base.openRead()
        return object : InputStream() {
            var total = 0

            override fun read(): Int = throw UnsupportedOperationException()

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                beforeRead(total)
                val n = input.read(b, off, minOf(len, 64))
                if (n > 0) total += n
                return n
            }

            override fun close() {
                input.close()
                afterRead()
            }
        }
    }
}
