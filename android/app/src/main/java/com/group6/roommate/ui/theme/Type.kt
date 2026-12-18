package com.group6.roommate.ui.theme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.group6.roommate.R

private val BeVietnamPro = FontFamily(
    Font(R.font.be_vietnam_pro_regular, FontWeight.Normal),
    Font(R.font.be_vietnam_pro_medium, FontWeight.Medium),
    Font(R.font.be_vietnam_pro_semibold, FontWeight.SemiBold),
    // The OFL Bold derivative adds tnum while retaining the default glyphs and spacing.
    Font(R.font.be_vietnam_pro_bold, FontWeight.Bold),
    Font(R.font.be_vietnam_pro_extrabold, FontWeight.ExtraBold),
)

private fun brandText(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, tracking: Float = 0f) = TextStyle(
    fontFamily = BeVietnamPro, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight,
    letterSpacing = tracking.em,
)

private val LargeTitle = brandText(34, 41, FontWeight.Bold, -0.02f)
private val Title1 = brandText(28, 34, FontWeight.Bold, -0.015f)
private val Title2 = brandText(22, 28, FontWeight.Bold, -0.01f)
private val Headline = brandText(17, 22, FontWeight.SemiBold)
private val Body = brandText(17, 24)
private val Callout = brandText(16, 21)
private val Subhead = brandText(15, 20, FontWeight.Medium)
private val Footnote = brandText(13, 18)
internal val AmountStyle = Title1.copy(fontFeatureSettings = "tnum", letterSpacing = (-0.02f).em)
internal val MonoCodeStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 24.sp,
    lineHeight = 30.sp,
    fontWeight = FontWeight.Bold,
    letterSpacing = 0.04.em,
)

internal val RoomMateTypography = Typography(
    displayLarge = LargeTitle, displayMedium = LargeTitle, displaySmall = LargeTitle,
    headlineLarge = Title1, headlineMedium = Title1, headlineSmall = Title2,
    titleLarge = Title2, titleMedium = Headline, titleSmall = Subhead,
    bodyLarge = Body, bodyMedium = Callout, bodySmall = Footnote,
    labelLarge = Subhead, labelMedium = Footnote, labelSmall = Footnote,
)

@RoomMateLightDarkPreview
@Composable
internal fun TypographyPreview() {
    RoomMateTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Chi tiêu", style = LargeTitle)
                Text("Phòng 302", style = Title1)
                Text("Đối soát công nợ", style = Title2)
                Text("Tiền điện tháng 11", style = Headline)
                Text("Huy đã gửi ảnh hóa đơn đi chợ.", style = Body)
                Text("Chia theo số ngày ở trong tháng", style = Callout)
                Text("Hạn chót: Thứ 7, 20:00", style = Subhead)
                Text("Lan trả · 14/11/2026", color = RoomMateTheme.colors.textSecondary, style = Footnote)
                Text("1.250.000 ₫", style = AmountStyle)
            }
        }
    }
}
