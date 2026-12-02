package com.sgshs.simple.handprint.ui

import android.content.res.Resources
import androidx.annotation.StringRes
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.core.parse.ExportFormat
import com.sgshs.simple.handprint.data.ImportRecordEntity
import com.sgshs.simple.handprint.data.ImportStatus
import java.util.Locale

/**
 * 받은 열거 문자열을 한국어 이름으로 바꾸는 표와 시각·시간·거리 문구(decisions.md 5절 「열거값」).
 * 데이터에는 **받은 문자열 그대로** 있고, 표에 없는 값(구글이 값을 늘린 경우)은 「기타」로 보인다.
 */
object Labels {
    @StringRes
    fun visitType(semanticType: String?): Int = when (semanticType) {
        "HOME" -> R.string.type_home
        "WORK" -> R.string.type_work
        "INFERRED_HOME" -> R.string.type_inferred_home
        "INFERRED_WORK" -> R.string.type_inferred_work
        "SEARCHED_ADDRESS" -> R.string.type_searched_address
        "UNKNOWN", null -> R.string.type_unknown
        else -> R.string.type_other
    }

    @StringRes
    fun activityMode(mode: String?): Int = when (mode) {
        "WALKING" -> R.string.mode_walking
        "IN_PASSENGER_VEHICLE" -> R.string.mode_car
        "IN_SUBWAY" -> R.string.mode_subway
        "IN_BUS" -> R.string.mode_bus
        "IN_TRAIN" -> R.string.mode_train
        "CYCLING" -> R.string.mode_cycling
        "MOTORCYCLING" -> R.string.mode_motorcycling
        "FLYING" -> R.string.mode_flying
        "IN_FERRY" -> R.string.mode_ferry
        "UNKNOWN_ACTIVITY_TYPE", null -> R.string.mode_unknown
        else -> R.string.mode_other
    }

    /**
     * 방문의 계층 표시. `hierarchyLevel` 이 `-1` 이면 「모름」이다 — 파일에 값이 없던 방문이다(decisions.md 6절). 0 과 1 은 같은 시각의 겹친 방문을 가르는 표시다.
     */
    fun level(res: Resources, hierarchyLevel: Int): String =
        if (hierarchyLevel < 0) res.getString(R.string.day_level_unknown) else res.getString(R.string.day_level, hierarchyLevel)

    /** 「1시간 20분」·「35분」·「1분 미만」. */
    fun duration(res: Resources, durationMs: Long): String {
        val (h, m) = DisplayFormat.hoursMinutes(durationMs)
        return when {
            h > 0 && m > 0 -> res.getString(R.string.day_duration_hm, h, m)
            h > 0 -> res.getString(R.string.day_duration_h, h)
            m > 0 -> res.getString(R.string.day_duration_m, m)
            else -> res.getString(R.string.day_duration_short)
        }
    }

    /** 1km 미만은 m, 이상은 소수 한 자리 km. 거리를 모르면 `null`. */
    fun distance(res: Resources, meters: Double?): String? {
        if (meters == null || meters.isNaN() || meters < 0) return null
        return if (meters < 1000) res.getString(R.string.day_distance_m, String.format(Locale.getDefault(), "%.0f", meters))
        else res.getString(R.string.day_distance_km, String.format(Locale.getDefault(), "%.1f", meters / 1000))
    }

    /**
     * 기록의 현지 시각. 보고 있는 날([shownDate])과 다른 날의 시각이면 앞에 날짜(`12/3`)를 붙이고(자정을 걸친 구간),
     * 기록의 오프셋이 폰의 그 순간 오프셋과 다르면 뒤에 `UTC+9` 를 붙인다(decisions.md 7절).
     */
    fun time(res: Resources, shownDate: Int, utcMs: Long, offsetMin: Int, itemLocalDate: Int): String {
        var text = DisplayFormat.clock(utcMs, offsetMin)
        if (itemLocalDate != shownDate) {
            val shortDate = res.getString(R.string.day_date_short, DisplayFormat.month(itemLocalDate), DisplayFormat.day(itemLocalDate))
            text = res.getString(R.string.day_time_with_date, shortDate, text)
        }
        if (DisplayFormat.differsFromDevice(utcMs, offsetMin)) {
            text = res.getString(R.string.day_time_with_date, text, res.getString(R.string.day_utc_offset, DisplayFormat.offsetLabel(offsetMin)))
        }
        return text
    }
}

/** 가져오기 이력 한 줄의 종류(0.1-plan.md T8, T6 검증 nit 10). */
enum class HistoryKind {
    DONE,
    CANCELLED,

    /** 지원하지 않는 형식(옛 Takeout·아이폰·알 수 없는 JSON). 파이프라인이 FAILED 로 남기고 `formatKind` 를 적는다(decisions.md 8절). */
    UNSUPPORTED,

    /** 읽다 실패했다(깨짐·잘림·입출력·메모리 등). */
    FAILED,
}

/**
 * `import_record` 한 줄이 어느 종류인가. **FAILED 중 미지원 형식은 `formatKind` 가 있고 `DEVICE_EXPORT` 가 아닌 것으로 가른다**
 * (파이프라인이 별도 상태를 늘리지 않고 FAILED + `formatKind` 로 남기기 때문이다, decisions.md 8절).
 * `formatKind` 가 비어 있으면(형식을 알아보기 전에 실패) 그냥 실패다. 모르는 상태 문자열도 실패로 본다.
 */
fun historyKindOf(record: ImportRecordEntity): HistoryKind = when (record.status) {
    ImportStatus.DONE.name -> HistoryKind.DONE
    ImportStatus.CANCELLED.name -> HistoryKind.CANCELLED
    ImportStatus.FAILED.name ->
        if (record.formatKind != null && record.formatKind != ExportFormat.DEVICE_EXPORT.name) HistoryKind.UNSUPPORTED else HistoryKind.FAILED
    else -> HistoryKind.FAILED
}
