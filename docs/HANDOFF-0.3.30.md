# 0.3.30 交接（2026-12-22）

> 第二轮评审 31 条 + 文档残留。版本：0.3.30 / versionCode 35。
> 说明：App 侧 15 条（03/04/14/15–24）由主号改并编译/真机冒烟；Web/服务端 12 条（01/02/09/11–14/25–28/31）与运维脚本 7 条（05–08/10/29/30）由两个子代理并行改，主号复核了实际 diff、重跑了接口与编译验证。

## 一、优先 10 条
- **01 分页余量**：`server.js` 合并条目带稳定 `wid`；按分类/筛选/排序保存上一页截断余量（游标，上限 48 个、15 分钟、已展示 wid 上限 2400），下一页优先返回余量并跨页去重；`partial/stale` 不改游标。实测 page1/page2 按 wid 交集 0，hot 排序顺序翻页可取出被截断的 90 条。
- **02 筛选空页 hasMore**：依据过滤前底池条数与可靠余量计算；实测 `year=1111` 页 1/页 2 均为 0 条且 `hasMore:true`。App 分类 `endReached` 只看 `res.hasMore`，补页循环空页继续翻（离线最多 6 页）。
- **03 Android 自定义源在线可见**：`Data.search` 在线时并行搜手机自定义源并与 PC 结果归并；`Repo.category(customOnly=true)` 在线分类页并入自定义源（首页/私密不重复并入）。
- **04 切线后续播错位**：`Player.nextInCurrentLine()` 用正在播放的那条线路的集名定位下一集，`onEpChange` 传该线路内下标与线路名。
- **05 启停进程**：新增 `tools/pid_helper.py`，把 keeper/doctor PID 记到 `data/pid/`；`start.bat` 防重复启动，`stop.bat` 只杀本项目记录的 PID；两个 bat 纯 ASCII（校验 non_ascii=0）。
- **06 同主机源误隐藏**：`keeper.py` 按源记 `fail_rounds`，每轮先汇总同主机全部源结果再更新 host 计数（全失败才 +1，任一成功清除）；兼容旧 `hosts` 格式。模拟两同主机源首轮同失败 → host=1 不封，第二轮才封。
- **07 夜间任务失败不再写完成**：`nightly-probe.ps1` 每步检查 `$LASTEXITCODE` 与产物是否刷新；失败写含步骤名/退出码的 FAIL 日志并 `exit 1`，后续步骤不跑。
- **08 旧报告归档**：不再直接删；移到 `reports/archive/`，归档保留 90 天再清；模拟成功路径 14 留在 reports、2 归档、0 删除。
- **09 推荐片单匹配**：`resolve_curated.mjs` 校验年份（>1 年冲突拒绝、计划年份优先）、粗类别、季数（第N季冲突拒绝，留 `CONFLICT`）；重跑 65/67。两条目标：《黎明之前》→2010 第30集，《巴比伦柏林》→第一季。另有 4 条移除、6 条新增、多条年份/季数纠正，合入前可抽查 `data/curated_resolved.json`。
- **10 四步可用证据**：`source_audit_v02.py` 校验搜索/详情返回作品 ID 对得上样本，新增 `search_match/detail_match/play_sample_match/play_other_ok/usable_four_step`；`usable` 要求四步全过且 `play_same_sample`。`build_ledger.py` 同步把 `play_same_sample` 纳入 `usable` 并重算 `data/ledger.json`。

## 二、其余
- **11/12/13/14/25**（Web）：stale 底池不缓存、刷新成功清相关列表缓存；空筛选结果也走 partial 补全（≤3 次）；前端优先按 `wid` 去重；私密分类按 slot 真分页（实测 page1/page2 120 条交集 0）；首页失败结束主推骨架并给重试。
- **15/16/17/18/19/20/21/22/23/24**（Android）：见 `Data.kt/NewScreens.kt/Player.kt/SourceScreen.kt` 内注释；要点：离线空页续翻、空 partial 不缓存 10 分钟、首页缓存存 `entries`、订阅快照落盘断网可恢复、详情兜底核对年份/类别、线路探测验媒体并设 4.5s 总上限、刷新保留用户选集、暂停切线保持暂停、测试结果绑定地址、更新弹窗「稍后/忽略/下载失败」分开。
- **26–28**（xjcms）：按 mtime 重载、首次失败不缓存、`/api/reload` 联动；搜索全量算匹配再取 30（`我的` 377 个包含命中，top1 精确 `我的`）；详情入口先 `load()`，缺 ID 返回明确缺失。
- **29/30**：doctor 复用新版 ffprobe 媒体检测（ffprobe=`…\WinGet\Links\ffprobe.EXE`），详情失败不冒充成功；stability 未知错误单列 `unknown`，`--min-runs` 用有效测量次数评级。
- **31**：账本写 `summary_source/summary_checked_at/headline_kept_from`，`/api/status` 透出，体检页分开展示本轮状态/摘要时间/明细时间并标旧摘要；当前 `/api/status`：`run_status=ok, summary_source=current, summary_checked_at=2026-12-22 16:29:56, headline_kept_from=null`。
- **文档**：App `README.md` 播放行为改成「缓冲中位置 8 秒不前进才换线」，交接指向 `HANDOFF-0.3.30.md`。

## 三、验证与未验证
- 已验证：`node --check server.js xjcms.js public/app.js`、`py_compile` 全过；8899 重启后 `/api/list` p1/p2 去重、筛选空页 hasMore、私密分页、`/api/reload`（xjcms=30844）、`/api/xjcms` 搜索/缺失详情；浏览器首页正常加载；App `testDebugUnitTest` + `assembleRelease` 成功，0.3.30/vc35 装机、`phone_smoke` PASS。
- 未验证：11 的 30 分钟 TTL 过期路径（代码核对）、12/13/25 浏览器点击级验证、start/stop.bat 端到端实跑、全量外网 source_audit/doctor 实跑、0.3.30 真机断网与切线后续播（依赖单测/代码核对）。`partial` 私密分页在 page1 未稳时仍可能有少量重叠，前端按 `wid` 去重兜底；连续翻 >20 页后游标可能重新出现旧作品。
