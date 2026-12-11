# CircuitLab V5 全局重构诊断与阶段报告

版本：5 / 5.0-v5。未推送、未编译 APK（遵用户「先别放进编译」）。
玻璃效果与 28 套主题：按指示无视不投入，现有体系保留未删。

## P0 诊断 D01–D23（源码定位 → 处理）

| 编号 | 问题域 | 源码定位 | V5 处理 |
|---|---|---|---|
| D01 | 无设计令牌、数值散落 | ui/theme/Theme.kt、Components.kt | 新增 Tokens.kt 统一令牌 |
| D02 | 安全区各页自理 | MainActivity.kt 各页 padding | AppScaffold 统一 edge-to-edge |
| D03 | 底栏 5 项含 AI设置 | MainActivity capsuleLabels | 4 项：首页/实验室/分析/我的 |
| D04 | 选中胶囊宽度固定 | GlassCapsuleBar/AppBottomNav | 实测文字宽（AppBottomNav） |
| D05 | 实验室底栏占画布 | MainActivity 92dp 留白 | 沉浸隐藏底栏 |
| D06 | 实验室纵向堆叠画布小 | LabScreen.kt | 56dp顶栏+画布铺满≥65%+56dp操作栏 |
| D07 | 工具箱/参数挤压画布 | LabScreen.kt | BottomSheet 覆盖不改画布尺寸 |
| D08 | Sheet 遮选中元件 | LabScreen/CircuitCanvas | focusSignal 相机平移 |
| D09 | 状态信息占布局 | LabScreen.kt | 状态胶囊画布内、右下适应/网格 |
| D10 | 布局写死/重叠 | EditorState/CircuitCanvas | scene/LayoutEngine 网格+螺旋找空位 |
| D11 | 导线斜线穿元件 | CircuitCanvas.kt | scene/WireRouter 正交 A* 避障 |
| D12 | 交叉与节点混淆 | CircuitCanvas.kt | 跨线弧 + 节点仅≥3线汇合 |
| D13 | 标签重叠遮线 | CircuitCanvas.kt | scene/LabelPlacer 8候选零重叠硬约束 |
| D14 | 符号不规范/选中绿光晕 | CircuitCanvas.kt | 课本符号、线宽2dp、青蓝描边 |
| D15 | 端子触控小 | CircuitCanvas.kt | 10dp视觉/44dp触控三态 |
| D16 | 连线仅点选 | LabScreen.kt | 拖拽橡皮筋吸附24dp+点选备选 |
| D17 | 非法连接无提示/导线W元件 | EditorState.kt | Snackbar警告不阻止、连线模式、旧W兼容 |
| D18 | 工具箱横排截断 | LabScreen.kt | 3列网格每项≥88dp |
| D19 | 参数修改不直观 | LabScreen.kt | 参数Sheet三档+读数Tile+输入校验+规格滑杆+变阻器双向联动 |
| D20 | 动态效果不真实 | CircuitCanvas.kt | 粒子弧长匀速clamp(kI)、亮度sqrt、电表200ms缓动 |
| D21 | 分析页空状态无出路 | AnalysisScreen.kt | 步骤条+主次按钮+内置离线例题+六步折叠同步高亮 |
| D22 | 首页/我的/历史层级弱 | Home/Settings/Records | 主入口大卡、我的4区块AI折叠Key掩码、等宽Tab徽标空状态行动 |
| D23 | 小字号/触控/文本截断 | 全仓 grep（Lab 10sp等） | 最小12sp、触控≥44dp、数值不换行空格单位、说明≤2行 |

基线：6 测试电路快照（单电阻/串联/并联/混联/变阻器/多开关）引擎数值断言不变，见 scene 测试夹具。

## P1–P7 落地摘要

- P1 Tokens/AppScaffold/安全区/4项导航/实验室沉浸：完成（MainActivity 接线四项，玻璃胶囊保留作底栏）。
- P2 实验室布局契约：完成（画布约82%页高）。
- P3 渲染管线 scene 包（LayoutEngine/WireRouter/LabelPlacer/CircuitSceneBuilder）：完成纯逻辑+测试；绘制层 CircuitCanvas 保留 V4 静态缓存管线，scene 为布局/布线/标签权威逻辑层（整合说明见未尽项）。
- P4 交互：完成（端子三态、拖拽连线、非法警告、连线模式、工具箱网格、参数Sheet、详情分段）。
- P5 动态：完成（粒子/亮度/电表/高亮300ms/动画开关速度三档/CoachMark 6步/单行淡出提示）。
- P6 分析/首页/我的/历史：完成。
- P7 自动化检查：52 项 JUnit 全过（新增34+既有18）：6电路布局零相交、标签零重叠视口内、导线正交不穿元件、引擎快照一致、旧存档载入。字号≥12sp grep 通过。截图矩阵：本环境无模拟器，做不到，如实报告，未假装。

## 性能与保护

单Canvas静态缓存动态分离保留；缩放0.5–3x；画布无blur；引擎缓存/防抖保留 V4 成果。模型/引擎/连接/参数范围/存档格式/路由/AI接口/撤销重做行为不变；视图场景数据独立存放（scene 包）。

## 未尽项（如实）

1. CircuitCanvas 绘制尚未逐帧消费 CircuitScene（scene 已可生成完整场景，绘制层仍用 V4 内置布局/标签避让）；下一步把绘制切到 scene 输出可进一步统一。
2. 参数滑杆为 P4 规格实色滑杆（4dp轨道/20dp白拇指/刻度），玻璃滑杆保留在设置页。
3. CoachMark 高亮环近似定位；Sheet 焦点遮挡比例近似。
4. 重复导线只提示不重复建线（防污染存档）。
5. 无真机 fps/截图验证；Compose 语义层需 CI 编译最终确认。

## 验证

- JUnit：OK (52 tests)，0.764s。
- 全源码 kotlinc 语法错误 0（其余为无 Android/Compose classpath 的 unresolved 噪音）。
- 主源码约 20,170 行。
