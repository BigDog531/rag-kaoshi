# DESIGN.md · 考研知识库问答 答辩汇报

## 全局视觉约定（学术风 · 学术蓝）

- 画布：1280×720；Slide padding 60；内容区 1160×600（y 60–660）
- 页眉（A2 模式）：eyebrow 16px 主色 + 主标题 34px Bold 主色 + 1px 贯通细线（#D6DCE5）
- 页脚：左「考研知识库问答 · 答辩汇报」14px #8B97A8，右页码「NN / 19」14px 主色；y 固定底部
- 视觉母题：每页页眉 eyebrow 章节号 + 贯通细线，仅落页眉一处
- 配色：主色 #1E4FA8 / 深 #0E3F8C / 浅 #E8EFF8、#F0F5FC / 中 #3D7BD9 / 警示 #D9534F / 数据黄 #FFC107（≤3%）
  文本 #1A2230 / #4A5568 / #8B97A8；线框 #D6DCE5 / #E5E7EB；背景 #FFFFFF / #F7F9FC
- 字体：中文 方正雅意黑 GB18030L2 R（加粗自动 B）；西文 Arial；封面英文 Times New Roman
- 字号阶梯：封面主标 72 / 页面主标 34 / 卡标题 24–26 / 正文 20–22 / 表格 16–18 / 页脚 14
- 卡体：浅色底 #F0F5FC 或白底 + 1px #D6DCE5 描边；深色实色卡每页 ≤1；禁止渐变卡底
- 截图素材：`assets/` 下 11 张真实界面截图（chat_desktop / quiz / analysis / kb / upload / usage / eval / settings / exam_points / admin_users / nav），2026-12-27 按定稿新 UI「纸墨研读」暖纸主题与问答页「原文批注」边栏重截，来源 `docs/proof/ppt-*.jpg`；图片仅掩码 Key（`sk-****a512`），无明文密钥
- 兜底交付：同目录已导出 19 页 PDF 版，9 个字体子集已嵌入；PPTX 本体由 slidep 生成时字体嵌入为 `local-policy-pending`，换机演示优先用 PDF

## 逐页设计

| # | 标题 | type | role | layout | visual | density |
|---|---|---|---|---|---|---|
| 01 | 封面 | cover | hero | 左对齐论文式封面 + 顶部主色条 | 无图，纯排版 | 字数约 60 |
| 02 | 目录 | catalog | supporting | 左深色栏 + 右 5 条编号 | 无图 | 字数约 130 |
| 03 | 项目背景与问题定义 | content | supporting | 三 KPI 卡 + 双栏（痛点 / 现有方案）+ 结论条 | 无图 | 字数约 320 |
| 04 | 可行性分析 | content | supporting | 五维卡片（3+2）+ 结论条 | 无图 | 字数约 330 |
| 05 | 软件过程模型 | content | supporting | 三栏对比（瀑布 / 敏捷 / 本项目混合）+ 结论条 | 无图 | 字数约 340 |
| 06 | 需求分析（一） | content | supporting | 左角色与用户故事 + 右功能地图 | 无图 | 字数约 330 |
| 07 | 需求分析（二） | content | supporting | 左 NFR 表 + 右优先级与砍需求 | 无图 | 字数约 340 |
| 08 | 项目计划与迭代 | content | supporting | 上时间轴 + 下双卡（预算复盘 / 风险登记） | 无图 | 字数约 330 |
| 09 | 创新点 | content | supporting | 6 行对比表 + 结论条 | 无图 | 字数约 360 |
| 10 | AI 赋能软件工程 | content | supporting | 三栏（AI 参与 / 人负责 / 怎么验证）+ 结论条 | 无图 | 字数约 360 |
| 11 | 关键设计决策 | content | supporting | 6 行决策表（决策 / 选择 / 备选差距 / 证据） | 无图 | 字数约 380 |
| 12 | 架构设计 | content | supporting | 上架构链路图（Box 节点）+ 下三卡 | 无图 | 字数约 260 |
| 13 | 功能地图与界面 | content | supporting | 三张真实截图 + 页面清单 | nav/kb/upload 截图 | 图片 3 张 |
| 14 | 核心演示 1：RAG 问答 | content | hero | 左桌面大图 + 右四条要点 | chat_desktop.jpg | 图片 1 张 / 字数约 240 |
| 15 | 核心演示 2：刷题与分析 | content | hero | 左两张竖图 + 右双块说明 | quiz.jpg、analysis.jpg | 图片 2 张 / 字数约 240 |
| 16 | 测试、压测与检索质量 | content | supporting | KPI 四联 + 压测表 + 软肋条 | 无图 | 字数约 300 |
| 17 | 部署与安全 | content | supporting | 左部署卡 + 右安全清单 + 底部实测条 | 无图 | 字数约 330 |
| 18 | 三态总结与展望 | content | supporting | 四象限状态表 + 下一步 | 无图 | 字数约 300 |
| 19 | 结束页 | ending | hero | 居中致谢 + 证据入口 | 无图 | 字数约 50 |

## 配图清单

| 文件 | 用途 | 来源 | 真实内容 | 使用页 |
|---|---|---|---|---|
| assets/chat_desktop.jpg | L1 主视觉证据 | 真实界面截图（2026-12-27 新 UI，docs/proof/ppt-*.jpg） | 桌面端 RAG 问答、13 条编号引用与右侧「原文批注」边栏 | P14 |
| assets/quiz.jpg | L1 证据 | 真实界面截图（2026-12-27 新 UI） | 刷题页学习概览与今日练习 | P15 |
| assets/analysis.jpg | L1 证据 | 真实界面截图（2026-12-27 新 UI） | 外部问答分析输入页 | P15 |
| assets/nav.jpg / kb.jpg / upload.jpg | L2 证据 | 真实界面截图 | 导航、知识库、资料上传 | P13 |
| assets/usage.jpg / eval.jpg / settings.jpg / exam_points.jpg / admin_users.jpg | 备用 | 真实界面截图 | 用量、评测、API 设置、考点、用户管理 | 备用 |

## 修订记录

- 2026-12-27：按 `PPT-修订要点与答辩话术-20261226.md` 修订第 4（五维可行性与备选理由）、7（未排期理由与测试口径）、8（Sprint 分组理由与日期对照）、10/16（测试 554 / CI 529，泛化复测数据）、13/14（新 UI 与原文批注）、15（三档结论措辞）、18（最新三态）页；导出 19 页 PDF 兜底版。配图来源统一为 2026-12-27 新界面。
- 配套材料：同目录 `答辩彩排稿与话术卡-20261227.md`（19 页按页计时稿 + 可打印话术卡 + 12 条追问应答）。
