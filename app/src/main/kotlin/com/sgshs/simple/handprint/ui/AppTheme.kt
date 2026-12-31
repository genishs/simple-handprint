package com.sgshs.simple.handprint.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineBreak

// 동적 색(Material You)은 쓰지 않는다: 기기마다 모양이 달라지면 시험·캡처가 흔들린다.
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
    MaterialTheme(colorScheme = colors, typography = WordWrappedTypography, content = content)
}

/**
 * 글 모양 전부를 **낱말 단위 줄바꿈**으로(0.2-plan.md T7 c): 한국어가 낱말 가운데에서 끊기지 않는다.
 * 안드로이드 13(API 33)부터, 언어가 지원할 때만 듣는다. 그 아래 버전은 지금 그대로다. 그 밖의 줄바꿈 방식은 기본값과 같다.
 */
private val WordWrappedTypography: Typography = Typography().run {
    val lineBreak = LineBreak.Simple.copy(wordBreak = LineBreak.WordBreak.Phrase)
    fun TextStyle.wrapped() = copy(lineBreak = lineBreak)
    copy(
        displayLarge = displayLarge.wrapped(), displayMedium = displayMedium.wrapped(), displaySmall = displaySmall.wrapped(),
        headlineLarge = headlineLarge.wrapped(), headlineMedium = headlineMedium.wrapped(), headlineSmall = headlineSmall.wrapped(),
        titleLarge = titleLarge.wrapped(), titleMedium = titleMedium.wrapped(), titleSmall = titleSmall.wrapped(),
        bodyLarge = bodyLarge.wrapped(), bodyMedium = bodyMedium.wrapped(), bodySmall = bodySmall.wrapped(),
        labelLarge = labelLarge.wrapped(), labelMedium = labelMedium.wrapped(), labelSmall = labelSmall.wrapped(),
    )
}
