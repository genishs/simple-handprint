package com.sgshs.simple.handprint.data

import android.database.sqlite.SQLiteFullException
import android.system.ErrnoException
import android.system.OsConstants

/* 「빈 공간이 모자람」의 판정. 가져오기와 되살리기가 같이 쓴다. */

/** 남은 공간이 이보다 적으면, 쓰다 난 오류는 공간 때문으로 본다. */
internal const val LOW_SPACE_BYTES = 16L * 1024 * 1024

/** 원인 사슬에 `SQLITE_FULL` 이 있다. */
internal fun Throwable.isDatabaseFull(): Boolean = causes().any { it is SQLiteFullException }

/** 원인 사슬에 `SQLITE_FULL` 이나 `ENOSPC` 가 있다. */
internal fun Throwable.isNoSpace(): Boolean = causes().any { it is SQLiteFullException || (it is ErrnoException && it.errno == OsConstants.ENOSPC) }

/**
 * **이 앱이 파일을 만들거나 쓰다가** 난 예외 [error] 가 공간 때문인가. 고른 파일을 읽다가 난 예외에는 쓰지 않는다
 * (제공자의 오류를 폰의 공간 부족이라 부르게 된다).
 * [isNoSpace] 이거나 [freeBytes] 가 거의 없음 — 폴더를 만들 자리조차 없으면 그다음의 파일 만들기는 `ENOENT` 로 실패한다.
 */
internal fun isWriteOutOfSpace(error: Throwable, freeBytes: () -> Long): Boolean = error.isNoSpace() || freeBytes() < LOW_SPACE_BYTES

private fun Throwable.causes(): Sequence<Throwable> = generateSequence(this) { it.cause }.take(8)
