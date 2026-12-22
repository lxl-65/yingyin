# 影视仓 0.3.24 交接（2026-12-22）

> 状态：**已发布**（2026-12-22，Pages `version.json` → 29 / 0.3.24；APK sha256 `d96a837b…` 与 `dist/SHA256-0.3.24.txt` 一致）。

## 修的是评审第一阶段（播放链路）

| 编号 | 问题 | 改动 |
|---|---|---|
| 04 | 详情页选的线路没传给播放器，起播从候选首项开始 | `AppRouteV2.Play` 新增 `lineIdx`；`NewScreens.kt` 的 `onPlay` 把 `line` 映射成下标带上；`PlayerScreen(lineIdx=…)`；`buildPlayCandidates` 把选中线路排第一 |
| 05 | 续播卡住后不切线（看门狗只认 `currentPosition==0`） | `Player.kt` 看门狗改成「缓冲中且 `playWhenReady`（非主动暂停）+ 位置 8 秒没变化」→ 换下一条候选；`ci` 只增，每条候选只试一次，试完报「所有线路都没有响应」 |
| 06 | 切线按集数位置取集，缺集/排序不同会播错集 | `Data.kt` 新增 `epKeyOf / matchEpisode / buildPlayCandidates`：按集名/集号（第12集、EP12、12、日期期数）对齐；对不上就不给候选，全部对不上提示「回详情换一条线路」；电影/单集（选中线路只有 1 集）允许单集兜底 |
| 07 | Web 播放失败两条坏线互相 ping-pong | `public/app.js`：`window.__yyPlaySess` 按 `s|id|ei` 记已试线路；自动切线只换没试过的，整场最多 3 条；`playing` 事件或用户手动换线会清空 |
| 17 | Web 侧栏切线不保进度 | 抽出 `switchLine()`：先存 `_seekTo:<title>` 和 `prog:` 再跳；侧栏 `#wlines` 和播放器菜单 `#pline` 都走它 |
| 30 | Android 选集操作误带上次续播进度 | 选集/自动续播都要求「同一集 + 同一线路（`lineIdx == lineResumeIdx`）」才恢复 `resumePositionMs` |

## 一起改的

- `Player.kt` 起播时打一行日志 `YYPLAY`：`start ep=… epName=… cand=1/N prefLine=… line=… url=…`（用于真机核对选线，常驻无害）。
- `CoreLogicTest.kt` 新增 5 个用例（集名归一、选中线优先、按集号不按位置、全缺集返回空、坏线跳过+单集兜底）。

## 实测（都在 0.3.24 / 29 这版）

- 单测：`./gradlew testDebugUnitTest` → BUILD SUCCESSFUL，`CoreLogicTest` **9 tests / 0 failures / 0 errors**。
- 构建：`./gradlew assembleRelease` → BUILD SUCCESSFUL，APK `dist/yingyin-0.3.24.apk` **3,168,274 B**，SHA256 `d96a837b57bd768be8eb28ed63e8c4325febc35a970052da3cfbda5238260e6b`。
- 真机 Mi Note 3 `83e3caf8`：`adb install -r` 成功，`dumpsys package` 读回 `versionCode=29 versionName=0.3.24`，首页显示 `v0.3.24`。
- 选线（04）：《哀乐中年》详情选第 3 条线路 → `YYPLAY start ep=0 … cand=1/4 prefLine=2 line=api.ffzyapi.com · feifan`（选中线排第一）；该线首集是 `/share/` 网页 → 报错后自动切 `cand=2/4 … ffm3u8` 并正常播放（截图：黑白老片片头）。
- 从「继续观看」进《哀乐中年》自动续播：`YYPLAY … cand=1/4 prefLine=1 line=360zy.com · 360zy`，无报错、正常播放。
- 看门狗（05）：《火场追凶》选线路 2 起播 → 缓冲 8s 后界面自动变成「线路 2/2」，随后报 `ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED`（两条线都不出画面时不会死循环）。
- `python tools/qa/phone_smoke.py --serial 83e3caf8` → **PASS phone smoke**（HOME / MOVIE 120 部·15/21 有回应 / SEARCH 9 部 5.0s）。
- Web（07、17）本机 8899 + 浏览器实测《金潮》播放页：
  - 侧栏点第二条线路 → `localStorage._seekTo:金潮 = 42`、`prog:金潮:第01集` 写入，hash 换到 `…/9fa80e17…/0`。
  - 连续派发 4 次 `error` → `tried` 累积到 3 条后出现 `#pfail` 失败面板（「这条线路播不出来」），**没有回到已试过的线路**。

## 没验证 / 已知边界

- 05 的「位置 >0 中途卡死切线」没有用真实卡顿源复现，只是逻辑改动 + 上述 `pos=0` 路径实跑。
- 06 的跨线错位只在单测覆盖（《金潮》第 4 条线路缺第 1 集这类数据），真机没过 UI 流程。
- 30 只改了两处判断条件，没做真机操作回放。
- 评审 01–03、08–39 未动（第二阶段起）。

## 发布链（未做）

```bash
# 1) 复制并算哈希
cp android/app/build/outputs/apk/release/app-release.apk dist/yingyin-0.3.24.apk
sha256sum dist/yingyin-0.3.24.apk > dist/SHA256-0.3.24.txt
# 2) docs/index.html 版本号、docs/version.json（29 / 0.3.24 / release 链接 / notes）、docs/RELEASES.md 加一行
# 3) cp dist/yingyin-0.3.24.apk docs/yingyin-latest.apk
# 4) gh release create v0.3.24 dist/yingyin-0.3.24.apk …（git push 常 TLS 失败，走 gh api）
```
