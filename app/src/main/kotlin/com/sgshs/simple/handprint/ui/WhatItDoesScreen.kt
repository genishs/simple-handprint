package com.sgshs.simple.handprint.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sgshs.simple.handprint.R

/**
 * 「이 앱이 하는 일」(0.1-plan.md T9d): 무엇을 하고, 어떻게 쓰고, 기록이 어디에 남고 어떻게 백업되는지를 글로 설명한다.
 * 처음 실행 때 저절로 띄우지 않는다. 홈과 정보 화면의 링크로만 온다.
 *
 * 「구글 타임라인은 건드리지 않는다」(3번)와 「백업」(5번)은 색 카드로 다른 항목보다 눈에 띄게 한다.
 * 6번(앞으로는)만은 아직 만들지 않은 목표다. 그 밖에 적은 것은 앱이 실제로 하는 일과 같아야 한다. 저장·합치기·백업 동작을 바꾸면 문구(`what_*`)와 README 를 함께 고친다.
 */
@Composable
fun WhatItDoesScreen(onBack: () -> Unit, onOpenExportGuide: () -> Unit) {
    ScreenScaffold(title = stringResource(R.string.what_title), onBack = onBack) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            HighlightCard(MaterialTheme.colorScheme.primaryContainer, tag = "what-headline") {
                Text(stringResource(R.string.what_headline), style = MaterialTheme.typography.titleLarge)
            }

            Section(R.string.what_1_title) {
                Text(stringResource(R.string.what_1_body))
            }

            Section(R.string.what_2_title) {
                Text(stringResource(R.string.what_2_step1, stringResource(R.string.app_name)))
                Text(stringResource(R.string.what_2_step2))
                Text(stringResource(R.string.what_2_step3))
                Text(stringResource(R.string.what_2_after))
                OutlinedButton(onClick = onOpenExportGuide, modifier = Modifier.fillMaxWidth().testTag("what-guide")) {
                    Text(stringResource(R.string.what_2_guide_button))
                }
            }

            HighlightCard(MaterialTheme.colorScheme.secondaryContainer, tag = "what-untouched") {
                Section(R.string.what_3_title) {
                    Bullet(R.string.what_3_copy_only)
                    Bullet(R.string.what_3_wipe)
                    Bullet(R.string.what_3_location)
                }
            }

            Section(R.string.what_4_title) {
                Bullet(R.string.what_4_private)
                Bullet(R.string.what_4_no_server)
                Bullet(R.string.what_4_originals)
            }

            HighlightCard(MaterialTheme.colorScheme.tertiaryContainer, tag = "what-backup") {
                Section(R.string.what_5_title) {
                    Bullet(R.string.what_5_now)
                    Bullet(R.string.what_5_next)
                }
            }

            Section(R.string.what_6_title) {
                Text(stringResource(R.string.what_6_goal))
                Text(stringResource(R.string.what_6_copy))
                Text(stringResource(R.string.what_6_consent))
            }
        }
    }
}

/** 제목 하나와 그 아래 내용. */
@Composable
private fun Section(@StringRes titleRes: Int, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Heading(titleRes)
        content()
    }
}

@Composable
private fun HighlightCard(color: Color, tag: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().testTag(tag), colors = CardDefaults.cardColors(containerColor = color)) {
        Column(modifier = Modifier.padding(16.dp)) { content() }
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
