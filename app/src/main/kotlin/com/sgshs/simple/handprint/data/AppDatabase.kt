package com.sgshs.simple.handprint.data

import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.RoomDatabase

/**
 * 골격 확인용 자리표시 엔터티. KSP 가 Room 코드를 만드는지 보려고 둔다.
 * T5 에서 decisions.md 5절의 실제 스키마(DB 버전 1, 스키마 내보내기)로 바꾼다.
 */
@Entity(tableName = "placeholder")
data class PlaceholderEntity(
    @PrimaryKey val id: Long,
)

@Database(entities = [PlaceholderEntity::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase()
