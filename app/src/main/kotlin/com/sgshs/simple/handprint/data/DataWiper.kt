package com.sgshs.simple.handprint.data

import com.sgshs.simple.handprint.importer.OriginalCopies
import com.sgshs.simple.handprint.map.MapCacheCleaner
import java.io.File

/**
 * 「기기 안 데이터 전부 지우기」(0.1-plan.md T8, 인수 기준 14). 이 앱이 기기 안에 둔 것을 모두 지운다.
 *
 * - DB 의 모든 표(`meta`·`import_record`·`place`·`visit`·`activity`·`path_point`) — `ownerId` 도 함께 지워진다.
 * - 원본 gzip 사본과 쓰다 만 임시 파일([OriginalCopies.deleteAll]).
 * - 지도 캐시([mapCaches]): OSM 타일 디스크 캐시, WebView 의 HTTP 캐시(지형 타일)와 저장소. 「본 지역」이 남는 곳이라 같이 지운다(decisions.md 9절 「타일 캐시」).
 *   설정(「지도 표시」 스위치·안내 확인 여부)은 기록이 아니라 지우지 않는다.
 * - 그 밖의 앱 데이터: [extraDirs](앱 캐시 폴더·받은 파일함·백업 임시 폴더)의 내용.
 *
 * 구글 타임라인·사용자의 내보내기 파일·드라이브(스토어 등록 뒤 계획)에는 손대지 않는다. **지운 뒤 확인한다**([WipeReport]): 남은 행·파일이 있으면 화면이 그대로 알린다.
 * 백그라운드 스레드에서 부른다. 가져오기가 도는 중에는 부르지 않는다([com.sgshs.simple.handprint.importer.ImportEntry.startWipe] 가 가른다).
 */
class DataWiper(
    private val db: AppDatabase,
    private val originals: OriginalCopies,
    private val extraDirs: List<File> = emptyList(),
    private val mapCaches: MapCacheCleaner? = null,
) {
    fun wipe(): WipeReport {
        db.wipeAllData()
        originals.deleteAll()
        // 지도 캐시는 앱 캐시 폴더 안에 있으니 폴더를 쓸어 내기 전에 먼저 닫고 지운다(열린 캐시 밑의 파일을 지우지 않는다).
        mapCaches?.clearMapCaches()
        for (dir in extraDirs) dir.listFiles()?.forEach { it.deleteRecursively() }
        return verify()
    }

    /** 지운 뒤 남은 것을 센다. 값은 없고 개수뿐이다. */
    fun verify(): WipeReport {
        val rows = db.metaDao().count() + db.importRecordDao().count() + db.placeDao().count() +
            db.visitDao().count() + db.activityDao().count() + db.pathPointDao().count()
        val copies = originals.fileCount()
        val others = extraDirs.sumOf { d -> d.listFiles()?.size ?: 0 }
        return WipeReport(rowsLeft = rows, copiesLeft = copies, otherFilesLeft = others)
    }
}

/** 전부 지우기 뒤 남은 것의 개수. 셋이 모두 0 이면 깨끗하다. */
data class WipeReport(val rowsLeft: Long, val copiesLeft: Int, val otherFilesLeft: Int) {
    val clean: Boolean get() = rowsLeft == 0L && copiesLeft == 0 && otherFilesLeft == 0
}
