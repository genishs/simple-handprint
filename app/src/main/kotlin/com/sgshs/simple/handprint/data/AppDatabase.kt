package com.sgshs.simple.handprint.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.sgshs.simple.handprint.core.id.UuidV7
import com.sgshs.simple.handprint.core.merge.Merger
import java.util.concurrent.Callable

/**
 * 로컬 DB(decisions.md 5절). 앱 전용 저장소(`databases/`)에만 둔다 — 외부 저장소에 두지 않는다.
 * 스키마는 `app/schemas/` 에 내보내 커밋한다(마이그레이션 시험용).
 */
@Database(
    entities = [
        MetaEntity::class,
        ImportRecordEntity::class,
        PlaceEntity::class,
        VisitEntity::class,
        ActivityEntity::class,
        PathPointEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun metaDao(): MetaDao
    abstract fun importRecordDao(): ImportRecordDao
    abstract fun placeDao(): PlaceDao
    abstract fun visitDao(): VisitDao
    abstract fun activityDao(): ActivityDao
    abstract fun pathPointDao(): PathPointDao
    abstract fun summaryDao(): SummaryDao

    /**
     * 한 파일 가져오기 = **한 트랜잭션**. [block] 안에서 [Merger] 로 합치고, 예외·취소로 빠져나가면 통째로 되돌아간다(반쯤 들어간 상태가 없다).
     * 백그라운드 스레드에서 부른다. [importId] 는 이 가져오기의 `import_record.id` 다.
     */
    fun <R> mergeImport(importId: String, clock: () -> Long = System::currentTimeMillis, ids: UuidV7 = UuidV7.shared, block: (Merger) -> R): R =
        runInTransactionKeepingCause {
            val merger = Merger(
                importId,
                VisitMergeTable(visitDao(), placeDao(), ids),
                ActivityMergeTable(activityDao(), ids),
                PathPointMergeTable(pathPointDao()),
                clock,
            )
            block(merger)
        }

    /**
     * [runInTransaction] 과 같되, **안에서 난 첫 예외를 그대로 던진다.** 저장공간이 차면(`SQLITE_FULL`) SQLite 가 스스로 되돌리고,
     * 이어진 `endTransaction` 의 `cannot rollback - no transaction is active` 가 원래 예외를 덮어써 「공간이 모자람」을 알 수 없게 된다.
     * 확정하다 난 예외(안에서는 아무 일도 없었다)는 그대로 나간다. 뒤에 난 예외는 원래 것에 딸려 둔다.
     */
    fun <R> runInTransactionKeepingCause(block: () -> R): R {
        var first: Throwable? = null
        try {
            return runInTransaction(
                Callable {
                    try {
                        block()
                    } catch (t: Throwable) {
                        first = t
                        throw t
                    }
                },
            )
        } catch (t: Throwable) {
            val original = first ?: throw t
            if (original !== t) original.addSuppressed(t)
            throw original
        }
    }

    /**
     * WAL 파일을 비운다(`PRAGMA wal_checkpoint(TRUNCATE)`). 한 파일 가져오기는 한 트랜잭션이라 WAL 이 그 크기만큼 자란다.
     * 커밋한 뒤에도, **되돌린 뒤에도**(파일은 줄지 않는다) 불러 디스크를 돌려준다.
     * 다른 연결이 읽는 중이면 다 비우지 못할 수 있다(오류가 아니다). 트랜잭션 밖의 백그라운드 스레드에서 부른다.
     */
    fun checkpointTruncate() {
        openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
    }

    /**
     * 「기기 안 데이터 전부 지우기」: 모든 표를 비운다. `ownerId` 도 함께 지워진다(새로 설치한 것과 같다 — 다음에 [MetaStore.ownerId] 가 새로 만든다).
     * 트랜잭션 안에서 부르지 않는다. 메인 스레드에서 부르지 않는다.
     */
    fun wipeAllData() = clearAllTables()

    companion object {
        const val FILE_NAME = "handprint.db"

        fun create(context: Context): AppDatabase = Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, FILE_NAME).build()
    }
}
