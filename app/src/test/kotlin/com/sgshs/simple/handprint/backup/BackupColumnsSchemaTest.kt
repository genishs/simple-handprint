package com.sgshs.simple.handprint.backup

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sgshs.simple.handprint.core.backup.BackupColumns
import com.sgshs.simple.handprint.data.AppDatabase
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 열 빠짐 검사(0.2-plan.md T3): 커밋된 스키마(`app/schemas/…/1.json`)의 모든 표·열이 「파일에 있음」이거나 「일부러 뺀 것」이다.
 * 열이 늘면 이 시험이 깨진다. 값이 실제로 옮겨지는지는 [BackupRunnerTest] 가 열마다 견준다.
 */
@RunWith(AndroidJUnit4::class)
class BackupColumnsSchemaTest {
    @Test
    fun everyColumnOfTheSchemaIsEitherInTheFileOrDeliberatelyLeftOut() {
        // 단위 시험의 작업 폴더는 모듈 폴더(app/)다.
        val text = File("schemas/${AppDatabase::class.java.name}/1.json").readText()
        val entities = JSONObject(text).getJSONObject("database").getJSONArray("entities")
        val columns = HashMap<String, Set<String>>()
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val fields = entity.getJSONArray("fields")
            columns[entity.getString("tableName")] = (0 until fields.length()).map { fields.getJSONObject(it).getString("columnName") }.toSet()
        }
        // meta 는 ownerId 만 manifest 로 간다.
        columns.remove("meta")
        assertEquals(columns.keys, BackupColumns.FILE.keys)
        assertEquals(columns.keys, BackupColumns.EXCLUDED.keys)
        for ((table, all) in columns) {
            assertEquals(table, all, BackupColumns.FILE.getValue(table).toSet() + BackupColumns.EXCLUDED.getValue(table))
            assertTrue(table, BackupColumns.FILE.getValue(table).none { it in BackupColumns.EXCLUDED.getValue(table) })
        }
    }
}
