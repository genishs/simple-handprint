package com.sgshs.simple.handprint.data

import com.sgshs.simple.handprint.core.place.PlaceName

/** 장소 이름 저장의 끝. 값은 담지 않는다. */
enum class RenameResult {
    /** 바꿨다(지운 것도). */
    SAVED,

    /** 같은 이름이라 아무것도 쓰지 않았다. */
    UNCHANGED,

    /** 그런 장소가 없다(전부 지운 뒤 등). */
    NOT_FOUND,

    /** 다른 일(가져오기·백업·되살리기·지우기)이 도는 중이라 받지 않았다. */
    BUSY,

    /** 쓰다 실패했다. 이름은 이전과 같다. */
    FAILED,
}

/**
 * 장소 [placeId](`place.id`)의 이름을 [input] 으로 바꾼다. 규칙([PlaceName.normalize])을 거친 값이 비면 이름을 지운다.
 * 이름은 되살릴 수 없으면 잃는 기록이라, **같은 트랜잭션에서** 「마지막 백업에 없는 것이 있다」를 남긴다. 바뀐 것이 없으면 아무것도 쓰지 않는다.
 * 백그라운드 스레드에서 부른다. 앱에서는 [com.sgshs.simple.handprint.importer.ImportEntry.rename] 으로만 부른다(「한 번에 하나」).
 */
fun AppDatabase.renamePlace(placeId: String, input: String, now: Long = System.currentTimeMillis()): RenameResult {
    val name = PlaceName.normalize(input)
    return runInTransactionKeepingCause {
        val place = placeDao().byId(placeId)
        when {
            place == null -> RenameResult.NOT_FOUND
            place.userLabel?.ifEmpty { null } == name -> RenameResult.UNCHANGED
            else -> {
                placeDao().setLabel(placeId, name, now)
                MetaStore(this).noteRecordsChanged()
                RenameResult.SAVED
            }
        }
    }
}
