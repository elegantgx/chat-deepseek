package com.elegantgx.deepseek.ui.screens.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.pricing.PriceTier
import com.elegantgx.deepseek.data.pricing.UsageCost
import com.elegantgx.deepseek.data.pricing.UsageCostFormat
import com.elegantgx.deepseek.data.pricing.UsageCostLine
import com.elegantgx.deepseek.data.pricing.UsageCostLineKind
import com.elegantgx.deepseek.ui.LocalDarkTheme
import com.elegantgx.deepseek.ui.components.DsIcon
import com.elegantgx.deepseek.ui.components.DsSheet
import com.elegantgx.deepseek.ui.components.DsText
import com.elegantgx.deepseek.ui.i18n.tr
import com.elegantgx.deepseek.ui.theme.DsShapes
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.dsColors
import java.math.BigDecimal

/**
 * 本轮消耗底部抽屉：视觉参考 `.cache/tmp_pic_02.jpg`。
 *
 * 浅色用「浅灰抽屉底 + 白色圆角卡片」分层；暗色反过来用 page 级底色配 card 卡片，
 * 保持同样的层次而不是把浅色值写死。金额与单价都走格式化工具，token 为 0 的类别不出现。
 */
@Composable
internal fun UsageCostSheet(
    cost: UsageCost,
    sessionTotal: BigDecimal?,
    onDismiss: () -> Unit,
) {
    // 浅色稿子的 sheet 底是浅灰；暗色用 groupBg（与页面同深）让白卡片/深卡片浮出来。
    val sheetColor = if (LocalDarkTheme.current) dsColors.groupBg else dsColors.fill2
    DsSheet(onDismiss = onDismiss, containerColor = sheetColor) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // 内容超高时整张抽屉可以滚，窄屏/横屏不会把底部说明挤出屏幕。
                .verticalScroll(rememberScrollState())
                .padding(bottom = 8.dp),
        ) {
            // 顶部居中短拖动条：M3 的默认拖动条在 DsSheet 里关掉了，这里按稿子自绘。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(DsShapes.pill)
                        .background(dsColors.tick),
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
            ) {
                CostHeader(cost)
                DsText(
                    text = tr(
                        if (cost.tier == PriceTier.PEAK) {
                            R.string.usage_cost_peak_rate
                        } else {
                            R.string.usage_cost_off_peak_rate
                        },
                    ),
                    modifier = Modifier.padding(top = 6.dp),
                    style = DsType.caption,
                    color = dsColors.text3,
                )
            }

            // 与 Web 一致只显示正数 token 的类别；0（或异常负数）都不画。
            val visibleLines = cost.lines.filter { it.tokens > 0L }
            if (visibleLines.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 18.dp)
                        .clip(DsShapes.card)
                        .background(dsColors.card),
                ) {
                    visibleLines.forEachIndexed { index, line ->
                        CostLineRow(
                            line = line,
                            showDivider = index < visibleLines.lastIndex,
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DsIcon(
                        icon = R.drawable.ds_info,
                        contentDescription = null,
                        size = 16.dp,
                        tint = dsColors.text3,
                    )
                    DsText(
                        text = tr(R.string.usage_cost_context, "percent" to cost.contextPercent),
                        style = DsType.caption,
                        color = dsColors.text3,
                    )
                }
                if (sessionTotal != null) {
                    DsText(
                        text = tr(
                            R.string.usage_cost_session_total,
                            "amount" to tr(
                                R.string.usage_cost_money,
                                "amount" to UsageCostFormat.money(sessionTotal),
                            ),
                        ),
                        // 与上一行的文字左缘对齐，信息图标那 22dp 空出来。
                        modifier = Modifier.padding(start = 22.dp, top = 4.dp),
                        style = DsType.caption,
                        color = dsColors.text2,
                    )
                }
            }
        }
    }
}

@Composable
private fun CostHeader(cost: UsageCost) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DsIcon(
                icon = R.drawable.ds_data,
                contentDescription = null,
                size = 18.dp,
                tint = dsColors.text,
            )
            Spacer(Modifier.width(6.dp))
            // 标题可缩不可挤走徽标；窄屏用省略号，金额始终留在右侧。
            DsText(
                text = tr(R.string.usage_cost_title),
                modifier = Modifier.weight(1f, fill = false),
                style = DsType.pageTitle,
                color = dsColors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(DsShapes.pill)
                    .background(dsColors.card)
                    .border(1.dp, dsColors.border, DsShapes.pill)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                DsText(
                    text = tr(R.string.usage_cost_estimate),
                    style = DsType.micro,
                    color = dsColors.text3,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        DsText(
            text = tr(
                R.string.usage_cost_money,
                "amount" to UsageCostFormat.money(cost.amount),
            ),
            style = DsType.status,
            color = dsColors.text,
            maxLines = 1,
        )
    }
}

@Composable
private fun CostLineRow(line: UsageCostLine, showDivider: Boolean) {
    val mainLabel = when (line.kind) {
        UsageCostLineKind.CACHE_HIT, UsageCostLineKind.CACHE_MISS -> tr(R.string.usage_cost_input)
        UsageCostLineKind.OUTPUT -> tr(R.string.usage_cost_output)
    }
    val subLabel = when (line.kind) {
        UsageCostLineKind.CACHE_HIT -> tr(R.string.usage_cost_cache_hit)
        UsageCostLineKind.CACHE_MISS -> tr(R.string.usage_cost_cache_miss)
        UsageCostLineKind.OUTPUT -> null
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = 16.dp,
                end = 16.dp,
                top = 16.dp,
                bottom = if (showDivider) 0.dp else 16.dp,
            ),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            DsText(
                text = mainLabel,
                style = DsType.section,
                color = dsColors.text,
                maxLines = 1,
            )
            if (subLabel != null) {
                DsText(
                    text = subLabel,
                    modifier = Modifier.padding(top = 4.dp),
                    style = DsType.caption,
                    color = dsColors.text3,
                )
            }
        }
        Column(modifier = Modifier.weight(2f)) {
            CostValueRow(
                label = tr(R.string.usage_cost_unit_price),
                value = tr(
                    R.string.usage_cost_price,
                    "price" to UsageCostFormat.unitPrice(line.unitPrice),
                ),
            )
            CostValueRow(
                label = tr(R.string.usage_cost_usage),
                value = tr(
                    R.string.usage_cost_tokens,
                    "count" to UsageCostFormat.tokens(line.tokens),
                ),
            )
            CostValueRow(
                label = tr(R.string.usage_cost_amount),
                value = tr(
                    R.string.usage_cost_money,
                    "amount" to UsageCostFormat.money(line.amount),
                ),
            )
            // 分隔线只在右侧数值列里，与稿子一致：左侧类别名不切开。
            if (showDivider) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 14.dp)
                        .height(1.dp)
                        .background(dsColors.divider),
                )
            }
        }
    }
}

@Composable
private fun CostValueRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // 英文标签（Unit price）比中文长，用最小宽度而不是固定宽度，避免裁剪。
        DsText(
            text = label,
            modifier = Modifier.widthIn(min = 44.dp),
            style = DsType.caption,
            color = dsColors.text3,
        )
        Spacer(Modifier.width(6.dp))
        DsText(
            text = value,
            modifier = Modifier.weight(1f),
            style = DsType.caption,
            color = dsColors.text,
            textAlign = TextAlign.End,
        )
    }
}
