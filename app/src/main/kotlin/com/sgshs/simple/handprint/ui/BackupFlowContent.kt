package com.sgshs.simple.handprint.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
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
 * 백업 만들기·확인·미리 보기·되살리기의 화면(docs/tech/0.2-plan.md 「화면과 문구」). 한 화면에 할 일 하나, 글은 한두 문장이다.
 * 끝난 모양(완료·확인 못 함·실패·취소)은 색만이 아니라 **기호와 제목**으로 가른다([StatusMark]).
 */

/** 화면 맨 위의 표시. 기호가 서로 달라 색을 못 보아도 갈린다. 뜻은 제목이 말하므로 화면 읽기 도구는 건너뛴다. */
internal enum class Mark(val symbol: String) { DONE("✓"), UNSURE("?"), PROBLEM("!"), STOPPED("×") }

@Composable
internal fun StatusMark(mark: Mark, size: Dp = 56.dp) {
    val scheme = MaterialTheme.colorScheme
    val (fill, ink, edge) = when (mark) {
        Mark.DONE -> Triple(scheme.primary, scheme.onPrimary, scheme.primary)
        Mark.PROBLEM -> Triple(scheme.errorContainer, scheme.onErrorContainer, scheme.error)
        Mark.UNSURE -> Triple(scheme.surface, scheme.onSurface, scheme.onSurface)
        Mark.STOPPED -> Triple(scheme.surfaceVariant, scheme.onSurfaceVariant, scheme.outline)
    }
    Box(
        modifier = Modifier.size(size).background(fill, CircleShape).border(2.dp, edge, CircleShape)
            .clearAndSetSemantics { testTag = "mark-" + mark.name.lowercase() },
        contentAlignment = Alignment.Center,
    ) {
        // 글꼴을 키워도 원을 넘지 않게 크기를 dp 로 둔다(읽을 글이 아니라 그림이다).
        val symbolSize = with(LocalDensity.current) { (size * 0.55f).toSp() }
        Text(mark.symbol, color = ink, fontSize = symbolSize, lineHeight = symbolSize, fontWeight = FontWeight.Bold)
    }
}

/** 기호와 한 문장. */
@Composable
private fun MarkedLine(mark: Mark, text: String, style: TextStyle) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        StatusMark(mark, 28.dp)
        Text(text, style = style, modifier = Modifier.weight(1f))
    }
}

/** 진행 중이라는 알림은 한 번만 읽게 하고, 퍼센트가 바뀔 때마다 다시 읽지는 않는다. */
@Composable
private fun Working(text: String, fraction: Float?) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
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
    Text(stringResource(R.string.backup_intro), style = MaterialTheme.typography.titleMedium)
    // 암호가 없다는 줄은 눈에 들어와야 한다: 테두리와 표시를 둔다.
    Card(
        modifier = Modifier.fillMaxWidth().testTag("backup-privacy"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.error),
    ) {
        Box(modifier = Modifier.padding(16.dp)) {
            MarkedLine(Mark.PROBLEM, stringResource(R.string.backup_privacy), MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold))
        }
    }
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
internal fun CancelOrLeave(cancelling: Boolean, onCancel: () -> Unit, onLeave: () -> Unit) {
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

/**
 * 미리 보기: **이 파일이 무엇인가 → 무엇이 더해지나 → 되살리기**. 되살릴 것(더할 기록·채울 이름)이 없으면 단추를 숨기고, 「모두 있습니다」 또는
 * 「폰에만 있는 기록·바뀐 기록」 문장이 주인공이 된다(앱을 지우기 전에 확인하는 사람이 보는 화면이다).
 */
@Composable
internal fun PreviewContent(preview: RestorePreview, onRestore: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val res = context.resources
    Card(modifier = Modifier.fillMaxWidth().testTag("preview-file")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.preview_made_at, dateLabel(context, DisplayFormat.deviceDate(preview.createdAtUtcMs))), style = MaterialTheme.typography.titleMedium)
            preview.range?.let { Text(periodLabel(context, it, R.string.history_period)) }
            val inFile = preview.inFile
            Text(Labels.counts(res, inFile.visits, inFile.activities, inFile.pathPoints))
        }
    }
    if (preview.differentOwner) MarkedLine(Mark.PROBLEM, stringResource(R.string.preview_different_owner), MaterialTheme.typography.bodyLarge)

    val comparison = preview.comparison
    val toAdd = preview.toAdd.total
    if (toAdd > 0) Text(res.plural(R.plurals.preview_to_add, toAdd, count(toAdd)), style = MaterialTheme.typography.titleMedium)
    val toFill = preview.namesToFill
    if (toFill > 0) {
        Text(res.plural(R.plurals.preview_names_to_fill, toFill, count(toFill)), style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("preview-names-fill"))
    }
    // 되살릴 것이 없으면 견준 결과가 이 화면의 답이다: 크게, 표시와 함께 보인다.
    val verdictStyle = if (preview.canRestore) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleLarge
    if (comparison != null) {
        if (comparison.allPhoneRecordsInFile) {
            // 채울 이름이 있으면 폰과 파일의 이름이 다른 것이라 「모두 있습니다」를 말하지 않는다.
            if (toFill == 0L) {
                if (toAdd > 0) Text(stringResource(R.string.preview_all_in_file), style = verdictStyle)
                else MarkedLine(Mark.DONE, stringResource(R.string.preview_all_in_file), verdictStyle)
            }
        } else {
            val onlyOnPhone = comparison.onlyOnPhone.total
            if (onlyOnPhone > 0) MarkedLine(Mark.PROBLEM, res.plural(R.plurals.preview_only_on_phone, onlyOnPhone, count(onlyOnPhone)), verdictStyle)
            val changed = comparison.changedOnPhone
            if (changed > 0) MarkedLine(Mark.PROBLEM, res.plural(R.plurals.preview_changed, changed, count(changed)), verdictStyle)
            val names = comparison.namesNotInFile
            if (names > 0) MarkedLine(Mark.PROBLEM, res.plural(R.plurals.preview_names_not_in_file, names, count(names)), verdictStyle)
        }
    } else if (toAdd == 0L) {
        Text(stringResource(R.string.preview_nothing), style = verdictStyle)
    }
    if (preview.canRestore) PrimaryButton(R.string.preview_restore, onRestore)
    SecondaryButton(R.string.import_close, onClose)
}

/** 백업 만들기의 끝. [BackupResult.Completed] 만 「백업했습니다」다. */
@Composable
internal fun BackupEndContent(result: BackupResult, onPickFile: () -> Unit) {
    when (result) {
        is BackupResult.Completed -> {
            val c = result.counts
            StatusMark(Mark.DONE)
            Notice(stringResource(R.string.backup_done_counts, count(c.visits), count(c.activities), count(c.pathPoints)))
            Text(stringResource(R.string.backup_done_drive), style = MaterialTheme.typography.bodySmall)
            PrimaryButton(R.string.backup_open_saved, onPickFile)
        }
        BackupResult.Unverified -> {
            StatusMark(Mark.UNSURE)
            Notice(stringResource(R.string.backup_unverified_body))
            PrimaryButton(R.string.backup_open_saved, onPickFile)
        }
        is BackupResult.Failed -> {
            StatusMark(Mark.PROBLEM)
            Notice(stringResource(if (result.reason == BackupFailure.OWN_INBOX) R.string.backup_own_inbox else R.string.backup_failed_body))
            LeftoverLines(result.mayHaveLeftover, result.overwroteExisting)
        }
        is BackupResult.Cancelled -> {
            StatusMark(Mark.STOPPED)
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
    val filled = result.namesFilled
    StatusMark(Mark.DONE)
    // 이름만 채웠으면 0건짜리 줄은 두지 않는다.
    if (added.total > 0 || filled == 0L) {
        Notice(stringResource(R.string.restore_done_body, count(added.visits), count(added.activities), count(added.pathPoints)))
    }
    if (filled > 0) Notice(LocalContext.current.resources.plural(R.plurals.restore_done_names, filled, count(filled)))
    if (added.total > 0) PrimaryButton(R.string.result_open_calendar, onOpenCalendar)
}

/** 확인·되살리기가 안 된 이유의 안내. 어느 쪽이든 기록은 바뀌지 않았다. */
@Composable
internal fun RestoreErrorContent(error: RestoreError) {
    StatusMark(Mark.PROBLEM)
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
