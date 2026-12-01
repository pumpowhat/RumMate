package com.group6.roommate.ui.components

import android.content.res.Configuration
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.ui.theme.RoomMateLightDarkPreview
import com.group6.roommate.ui.theme.RoomMateTheme

@Preview(name = "Components · light", widthDp = 1152, uiMode = Configuration.UI_MODE_NIGHT_NO)
@Preview(name = "Components · dark", widthDp = 1152, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun ComponentsPreview() = PreviewSurface {
    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        BoardColumn("Nút", Modifier.weight(1f)) {
            Buttons()
        }
        BoardColumn("Điều khiển", Modifier.weight(1f)) {
            SplitModes()
            EmailField()
            DarkModeExample()
            StatusChips()
        }
        BoardColumn("Danh sách & thẻ", Modifier.weight(1f)) {
            ExpenseList()
            ExpenseCard()
        }
    }
}

@RoomMateLightDarkPreview
@Composable
private fun RmButtonPreview() = PreviewSurface { Column(Modifier.width(300.dp)) { Buttons() } }

@RoomMateLightDarkPreview
@Composable
private fun RmTextFieldPreview() = PreviewSurface {
    Column(Modifier.width(320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        EmailField()
        RmTextField("123", {}, "Mật khẩu", Modifier.fillMaxWidth(), error = "Mật khẩu quá ngắn", password = true)
    }
}

@RoomMateLightDarkPreview
@Composable
private fun RmSegmentedPreview() = PreviewSurface { Column(Modifier.width(320.dp)) { SplitModes() } }

@RoomMateLightDarkPreview
@Composable
private fun RmListGroupAndRowPreview() = PreviewSurface { Column(Modifier.width(320.dp)) { ExpenseList() } }

@RoomMateLightDarkPreview
@Composable
private fun RmCardPreview() = PreviewSurface { ExpenseCard() }

@RoomMateLightDarkPreview
@Composable
private fun StatusChipPreview() = PreviewSurface { StatusChips() }

@RoomMateLightDarkPreview
@Composable
internal fun MoneyTextPreview() = PreviewSurface {
    Column(Modifier.width(460.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        MoneyCard("Bạn cần trả", -120_000) { RmButton("Trả ngay", {}) }
        MoneyCard("Bạn được nhận", 245_000) { StatusChip(RmStatus.Confirmed) }
    }
}

@Composable
private fun PreviewSurface(content: @Composable () -> Unit) = RoomMateTheme {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}

@Composable
private fun BoardColumn(title: String, modifier: Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier.heightIn(min = 392.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(Modifier.padding(28.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(title, color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun Buttons() {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        RmButton("Xác nhận khoản chi", {}, Modifier.fillMaxWidth())
        RmButton("Thêm khoản chi", {}, Modifier.fillMaxWidth(), RmButtonVariant.Secondary)
        RmButton("Để sau", {}, Modifier.fillMaxWidth(), RmButtonVariant.Text)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RmButton("Xem tất cả", {}, Modifier.weight(1f), RmButtonVariant.Link)
            RmButton("Rời phòng", {}, Modifier.weight(1f), RmButtonVariant.Destructive)
        }
    }
}

@Composable
private fun EmailField() = RmTextField("", {}, "Email", Modifier.fillMaxWidth(),
    placeholder = "ban@vidu.com", containerColor = MaterialTheme.colorScheme.surface)

@Composable
private fun SplitModes() = RmSegmented(listOf("Đều", "Tỉ lệ", "Cố định", "Theo ngày"), 0, {})

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun StatusChips() {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusChip(RmStatus.Owner)
        StatusChip(RmStatus.Pending)
        StatusChip(RmStatus.Done)
        StatusChip(RmStatus.Overdue)
    }
}

@Composable
private fun DarkModeExample() {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Giao diện tối", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Switch(checked = true, onCheckedChange = {}, colors = SwitchDefaults.colors(
                checkedTrackColor = Color(0xFF34C759), checkedThumbColor = Color.White,
            ))
        }
    }
}

@Composable
private fun ExpenseList() = RmListGroup {
    RmListRow(
        title = "Đi chợ Bách Hóa Xanh",
        subtitle = "Huy trả · hôm qua",
        leading = { ExpenseIcon(MaterialTheme.colorScheme.primary, "M6 3h12v18l-3-2-3 2-3-2-3 2V3zM9 8h6M9 12h6M9 16h3") },
        trailing = { ListAmount(312_000) },
        showDivider = true,
    )
    RmListRow(
        title = "Tiền điện T10",
        subtitle = "Bạn trả · theo ngày ở",
        leading = { ExpenseIcon(RoomMateTheme.colors.warning, "M13 2L4 14h7l-1 8 9-12h-7l1-8z") },
        trailing = { ListAmount(860_000) },
    )
}

@Composable
private fun ExpenseIcon(color: Color, svgPath: String) {
    val path = remember(svgPath) { PathParser().parsePathString(svgPath).toPath() }
    Box(
        Modifier.size(36.dp).background(color.copy(alpha = 0.12f), RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(20.dp)) {
            scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) {
                drawPath(path, color, style = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

@Composable
private fun ListAmount(amount: Long) = Text(
    formatVnd(amount), style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
)

@Composable
private fun MoneyCard(label: String, amount: Long, trailing: @Composable () -> Unit) = RmCard {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            MoneyText(amount)
        }
        trailing()
    }
}

@Composable
private fun ExpenseCard() = RmCard {
    val secondary = RoomMateTheme.colors.textSecondary
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("KHOẢN CHI MỚI", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold)
            Text("Chia đều · 4 người", color = secondary, style = MaterialTheme.typography.bodySmall)
        }
        Text("Co.op Mart Lý Thường Kiệt", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatVnd(486_000), Modifier.alignByBaseline(), style = RoomMateTheme.amount.copy(fontSize = 24.sp))
            Text("${formatVnd(121_500)} / người", Modifier.alignByBaseline(), color = secondary,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 14.sp))
        }
    }
}
