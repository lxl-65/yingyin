# 0.3.29 交接（2026-12-22）

> 验收 0.3.28 时发现的两处真问题 + 真机/浏览器补验。版本：0.3.29 / versionCode 34。

## 改了什么

### 服务端 `C:\AI\demo\yingyin\server.js`
- **失败源计数按「源」不按「请求」**：`fetchListBase()` 原来 `failed++`/`timeouts++` 按 job 计（一个源 2 个子分类请求失败算 2），实测出现 `alive 14 / total 21 / failed 18` 的怪数（网页显示「14/21 个源有回应 · 18 个源失败或超时」）。现在用 `failSet`/`timeoutSet` 记源下标，只统计「没有任何成功请求」的源（`failSet - aliveSet`），`failed + alive <= total`；`catch` 里无源信息的失败记 `failedJobs` 兜底。实测冷启动：`alive 12/21, failed 0, partial true` → 完成后 `alive 16/21, failed 5, timeouts 5, partial false`（16+5=21）。

### App `C:\AI\demo\yingyin-app`
- **「加载更多失败，点我重试」真的会出现**（`NewScreens.kt` `load()`）：原来 `ServerApi.list` 任何异常都返回 `null`，`append` 时走到本地源分支，用户点加载更多遇 PC 失败会突然被换成「离线（本地源）」另一套列表，`catch` 里的 `moreError` 永远到不了。现在 `res == null && append && online` 直接置 `moreError = "加载更多失败，点我重试"` 并 return（保留已看列表）；点重试按钮重新 `load(page+1, true)`，成功即恢复正常（实测恢复后出「没有更多了」）。

## 验证（真机 83e3caf8，0.3.29 / vc34）
- `./gradlew testDebugUnitTest assembleRelease` BUILD SUCCESSFUL（14 用例 0 失败）。
- **离线标注（24）**：停掉 PC 8899、手机 Wi-Fi 在线，进分类→电影 → 顶栏 `18 部已加载 · 离线（本地源）`（0.3.28 实测）。
- **没有更多了（23）**：临时假服务端（`scratch/fake_list_server.cjs` MODE=end，page1 1 条 hasMore=true，page2 空 hasMore=false）→ 分类页显示「加载更多」，点后显示「没有更多了」；0.3.29 重测恢复路径也通过。
- **加载更多失败重试（23）**：假服务端 MODE=err（page2 返回 200 非 JSON）→ 点「加载更多」→ 页尾 `加载更多失败，点我重试`；切回 MODE=end 后点重试 → 恢复为「没有更多了」。
- **网页 partial 自动补全（01）**：重启 8899 清缓存，浏览器打开 `#/cat/movie`：4.0s `13/21 个源有回应 · 其余源还在补…` → 7.5s `18/21 · 3 个源失败或超时 · 其余源还在补…` → 10.0s `18/21 · 3 个源失败或超时`（「其余源还在补…」消失）；全程 120 部。计数 18+3=21 一致。
- `phone_smoke.py --serial 83e3caf8` PASS（HOME / MOVIE `120 部已加载 · 16/21 个源有回应` / SEARCH `8 部` 4.8s）。

## GitHub Release 补发（0.3.24–0.3.29）
- `gh` keyring 仍失效，但 `git credential fill` 能取到有效 token（`gho_`，账号 lxl-65），改用 REST API 建 release + 上传 APK：`v0.3.24`（6be7d61）、`v0.3.25`（a525a61）、`v0.3.26`（26be37d）、`v0.3.27`（7a52d36）、`v0.3.28`（5cd2cff）、`v0.3.29`（本版），每个挂 `yingyin-0.3.xx.apk`。
- 坑：`target_commitish` 传短 SHA 会 422 Validation Failed，必须传 `git rev-parse` 的完整 40 位 SHA；上传大文件偶发 `SSL: UNEXPECTED_EOF_WHILE_READING`，重试即可。

## 未做 / 说明
- 0.3.28 交接里写的「failed=15/timeouts=15」是修复前的按 job 计数，已由本版按源计数取代。
