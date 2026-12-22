# 0.3.28 交接（2026-12-22）

> 逐条复核（评审 01–39）后补的「部分修」残留：网页 01/02/08/09/10/13/18、App 23/24/25/30、换集线路回归、台账 12 重跑。
> 版本：0.3.28 / versionCode 33（App `android/app/build.gradle.kts:21-22`；`docs/version.json`）。

## 改了什么

### 服务端 `C:\AI\demo\yingyin\server.js`
- **10 失败/超时计数**：`absorb()` 原来把 `{list:[], err}` 当空列表吞掉，`failed` 恒 0。现在 `up.err` 计 `failed++`，`querySource()` 按耗时区分 `timeout` / `net` / `parse`，`timeouts` 单独计数并透出 `/api/list`；`alive` 改为「成功响应（哪怕空）」。`rememberListBase()`：`failed>0` 时结果基本好给 5 分钟、过半源没回或空页给 60 秒，且不拿更弱的池子顶掉 `LIST_STALE`。
- **13 归并键**：`mergeKeyOf(it, srcKey)` 改为 片名|年份|粗类别：有年份也有类别才 `片名|年份|类别`（同名同年电影/剧集不再并）；有年份缺类别 `片名|年份|?`；没年份有类别 `片名|?|类别`；年份类别都缺按来源 `片名|?|?|来源` 保留独立条目。搜索合并 `mergeSearchVersions` 键同步加粗类别。
- **18 作品稳定键**：`apiDetailAll` 结果 `ok` 按源下标排序（base 标题/简介不再随谁先回变），详情增 `wid = workIdOfFields(片名, 年份, 粗类别)`；网页进度键优先用它（旧 `s|id` 键读时迁移）。

### 网页 `C:\AI\demo\yingyin\public\app.js`
- **02 列表翻页去重**：`renderList` 改为多页缓存 + 合并去重（片名|年份），翻到一页全是已有内容即停（`noNew`），出「没有更多了」；实测电影页 1+页 2 去重后 210 部（原 240，去掉 30 重复）。
- **01 partial 补全**：列表子标题显示「N/M 个源有回应 · K 个源失败或超时 · 其余源还在补…」；`partial` 时 2.6 秒后静默重取当前页并合并，最多 3 次。
- **08 请求取消**：`route()` 每次导航 abort 上一个 `NAV_CTRL`，`api()` 监听导航 abort 直接抛 `AbortError` 不重试；`RSEQ` 继续丢弃晚到结果。
- **09**：实测 `/api/search?wd=沈腾` 返回 5 条（含演员命中），演员/类型提示与实际一致。
- **18**：`workIdOf()` 优先详情 `d.wid`；`readProgress/readSeek` 增 `legacyWid` 迁移链（`s|id` → 片名键）。

### App `C:\AI\demo\yingyin-app`
- **23 hasMore**：`ServerPage` 增 `hasMore`（解析 `/api/list` 的 `hasMore`，老服务端 `page<50`）；`CategoryScreenServerV2.load()` 用 `!res.hasMore` 置 `endReached`；自动续拉仍以 30 条为门槛，但页尾有「加载更多」/ 失败变「加载更多失败，点我重试」/ 结束显示「没有更多了」；分页追加按 `itemKey` 去重。
- **24 离线**：`ServerPage` 增 `offline`；`Data.category()` 离线分支（home/all/private 与本地直连）`alive=0, offline=true`；离线时标题显示「N 部已加载 · 离线（本地源）」不再显示 `0/26` 或拿源总数顶替。
- **25**：`fillFiltered` 已知离线后不再每页先打 `ServerApi.list`；`loadingMore=false` 只在最新 token 清。
- **30 续播按集名**：`AppRouteV2.Detail` 增 `resumeEpName`（首页/历史 `onResume` 传 `entry.epName`）；`DetailScreenV2` 新增 `epResolved(line, target)`（`epKeyOf` 按集名对齐，找不到退回下标），5 处续播判断与选集初始位置统一走它；从播放器返回详情用集名判同一集。
- **换集线路回归**：`onEpChange` 原来固定回 `r.lineIdx`（最初选的线路）；现在按正在播的 `lineName` 找下标 `curIdx`，并写真实集名。

### 工具与台账
- **12 重跑**：`source_audit_v02.py --sources data/sources.json --workers 6 --list-timeout 12` → `reports/source-ledger-20261222-1629.json`（elapsed 44.3s，27 源，list 24 / search 24 / detail 24 / play 18 / usable 18，行含 `usable/search_ok/detail_ok/sample_id/sample_title/play_sample_id/play_same_sample`）；`build_ledger.py` 重建 `data/ledger.json`：totals `{sources:27, backends:22, list_ok:24, play_ok:18, usable:18, playable_backends:13, fail_kinds:{aes:2, http_403:2, dead:3, no_seg:1, local_skip:1}}`，`yardstick.usable_criteria` 已有；`/api/ledger` 回读 `usable_sources:18`。
- 新增 `yingyin/tools/qa/mergekey_verify.cjs`（归并键/作品键纯函数 10 条断言）。

## 验证
- `node --check server.js`、`node --check public/app.js` OK；`node tools/qa/mergekey_verify.cjs` → `ALL_OK mergekey_verify`；`node tools/qa/app_play_verify.cjs` → `ALL_OK`（两轮 30 listeners 一致）。
- 8899 重启后 `/api/list?cat=movie&page=1` 有 `failed/timeouts/partial/hasMore`，完整后 `alive=14 total=21 failed=15 timeouts=15 done=40 jobs=40`；`/api/detail` 返回 `wid`（如 `末日复仇者|2026|?`）与 lines。
- 浏览器实测 `#/cat/movie`：120 → 点加载更多 210 部（去重 30），`#lsub` 含「失败或超时」；`#/cat/series` 120 部。
- App：`./gradlew testDebugUnitTest assembleRelease` BUILD SUCCESSFUL（14 用例 0 失败）；APK `dist/yingyin-0.3.28.apk` 3,175,841 B sha256 `01ab2e89e12640fdb85c3d4c746010cd5105cb620fe27b7cb426b92b3cfe5eca`；真机 `83e3caf8` 装 0.3.28/vc33，`dumpsys package` 读回 33/0.3.28；`phone_smoke.py` PASS（MOVIE `120 部已加载 · 16/21 个源有回应`，SEARCH 9 部 4.8s）。

## 未做 / 已知残留
- GitHub Release 0.3.24–0.3.28 仍未建（gh CLI keyring token 失效，既有 blocker）。
- 网页列表 partial 自动补全的二次刷新只在代码路径核对（缓存已完整的分类直接完整返回，未在 partial 状态下肉眼等 2.6s 复现）；App 侧 `hasMore` 结束/重试文案未在真机点出来。
- 08 只做导航取消请求，没有对搜索补全循环单独 abort（`RSEQ` 仍拦截）。
