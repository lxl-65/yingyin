# 影视仓 0.3.25 交接（2026-12-22）

> 评审第二阶段（列表 / 搜索 / 缓存）的 App 侧 + 与服务端新字段对接。

## 改了什么

| 编号 | 问题 | 改动 |
|---|---|---|
| 01 | 列表缺 `partial`，App 拿到半份结果以为完整 | 服务端已返回 `partial / failed / done / jobs / hasMore`（见 yingyin 仓 `server.js`）；App `ServerApi.list` 本来就解 `partial`，这次服务端接上后 2.6s 静默补池才会真的触发 |
| 02 | 离线分类分页重复/漏子分类 | `Data.kt Repo.category`：每个源按 slot 轮转子分类，子分类页码 `1 + slot / ids.size` |
| 08 | Web 详情/播放/搜索晚到请求盖新页面 | `app.js`：`renderDetail`/`renderWatch` 补 `++RSEQ`，搜索补全与瓜子看兜底也查序号 |
| 20 | 筛选补全期间改草稿会混入旧条件 | `fillFiltered` 请求开始时把 `dGenre/dArea/dYear/dSort` 定格成局部变量 |
| 21 | 补回的页直接追加破坏排序 | 合并后统一 `items = filtered(baseItems, g, a, y, s)` 重排 |
| 22 | 缺评分（score=0）在「评分↑」排到最前 | `sortList`：两个方向都把 `score<=0` 沉底 |
| 23 | 自动翻页要 ≥30 条才触发，不够就没有入口 | 网格底部加「加载更多」按钮（`!endReached && !loading && !loadingMore`） |
| 24 | 0 个源回应被本地源总数顶掉 | `alive = local.alive; sources = local.sources`，保留真实的 0 |
| 25 | 服务端不可用时筛选补全只筛首批本地数据 | `fillFiltered`：`ServerApi.list` 返回 null 就退回 `Repo.category(cat, p, g, a, y)` 本地分页（最多 3 页） |
| 26 | 部分搜索结果当完整结果缓存 10 分钟 | `ServerApi.search` 改返回 `ServerSearch(items, partial)`；`Repo.search` 部分结果先上屏、只缓存 15s，再等 1.4s×2 次取完整；`searchCache` 支持自定义 TTL |

## 验证（0.3.25 / versionCode 30）

- `./gradlew testDebugUnitTest` → BUILD SUCCESSFUL（CoreLogicTest 9 个用例）。
- `./gradlew assembleRelease` → BUILD SUCCESSFUL，APK 3,171,479 B。
- 真机 `83e3caf8` 安装成功，`dumpsys package`：`versionCode=30 versionName=0.3.25`。
- `python tools/qa/phone_smoke.py --serial 83e3caf8` → **PASS phone smoke**（HOME / MOVIE `120 部已加载 · 11/21 个源有回应` / SEARCH 8 部 4.9s）。
- 真机手点：分类→电视剧→筛选→「评分 ↑」→应用 → 顶栏显示「评分↑」，首屏卡片是 `★ 2.0`，缺评分的条目没有排到前面。
- 服务端接口（本机 8899，curl）：
  - `/api/list?cat=movie&page=1` → 返回含 `partial:false / hasMore:true / done:40 / jobs:40 / failed:0 / alive:11 / total:21`；
  - 带筛选 `g=动作&sort=score` → `hasMore:true`，page2 24 部（过滤分页能翻）；
  - 无筛选 page1/page2 标题重叠 14/118（修前第 2 页重拉子分类第一页）；
  - `/api/search?wd=科幻` → 19 部，其中「星球大战国语」「熊出没·狂野大陆」等靠 `type=科幻` 命中（修前会被片名硬过滤砍掉）。
- Web 浏览器实测：`#/cat/movie?g=动作&sort=score` → 61 部，有「加载更多」→ 点后 104 部，按钮仍在。

## 注意

- 搜演员（如「沈腾」）结果仍可能是 0：源站 `wd` 参数大多只搜片名，服务端已放开演员/类型字段保留，但有没有结果取决于源站返回。
- 评审 02 里的网页端服务端已同步改（见 yingyin 仓 CHANGELOG 2026-12-22 第二阶段）。
