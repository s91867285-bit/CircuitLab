# 电路实验室 CircuitLab — 架构与阶段说明（第一阶段）

AI 初中物理电路分析助手，面向九年级电学：识别、计算、模拟、讲解。
第一阶段交付：架构设计 + 项目骨架 + 首页/分析页/实验室演示/设置体系 + 电路模型与计算引擎。
**诚实声明：拍照识别（CameraX/OCR/结构解析）与 AI 讲解尚未接入**，仅定义接口契约，UI 明示，不假装。

## 1. 技术选型

| 层 | 选型 | 理由 |
|---|---|---|
| 语言/UI | Kotlin + Jetpack Compose（Material3） | 原生、声明式、动画状态管理 |
| 架构 | MVVM（UI 状态单向流，ViewModel 后续阶段引入） | 可测、可维护 |
| 玻璃 UI | 英语助手液态玻璃 View 控件原样移植 + AndroidView 嵌入 Compose | Compose 无等价折射/透镜实现；原样移植保证手感一致 |
| 计算 | 本地改进节点法（MNA）引擎，纯 Kotlin | 离线、可单测、数值权威 |
| 识别（五阶段） | CameraX + ML Kit OCR（中文）+ 独立拓扑解析 | OCR 只读字，结构另行解析 |
| AI（六阶段） | 可替换接口层（OpenAI 兼容优先：DeepSeek/豆包，适配 Gemini/Claude） | 服务商可换、Key 用户自配 |
| 存储（后续） | Room（历史/错题/记录/实验） | 本地优先 |

依赖规划（已写入 app/build.gradle.kts 的为第一阶段实际依赖）：
Compose BOM 2024.12.01、activity-compose、lifecycle-viewmodel/runtime-compose、coroutines、appcompat（玻璃控件）、core-ktx；后续阶段再加 CameraX、ML Kit text-recognition-chinese、Room、OkHttp，避免未用依赖拖慢首版编译。

## 2. 模块分离（包结构）

```
com.circuitlab.app
├─ MainActivity.kt            单 Activity，底部玻璃连体胶囊导航（首页/实验室/分析/设置）
├─ ui/
│  ├─ theme/Theme.kt         深墨蓝实验室风色板与字体
│  ├─ common/Components.kt   玻璃卡片/分区标题/空状态
│  ├─ home/HomeScreen.kt     首页六入口：拍照分析/相册导入/电路实验室/历史题目/错题收藏/学习记录
│  ├─ analysis/AnalysisScreen.kt  分析页分区：原图区 / 交互电路图区 / 分步讲解区 + 动画控制条
│  ├─ lab/LabScreen.kt       实验室骨架 + 真实引擎动态演示（滑动变阻器）
│  ├─ settings/SettingsScreen.kt  设置两二级页（应用外观/玻璃效果）+ 常驻预览 + 进出动画
│  └─ glass/                 英语助手液态玻璃全套移植（见 §4）
├─ domain/
│  ├─ model/CircuitModel.kt  节点/元件/电路/求解结果/故障枚举，含识别置信度
│  └─ engine/                CircuitEngine 接口 + MnaCircuitEngine + SeriesParallel 工具
├─ recognition/Recognition.kt  识别接口契约（五阶段实现）
├─ ai/AiTutor.kt               AI 讲解接口契约（六阶段实现，六步结构 + 高亮绑定）
└─ data/Repositories.kt        存储接口契约（Room 实现后续接入）
```

## 3. 核心设计原则

1. **计算不依赖 AI**：物理数值全部由本地 MNA 引擎按真实连接关系求解；AI 只理解题目、组织讲解语言。讲解与动画数值以引擎输出为准，杜绝「讲解说增大、动画显示减小」。
2. **识别不编造**：元件带 `confidence`；低于阈值（默认 0.8）标记为不确定，UI 高亮并要求用户确认/手动修正（改元件类型、连接、参数），修正直接落模型后重算。
3. **离线核心**：编辑、计算、模拟、历史记录离线可用；AI/识别为增强层，断网降级不崩。
4. **初中范围**：理想电表（电流表 0Ω、电压表断路）、电源无内阻、灯泡按电阻+实际功率判亮度；不引入高中方法。复杂电路引擎用节点法求解，讲解仍用串并联化简语言呈现。
5. **故障明示**：短路（电源被零电阻通路跨接）、断路、无电源、结构不可解分别返回，不伪装成功。

### 计算引擎（第一阶段已实现并实测）
改进节点法：电导矩阵 + 电压源支路方程，高斯消元（部分主元）；导线/电流表大电导近似；悬空子电路电势记 0。支持任意串并联混合、多开关、滑动变阻器、电压表测任意两点。
实测通过（kotlinc 编译运行断言）：单电阻 0.6A、串联 0.2A/2V/4V、并联干路 0.9A、混联 0.4A、变阻器 0.4→0.2A、短路判定。JUnit 版在 `app/src/test/.../MnaCircuitEngineTest.kt`（8 项，覆盖任务书场景 1–6、8、9）。

## 4. 液态玻璃移植（英语助手全套）

原样移植文件（仅改包名与 R 引用，逻辑未改）：
`GlassCapsuleBar`（2360 行：底部连体胶囊、透镜弹簧/速度形变、松手立即响应、不瞬移、惯性、滑块大小 70–180%、圆弧度、双层裁切内容对齐、印字压制、完整/简化/兜底三档、RuntimeShader SDF 折射+色散）、
`GlassSeekBar`（参数玻璃滑杆，固定参数外观）、`LiquidGlassMath`、`LiquidGlassRefraction`、`LiquidGlass`、`GlassScrollBarView`、`HighRefresh`（高刷投票+ADPF）、`AppSettings`（玻璃参数+主题色持久化，SharedPreferences+StateFlow）。

适配说明（如实）：
- **Compose/View 混用**：玻璃控件为自定义 View，经 `AndroidView` 嵌入（`ui/glass/GlassWidgets.kt` 桥接：`GlassBottomBar`、`GlassSlider`）。底部导航滑动实时切页、松手立即触发，与英语助手一致。
- **背景采样**：第一阶段未接 `backdropCapture` 页面快照，透镜用程序化深墨蓝渐变模拟折射；接口已预留，后续接 Compose 页面快照后为真折射。
- **ThemeAccent**：只移植色板推导+28 预设+4 配色方案；英语助手的全树换色遍历依赖 XML 视图树，Compose 由状态驱动换色，不移植遍历部分。
- **设置体系**：两二级页结构移植并适配为「应用外观 / 玻璃效果」（原悬浮窗项不适用本应用）；顶部常驻预览约 35% 高、下方滚动调整；玻璃参数全部滑杆（档位/折射/边缘带/模糊/色散/色调/高光边/中心放大/弹簧刚度/阻尼/惯性/滑块大小/圆弧度）；进出动画右滑入+淡入 320ms、返回反向。
- 深墨蓝玻璃面板质感：`colors.xml` 与英语助手同值，玻璃卡片半透明渐变+发丝描边，内容层高对比保辨识。

## 5. 编译与运行

- Android Studio 打开 `CircuitLab/` 目录，Gradle 同步后运行 `app`（minSdk 26，compileSdk/targetSdk 35，JDK 17）。
- 命令行：`./gradlew assembleDebug`（需自备 Gradle Wrapper 或本机 Gradle 8.9；本包未含 wrapper jar）。
- 本地验证（本环境）：XML 全部解析通过；引擎+断言 kotlinc 编译运行全 PASS；全源码 kotlinc 检查除缺 androidx/Compose 依赖的 unresolved 噪音外无自身语法错误。**Gradle 完整编译未在本环境完成**（本地 Gradle daemon 受限，与英语助手同因），APK 待 GitHub Actions 或 Android Studio 编译验证——不假装已出 APK。
- API 配置：第一阶段无外部 API、无需 Key。第六阶段 AI 接入时 Key 由用户在应用内配置、安全存储，不硬编码。

## 6. 下一阶段计划

- **第二阶段**：电路编辑器（元件库、拖拽放置、导线连接、点选改参数、缩放平移）+ 标准化元件绘制（Canvas），模型直连引擎实时求解。
- **第三阶段**：动态分析完善（开关/滑片/故障的推理链生成：先判电阻变化→连接方式→欧姆定律）、电表读数与量程、灯泡亮度、动态电流箭头动画。
- **第四阶段**：同步动画教学（讲解步↔元件/支路高亮、数值同步、回看控制完善）。
- **第五阶段**：拍照识别（CameraX+ML Kit OCR+拓扑解析：元件检测、导线连接、交叉点判定、不确定标记与手动修正 UI）。
- **第六阶段**：AI 讲题接入（可替换服务商、六步讲解、数值以引擎为准校验）。
- **第七阶段**：Room 存储（历史/错题/记录/实验保存）、测试补全（任务书 10 场景）、性能与 APK 发布（新 GitHub 仓库待用户创建后接 Actions 自动发布，同英语助手模式）。

---

## V2 全量版（2 / 2.0-v2，二至七阶段一次性完成）

- **电路编辑器**：8 类元件（电源/灯泡/定值电阻/滑动变阻器/开关/电流表/电压表/导线）添加、拖动、两步点端子连线、改参数（玻璃滑杆）、删元件/导线、保存/载入实验（Room）。
- **动态分析推理链**：开关通断、滑片移动（先判接入电阻→总电阻→欧姆定律→电流→电压/亮度）、电表读数、短路/断路故障，逐步推理非直接给结论。
- **实时模拟**：MNA 引擎真实计算，电流方向动画、支路 U/I 标注、灯泡亮度光晕、电表读数、缩放平移点选。
- **拍照识别**：系统相机拍照 + 相册导入，ML Kit 中文 OCR 本地读字；电路结构由 AI 视觉解析（用户主动点解析才发图），confidence<0.8 标记须确认，手动修正元件/参数/连接（跳编辑器）。**诚实限制**：结构识别准确率取决于所配视觉模型与图片清晰度，交叉导线/手写标注/倾斜拍摄易错，故强制确认环节；无 Key/未启用如实提示不编造。纯文本模型（如 DeepSeek chat）不支持带图，需视觉模型（Gemini/豆包视觉/Claude 等）。
- **AI 配置照搬英语助手**：服务商 DeepSeek/豆包/Gemini/Claude/OpenAI兼容/自定义、Base URL（https 校验）、Key 加密存储+清除、模型/温度/超时/MaxTokens、测试连接、额度卡（DeepSeek 真实余额、Gemini 无接口+AI Studio 入口、本地用量统计）、直连风险警告。
- **AI 分步讲题**：六步结构，数值以本地引擎为准注入，AI 只组织语言；无 AI 时本地模板六步离线可用。播放/暂停/上一步/下一步/重播，高亮元件同步。
- **存储**：Room 历史题目/错题收藏/学习记录/实验保存真实可用。
- **测试**：任务书 10 场景 + 原 8 项共 18 项 JUnit 实测通过（kotlinc 本地运行）。
- **玻璃与设置**：英语助手全套移植保持（连体胶囊/透镜/印字压制/松手立即响应/玻璃滑杆/两二级页常驻预览）；GlassSeekBar 的 RectF set().apply 未解析问题已修（set 返回 Unit），全仓 grep 无同类。
- **未验证**：本地 Gradle daemon 受限，完整 assembleDebug 以 GitHub Actions 为准；真机拍照/OCR/AI 视觉效果待实测。

## V3（3.0-v3）闪退修复 + 实验室深度优化

- 闪退根因：GlassSeekBar 照搬英语助手 AppCompatSeekBar，但主题降为框架 Material（非 AppCompat 后代），AI设置/设置二级页一建玻璃滑杆就崩；改框架 SeekBar + 主题改 AppCompat.NoActionBar 双修，AndroidView 工厂降级。
- 拍照闪退：Manifest 声明 CAMERA 却未运行时申请，调系统相机抛 SecurityException；移除声明走系统相机，launch/OCR/AI 全包裹降级。
- 全页加固 + 全局崩溃日志（设置主页可查看/复制/清空）。
- 实验室页深度优化：顶栏状态/撤销重做、大画布缩放吸附自动整理横平竖直走线、底部工具箱抽屉、首次引导、规范符号、导线状态与电流粒子、标签避让、底部参数面板、运行/暂停/单步/重置/调速、交互动画。
- 页面变化动画：底部胶囊方向感知滑入淡入、记录页进出、设置二级页统一曲线。
