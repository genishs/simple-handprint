package com.sgshs.simple.handprint.core.merge

/**
 * 합치기가 한 종류의 기록(visit·activity·path point)을 읽고 쓰는 곳. DB(Room)가 구현하고, 시험은 메모리 구현으로 규칙만 시험한다.
 * 모든 메서드는 **한 가져오기의 한 트랜잭션 안**에서 불린다(decisions.md 6절 「구현」).
 */
interface MergeTable<T : Any> {
    /**
     * `INSERT OR IGNORE`: 키가 없으면 새 행(새 UUID v7, `firstImportId = lastImportId = importId`)을 넣고 `true`,
     * 키가 이미 있으면 아무것도 바꾸지 않고 `false`.
     */
    fun insertIfAbsent(item: T, importId: String, nowMs: Long): Boolean

    /** 키로 기존 행을 찾는다(UNIQUE 색인). 없으면 `null`. [insertIfAbsent] 가 `false` 였으면 반드시 있다. */
    fun find(item: T): ExistingRow<T>?

    /** `lastImportId` 만 [importId] 로 고친다. 값·`updatedAt`·`deletedAt`·`id` 는 그대로다. */
    fun touch(item: T, importId: String)

    /** 값 열을 [item] 으로 고치고 `lastImportId`·`updatedAt` 을 갱신한다. **`id`·`firstImportId`·`createdAt`·`deletedAt` 은 그대로다.** */
    fun update(item: T, importId: String, nowMs: Long)
}

/** [MergeTable.find] 의 결과. [value] 는 저장된 값을 파서가 내는 모양으로 되살린 것이다. */
class ExistingRow<T>(val lastImportId: String, val deleted: Boolean, val value: T)
