package com.sgshs.simple.handprint.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.sgshs.simple.handprint.R

/**
 * 「이 앱이 하는 일」(0.1-plan.md T9d): 무엇을 하고, 어떻게 쓰고, 기록이 어디에 있는지를 여섯 항목으로 짧게 설명한다.
 * 처음 실행 때 저절로 띄우지 않는다. 홈과 정보 화면의 링크로만 온다.
 *
 * 처음 보이는 글은 한눈에 읽히게 짧게 두고, 나머지는 접힌 「더 자세히」에 둔다(같은 말을 되풀이하지 않는다).
 * 「원본」(3번)과 「폰을 잃어버리면」(5번)은 색 카드로 다른 항목보다 눈에 띄게 한다.
 * 백업 파일·드라이브·사진은 아직 만들지 않은 계획이다. 그 밖에 적은 것은 앱이 실제로 하는 일과 같아야 한다.
 * 저장·합치기·백업 동작을 바꾸면 문구(`what_*`)와 README 를 함께 고친다.
 */
@Composable
fun WhatItDoesScreen(onBack: () -> Unit, onOpenExportGuide: () -> Unit) {
    ScreenScaffold(title = stringResource(R.string.what_title), onBack = onBack) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HighlightCard(MaterialTheme.colorScheme.primaryContainer, tag = "what-headline") {
                Text(stringResource(R.string.what_headline), style = MaterialTheme.typography.titleLarge)
            }

            Section(R.string.what_1_title) {
                Text(stringResource(R.string.what_1_body))
            }

            Section(R.string.what_2_title) {
                Text(stringResource(R.string.what_2_body))
                OutlinedButton(onClick = onOpenExportGuide, modifier = Modifier.fillMaxWidth().testTag("what-guide")) {
                    Text(stringResource(R.string.what_2_guide_button))
                }
            }

            HighlightCard(MaterialTheme.colorScheme.secondaryContainer, tag = "what-untouched") {
                Section(R.string.what_3_title) {
                    Text(stringResource(R.string.what_3_body))
                }
            }

            Section(R.string.what_4_title) {
                Text(stringResource(R.string.what_4_body))
            }

            HighlightCard(MaterialTheme.colorScheme.tertiaryContainer, tag = "what-backup") {
                Section(R.string.what_5_title) {
                    Text(stringResource(R.string.what_5_body))
                }
            }

            Section(R.string.what_6_title) {
                Text(stringResource(R.string.what_6_body))
            }

            ExpandableDetails(tag = "what-more") {
                Bullet(R.string.what_more_again)
                Bullet(R.string.what_more_merge)
                Bullet(R.string.what_more_location)
                Bullet(R.string.what_more_private)
                Bullet(R.string.what_more_originals)
                Bullet(R.string.what_more_uninstall)
                Bullet(R.string.what_more_backup_contents)
                Bullet(R.string.what_more_drive)
                Bullet(R.string.what_more_photo)
            }
        }
    }
}

/** 접힌 「더 자세히」. 접힘·펼침은 화면 읽기 도구에도 상태로 읽히고, 화면을 돌려도 유지된다. 정보 화면도 쓴다. */
@Composable
internal fun ExpandableDetails(tag: String, content: @Composable ColumnScope.() -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val state = stringResource(if (expanded) R.string.what_more_state_open else R.string.what_more_state_closed)
    TextButton(
        onClick = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth().testTag(tag).semantics {
            stateDescription = state
            if (expanded) collapse { expanded = false; true } else expand { expanded = true; true }
        },
    ) {
        Text(stringResource(R.string.what_more))
        Text(
            stringResource(if (expanded) R.string.what_more_mark_open else R.string.what_more_mark_closed),
            modifier = Modifier.padding(start = 8.dp).clearAndSetSemantics {}, // 화살표는 읽지 않는다. 상태는 위에서 말한다
        )
    }
    if (expanded) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

/** 제목 하나와 그 아래 내용. */
@Composable
private fun Section(@StringRes titleRes: Int, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Heading(titleRes)
        content()
    }
}

@Composable
private fun HighlightCard(color: Color, tag: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().testTag(tag), colors = CardDefaults.cardColors(containerColor = color)) {
        Column(modifier = Modifier.padding(12.dp)) { content() }
    }
}

/** 점 목록 한 줄. 줄이 넘어가면 점 뒤에 맞춰 들여 쓴다. 화면 읽기 도구는 한 덩어리로 읽는다. */
@Composable
private fun Bullet(@StringRes textRes: Int) {
    Row(modifier = Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("•")
        Text(stringResource(textRes))
    }
}
