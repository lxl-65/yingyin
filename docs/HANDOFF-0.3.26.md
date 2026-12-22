# 影视仓 0.3.26 交接（2026-12-22）

> 评审第三阶段（数据质量）+ 第四阶段（其余体验与维护）的 App 侧改动。网页端 / 服务端 / 脚本对应改动见 `C:\AI\demo\yingyin\CHANGELOG.md` 同日第三、四阶段条目。

## 改了什么（App 侧）

| 编号 | 问题 | 改动 |
|---|---|---|
| 27 | 首页可能被较晚的离线结果覆盖 | `Data.kt`：`homeLock / homeGen / homeLoadingCount`、`beginHomeLoad / commitHome`；`home()`、`loadServerHome()`、`loadMore()` 提交前核对轮次且要求 `!serverHomeReady`；`homeLoading` 改为并发计数 |
| 28 | 收藏/历史作品身份受返回顺序影响 | `Library.kt`：`identity()` 改为 `itemKey(item)`（归一化片名 + 年份 + 粗分类），不再带 `sid|id`；`init()` 读入时按新身份 `distinctBy` 去重，旧 JSON 照样读 |
| 29 | 收藏保存丢高清图/标签 | `Library.kt`：`itemToSnapshot / itemFromSnapshot` 纯函数，`itemJson/itemFromJson` 走快照，补 `hpic`、`tags`（旧记录默认空串）；`Data.kt` 首页缓存同步读写这两个字段 |
| 31 | 更新检查遇旧清单提前结束 | `Data.kt`：`parseUpdateInfo / pickLatestUpdate`，`checkUpdate()` 遍历全部 URL 取 `versionCode` 最大的有效清单 |
| 30 / 20-23 等 | （已由 0.3.24 / 0.3.25 交付） | 见 `HANDOFF-0.3.24.md`、`HANDOFF-0.3.25.md` |

单测（`CoreLogicTest.kt`，共 12 个，全过）：新增
`sameWorkFromDifferentSourcesHasStableIdentity`、`sameTitleDifferentYearOrCategoryKeepsDistinctIdentity`、
`favoriteSerializationRoundTripKeepsDisplayFields`、`updateCheckPicksHighestVersionAcrossManifests`。

## 验证（0.3.26 / versionCode 31）

- `./gradlew testDebugUnitTest assembleRelease --console=plain` → BUILD SUCCESSFUL；测试报告 `tests="12" skipped="0" failures="0" errors="0"`。
- APK：`dist/yingyin-0.3.26.apk` 3,172,848 B，SHA256 `16281032b786284cfb9a95450be2fa62f11bb21321ec4cfe1c31d38fa439a6e5`（`dist/SHA256-0.3.26.txt` 同值）。
- 真机 `83e3caf8`：`install -r` 成功；`dumpsys package` → `versionCode=31 versionName=0.3.26`。
- `python tools/qa/phone_smoke.py --serial 83e3caf8` → **PASS phone smoke**（HOME 多源 / MOVIE `120 部已加载 · 12/21 个源有回应` / SEARCH `10 部` 5.0s）。

## 同轮其它仓（非 App 包内）

- `C:\AI\demo\yingyin\server.js`：13 同名缺年份按类型不合并、14 片名归一化只删独立 HD/BD/TC/TS、16 详情慢源 `partial` + 晚到合并（见 `CHANGELOG.md`，scratch 测试脚本 `srv_test13_14.js` / `srv_test16.js` 全过）。
- `public/app.js`：18 观看进度改稳定作品/集 ID 并迁移旧片名键、19 播放页监听统一登记并在退出时清理（node vm 实测 ALL_OK；本地浏览器打开播放页两轮无 console error）。
- `tools/*.py`：11 直链媒体识别、12 各阶段结果+`usable` 口径、32 `gen_sub` 空输入/骤减保护与原子写、33 多段域名后缀归组。
- `C:\开发项目\影视仓`：STATUS/README/WORKFLOW/NAMING 文档 34–38 对齐；AOCI 索引 39 两仓补齐（verify EXIT=0）。
