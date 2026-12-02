package com.sgshs.simple.handprint.core.merge

import com.sgshs.simple.handprint.core.id.UuidV7
import com.sgshs.simple.handprint.core.parse.Activity
import com.sgshs.simple.handprint.core.parse.PathPoint
import com.sgshs.simple.handprint.core.parse.Visit

/**
 * [MergeTable] 의 메모리 구현. DB 대신 키 → 행 맵(삽입 순서 = rowid 순서)으로 합치기 규칙만 시험한다.
 * 진짜 SQLite 위에서는 `:app` 의 `MergeDbTest`(따로 쓴 시나리오)와 `MergeDifferentialTest`(이 메모리 표를 기준 구현으로 두고 난수 시나리오를 나란히 넣는다)가 본다.
 * `:app` 의 시험도 이 파일을 소스로 쓴다(`core/build.gradle.kts` 의 `src/testShared`).
 */
class InMemoryTable<K : Any, T : Any>(private val keyOf: (T) -> K) : MergeTable<T> {
    class Row<T>(
        val id: String,
        var value: T,
        val firstImportId: String,
        var lastImportId: String,
        val createdAt: Long,
        var updatedAt: Long,
        var deletedAt: Long? = null,
    )

    private val ids = UuidV7()
    val rows = LinkedHashMap<K, Row<T>>()

    val size: Int get() = rows.size
    val values: List<T> get() = rows.values.map { it.value }

    operator fun get(item: T): Row<T>? = rows[keyOf(item)]

    /** 앱 안에서 지운 기록(`deletedAt`)을 흉내 낸다. */
    fun markDeleted(item: T, nowMs: Long = 1L) {
        rows.getValue(keyOf(item)).deletedAt = nowMs
    }

    override fun insertIfAbsent(item: T, importId: String, nowMs: Long): Boolean {
        val key = keyOf(item)
        if (rows.containsKey(key)) return false
        rows[key] = Row(ids.next().toString(), item, importId, importId, nowMs, nowMs)
        return true
    }

    override fun find(item: T): ExistingRow<T>? = rows[keyOf(item)]?.let { ExistingRow(it.lastImportId, it.deletedAt != null, it.value) }

    override fun touch(item: T, importId: String) {
        rows.getValue(keyOf(item)).lastImportId = importId
    }

    override fun update(item: T, importId: String, nowMs: Long) {
        val r = rows.getValue(keyOf(item))
        r.value = item
        r.lastImportId = importId
        r.updatedAt = nowMs
    }
}

/** 세 종류의 메모리 표와 그 위에서 가져오기를 돌리는 도구. */
class InMemoryDb {
    val visits = InMemoryTable<VisitKey, Visit> { it.mergeKey() }
    val activities = InMemoryTable<ActivityKey, Activity> { it.mergeKey() }
    val pathPoints = InMemoryTable<PathPointKey, PathPoint> { it.mergeKey() }
    private var importNo = 0
    var clockMs = 1_000L

    /** 가져오기 하나(= 새 [Merger])를 만들어 [body] 를 돌리고 건수를 돌려 준다. */
    fun import(body: (Merger) -> Unit): Merger {
        val m = Merger("import-${++importNo}", visits, activities, pathPoints) { clockMs++ }
        body(m)
        return m
    }

    val lastImportId: String get() = "import-$importNo"
}
