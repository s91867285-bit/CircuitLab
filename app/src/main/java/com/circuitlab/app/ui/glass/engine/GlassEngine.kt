package com.circuitlab.app.ui.glass.engine

import com.circuitlab.app.ui.glass.GlassDrawParams
import com.circuitlab.app.ui.glass.GlassTier
import com.circuitlab.app.ui.glass.LiquidGlassMath
import com.circuitlab.app.ui.glass.LiquidGlassTuning
import com.circuitlab.app.ui.glass.Settings
import kotlin.math.max

/**
 * V23 单一玻璃引擎（对应 LiquidGlass v3.4「One engine draws every
 * glass surface」）：全应用所有玻璃控件——胶囊栏/透镜、按钮、卡片、
 * 开关、滑杆、菜单、对话框、Toast、转场——的材质参数、按压膨胀、
 * 弹簧物理、折射采样参数全部由本引擎从 [Settings] 的 glass* 字段
 * 统一派生。控件只声明自己的 [GlassRole]，禁止在调用处散写
 * stiffness/damping/pressedScale/折射数值（旧散件已清理收编）。
 *
 * 折射真/模拟的诚实边界（与组件层注释一致）：
 * - 真折射：[com.circuitlab.app.ui.glass.GlassCapsuleBar] 家族在
 *   backdropCapture 接入时对真实页面快照做 AGSL SDF 折射采样；
 *   未接快照源时对程序化深墨蓝渐变做同一 shader 折射（模拟，
 *   边缘弯曲/色散真实计算、但不折射真实背景内容）。
 * - 真背景模糊：GlassDialog 的窗口 blurBehind（API 31+，系统合成
 *   真实背景模糊，无边缘弯曲）；低版本/关闭档退化为压暗遮罩。
 * - 模拟折射：Compose 控件（按钮/卡片/开关/菜单等）无法采样同树
 *   背景（回绘祖先会递归），由引擎统一参数驱动边缘弯曲高光、
 *   色散边、内柔光、顶部反光与膨胀形变模拟；画布上浮层同理。
 * 三档（完整/简化/兜底）与省电/移除动画降级全部经引擎判定，
 * 语义色（警示红黄、通电青绿、危险红等）不经引擎改色，只作
 * 控件自身的 tint 传入，主题色不得覆盖语义色。
 */

/** 玻璃控件角色：每类控件一个角色，参数配方只在引擎内定义。 */
enum class GlassRole {
    /** 普通按钮：按下膨胀 + 背景折射弯曲增强。 */
    BUTTON,

    /** 主行动按钮：箭头液滴熔入（ActionButton）。 */
    ACTION_BUTTON,

    /** 图标圆钮（返回/关闭/退出等小圆键，膨胀更明显）。 */
    ICON_BUTTON,

    /** 连体胶囊段/芯片（LabChip、建议芯片）。 */
    CHIP,

    /** 内容卡片：边缘折射、按下微膨胀。 */
    CARD,

    /** 手风琴胶囊头（折叠区块）。 */
    ACCORDION,

    /** 底部/操作胶囊栏本体。 */
    CAPSULE_BAR,

    /** 胶囊透镜（Tabs 选中透镜旅行放大）。 */
    CAPSULE_LENS,

    /** 分段 Tabs 透镜（记录页/速度档/详情页签）。 */
    TABS_LENS,

    /** 数量徽标（文字穿玻璃）。 */
    BADGE,

    /** 滑动确认轨道+玻璃拇指。 */
    SLIDE_CONFIRM,

    /** 滑杆宽透镜拇指。 */
    SLIDER_THUMB,

    /** 开关旋钮（穿越时玻璃化）。 */
    SWITCH_KNOB,

    /** 复选框玻璃盖。 */
    CHECKBOX_CAP,

    /** Select/Dropdown/Menu/Popover 长出面。 */
    MENU_SURFACE,

    /** 搜索框分层液滴。 */
    SEARCH,

    /** 输入框 + 清除钮液滴。 */
    INPUT,

    /** 对话框玻璃面（升起）。 */
    DIALOG,

    /** Toast/Snackbar 浮层。 */
    TOAST,

    /** Sweep 转场波带。 */
    SWEEP
}

/** 弹簧用途：刚度/阻尼由引擎按设置基准 × 用途系数派生。 */
enum class GlassSpringKind {
    /** 按下膨胀（快、低阻尼果冻）。 */
    PRESS_IN,

    /** 松手回弹（微过冲收回）。 */
    PRESS_OUT,

    /** 透镜旅行/吸附（读设置弹簧原值）。 */
    LENS_TRAVEL,

    /** 菜单/对话框从锚点长出（弹性微过冲）。 */
    POP,

    /** 收起/退出（阻尼更高、利落）。 */
    SETTLE,

    /** 开关/复选/滑杆拇指状态穿越。 */
    TOGGLE,

    /** 页面/二级转场进入。 */
    PAGE_ENTER,

    /** 页面/二级转场退出。 */
    PAGE_EXIT,

    /** 画布排版切换（元件位置插值，默认 258/0.68 近旧 260/0.68）。 */
    LAYOUT_SHIFT,

    /** 画布选中脉冲（默认 1501/0.55，同旧 StiffnessMedium/0.55）。 */
    SELECT_PULSE
}

/** 一组弹簧参数（刚度 k、阻尼比 ζ）。 */
data class GlassSpringSpec(val stiffness: Float, val dampingRatio: Float)

/**
 * 引擎材质快照：由 [Settings] + 环境（API/省电/shader 状态）派生，
 * 一次组合/绘制内所有控件共用同一份，保证全屏玻璃同源。
 */
data class GlassMaterial(
    val tier: GlassTier,
    val refractionDp: Float,
    val edgeBandDp: Float,
    val blurDp: Float,
    val dispersionDp: Float,
    val tintOpacity: Float,
    val rimStrength: Float,
    val magnify: Float,
    val lensSize: Float,
    val lensCorner: Float,
    val inertia: Float,
    /** 玻璃关闭档（glassMode=3）：不透明纯色、无反光。 */
    val flat: Boolean,
    /** 省电/移除动画：线性无形变降级。 */
    val reducedMotion: Boolean
) {
    /** 模拟折射强度 0..1：兜底档只保留高光边，完整档全量。 */
    val simulationStrength: Float
        get() = when (tier) {
            GlassTier.FULL -> 1f
            GlassTier.SIMPLIFIED -> 0.65f
            GlassTier.FALLBACK -> if (flat) 0.25f else 0.45f
        }
}

/** 某角色的完整配方（引擎内唯一定义处）。 */
data class GlassRoleRecipe(
    /** 按下膨胀倍率（横/纵，非等比果冻）。 */
    val pressScaleX: Float,
    val pressScaleY: Float,
    /** 折射倍率（相对设置基准）。 */
    val refractionScale: Float,
    /** 边缘带宽倍率。 */
    val edgeBandScale: Float,
    /** 模糊倍率。 */
    val blurScale: Float,
    /** 色散倍率。 */
    val dispersionScale: Float,
    /** 填充叠白（null=用设置 tint）。 */
    val fillWhite: Float?,
    /** 高光边宽 dp。 */
    val rimWidthDp: Float,
    /** 高光边强度倍率。 */
    val rimStrengthScale: Float,
    /** 中心放大（null=不放大，透镜类读设置 magnify）。 */
    val magnifyFromSettings: Boolean,
    /** 饱和度/亮度（采样路径用）。 */
    val saturation: Float,
    val brightness: Float,
    /** 防印字对比度压制基准（采样路径用，叠加 tint 微调）。 */
    val suppressBase: Float,
    /** 模拟面不透明度（Compose 表面底色 alpha）。 */
    val surfaceAlpha: Float
)

object GlassEngine {

    /**
     * 由设置与环境派生材质。档位判定复用 [LiquidGlassMath.glassTier]
     * （完整/简化/兜底、自动降档、省电），全应用只此一处。
     */
    fun material(
        settings: Settings,
        sdkInt: Int,
        powerSave: Boolean = false,
        shaderFailed: Boolean = false,
        autoDowngraded: Boolean = false,
        reducedMotion: Boolean = false
    ): GlassMaterial = GlassMaterial(
        tier = LiquidGlassMath.glassTier(
            settings.glassMode, sdkInt, powerSave, shaderFailed, autoDowngraded
        ),
        refractionDp = settings.glassRefractionDp,
        edgeBandDp = settings.glassEdgeBandDp,
        blurDp = settings.glassBlurDp,
        dispersionDp = settings.glassDispersionDp,
        tintOpacity = settings.glassTintOpacity,
        rimStrength = settings.glassRimStrength,
        magnify = settings.glassMagnify,
        lensSize = settings.glassLensSize,
        lensCorner = settings.glassLensCorner,
        inertia = settings.glassInertia,
        flat = settings.glassMode == 3,
        reducedMotion = reducedMotion || powerSave
    )

    /**
     * 弹簧派生：以设置 glassSpringStiffness/Damping 为基准（用户
     * 调节真生效），按用途乘系数并钳到安全域。系数按 LiquidGlass
     * v3.4 视频逐帧校准（默认设置下）：按下 441/0.62（膨胀约
     * 300ms、过冲约 8%）、回弹 399/0.65、长出 361/0.65（菜单
     * 约 450ms 落定）、收起 334/0.80（液态回收约 550ms）、
     * 开关穿越 460/0.62（约 330ms）、页面进 334/0.68、出 350/0.82。
     */
    fun spring(kind: GlassSpringKind, settings: Settings): GlassSpringSpec {
        val k = settings.glassSpringStiffness
        val z = settings.glassSpringDamping
        val spec = when (kind) {
            GlassSpringKind.PRESS_IN ->
                GlassSpringSpec(k * 1.16f, z * 0.86f)
            GlassSpringKind.PRESS_OUT ->
                GlassSpringSpec(k * 1.05f, z * 0.90f)
            GlassSpringKind.LENS_TRAVEL ->
                GlassSpringSpec(k, z)
            GlassSpringKind.POP ->
                GlassSpringSpec(k * 0.95f, z * 0.90f)
            GlassSpringKind.SETTLE ->
                GlassSpringSpec(k * 0.88f, max(z, 0.80f))
            GlassSpringKind.TOGGLE ->
                GlassSpringSpec(k * 1.21f, z * 0.86f)
            GlassSpringKind.PAGE_ENTER ->
                GlassSpringSpec(k * 0.88f, z * 0.94f)
            GlassSpringKind.PAGE_EXIT ->
                GlassSpringSpec(k * 0.92f, max(z, 0.82f))
            GlassSpringKind.LAYOUT_SHIFT ->
                GlassSpringSpec(k * 0.68f, z * 0.94f)
            GlassSpringKind.SELECT_PULSE ->
                GlassSpringSpec(k * 3.95f, z * 0.76f)
        }
        return GlassSpringSpec(
            // 选中脉冲是唯一允许超 900 的快弹簧（旧 StiffnessMedium=1500）
            stiffness = spec.stiffness.coerceIn(
                80f, if (kind == GlassSpringKind.SELECT_PULSE) 1600f else 900f
            ),
            dampingRatio = spec.dampingRatio.coerceIn(0.35f, 1f)
        )
    }

    /**
     * 胶囊透镜拖动追赶弹簧：跟手须比旅行弹簧硬且近临界阻尼，
     * 否则匀速拖动产生固定滞后/过冲。下限 720/0.90 为旧手感
     * 常量，收编于此（调用处禁止再 maxOf 散写覆盖）。
     */
    fun lensDragSpring(settings: Settings): GlassSpringSpec {
        val travel = spring(GlassSpringKind.LENS_TRAVEL, settings)
        return GlassSpringSpec(
            stiffness = max(travel.stiffness, 720f),
            dampingRatio = max(travel.dampingRatio, 0.90f)
        )
    }

    /**
     * 胶囊透镜松手吸附弹簧：旅行刚度 + 惯性设置修正阻尼
     * （惯性越大阻尼越低、过冲滑行越远）。公式收编于此。
     */
    fun lensSettleSpring(settings: Settings): GlassSpringSpec {
        val travel = spring(GlassSpringKind.LENS_TRAVEL, settings)
        return travel.copy(
            dampingRatio = LiquidGlassMath.inertiaDampingRatio(
                travel.dampingRatio, settings.glassInertia
            )
        )
    }

    /** 纵向弹簧：阻尼比横向大 0.08，横纵节奏不同步产生果冻感。 */
    fun springY(kind: GlassSpringKind, settings: Settings): GlassSpringSpec {
        val base = spring(kind, settings)
        return base.copy(
            stiffness = (base.stiffness * 0.88f).coerceIn(80f, 900f),
            dampingRatio = (base.dampingRatio + 0.08f).coerceAtMost(1f)
        )
    }

    /** 角色配方表（唯一定义处；数值承 V22 手感，勿在控件里另调）。 */
    fun recipe(role: GlassRole): GlassRoleRecipe = when (role) {
        GlassRole.BUTTON -> GlassRoleRecipe(
            pressScaleX = 1.06f, pressScaleY = 1.08f,
            refractionScale = 1.15f, edgeBandScale = 0.85f, blurScale = 0.35f,
            dispersionScale = 1f, fillWhite = null,
            rimWidthDp = 1.2f, rimStrengthScale = 1.05f,
            magnifyFromSettings = false, saturation = 1.35f, brightness = 0.03f,
            suppressBase = 0.50f, surfaceAlpha = 0.96f
        )
        GlassRole.ACTION_BUTTON -> GlassRoleRecipe(
            pressScaleX = 1.05f, pressScaleY = 1.08f,
            refractionScale = 1.25f, edgeBandScale = 0.9f, blurScale = 0.3f,
            dispersionScale = 1.1f, fillWhite = null,
            rimWidthDp = 1.3f, rimStrengthScale = 1.15f,
            magnifyFromSettings = false, saturation = 1.4f, brightness = 0.03f,
            suppressBase = 0.50f, surfaceAlpha = 0.97f
        )
        GlassRole.ICON_BUTTON -> GlassRoleRecipe(
            pressScaleX = 1.12f, pressScaleY = 1.12f,
            refractionScale = 1.3f, edgeBandScale = 0.8f, blurScale = 0.3f,
            dispersionScale = 1.1f, fillWhite = null,
            rimWidthDp = 1.2f, rimStrengthScale = 1.1f,
            magnifyFromSettings = false, saturation = 1.35f, brightness = 0.03f,
            suppressBase = 0.50f, surfaceAlpha = 0.94f
        )
        GlassRole.CHIP -> GlassRoleRecipe(
            pressScaleX = 1.07f, pressScaleY = 1.10f,
            refractionScale = 1.1f, edgeBandScale = 0.8f, blurScale = 0.3f,
            dispersionScale = 1f, fillWhite = null,
            rimWidthDp = 1.1f, rimStrengthScale = 1f,
            magnifyFromSettings = false, saturation = 1.3f, brightness = 0.03f,
            suppressBase = 0.52f, surfaceAlpha = 0.92f
        )
        GlassRole.CARD -> GlassRoleRecipe(
            pressScaleX = 1.02f, pressScaleY = 1.03f,
            refractionScale = 0.8f, edgeBandScale = 1.1f, blurScale = 0.5f,
            dispersionScale = 0.8f, fillWhite = null,
            rimWidthDp = 1.1f, rimStrengthScale = 0.9f,
            magnifyFromSettings = false, saturation = 1.25f, brightness = 0.02f,
            suppressBase = 0.58f, surfaceAlpha = 0.92f
        )
        GlassRole.ACCORDION -> GlassRoleRecipe(
            pressScaleX = 1.015f, pressScaleY = 1.05f,
            refractionScale = 0.85f, edgeBandScale = 1f, blurScale = 0.45f,
            dispersionScale = 0.8f, fillWhite = null,
            rimWidthDp = 1.1f, rimStrengthScale = 0.95f,
            magnifyFromSettings = false, saturation = 1.25f, brightness = 0.02f,
            suppressBase = 0.58f, surfaceAlpha = 0.92f
        )
        GlassRole.CAPSULE_BAR -> GlassRoleRecipe(
            pressScaleX = 1.07f, pressScaleY = 1.10f,
            refractionScale = 1f, edgeBandScale = 1f, blurScale = 1f,
            dispersionScale = 1f, fillWhite = null,
            rimWidthDp = LiquidGlassTuning.RIM_WIDTH_DP, rimStrengthScale = 1f,
            magnifyFromSettings = false, saturation = 1.6f, brightness = 0.04f,
            suppressBase = 0.62f, surfaceAlpha = 0.88f
        )
        GlassRole.CAPSULE_LENS -> GlassRoleRecipe(
            pressScaleX = LiquidGlassTuning.PRESS_LIFT_SCALE,
            pressScaleY = LiquidGlassTuning.PRESS_LIFT_SCALE,
            refractionScale = 1.5f, edgeBandScale = 1f, blurScale = 0.2f,
            dispersionScale = 1.5f, fillWhite = 0.10f,
            rimWidthDp = LiquidGlassTuning.LENS_RIM_WIDTH_DP,
            rimStrengthScale = 1.25f,
            magnifyFromSettings = true, saturation = 1.25f, brightness = 0.02f,
            suppressBase = 0.45f, surfaceAlpha = 0.90f
        )
        GlassRole.TABS_LENS -> GlassRoleRecipe(
            pressScaleX = 1.10f, pressScaleY = 1.18f,
            refractionScale = 1.35f, edgeBandScale = 1f, blurScale = 0.25f,
            dispersionScale = 1.2f, fillWhite = 0.10f,
            rimWidthDp = 1.4f, rimStrengthScale = 1.2f,
            magnifyFromSettings = true, saturation = 1.3f, brightness = 0.02f,
            suppressBase = 0.48f, surfaceAlpha = 0.92f
        )
        GlassRole.BADGE -> GlassRoleRecipe(
            pressScaleX = 1.08f, pressScaleY = 1.08f,
            refractionScale = 1.2f, edgeBandScale = 0.7f, blurScale = 0.25f,
            dispersionScale = 1.2f, fillWhite = null,
            rimWidthDp = 1f, rimStrengthScale = 1.15f,
            magnifyFromSettings = false, saturation = 1.4f, brightness = 0.03f,
            suppressBase = 0.45f, surfaceAlpha = 0.95f
        )
        GlassRole.SLIDE_CONFIRM -> GlassRoleRecipe(
            pressScaleX = 1.16f, pressScaleY = 1.20f,
            refractionScale = 1.3f, edgeBandScale = 0.9f, blurScale = 0.3f,
            dispersionScale = 1.1f, fillWhite = 0.10f,
            rimWidthDp = 1.4f, rimStrengthScale = 1.2f,
            magnifyFromSettings = false, saturation = 1.35f, brightness = 0.03f,
            suppressBase = 0.48f, surfaceAlpha = 0.94f
        )
        GlassRole.SLIDER_THUMB -> GlassRoleRecipe(
            pressScaleX = 1.72f, pressScaleY = 1.08f,
            refractionScale = 1.4f, edgeBandScale = 1f, blurScale = 0.2f,
            dispersionScale = 1.2f, fillWhite = 0.10f,
            rimWidthDp = 1.4f, rimStrengthScale = 1.2f,
            magnifyFromSettings = true, saturation = 1.3f, brightness = 0.02f,
            suppressBase = 0.48f, surfaceAlpha = 0.92f
        )
        GlassRole.SWITCH_KNOB -> GlassRoleRecipe(
            pressScaleX = 1.30f, pressScaleY = 1.36f,
            refractionScale = 1.35f, edgeBandScale = 0.75f, blurScale = 0.2f,
            dispersionScale = 1.2f, fillWhite = 0.12f,
            rimWidthDp = 1.2f, rimStrengthScale = 1.2f,
            magnifyFromSettings = false, saturation = 1.35f, brightness = 0.03f,
            suppressBase = 0.45f, surfaceAlpha = 0.95f
        )
        GlassRole.CHECKBOX_CAP -> GlassRoleRecipe(
            pressScaleX = 1.26f, pressScaleY = 1.26f,
            refractionScale = 1.3f, edgeBandScale = 0.75f, blurScale = 0.2f,
            dispersionScale = 1.1f, fillWhite = 0.12f,
            rimWidthDp = 1.2f, rimStrengthScale = 1.15f,
            magnifyFromSettings = false, saturation = 1.35f, brightness = 0.03f,
            suppressBase = 0.45f, surfaceAlpha = 0.95f
        )
        GlassRole.MENU_SURFACE -> GlassRoleRecipe(
            pressScaleX = 1.02f, pressScaleY = 1.02f,
            refractionScale = 0.9f, edgeBandScale = 1.05f, blurScale = 0.6f,
            dispersionScale = 0.9f, fillWhite = null,
            rimWidthDp = 1.2f, rimStrengthScale = 1f,
            magnifyFromSettings = false, saturation = 1.3f, brightness = 0.03f,
            suppressBase = 0.60f, surfaceAlpha = 0.96f
        )
        GlassRole.SEARCH -> GlassRoleRecipe(
            pressScaleX = 1.03f, pressScaleY = 1.06f,
            refractionScale = 1f, edgeBandScale = 0.9f, blurScale = 0.4f,
            dispersionScale = 1f, fillWhite = null,
            rimWidthDp = 1.2f, rimStrengthScale = 1.05f,
            magnifyFromSettings = false, saturation = 1.3f, brightness = 0.03f,
            suppressBase = 0.55f, surfaceAlpha = 0.94f
        )
        GlassRole.INPUT -> GlassRoleRecipe(
            pressScaleX = 1.02f, pressScaleY = 1.04f,
            refractionScale = 0.9f, edgeBandScale = 0.9f, blurScale = 0.35f,
            dispersionScale = 0.9f, fillWhite = null,
            rimWidthDp = 1.1f, rimStrengthScale = 1f,
            magnifyFromSettings = false, saturation = 1.25f, brightness = 0.02f,
            suppressBase = 0.58f, surfaceAlpha = 0.94f
        )
        GlassRole.DIALOG -> GlassRoleRecipe(
            pressScaleX = 1.01f, pressScaleY = 1.01f,
            refractionScale = 0.85f, edgeBandScale = 1.1f, blurScale = 0.7f,
            dispersionScale = 0.8f, fillWhite = null,
            rimWidthDp = 1.2f, rimStrengthScale = 1f,
            magnifyFromSettings = false, saturation = 1.3f, brightness = 0.03f,
            suppressBase = 0.62f, surfaceAlpha = 0.96f
        )
        GlassRole.TOAST -> GlassRoleRecipe(
            pressScaleX = 1.04f, pressScaleY = 1.06f,
            refractionScale = 1.05f, edgeBandScale = 0.95f, blurScale = 0.5f,
            dispersionScale = 1f, fillWhite = null,
            rimWidthDp = 1.2f, rimStrengthScale = 1.1f,
            magnifyFromSettings = false, saturation = 1.35f, brightness = 0.03f,
            suppressBase = 0.58f, surfaceAlpha = 0.96f
        )
        GlassRole.SWEEP -> GlassRoleRecipe(
            pressScaleX = 1f, pressScaleY = 1f,
            refractionScale = 1.2f, edgeBandScale = 1.4f, blurScale = 0.4f,
            dispersionScale = 1.3f, fillWhite = 0f,
            rimWidthDp = 1.5f, rimStrengthScale = 1.2f,
            magnifyFromSettings = false, saturation = 1.45f, brightness = 0.04f,
            suppressBase = 0.40f, surfaceAlpha = 0.35f
        )
    }

    /**
     * 采样路径绘制参数（AGSL shader 输入）：胶囊栏/透镜等能拿到
     * 背景位图的控件走这里，数值与 V22 drawGlassSurface 完全一致
     * （含防印字 suppress、透镜模糊下限、运动期降档），只是收编
     * 到引擎一处。[lift] 为透镜按下抬起 0..1，[degraded] 为运动期
     * 降档（折射×0.65、色散关、快速模糊，suppress 不降）。
     */
    fun drawParams(
        role: GlassRole,
        material: GlassMaterial,
        density: Float,
        lift: Float = 0f,
        degraded: Boolean = false,
        into: GlassDrawParams? = null
    ): GlassDrawParams {
        val r = recipe(role)
        val isLens = role == GlassRole.CAPSULE_LENS || role == GlassRole.TABS_LENS ||
            role == GlassRole.SLIDER_THUMB
        val liftC = lift.coerceIn(0f, 1f)
        val refractionDp = material.refractionDp * r.refractionScale *
            (1f + 0.3f * liftC) * (if (degraded) 0.65f else 1f)
        val edgeBandDp = if (isLens) max(material.edgeBandDp * r.edgeBandScale, 20f)
            else material.edgeBandDp * r.edgeBandScale
        val blurDp = if (isLens) {
            // 防印字下限：透镜模糊不低于 1.6dp（抬起保留一半），
            // 运动期降档不破下限——V8.7 印字回归修复，勿降。
            max(
                (material.blurDp * r.blurScale).coerceIn(0f, 2f) *
                    (if (degraded) 0.6f else 1f),
                1.6f
            ) * (1f - 0.5f * liftC)
        } else if (degraded) {
            max(material.blurDp * r.blurScale * 0.6f, 4f * r.blurScale)
        } else {
            material.blurDp * r.blurScale
        }
        val params = into ?: GlassDrawParams(
            refractionPx = 0f, edgeBandPx = 0f, blurPx = 0f, dispersionPx = 0f,
            fillWhite = 0f, rimWidthPx = 0f, rimStrength = 0f, magnify = 1f
        )
        params.refractionPx = refractionDp * density
        params.edgeBandPx = edgeBandDp * density
        params.blurPx = blurDp * density
        params.dispersionPx = if (degraded) 0f
            else material.dispersionDp * r.dispersionScale * density
        params.fillWhite = r.fillWhite ?: material.tintOpacity
        params.rimWidthPx = r.rimWidthDp * density
        params.rimStrength = material.rimStrength * r.rimStrengthScale
        params.magnify = if (r.magnifyFromSettings) material.magnify else 1f
        params.saturation = r.saturation
        params.brightness = r.brightness
        // 防印字对比度压制：基准 + 色调微调，运动期不降。
        params.suppress = r.suppressBase + material.tintOpacity * 0.5f
        params.fastBlur = degraded
        return params
    }

    /** 简化档降采样倍率（栏随模糊设置、透镜固定 1/4 防印字）。 */
    fun simplifiedDivisor(role: GlassRole, material: GlassMaterial): Int {
        val isLens = role == GlassRole.CAPSULE_LENS || role == GlassRole.TABS_LENS ||
            role == GlassRole.SLIDER_THUMB
        if (isLens) return 4
        return when {
            material.blurDp <= 2f -> 2
            material.blurDp <= 6f -> 4
            else -> 8
        }
    }
}
