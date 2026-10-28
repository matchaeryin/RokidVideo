package com.rokid.video.ui.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.rokid.video.app.CONSTANT
import com.rokid.video.ui.theme.NeonGreen
import com.rokid.video.ui.theme.PitchBlack
import kotlinx.coroutines.delay

/**
 * 全屏 480×640，内容落在安全区 y=80～560；底部为结构化按键指引。
 *
 * 面向真实用户的最小化 UI：不画框、无信息块，仅顶部两角显示电量与状态。
 *
 * @param leftHeader 左侧顶部状态栏（通常放电量指示）
 * @param rightHeader 右侧顶部状态栏（通常放录制状态）
 */
@Composable
fun BareScreenLayout(
    keyGuide: BareKeyGuide,
    leftHeader: (@Composable () -> Unit)? = null,
    rightHeader: (@Composable () -> Unit)? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    val topPad = CONSTANT.SAFE_AREA_TOP_PX.dp
    val bottomPad = (CONSTANT.SCREEN_HEIGHT_PX - CONSTANT.SAFE_AREA_BOTTOM_PX).dp

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PitchBlack),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = BareTokens.ScreenPadH,
                    end = BareTokens.ScreenPadH,
                    top = topPad + 4.dp,
                    bottom = bottomPad + 4.dp,
                ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(BareTokens.HeaderH),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.padding(end = 8.dp)) {
                    leftHeader?.invoke()
                }
                Box(modifier = Modifier.weight(1f))
                Box(modifier = Modifier.padding(start = 8.dp)) {
                    rightHeader?.invoke()
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(BareTokens.LineGap),
                    content = body,
                )
            }
            BareKeyLegendBar(guide = keyGuide)
        }
    }
}

/**
 * 瞬时居中提示：显示一段时间后自动淡出。
 *
 * 用于"开始录制"、"已保存"、"录制失败"等需要佩戴者明确感知但不长期遮挡视野的状态切换提示。
 *
 * @param key 提示身份键，变化时触发显示；null 时不显示
 * @param text 主文案
 * @param hint 次要说明
 * @param visibleMs 显示时长，默认 3 秒后自动淡出
 */
@Composable
fun BareTransientPrompt(
    key: Any?,
    text: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    visibleMs: Long = 3_000L,
) {
    var visible by remember(key, text) { mutableStateOf(true) }
    LaunchedEffect(key, text) {
        visible = true
        if (key != null) {
            delay(visibleMs)
            visible = false
        }
    }
    AnimatedVisibility(visible = visible && key != null, enter = fadeIn(), exit = fadeOut()) {
        Column(
            modifier = modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = text,
                color = NeonGreen,
                fontSize = BareTokens.HeroSp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            hint?.let {
                Text(
                    text = it,
                    color = NeonGreen.copy(alpha = 0.7f),
                    fontSize = BareTokens.BodySp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )
            }
        }
    }
}

/**
 * 顶部状态栏左侧电量指示。
 *
 * 显示百分比与电池条；按 [level] 等级着色：
 *   >20 绿 | 10~19 黄 | 5~9 橙 | <5 红
 *
 * @param level 0~100，<0 视为未知显示 "?"
 * @param charging 是否充电中
 */
@Composable
fun BareBatteryIndicator(
    level: Int,
    charging: Boolean,
    modifier: Modifier = Modifier,
) {
    val color = when {
        level < 0 -> NeonGreen.copy(alpha = 0.5f)
        level < 5 -> Color.Red
        level < 10 -> Color(0xFFFF6B35)
        level < 20 -> Color(0xFFFFD23F)
        else -> NeonGreen
    }
    val displayText = if (level < 0) "?%" else "$level%"
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // 电池条图标（简化为 14×7 矩形 + 头）
        Canvas(modifier = Modifier.size(16.dp, 8.dp)) {
            val w = size.width
            val h = size.height
            drawRect(
                color = color,
                style = Stroke(width = 1f),
                topLeft = Offset(0.5f, 0.5f),
                size = Size(w * 0.85f, h - 1f),
            )
            drawRect(
                color = color,
                topLeft = Offset(w * 0.85f, h * 0.3f),
                size = Size(w * 0.15f, h * 0.4f),
            )
            if (level in 0..100) {
                val fillW = (w * 0.85f - 2f) * (level / 100f)
                drawRect(
                    color = color,
                    topLeft = Offset(1f, 1f),
                    size = Size(fillW, h - 2f),
                )
            }
        }
        Text(
            text = if (charging) "$displayText ⚡" else displayText,
            color = color,
            fontSize = BareTokens.CaptionSp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/**
 * 边角极简状态指示：一个圆点 + 状态文字（如 "· 等待开始" / "· 录制中 00:12"）。
 *
 * 录制中红点，其余状态绿点。
 *
 * @param text 状态文字
 * @param dotColor 圆点颜色，录制中传 Color.Red
 */
@Composable
fun BareStatusIndicator(
    text: String,
    modifier: Modifier = Modifier,
    dotColor: Color = NeonGreen,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Text(
            text = text,
            color = NeonGreen,
            fontSize = BareTokens.CaptionSp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 按键指引：底部 LegendBar 展示各手势对应动作。 */
data class BareKeyGuide(
    val click: String? = null,
    val doubleClick: String? = null,
)

@Composable
fun BareKeyLegendBar(
    guide: BareKeyGuide,
    modifier: Modifier = Modifier,
) {
    val rows = buildList {
        guide.click?.let { add("单击" to it) }
        guide.doubleClick?.let { add("双击" to it) }
    }
    if (rows.isEmpty()) return

    val rowH = 16.dp
    val totalH = (4.dp + rowH * rows.size).coerceAtMost(BareTokens.LegendH)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(totalH),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp),
        ) {
            drawLine(
                color = NeonGreen,
                start = Offset(0f, 0f),
                end = Offset(size.width, 0f),
                strokeWidth = BareTokens.STROKE_THIN,
            )
        }
        rows.forEach { (badge, action) ->
            BareKeyLegendRow(badge = badge, action = action, rowHeight = rowH)
        }
    }
}

@Composable
private fun BareKeyLegendRow(badge: String, action: String, rowHeight: Dp) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight)
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BareKeyBadge(label = badge)
        Text(
            text = action,
            color = NeonGreen,
            fontSize = BareTokens.LegendSp,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}

@Composable
private fun BareKeyBadge(label: String) {
    val badgeW = if (label.length <= 2) 36.dp else 40.dp
    Box(
        modifier = Modifier
            .width(badgeW)
            .height(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            drawRoundRect(
                color = NeonGreen,
                style = Stroke(width = BareTokens.STROKE_THIN),
                topLeft = Offset(0f, 0f),
                size = Size(size.width, size.height),
                cornerRadius = CornerRadius(2f, 2f),
            )
        }
        Text(
            text = label,
            color = NeonGreen,
            fontSize = BareTokens.CaptionSp,
            fontWeight = FontWeight.Medium,
        )
    }
}