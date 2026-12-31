package com.sgshs.simple.handprint.ui

import android.content.Context
import android.content.res.Resources
import androidx.annotation.StringRes
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.core.parse.ExportFormat
import com.sgshs.simple.handprint.data.ImportRecordEntity
import com.sgshs.simple.handprint.data.ImportStatus
import com.sgshs.simple.handprint.importer.BACKUP_FORMAT_KIND
import java.text.NumberFormat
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

    /** 구글이 장소에 붙인 표시가 있는가(「집」「직장」「검색한 주소」). */
    fun isPlaceMark(semanticType: String?): Boolean = when (semanticType) {
        "HOME", "WORK", "INFERRED_HOME", "INFERRED_WORK", "SEARCHED_ADDRESS" -> true
        else -> false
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

    /** 「1시간 20분」·「35분」·「1분 미만」. 시간·분 각각이 복수형 규칙을 따른다. */
    fun duration(res: Resources, durationMs: Long): String {
        val (h, m) = DisplayFormat.hoursMinutes(durationMs)
        val hours = res.plural(R.plurals.day_duration_h, h.toLong(), h)
        val minutes = res.plural(R.plurals.day_duration_m, m.toLong(), m)
        return when {
            h > 0 && m > 0 -> res.getString(R.string.day_duration_hm, hours, minutes)
            h > 0 -> hours
            m > 0 -> minutes
            else -> res.getString(R.string.day_duration_short)
        }
    }

    /** 1km 미만은 m, 이상은 소수 한 자리 km(숫자 표기는 기기 언어를 따른다: 소수점이 쉼표인 언어도 있다). 거리를 모르면 `null`. */
    fun distance(res: Resources, meters: Double?, locale: Locale = res.configuration.locales[0]): String? {
        if (meters == null || meters.isNaN() || meters < 0) return null
        fun number(value: Double, fraction: Int) = NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = fraction
            maximumFractionDigits = fraction
        }.format(value)
        return if (meters < 1000) res.getString(R.string.day_distance_m, number(meters, 0))
        else res.getString(R.string.day_distance_km, number(meters / 1000, 1))
    }

    /** 요약의 거리: 10km 이상이면 km 정수, 아니면 [distance] 와 같다. */
    fun summaryDistance(res: Resources, meters: Long, locale: Locale = res.configuration.locales[0]): String =
        if (meters >= 10_000) res.getString(R.string.day_distance_km, count(Math.round(meters / 1000.0), locale))
        else distance(res, meters.toDouble(), locale).orEmpty()

    /** 요약의 머문 시간: 10시간 이상이면 시간 정수(분은 버린다), 아니면 [duration] 과 같다. */
    fun summaryStay(res: Resources, stayMs: Long, locale: Locale = res.configuration.locales[0]): String {
        val hours = stayMs / 3_600_000
        return if (hours >= 10) res.plural(R.plurals.summary_hour_count, hours, count(hours, locale)) else duration(res, stayMs)
    }

    /** 「방문 N건 · 이동 N건 · 경로 점 N개」 한 줄(홈의 합계·하루 요약). 세 건수가 각각 복수형 규칙을 따른다. */
    fun counts(res: Resources, visits: Long, activities: Long, pathPoints: Long, locale: Locale = res.configuration.locales[0]): String =
        res.getString(
            R.string.counts_summary,
            res.plural(R.plurals.count_visits, visits, count(visits, locale)),
            res.plural(R.plurals.count_activities, activities, count(activities, locale)),
            res.plural(R.plurals.count_path_points, pathPoints, count(pathPoints, locale)),
        )

    /**
     * 기록의 현지 시각. 보고 있는 날([shownDate])과 다른 날의 시각이면 앞에 날짜(「12. 3.」·「12/3」)를 붙이고(자정을 걸친 구간),
     * 기록의 오프셋이 폰의 그 순간 오프셋과 다르면 뒤에 `UTC+9` 를 붙인다(decisions.md 7절).
     */
    fun time(context: Context, shownDate: Int, utcMs: Long, offsetMin: Int, itemLocalDate: Int): String {
        val style = context.displayStyle()
        val res = context.resources
        var text = DisplayFormat.clock(utcMs, offsetMin, style.locale, style.is24Hour)
        if (itemLocalDate != shownDate) {
            text = res.getString(R.string.day_time_with_date, DisplayFormat.shortDate(itemLocalDate, style.locale), text)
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
 * 백업 되살리기의 실패([BACKUP_FORMAT_KIND])도 그냥 실패다 — 「지원하지 않는 형식」이 아니다.
 */
fun historyKindOf(record: ImportRecordEntity): HistoryKind = when (record.status) {
    ImportStatus.DONE.name -> HistoryKind.DONE
    ImportStatus.CANCELLED.name -> HistoryKind.CANCELLED
    ImportStatus.FAILED.name ->
        if (record.formatKind != null && record.formatKind != ExportFormat.DEVICE_EXPORT.name && record.formatKind != BACKUP_FORMAT_KIND) {
            HistoryKind.UNSUPPORTED
        } else {
            HistoryKind.FAILED
        }
    else -> HistoryKind.FAILED
}
