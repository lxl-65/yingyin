# 0.3.33 交接：统一片源排序（最快 + 实际分辨率最高）

规则规格与夹具：`C:\AI\demo\yingyin\docs\SOURCE-RANKING.md`、`public/source-rank.js`、`tests/source-rank.test.js`。
规则一句话：真实可播 → 有效分辨率（实测高度；码率低于档位最低码率则折算降档）→ 同档保留 ≥70% 最高码率的线路 → 起播最快；差 ≤300ms 比码率。未测完全部线路前只显示“测速中 x/y · 当前最优”，不宣称“最优”。用户手动选线/已开播不自动切走。

## 网页/服务端（Web 仓 `C:\AI\demo\yingyin` 提交 `92a3a7c`）
- `public/source-rank.js` 共享 UMD 排序模块，服务端和浏览器共用；`public/app.js` 删除本地 `effQ/better`，改用共享规则；`index.html` 载入 `source-rank.js?v=20261223-1` 与 `app.js?v=20261223-8`。
- `server.js`：`ffprobeQuality` 增 `bit_rate`（MP4/TS 也能测码率）；`probeQuality/qCache` v3 返回 `verified/startMs/bitrateUnknown`；`decorateLines` 使用共享排序，未测完不标 rec；新增 `POST /api/rank`（≤8 URL，并发 3，单条 7.5s 上限）。
- 实测：`node --test tests/source-rank.test.js` 6/6 PASS；`POST /api/rank` 本地测试片 `height=480,width=854,kbps=562,startMs=304,verified=true`；8899 详情页显示 `3 条线路 · 最优 1080P 1.9Mbps`，1080P 排在 720P 前（`tools/qa/source-rank-browser-report.txt`）。

## Android（App 仓，0.3.33 / 38）
- `ServerApi.kt`：`RankedQuality` DTO、`postRank(urls)` POST `/api/rank`（连接1.2s/读4s/总4.2s，失败返回 null）；`detail()` 解析服务端线路 `height/kbps/startMs/verified/bitrateUnknown/probed`。
- `Data.kt`：`Line` 增字段；纯函数 `effectiveHeight/rankLinesMeasured/isRankComplete/lineMeasuredLabel` 与 JS 同规则；`probeLines` 优先分批 `/api/rank`（每批≤8、总预算 4.3s），不可用时直连兜底但 `verified=false,height=0,kbps=0,probed=true`；`Repo.probeAndRank` 详情统一走排序；`buildPlayCandidates` 保持用户选线优先。
- `NewScreens.kt`：详情标题全部 probed **且有已验证线路** 才显示“最优”，否则“测速中 x/y · 当前最优”；线路卡主标签显示实测分辨率/码率/耗时或低码率折算；用户选线/已开播不自动切走。
- 测试：`./gradlew testDebugUnitTest assembleRelease` BUILD SUCCESSFUL；33 条单测（CoreLogic 16 + PlayerUi 4 + Round3 7 + SourceRank 6）0 失败；SourceRank fixture 从 Web 测试夹具拷贝。

## 未验证 / 边界
- 真机线路卡 150dp 两行排版、标题“最优/测速中”实际观感未目测；App 与真实服务端 `/api/rank` 联调仅通过装机 smoke（未逐条核对请求日志）。
- 详情探测若外层 4.5s 超时，部分线路会保持 `probed=false`，当前没有第二轮后台补测任务，界面会停在“测速中 x/y”。
- 档位最低码率、70% 门槛、300ms 容差是初始常量（`source-rank.js` RULES / Android 常量）；需要真实多源样本复核。码率是短样本估算，不等于全程稳定画质。
- 低码率降档的真实样本（如 1080P 500kbps）仅单测夹具验证，尚未在公网多源逐条核对。
