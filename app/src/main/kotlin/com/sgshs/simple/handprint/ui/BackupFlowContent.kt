package com.sgshs.simple.handprint.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sgshs.simple.handprint.R
import com.sgshs.simple.handprint.backup.BackupFailure
import com.sgshs.simple.handprint.backup.BackupProgress
import com.sgshs.simple.handprint.backup.BackupResult
import com.sgshs.simple.handprint.backup.BackupStep
import com.sgshs.simple.handprint.backup.RestoreError
import com.sgshs.simple.handprint.backup.RestorePreview
import com.sgshs.simple.handprint.backup.RestoreProgress
import com.sgshs.simple.handprint.backup.RestoreResult

/*
 * 백업 만들기·확인·미리 보기·되살리기의 화면(docs/tech/0.2-plan.md 「화면과 문구」). **상태마다 화면이 비지 않게 하는 가장 단순한 모양이다** —
 * 글의 배치와 꾸밈은 0.2 T6 에서 다듬는다.
 */

/** 진행 중이라는 알림은 한 번만 읽게 하고, 퍼센트가 바뀔 때마다 다시 읽지는 않는다. */
@Composable
private fun Working(text: String, fraction: Float?) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (fraction != null) {
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun PrimaryButton(text: Int, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(stringResource(text)) }
}

@Composable
private fun SecondaryButton(text: Int, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(stringResource(text)) }
}

@Composable
private fun Notice(text: String) {
    Text(text, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

/** 「저장 전」. */
@Composable
internal fun BackupReadyContent(onChooseTarget: () -> Unit, onCancel: () -> Unit) {
    Text(stringResource(R.string.backup_intro))
    Text(stringResource(R.string.backup_privacy))
    PrimaryButton(R.string.backup_choose_target, onChooseTarget)
    SecondaryButton(R.string.import_cancel, onCancel)
}

/** 만드는 중·확인하는 중. 「취소하는 중」이면 취소 대신 「나가기」다(제공자가 응답하지 않으면 끝나지 않을 수 있다). */
@Composable
internal fun BackingUpContent(progress: BackupProgress, cancelling: Boolean, onCancel: () -> Unit, onLeave: () -> Unit) {
    val text = when {
        cancelling -> stringResource(R.string.working_cancelling)
        progress.step == BackupStep.CONFIRMING -> stringResource(R.string.backup_confirming)
        else -> stringResource(R.string.backup_creating)
    }
    Working(text, if (cancelling) null else progress.fraction)
    CancelOrLeave(cancelling, onCancel, onLeave)
}

@Composable
internal fun CheckingContent(progress: RestoreProgress, cancelling: Boolean, onCancel: () -> Unit, onLeave: () -> Unit) {
    Working(
        stringResource(if (cancelling) R.string.working_cancelling else R.string.restore_checking),
        if (cancelling) null else progress.fraction,
    )
    CancelOrLeave(cancelling, onCancel, onLeave)
}

@Composable
private fun CancelOrLeave(cancelling: Boolean, onCancel: () -> Unit, onLeave: () -> Unit) {
    if (cancelling) {
        Text(stringResource(R.string.working_blocks_others))
        SecondaryButton(R.string.working_leave, onLeave)
    } else {
        SecondaryButton(R.string.import_cancel, onCancel)
    }
}

@Composable
internal fun RestoringContent(progress: RestoreProgress, cancelling: Boolean, onCancel: () -> Unit) {
    Working(
        stringResource(if (cancelling) R.string.working_cancelling else R.string.restore_running),
        if (cancelling) null else progress.fraction,
    )
    if (!cancelling) SecondaryButton(R.string.import_cancel, onCancel)
}

@Composable
internal fun PreviewContent(preview: RestorePreview, onRestore: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val res = context.resources
    Text(stringResource(R.string.preview_made_at, dateLabel(context, DisplayFormat.deviceDate(preview.createdAtUtcMs))))
    preview.range?.let { Text(periodLabel(context, it, R.string.history_period)) }
    val inFile = preview.inFile
    Text(Labels.counts(res, inFile.visits, inFile.activities, inFile.pathPoints))
    if (preview.differentOwner) Text(stringResource(R.string.preview_different_owner), color = MaterialTheme.colorScheme.error)

    val comparison = preview.comparison
    val toAdd = preview.toAdd.total
    if (toAdd > 0) Text(res.plural(R.plurals.preview_to_add, toAdd, count(toAdd)))
    if (comparison != null) {
        if (comparison.allPhoneRecordsInFile) {
            Text(stringResource(R.string.preview_all_in_file))
        } else {
            val onlyOnPhone = comparison.onlyOnPhone.total
            if (onlyOnPhone > 0) Text(res.plural(R.plurals.preview_only_on_phone, onlyOnPhone, count(onlyOnPhone)))
            val changed = comparison.changedOnPhone
            if (changed > 0) Text(res.plural(R.plurals.preview_changed, changed, count(changed)))
        }
    }
    if (toAdd > 0) PrimaryButton(R.string.preview_restore, onRestore)
    SecondaryButton(R.string.import_close, onClose)
}

/** 백업 만들기의 끝. [BackupResult.Completed] 만 「백업했습니다」다. */
@Composable
internal fun BackupEndContent(result: BackupResult, onPickFile: () -> Unit) {
    when (result) {
        is BackupResult.Completed -> {
            val c = result.counts
            Notice(stringResource(R.string.backup_done_counts, count(c.visits), count(c.activities), count(c.pathPoints)))
            Text(stringResource(R.string.backup_done_drive))
            PrimaryButton(R.string.backup_open_saved, onPickFile)
        }
        BackupResult.Unverified -> {
            Notice(stringResource(R.string.backup_unverified_body))
            PrimaryButton(R.string.backup_open_saved, onPickFile)
        }
        is BackupResult.Failed -> {
            Notice(stringResource(if (result.reason == BackupFailure.OWN_INBOX) R.string.backup_own_inbox else R.string.backup_failed_body))
            LeftoverLines(result.mayHaveLeftover, result.overwroteExisting)
        }
        is BackupResult.Cancelled -> {
            Notice(stringResource(R.string.backup_cancelled_body))
            LeftoverLines(result.mayHaveLeftover, result.overwroteExisting)
        }
    }
}

@Composable
private fun LeftoverLines(mayHaveLeftover: Boolean, overwroteExisting: Boolean) {
    if (overwroteExisting) Text(stringResource(R.string.backup_overwrote), color = MaterialTheme.colorScheme.error)
    if (mayHaveLeftover) Text(stringResource(R.string.backup_leftover))
}

@Composable
internal fun RestoredContent(result: RestoreResult, onOpenCalendar: () -> Unit) {
    val added = result.added
    Notice(stringResource(R.string.restore_done_body, count(added.visits), count(added.activities), count(added.pathPoints)))
    if (added.total > 0) PrimaryButton(R.string.result_open_calendar, onOpenCalendar)
}

/** 확인·되살리기가 안 된 이유의 안내. 어느 쪽이든 기록은 바뀌지 않았다. */
@Composable
internal fun RestoreErrorContent(error: RestoreError) {
    Notice(
        stringResource(
            when (error) {
                RestoreError.NOT_OURS -> R.string.restore_not_ours
                RestoreError.TOO_NEW -> R.string.restore_too_new
                RestoreError.BROKEN -> R.string.restore_broken
                RestoreError.TOO_LARGE -> R.string.restore_too_large
                RestoreError.NO_SPACE -> R.string.restore_no_space
                RestoreError.IO -> R.string.import_cannot_open
                RestoreError.OTHER -> R.string.restore_other
            },
        ),
    )
}
