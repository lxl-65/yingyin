# 影视仓 0.3.27 交接（2026-12-22）

> 评审报告「第四节 需要运行验证的风险」第 2 条的实测与修复：来源编号跨端对应。

## 结论（实测）
- 服务端 `/api/list` 的 `entries[].s` 是服务端 `data/sources.json`（27 源）里的下标；App 的 `sources` 是 26 个内置源 + 自定义源（自定义排最前，且没有 `xj` 专线）。
- 实测同一批列表条目 231 条：按旧逻辑 `sources.getOrNull(e.s)` 有 **176 条下标偏移**（21–26 段整体错一位），其中 34 条是 `xj`（App 源表里没有）会被抓成别的源。确属真问题，不是理论风险。

## 改动
- `server.js`：`entries.push` 增带 `key`、`api`（与 `s` 并存，向后兼容）。
- `ServerApi.kt`：`meta()` 顺手缓存服务端源表「下标 → api」；解析条目时把 `key/api` 写进 `EntryRef`，老服务端缺字段就用缓存补。
- `Data.kt`：新增 `pickEntrySource()`（api 优先、key 次之；带标识却对不上就跳过，只有无标识的旧/本地条目才退回下标）；`detail()` 的 `sid`/`alts` 经 `ServerApi.apiForIndex()` 换算成 App 里的源 key。
- `Library.kt`：收藏/历史快照保留 `entries[].key/api`，旧记录默认空串。
- 顺带把分页取子分类的逻辑抽成 `categorySlot()` 纯函数并补测。
- 网页仓新增 `tools/qa/app_play_verify.cjs`（评审 18/19 的 node 实跑脚本入库）。

## 验证
- `./gradlew testDebugUnitTest` → 14 个用例全过（新增 `serverEntryIndexResolvesByApiNotPosition`、`categorySlotRotatesSubCategoriesWithOwnPageNumbers`）。
- 线上 `/api/list` 实测：条目 231 条全部带 `api`；用 App 的 26 源表核对，197 条按 api 命中、34 条 xj 正确跳过、0 条误抓（修前 34 条误抓 + 142 条错位）。
- `assembleRelease` 成功；`dist/yingyin-0.3.27.apk` 3,173,896 B，SHA256 `8c19d97b2fc2d05631653664cc394af40d79e6cd9b531e54503a5abac36b418a`。
- 真机 `83e3caf8`：`dumpsys` → `versionCode=32 versionName=0.3.27`；`phone_smoke.py` → PASS（MOVIE `120 部已加载 · 14/21 个源有回应`，SEARCH `9 部` 4.9s）。

## 同轮第四节其余风险（真机实测）
- 历史记录写入性能：播放时主线程 CPU 采样 0.0%（`top -H`，进程总计 ~46–51%，ExoPlayer 线程 ~15%）；稳态播放期间 HWUI 渲染 0 帧（视频走 Surface，UI 静态）；写入频率 5 秒一次、`SharedPreferences.apply()` 异步落盘、历史上限 30 条。未见主线程卡顿证据。
- 大量集数页面：120 集动漫《长生未央》详情加载+滚动 167 帧 0 卡顿（p90 12ms / p99 14ms）；展开选集再滚动 173 帧 0 卡顿（p90 8ms / p99 12ms）。未测 1000 集级样本。
- 自动化覆盖：选线（首选线路先播、跨线按集号对齐、缺集提示）、续播（缺集不给候选）、分页（`categorySlot`）、请求竞态（更新检查取最高版本）均有单测；网页进度键迁移与监听清理有 node 实跑脚本。UI 层续播条件（选集/线路同时匹配）仍靠真机日志人工核对。
