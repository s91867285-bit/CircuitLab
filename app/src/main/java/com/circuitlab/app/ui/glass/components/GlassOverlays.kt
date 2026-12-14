package com.circuitlab.app.ui.glass.components

import android.os.Build
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.circuitlab.app.ui.common.rememberAccentColor
import com.circuitlab.app.ui.glass.GlassEnvironment
import com.circuitlab.app.ui.glass.GlassTier
import com.circuitlab.app.ui.glass.engine.GlassMorphMath
import com.circuitlab.app.ui.glass.engine.GlassRole
import com.circuitlab.app.ui.glass.engine.GlassSpringKind
import com.circuitlab.app.ui.perf.FrameRateManager
import com.circuitlab.app.ui.theme.LabColors
import com.circuitlab.app.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * V23 玻璃组件层 · 浮层与输入：Select/Dropdown/Menu/Popover 从
 * 按钮液态长出、Search 分层液滴、Input 清除钮液滴、Dialog 玻璃
 * 升起（窗口真背景模糊）、Toast 升起、Sweep 扫掠波带。形态与
 * 弹簧全部走引擎；浮层在画布/页面之上为模拟折射（无法采样
 * 同树背景），Dialog 的 blurBehind 为系统真背景模糊（无弯曲）。
 */


/**
 * 长出进度（0 收回按钮形..1 完整展开）：展开 POP 弹簧微过冲，
 * 收起 SETTLE 利落缩回；进度只在 graphicsLayer 绘制期读。
 */
@Composable
fun rememberGlassGrowProgress(visible: Boolean): State<Float> {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(visible) {
        FrameRateManager.gated {
            progress.animateTo(
                if (visible) 1f else 0f,
                glassSpring(
                    if (visible) GlassSpringKind.POP else GlassSpringKind.SETTLE
                )
            )
        }
    }
    // Animatable 非 State，派生包装（绘制期读值仍逐帧失效）
    return remember { derivedStateOf { progress.value } }
}

/** 从锚点长出的 transform：原点在锚点侧，纵向滞后拉颈。 */
fun Modifier.glassGrow(
    progress: State<Float>,
    originX: Float = 0.5f,
    originY: Float = 0f
): Modifier = this.graphicsLayer {
    val morph = FloatArray(4)
    GlassMorphMath.growFromAnchor(progress.value, out = morph)
    if (GlassEnvironment.motionDegraded()) {
        // 降级：菜单不长出形变，只淡入淡出
        scaleX = 1f; scaleY = 1f
        alpha = GlassMorphMath.clamp01(progress.value)
    } else {
        scaleX = morph[0]
        scaleY = morph[1]
        alpha = morph[2]
    }
    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(originX, originY)
}

/**
 * 玻璃菜单面：长出动画 + 玻璃表面 + 颈部高光（中段最明显，
 * 模拟按钮与菜单之间的液颈）。内容由调用方排版。
 */
@Composable
fun GlassMenuSurface(
    visible: Boolean,
    modifier: Modifier = Modifier,
    originX: Float = 0.5f,
    originY: Float = 0f,
    onExitFinished: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val progress = rememberGlassGrowProgress(visible)
    // 收起动画跑完才通知宿主卸载 Popup（此前关闭即卸载、无缩回）
    LaunchedEffect(visible, progress.value <= 0.01f) {
        if (!visible && progress.value <= 0.01f) onExitFinished?.invoke()
    }
    if (!visible && progress.value <= 0.01f) return
    Box(
        modifier
            .glassGrow(progress, originX, originY)
            .clip(RoundedCornerShape(Tokens.Radius.lg))
            .glassSurface(
                role = GlassRole.MENU_SURFACE,
                cornerRadiusDp = 28f,
                pressFraction = { GlassMorphMath.growNeckAlpha(progress.value) }
            )
    ) {
        content()
    }
}

/**
 * 玻璃下拉选择（视频 Select）：按钮与列表是同一团液体，列表
 * 从按钮下方长出、颈部拉伸后断开；选中项带玻璃盖单选标记。
 */
@Composable
fun GlassSelect(
    label: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    accent: Color? = null
) {
    val themeAccent = accent ?: rememberAccentColor()
    var expanded by remember { mutableStateOf(false) }
    var mounted by remember { mutableStateOf(false) }
    if (expanded) mounted = true
    val density = LocalDensity.current
    // 箭头旋转弹簧（此前瞬时翻转）
    val chevron = remember { Animatable(0f) }
    LaunchedEffect(expanded) {
        FrameRateManager.gated {
            chevron.animateTo(
                if (expanded) 180f else 0f,
                glassSpring(GlassSpringKind.POP)
            )
        }
    }
    Box(modifier) {
        val pressSource = remember { MutableInteractionSource() }
        val fraction = rememberGlassPressFraction(pressSource, GlassRole.BUTTON)
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = Tokens.Touch.comfortable)
                .glassPressScale(fraction, GlassRole.BUTTON)
                .clip(RoundedCornerShape(Tokens.Radius.pill))
                .glassSurface(
                    role = GlassRole.MENU_SURFACE,
                    cornerRadiusDp = 999f,
                    pressFraction = { fraction.value }
                )
                .clickable(
                    interactionSource = pressSource, indication = null,
                    role = Role.Button
                ) { expanded = !expanded }
                .semantics { contentDescription = label }
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                options.getOrNull(selectedIndex) ?: label,
                style = MaterialTheme.typography.titleMedium,
                color = LabColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                "⌄",
                style = MaterialTheme.typography.titleLarge,
                color = themeAccent,
                modifier = Modifier.graphicsLayer {
                    rotationZ = chevron.value
                }
            )
        }
        if (mounted) {
            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(0, with(density) { 58.dp.roundToPx() }),
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true)
            ) {
                GlassMenuSurface(
                    visible = expanded,
                    modifier = Modifier.widthIn(min = 240.dp, max = 340.dp),
                    originX = 0.5f,
                    originY = 0f,
                    onExitFinished = { mounted = false }
                ) {
                    Column(
                        Modifier.heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 8.dp)
                    ) {
                        options.forEachIndexed { index, option ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = Tokens.Touch.min)
                                    .liquidClickable(
                                        GlassRole.ACCORDION,
                                        semanticsRole = Role.RadioButton
                                    ) {
                                        expanded = false
                                        onSelect(index)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // 标记盖不单独响应（行点击统一触发，防双重）
                                GlassCheckbox(
                                    checked = index == selectedIndex,
                                    onCheckedChange = null,
                                    accent = themeAccent,
                                    round = true,
                                    contentDescription = option
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    option,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = LabColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 玻璃 Popover：按钮在原地展开成小面（视频 Popover），锚点
 * 由调用方 Popup 对齐，本组件负责长出形态与玻璃面。
 */
@Composable
fun GlassPopover(
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.TopEnd,
    offsetYDp: Int = 52,
    offsetXDp: Int = 0,
    originX: Float = 0.92f,
    originY: Float = 0f,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    var mounted by remember { mutableStateOf(false) }
    if (visible) mounted = true
    if (!mounted) return
    Popup(
        alignment = alignment,
        offset = IntOffset(
            with(density) { offsetXDp.dp.roundToPx() },
            with(density) { offsetYDp.dp.roundToPx() }
        ),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true)
    ) {
        GlassMenuSurface(
            visible = visible,
            modifier = modifier,
            originX = originX,
            originY = originY,
            onExitFinished = { mounted = false }
        ) {
            content()
        }
    }
}

/**
 * 玻璃对话框：玻璃面自下方升起、遮罩压暗，API 31+ 窗口
 * blurBehind 真模糊背景（页面在玻璃后等待）；关闭档/低版本
 * 只压暗。内容区自带排版，本组件负责面与升起形态。
 */
@Composable
fun GlassDialog(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    var closing by remember { mutableStateOf(false) }
    val progress = remember { Animatable(0f) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun requestClose() {
        if (closing) return
        closing = true
        scope.launch {
            FrameRateManager.gated {
                progress.animateTo(0f, glassSpring(GlassSpringKind.SETTLE))
            }
            onDismiss()
        }
    }
    Dialog(
        onDismissRequest = { requestClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val view = LocalView.current
        val material = rememberGlassMaterial()
        SideEffect {
            runCatching {
                val window = (view.parent as? DialogWindowProvider)?.window
                    ?: return@runCatching
                window.setBackgroundDrawableResource(android.R.color.transparent)
                window.setDimAmount(0f)
                // 纯色/兜底档不做窗口模糊采样（自动降档后同步关闭）
                if (Build.VERSION.SDK_INT >= 31 && !material.flat &&
                    material.tier != GlassTier.FALLBACK) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    window.attributes = window.attributes.apply {
                        blurBehindRadius = 48
                    }
                }
            }
        }
        LaunchedEffect(Unit) {
            FrameRateManager.gated {
                progress.animateTo(1f, glassSpring(GlassSpringKind.POP))
            }
        }
        val morph = remember { FloatArray(4) }
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Color.Black.copy(
                        alpha = run {
                            GlassMorphMath.dialogRise(progress.value, morph)
                            morph[3]
                        }
                    )
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { requestClose() }
                .padding(horizontal = 28.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier
                    .fillMaxWidth()
                    .widthIn(max = 420.dp)
                    .graphicsLayer {
                        GlassMorphMath.dialogRise(progress.value, morph)
                        if (material.reducedMotion) {
                            alpha = GlassMorphMath.clamp01(progress.value)
                        } else {
                            translationY = morph[0] * size.height
                            scaleX = morph[1]
                            scaleY = morph[1]
                            alpha = morph[2]
                        }
                    }
                    .clip(RoundedCornerShape(Tokens.Radius.lg))
                    .glassSurface(role = GlassRole.DIALOG, cornerRadiusDp = 28f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {}
                    .padding(20.dp)
            ) {
                content()
            }
        }
    }
}

/** Toast 数据（全局单例宿主，替代系统 Toast.makeText）。 */
data class GlassToastData(
    val text: String,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
    val tick: Int = 0
)

/**
 * 全局玻璃 Toast：[show] 任意处调用，[GlassToastHost] 在根部
 * 渲染升起浮层并自动消失；页面倾靠量经 [leanProgress] 暴露
 * 给根内容层（视频 Toast「page leans in towards one place」）。
 */
object GlassToast {
    val current = mutableStateOf<GlassToastData?>(null)
    val leanProgress = mutableStateOf(0f)
    private var tick = 0

    fun show(
        text: String,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null
    ) {
        tick++
        current.value = GlassToastData(text, actionLabel, onAction, tick)
    }

    fun dismiss() {
        current.value = null
    }
}

@Composable
fun GlassToastHost(modifier: Modifier = Modifier) {
    val data by GlassToast.current
    val progress = remember { Animatable(0f) }
    LaunchedEffect(data?.tick) {
        if (data == null) {
            GlassToast.leanProgress.value = 0f
            FrameRateManager.gated {
                progress.animateTo(0f, glassSpring(GlassSpringKind.SETTLE))
            }
        } else {
            GlassToast.leanProgress.value = 1f
            FrameRateManager.gated {
                progress.animateTo(1f, glassSpring(GlassSpringKind.POP))
            }
            delay(3200L)
            if (GlassToast.current.value?.tick == data?.tick) {
                GlassToast.dismiss()
            }
        }
    }
    val morph = remember { FloatArray(3) }
    AnimatedVisibility(
        visible = data != null,
        enter = fadeIn(glassSpring(GlassSpringKind.POP)),
        exit = fadeOut(glassSpring(GlassSpringKind.SETTLE)),
        modifier = modifier
    ) {
        val shown = data ?: return@AnimatedVisibility
        Row(
            Modifier
                .padding(horizontal = 16.dp, vertical = 18.dp)
                .graphicsLayer {
                    GlassMorphMath.toastRise(progress.value, morph)
                    if (GlassEnvironment.motionDegraded()) {
                        alpha = GlassMorphMath.clamp01(progress.value)
                    } else {
                        translationY = morph[0] * 64.dp.toPx()
                        scaleX = morph[1]
                        scaleY = morph[1]
                        alpha = morph[2]
                    }
                }
                .clip(RoundedCornerShape(Tokens.Radius.pill))
                .glassSurface(role = GlassRole.TOAST, cornerRadiusDp = 999f)
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                shown.text,
                style = MaterialTheme.typography.bodyMedium,
                color = LabColors.TextPrimary,
                modifier = Modifier.widthIn(max = 300.dp)
            )
            if (shown.actionLabel != null) {
                Text(
                    shown.actionLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Tokens.Colors.Selected,
                    modifier = Modifier
                        .liquidClickable(GlassRole.CHIP) {
                            shown.onAction?.invoke()
                            GlassToast.dismiss()
                        }
                        .clip(RoundedCornerShape(Tokens.Radius.pill))
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                )
            }
        }
    }
}

/** 清除钮液滴：有文字时从右缘挤出、弹簧过冲落定，无文字缩回。 */
@Composable
fun GlassClearDroplet(
    visible: Boolean,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "清除"
) {
    val progress by rememberGatedFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = glassSpring(GlassSpringKind.POP)
    )
    val morph = remember { FloatArray(2) }
    val pressSource = remember { MutableInteractionSource() }
    GlassMorphMath.clearDroplet(progress, morph)
    if (morph[0] <= 0.01f) return
    Box(
        modifier
            .size(Tokens.Touch.min)
            .liquidPress(pressSource, GlassRole.ICON_BUTTON)
            .graphicsLayer {
                if (GlassEnvironment.motionDegraded()) {
                    alpha = morph[1]
                } else {
                    scaleX = morph[0]
                    scaleY = morph[0]
                    alpha = morph[1]
                    translationX = (1f - morph[0].coerceIn(0f, 1f)) * 10.dp.toPx()
                }
            }
            .clip(CircleShape)
            .glassSurface(role = GlassRole.INPUT, cornerRadiusDp = 999f)
            .clickable(
                interactionSource = pressSource, indication = null,
                role = Role.Button
            ) { runCatching { onClear() } }
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Filled.Close,
            contentDescription = null,
            tint = LabColors.TextSecondary,
            modifier = Modifier.size(16.dp)
        )
    }
}

/**
 * 玻璃搜索框（分层液滴）：聚焦时放大镜层、输入层、清除层
 * 依次错峰膨胀；清除钮为液滴形态。
 */
@Composable
fun GlassSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    val accent = rememberAccentColor()
    var focused by remember { mutableStateOf(false) }
    val focusProgress by rememberGatedFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = glassSpring(GlassSpringKind.TOGGLE)
    )
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = Tokens.Touch.comfortable)
            .graphicsLayer {
                if (!GlassEnvironment.motionDegraded()) {
                    val s = GlassMorphMath.searchLayerScale(focusProgress, 1)
                    scaleX = s
                    scaleY = s
                }
            }
            .clip(RoundedCornerShape(Tokens.Radius.pill))
            .glassSurface(
                role = GlassRole.SEARCH,
                cornerRadiusDp = 999f,
                pressFraction = { focusProgress }
            )
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(34.dp)
                .graphicsLayer {
                    if (!GlassEnvironment.motionDegraded()) {
                        val s = GlassMorphMath.searchLayerScale(focusProgress, 0)
                        scaleX = s
                        scaleY = s
                    }
                }
                .clip(CircleShape)
                .glassSurface(
                    role = GlassRole.SEARCH,
                    cornerRadiusDp = 999f,
                    tint = accent.copy(alpha = 0.35f)
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.Search,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(
                    placeholder,
                    style = MaterialTheme.typography.bodyMedium,
                    color = LabColors.TextTertiary,
                    maxLines = 1
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = LabColors.TextPrimary
                ),
                cursorBrush = SolidColor(accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused }
                    .semantics { contentDescription = placeholder }
            )
        }
        GlassClearDroplet(
            visible = value.isNotEmpty(),
            onClear = { onValueChange("") },
            contentDescription = "清除搜索"
        )
    }
}

/**
 * 玻璃输入框：OutlinedTextField 语义不变（标签/键盘/掩码），
 * 容器与边框走玻璃配色，有文字时右侧清除液滴挤出；
 * [trailing] 额外尾随控件（如 API Key 显示/隐藏）保留在液滴左侧。
 */
@Composable
fun GlassTextInput(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    placeholder: String? = null,
    imeAction: ImeAction = ImeAction.Default,
    isError: Boolean = false,
    suffix: String? = null,
    supportingText: String? = null,
    onImeAction: (() -> Unit)? = null,
    fillWidth: Boolean = true,
    trailing: (@Composable () -> Unit)? = null
) {
    val accent = rememberAccentColor()
    val material = rememberGlassMaterial()
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = if (label.isNotEmpty()) {
            { Text(label) }
        } else {
            null
        },
        placeholder = placeholder?.let {
            { Text(it, color = LabColors.TextTertiary) }
        },
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        visualTransformation = visualTransformation,
        isError = isError,
        suffix = suffix?.let { { Text(it, color = LabColors.TextSecondary) } },
        supportingText = supportingText?.let {
            {
                Text(
                    it,
                    color = if (isError) LabColors.Danger
                    else LabColors.TextSecondary
                )
            }
        },
        trailingIcon = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                trailing?.invoke()
                GlassClearDroplet(
                    visible = value.isNotEmpty(),
                    onClear = { onValueChange("") },
                    contentDescription = "清除$label"
                )
            }
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = imeAction
        ),
        keyboardActions = KeyboardActions(
            onSend = { onImeAction?.invoke() },
            onDone = { onImeAction?.invoke() },
            onSearch = { onImeAction?.invoke() }
        ),
        shape = RoundedCornerShape(Tokens.Radius.md),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = LabColors.TextPrimary,
            unfocusedTextColor = LabColors.TextPrimary,
            focusedContainerColor = Tokens.Colors.SurfaceVariant.copy(
                alpha = if (material.flat) 1f else 0.55f
            ),
            unfocusedContainerColor = Tokens.Colors.SurfaceVariant.copy(
                alpha = if (material.flat) 1f else 0.40f
            ),
            focusedBorderColor = accent.copy(alpha = 0.85f),
            unfocusedBorderColor = LabColors.Outline,
            focusedLabelColor = accent,
            unfocusedLabelColor = LabColors.TextSecondary,
            cursorColor = accent
        ),
        modifier = if (fillWidth) modifier.fillMaxWidth() else modifier
    )
}

/**
 * Sweep 扫掠波带（转场）：色彩波横扫屏幕、新页在波后显现。
 * 只绘制不拦截触摸；[progress] 0..1 由转场进度驱动，
 * 波带色取主题色（语义色不参与转场）。
 */
@Composable
fun GlassSweepOverlay(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    accent: Color? = null
) {
    val themeAccent = accent ?: rememberAccentColor()
    val material = rememberGlassMaterial()
    if (material.flat || material.reducedMotion) return
    val morph = remember { FloatArray(2) }
    Canvas(modifier.fillMaxSize()) {
        val p = progress()
        if (p <= 0.001f || p >= 0.999f) return@Canvas
        GlassMorphMath.sweepWave(p, morph)
        val centerX = morph[0] * size.width
        val band = size.width * 0.5f
        val alpha = morph[1] * 0.35f * material.simulationStrength
        drawRect(
            brush = Brush.horizontalGradient(
                listOf(
                    Color.Transparent,
                    themeAccent.copy(alpha = alpha),
                    Color.White.copy(alpha = alpha * 0.7f),
                    themeAccent.copy(alpha = alpha),
                    Color.Transparent
                ),
                startX = centerX - band / 2f,
                endX = centerX + band / 2f
            )
        )
        // 波前折射亮线（色散边模拟：红/蓝双线微偏移）
        val lineAlpha = morph[1] * 0.55f * material.simulationStrength
        drawLine(
            color = Color(0xFFFF6B6B).copy(alpha = lineAlpha * 0.6f),
            start = Offset(centerX - 2f, 0f),
            end = Offset(centerX - 2f, size.height),
            strokeWidth = 2f
        )
        drawLine(
            color = Color.White.copy(alpha = lineAlpha),
            start = Offset(centerX, 0f),
            end = Offset(centerX, size.height),
            strokeWidth = 3f
        )
        drawLine(
            color = Color(0xFF6BB8FF).copy(alpha = lineAlpha * 0.6f),
            start = Offset(centerX + 2f, 0f),
            end = Offset(centerX + 2f, size.height),
            strokeWidth = 2f
        )
    }
}
