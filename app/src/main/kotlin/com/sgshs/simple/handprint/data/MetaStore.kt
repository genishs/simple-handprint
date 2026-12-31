package com.sgshs.simple.handprint.data

import com.sgshs.simple.handprint.core.id.UuidV7
import java.util.concurrent.Callable

/**
 * `meta` 표(설치 때 만든 값). `ownerId` 는 설치 때 만든 UUID v7 이다 — 이메일과 무관하다. 나중(스토어 등록 뒤)에 드라이브 manifest 에 써서
 * 새 폰에서도 같게 한다. 행마다 두지 않는다(decisions.md 5절). 「기기 안 데이터 전부 지우기」는 이것도 지운다.
 */
class MetaStore(private val db: AppDatabase, private val ids: UuidV7 = UuidV7.shared, private val clock: () -> Long = System::currentTimeMillis) {
    /** 있으면 그대로, 없으면 만들어 저장해 돌려 준다. 한 번 정해진 값은 바뀌지 않는다. */
    fun ownerId(): String = db.runInTransaction(
        Callable {
            val dao = db.metaDao()
            dao.get(OWNER_ID) ?: ids.next().toString().also {
                dao.putIfAbsent(MetaEntity(OWNER_ID, it))
                dao.putIfAbsent(MetaEntity(DB_CREATED_AT, clock().toString()))
            }
        },
    )

    /** 마지막으로 **확인까지 끝난** 백업 파일을 만든 때(UTC 밀리초). 한 번도 없으면 `null`. */
    fun lastBackupAt(): Long? = db.metaDao().get(LAST_BACKUP_AT)?.toLongOrNull()

    /**
     * 마지막 백업 파일([lastBackupAt])에 없는 기록이 폰에 있을 수 있는가. 「모두 담고 있다」([noteBackupHoldsAll])고 적힌 때만 `false` 다.
     * 값이 없으면(시각을 견주던 0.2 개발판이 남긴 DB) 알 수 없어 `true` 로 본다: 다음 백업이 값을 적는다.
     */
    fun backupLacksRecords(): Boolean = db.metaDao().get(BACKUP_LACKS_RECORDS) != NOTHING_LACKING

    /** 기록을 더하거나 바꾼 일(가져오기·되살리기·장소 이름 바꾸기)이 **그 트랜잭션 안에서** 부른다. */
    fun noteRecordsChanged() = put(BACKUP_LACKS_RECORDS, SOMETHING_LACKING)

    /** [madeAtUtcMs] 에 만든 파일이 지금 폰의 기록을 모두 담고 있다: 그 파일이 마지막 백업이다. 트랜잭션 안에서 부른다. */
    fun noteBackupHoldsAll(madeAtUtcMs: Long) {
        put(LAST_BACKUP_AT, madeAtUtcMs.toString())
        put(BACKUP_LACKS_RECORDS, NOTHING_LACKING)
    }

    fun dbCreatedAt(): Long? = db.metaDao().get(DB_CREATED_AT)?.toLongOrNull()

    /** 있으면 바꾸고 없으면 넣는다. */
    fun put(key: String, value: String) = db.metaDao().put(MetaEntity(key, value))

    /** 없으면 아무 일도 없다. */
    fun remove(key: String) = db.metaDao().delete(key)

    /** 저장된 경로 점의 날짜에 적용한 규칙([PATH_OFFSET_RULE_VERSION]). 0.1 이 만든 DB 에는 없다. */
    fun pathOffsetRule(): String? = db.metaDao().get(PATH_OFFSET_RULE)

    companion object {
        const val LAST_BACKUP_AT = "lastBackupAt"
        const val BACKUP_LACKS_RECORDS = "backupLacksRecords"
        const val OWNER_ID = "ownerId"
        const val DB_CREATED_AT = "dbCreatedAt"
        const val PATH_OFFSET_RULE = "pathOffsetRule"

        private const val NOTHING_LACKING = "0"
        private const val SOMETHING_LACKING = "1"
    }
}
