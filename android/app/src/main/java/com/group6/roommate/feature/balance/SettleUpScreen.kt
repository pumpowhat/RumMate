package com.group6.roommate.feature.balance

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.group6.roommate.R
import com.group6.roommate.core.util.formatVnd
import com.group6.roommate.ui.components.MemberAvatar
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmListGroup
import com.group6.roommate.ui.components.RmListRow
import com.group6.roommate.ui.components.RmMascot
import com.group6.roommate.ui.components.RumMood
import com.group6.roommate.ui.navigation.RoomPageColumn
import com.group6.roommate.ui.theme.RoomMateTheme
import kotlin.math.abs

/** The colour of a balance: owed to the member, owing, or settled. */
@Composable
internal fun balanceColor(net: Long): Color = when {
    net > 0 -> RoomMateTheme.colors.success
    net < 0 -> RoomMateTheme.colors.warning
    else -> RoomMateTheme.colors.textSecondary
}

/** F16 "Đối soát": the caller's balance, the suggested transfers and every member's balance. */
@Composable
internal fun SettleUpScreen(
    roomId: String,
    onMember: (memberId: String, name: String) -> Unit,
    onPay: (memberId: String, name: String, amount: Long) -> Unit = { _, _, _ -> },
    onPayments: () -> Unit = {},
    model: SettleUpViewModel = hiltViewModel(),
) {
    val state by model.state.collectAsState()
    LaunchedEffect(roomId) { model.refresh(roomId) }
    val balances = state.balances
    val transfers = state.transfers

    RoomPageColumn {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            if (balances == null || transfers == null) {
                if (state.error == null) {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(28.dp))
                    }
                }
            } else {
                MyBalanceHero(balances, transfers)
                TransferSection(balances.myMemberId, transfers, onPay)
                RmListGroup {
                    RmListRow(stringResource(R.string.payment_open_list), onClick = onPayments)
                }
                MemberBalanceSection(balances, onMember)
            }
            state.error?.let { error ->
                Column {
                    Text(
                        stringResource(error),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    RmButton(stringResource(R.string.balance_retry), { model.refresh(roomId) }, variant = RmButtonVariant.Link)
                }
            }
        }
    }
}

@Composable
private fun MyBalanceHero(balances: Balances, transfers: List<SuggestedTransfer>) {
    val net = balances.myNet
    val payee = transfers.firstOrNull { it.from.memberId == balances.myMemberId }?.to?.displayName
    val label = when {
        net < 0 -> R.string.balance_hero_owe
        net > 0 -> R.string.balance_hero_owed
        else -> R.string.balance_hero_mine
    }
    val caption = when {
        net < 0 && payee != null -> stringResource(R.string.balance_caption_pay, payee)
        net > 0 -> stringResource(R.string.balance_caption_owed)
        net == 0L -> stringResource(R.string.balance_caption_settled)
        else -> null
    }
    val mood = when {
        net < 0 -> RumMood.Debt
        net > 0 -> RumMood.Hello
        else -> RumMood.Settled
    }
    val elevation = if (RoomMateTheme.colors.isDark) 0.dp else 2.dp
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), shadowElevation = elevation) {
        Row(
            Modifier.padding(18.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RmMascot(mood = mood, size = 84.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(stringResource(label), color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                Text(
                    formatVnd(net, showPositiveSign = true),
                    color = balanceColor(net),
                    style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Bold,
                )
                caption?.let {
                    Text(it, color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(title: String, meta: String? = null) {
    // Stacked, so a long title never shares its line on a narrow phone or at large font sizes.
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        meta?.let { Text(it, color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun TransferSection(
    myMemberId: String,
    transfers: List<SuggestedTransfer>,
    onPay: (memberId: String, name: String, amount: Long) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(
            stringResource(R.string.balance_transfers_title),
            if (transfers.isEmpty()) null else stringResource(R.string.balance_transfers_meta, transfers.size),
        )
        RmListGroup {
            if (transfers.isEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_check),
                        contentDescription = null,
                        tint = RoomMateTheme.colors.success,
                    )
                    Text(stringResource(R.string.balance_all_settled), color = RoomMateTheme.colors.success)
                }
            }
            transfers.forEachIndexed { index, transfer ->
                TransferRow(myMemberId, transfer, onPay)
                if (index < transfers.lastIndex) {
                    Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(1.dp).background(RoomMateTheme.colors.separator))
                }
            }
        }
        Text(
            stringResource(R.string.balance_transfers_note),
            Modifier.padding(horizontal = 4.dp),
            color = RoomMateTheme.colors.textSecondary,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun TransferRow(
    myMemberId: String,
    transfer: SuggestedTransfer,
    onPay: (memberId: String, name: String, amount: Long) -> Unit,
) {
    val you = stringResource(R.string.balance_you)
    val from = if (transfer.from.memberId == myMemberId) you else transfer.from.displayName
    val to = if (transfer.to.memberId == myMemberId) you else transfer.to.displayName
    val mine = transfer.from.memberId == myMemberId || transfer.to.memberId == myMemberId
    val described = stringResource(R.string.balance_transfer_description, from, to, formatVnd(transfer.amount))
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) { contentDescription = described },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            MemberInitial(transfer.from.displayName)
            Icon(
                painterResource(R.drawable.ic_arrow_right),
                contentDescription = null,
                Modifier.size(16.dp),
                tint = RoomMateTheme.colors.textSecondary,
            )
            MemberInitial(transfer.to.displayName)
        }
        val payable = transfer.from.memberId == myMemberId
        if (payable) {
            // Stacked so the "Trả" button never squeezes the names on a narrow phone or at large font sizes.
            Column(Modifier.weight(1f)) {
                Text(
                    "$from → $to",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(formatVnd(transfer.amount), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            }
        } else {
            Text(
                "$from → $to",
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (mine) FontWeight.SemiBold else FontWeight.Normal,
            )
            Text(formatVnd(transfer.amount), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
        }
        if (payable) {
            val payDescription = stringResource(
                R.string.payment_pay_action_description,
                formatVnd(transfer.amount),
                transfer.to.displayName,
            )
            RmButton(
                stringResource(R.string.payment_pay_action),
                { onPay(transfer.to.memberId, transfer.to.displayName, transfer.amount) },
                Modifier.semantics { contentDescription = payDescription },
                variant = RmButtonVariant.Primary,
            )
        }
    }
}

@Composable
internal fun MemberInitial(name: String, size: androidx.compose.ui.unit.Dp = 32.dp) {
    MemberAvatar(name = name, size = size)
}

@Composable
private fun MemberBalanceSection(balances: Balances, onMember: (String, String) -> Unit) {
    // Bars are only drawn to scale; every amount shown comes from the server.
    val largest = balances.items.maxOfOrNull { abs(it.net) }?.takeIf { it > 0 } ?: 1L
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(stringResource(R.string.balance_members_title))
        RmListGroup {
            balances.items.forEach { member ->
                val mine = member.memberId == balances.myMemberId
                val name = if (mine) stringResource(R.string.balance_you) else member.displayName
                // The detail page says "số dư của bạn", so it gets the lower-case form.
                val pageName = if (mine) stringResource(R.string.balance_you_object) else member.displayName
                val hint = stringResource(R.string.balance_member_open, name, formatVnd(member.net, showPositiveSign = true))
                Row(
                    Modifier.fillMaxWidth().clickable { onMember(member.memberId, pageName) }.heightIn(min = 48.dp)
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .semantics(mergeDescendants = true) { contentDescription = hint },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        name + if (member.active) "" else stringResource(R.string.balance_former_suffix),
                        Modifier.widthIn(min = 56.dp, max = 112.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                    )
                    BalanceBar(member.net, largest, Modifier.weight(1f))
                    Text(
                        formatVnd(member.net, showPositiveSign = true),
                        Modifier.widthIn(min = 96.dp),
                        color = balanceColor(member.net),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
        Text(
            stringResource(R.string.balance_members_note),
            Modifier.padding(horizontal = 4.dp),
            color = RoomMateTheme.colors.textSecondary,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** A bar from the centre line: right and green when owed, left and orange when owing. */
@Composable
private fun BalanceBar(net: Long, largest: Long, modifier: Modifier = Modifier) {
    val color = balanceColor(net)
    val separator = RoomMateTheme.colors.separator
    BoxWithConstraints(modifier.height(16.dp)) {
        val half = maxWidth / 2
        val length = half * (abs(net).toFloat() / largest)
        Box(Modifier.offset(x = half).width(1.dp).fillMaxHeight().background(separator))
        if (net != 0L) {
            Box(
                Modifier.align(Alignment.CenterStart)
                    .offset(x = if (net > 0) half else half - length)
                    .width(length).height(10.dp)
                    .background(color, RoundedCornerShape(5.dp)),
            )
        }
    }
}
