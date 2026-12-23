# 0.3.32 交接（第三轮体验审查 49 项 + PC/TV 验证版 收尾）

基准：第三轮 49 项（A01–A25 / W01–W26），基准提交 Web `052d96c`、App `5429f8f`、0.3.30 / 35。
本轮交付：App 0.3.32 / 37（`C:\AI\demo\yingyin-app`）；Web `C:\AI\demo\yingyin`（0.3.32，本地 main 无 remote）；小样 `public/prototypes/{pc.html,tv.html}`。

## 1. Android 25 项

| 编号 | 状态 | 实现 / 证据 |
|---|---|---|
| A01 集名撞号 | 已改（单测） | `Data.kt` 集键保留季/集/上下篇/特别篇；重复键 `matchEpisode` 返回 null，不取第一个；`CoreLogicTest` 覆盖 |
| A02 单集跨线路兜底 | 已改（单测） | `Data.kt` 仅正片/电影类允许单集兜底，第 N 集/花絮不兜底；`CoreLogicTest` |
| A03 实际线路写历史 | 已改 | `NewScreens.kt:332-343/370-413` 写 `playActual*`，`Player.kt:486` 起播/自动切线 `onActualLine` 上报 |
| A04 续播集身份 | 已改 | `NewScreens.kt:2203-2218/2345` 集名/线路匹配才恢复，否则 0ms 并提示 |
| A05 切线路保留集 | 已改 | `NewScreens.kt` 按集名对齐，缺集回退并出 `lineSwitchHint` |
| A06 缓冲期暂停意图 | 已改 | `Player.kt` `wantPlay` 与 `isPlaying` 分离，缓冲点暂停保持暂停 |
| A07 连播倒计时/取消 | 已改 | `Player.kt:861-887` 5s 倒计时 + 立即下一集 + 取消 + 连播开关 |
| A08/A09 音轨字幕 | 已改（未真机） | `Player.kt:177/275/291` 组内枚举、自动/关闭/指定、`setTrackTypeDisabled` |
| A10 失败分类与按钮 | 已改 | `Player.kt:121/162/1106` 分类 + 重试/换线/返回 |
| A11 keepScreenOn | 已改 | `Player.kt:416` 仅实际播放亮屏 |
| A12 边到边避让 | 已改（未真机缺口） | `Player.kt` 各控制层 `WindowInsets.safeDrawing` |
| A13 MediaSession/耳机 | 已改（未真机） | `Player.kt:222/608-727` 平台 MediaSession 回调+元数据+状态，`ACTION_AUDIO_BECOMING_NOISY` 暂停，音频焦点=true |
| A14 声明 vs 实测画质 | 已改 | `NewScreens.kt:1959-1997` 徽标区分实测/声明/待确认 |
| A15 倍速菜单+记忆 | 已改 | `Player.kt:920-935/261/727/1079` 直接选档 + 记住上次倍速 |
| A16 播放器选集面板 | 已改 | `Player.kt:963` 当前/上一/下一/连播，50 集分段滚动 |
| A17 超长选集卡顿 | 已改（未千集真机） | `Data.kt:162-177` 分段，`NewScreens.kt:2554-2650` 每 100 集一段只渲染当前段 |
| A18 首页推荐刷新 key | 已改 | `NewScreens.kt:846` 用列表身份更新 |
| A19 空历史首页 | 已改 | `NewScreens.kt:948-983` 去大块空态，改紧凑引导+下方推荐 |
| A20 搜索结果归属 | 已改 | `NewScreens.kt:990/999/1118` 记录已提交词，改字隐藏旧结果并提示 |
| A21 筛选前10值 | 已改 | `NewScreens.kt:1375/1782` 默认10项 + 更多展开可滚动，已选值保留 |
| A22 筛选独立游标 | 已改（单测，未真机多页） | `Data.kt:104-160` `FilterFill` 每筛选键独立游标/已见 wid/bottom，换筛选清；`NewScreens.kt:1657-1776` 未到底不谎报 |
| A23 自适应网格列数 | 已改（单测，未真机横屏） | `Data.kt:180-192` + `NewScreens.kt:1918-1950` 按可用宽度/最小卡宽计算，3–6 列 |
| A24 源目录/播放分测 | 已改（单测，未公网样本） | `Data.kt:76-101/931-1000` 目录通过后再 probeLines 验播放；`SourceScreen.kt:298-350` 分行显示，目录通过可保存 |
| A25 历史进度按集身份 | 已改 | `Library.kt` 保留进度核对集键，不再只看下标 |

验证：`./gradlew testDebugUnitTest assembleRelease` BUILD SUCCESSFUL；27 条单测（CoreLogicTest 16 + PlayerUiLogicTest 4 + Round3CompletionTest 7）0 失败；真机 `83e3caf8` 安装 0.3.32/vc37，`phone_smoke.py` PASS。

已知未真机点验：A08/A09/A12/A13/A17（千集流畅度）/A22（公网多页换筛选）/A23（平板/横屏）/A24（公网目录通播放坏样例）。可选未做：分类入口平铺网格仍 2 列；FilterFill/SourceTest 状态是进程内存，重启不保留。

## 2. Web 24 项

| 编号 | 状态 | 说明 |
|---|---|---|
| W01–W08 | 已改并复验 | 换线季集重匹配、保留播放/暂停意图、伪全屏不 pause+play、自动换线保留尝试记录、先播已有后台补线、真按钮防连点、故障进度独立阈值、下一集倒计时可取消 |
| W09 手机全屏控制层 | 已改（未真机浏览器） | `app.js:1760-1817`、`style.css:604-607/1257-1279`；390×844 伪全屏/原生全屏控件均在视口内并可靠退出 |
| W10 字幕/音轨 | 已改 | 显式自动/关闭/指定字幕，音轨列表；烧录字幕不可关有提示；浏览器实测菜单可开 |
| W11 进度条指针 | 已改 | pointer 事件统一 + 预览 + 松手提交 |
| W12 快捷键 | 已改 | 避开 input/select/button/a、组合键和已处理事件 |
| W13 可访问性 | 已改 | 进度条 role=slider + aria 数值 + 键盘 ±5/±30/Home/End；按钮 aria-label 随状态；大播放/音量有名 |
| W14 菜单互切 | 已改 | 记录菜单类型，点另一入口直接切 |
| W15 四态等待/失败 | 已改 | 连接/缓冲/待点击/失败统一反馈 |
| W16 搜索统一去重 | 已改 | 主结果与补充进入同一合并集合统一去重 |
| W17 启动不挡评分 | 已改 | 评分后台取，先路由 |
| W18 手机轮播 | 已改 | 序号+可换行大标题，320/390/430 无横向溢出 |
| W19 轮播获焦暂停 | 已改 | focusin 暂停、focusout 恢复 |
| W20 线路标签 | 已改 | 实测画质/友好名为主、源代号次级；声明与实测分开 |
| W21 历史按 wid 合并 | 已改 | 同一作品不同来源只一条 |
| W22 分类返回恢复 | 已改并实测 | 查询/页面/滚动/筛选快照恢复（26 部 y=600 误差 0） |
| W23 长列表增量 | 已改并实测 | `syncListGrid` 保留节点/焦点/滚动位置；120→240 部节点引用不变 |
| W24 简介折叠 | 已改 | 真按钮 + aria-expanded |
| W25 画中画入口 | 已改 | 不支持时隐藏 |
| W26 手机详情首屏 | 已改并实测 | 390 宽片名 y=122、播放 y=181、选集 y=351~505；100 集首屏 24 格；320/390/430 无横向溢出 |

额外：`server.js serveFile` 补 Range/206 与 mp4/webm/vtt MIME（实测 206）；`prototypes` 见下。

## 3. 第五批 PC / TV 验证版

- `public/prototypes/pc.html`：左右分栏/窄窗折叠、播放暂停/进度/音量/倍速/全屏/画中画/WebVTT 字幕/键盘/Media Session/本地续播。
- `public/prototypes/tv.html`：1920×1080 等比缩放、方向键空间导航、明显焦点、逐层返回、100 集分段选集、线路/字幕/音轨/画质/倍速、控制层自动隐藏、安全区。
- `public/prototypes/media/demo.mp4`（15s，本地 ffmpeg 合成）+ `demo.vtt`；`verify.js` headless Edge 101/101 PASS；截图与 README 在目录内。
- 未验证：真实 PC 系统媒体键/画中画窗口、真实电视遥控器/HDMI overscan、真 HLS/多音轨/4K。

## 4. 未完成 / 建议后续
- 产品建议中未做的可选增强：播放锁定、睡眠定时、片尾跳过、自动旋转策略、App 画中画扩展；TV/PC 仍是验证版，不是完整正式端。
- 真机矩阵（报告第十章）尚未全套执行：多音轨/多字幕、缺口横屏、弱网/断网/解码失败样本、iOS Safari 全屏、Android/TV 真机、30 次 P95 性能统计。
- 持续登记格式与五角度观察法见报告第十二章（建议写入团队规范，代码未强制）。
