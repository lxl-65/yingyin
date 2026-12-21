# 影视仓 0.3.21 交接（2026-12-21）

## 版本

- App `0.3.21`（versionCode 26），release APK **3,165,774 bytes**，SHA256 `10f0cc07a98b4bff1c4f253aa2212c7e781c48f7b5c85360de8d2563db133bb0`，签名 `CN=Yingyin`（沿用原 keystore）。
- 上一版公开包：`0.3.19`（24）。`0.3.20`（25）只在真机装过、没发。
- 本机日常机 `83e3caf8`（Mi Note 3 · Android 11 · 1080×1920 · 420dpi）已装同包；`adb shell dumpsys package app.yingyin.player` 读回 `versionCode=26`、`versionName=0.3.21`。
- 包体从 0.3.19 的 13,894,273 B 降到约 3.17 MB：release 打开了 R8 混淆和资源压缩（`isMinifyEnabled = true`、`isShrinkResources = true`），不是漏文件。

## 这版交付

1. **海报统一由服务端出**：服务器按「片名+年份」查 TMDB，列表给 w500、详情/背景给 w1280，字段 `hpic`；App 端不再自己找图。
2. **App 端接 `hpic`**：`Data.Item` 增加 `hpic` 字段；`ServerApi.kt` 的列表和详情两条解析都读 `hpic`。`CoverImage` 新增 `hpic` 参数，规则：`fallbackSize >= 30`（详情背景 54、详情海报 34）优先用 `hpic`，列表小卡（20/22）用 `pic`；`hpic` 为空就回退源站图。
3. **内置源 21 → 26**：`SEED` 补上 5 条四步全过的采集源（`ffzytv` ffzy.tv、`juliang` api.juliang.live、`wujin` api.wujinapi.com、`yyzytv` api.yyzy-tv.vip、`taopian` taopianapi.com），PC 不在线时手机直连也能用到；在线时源数由服务端 `/api/meta` 给出（26 条采集源 + 小鸡本地源 = 27，实测「我的」页显示 27 个源、播放源管理页「内置 26」）。
4. **Referer 一律取图片 URL 的 origin**，代码里没有按域名的特判分支。
5. **App 端旧的 `PosterArt.kt` 删掉**（原来 App 自己调豆瓣 suggest 找高清图的那套），改由服务端统一方案替代。
6. 同一版一起带上的地基改动（都在这次打出来的包里）：

   - 服务地址可以在「我的 → 电脑连接 → PC 放映厅」里改，存 SharedPreferences `server_base`；默认仍是 `http://192.168.5.4:8899`。
   - 局域网密码改用 Android Keystore 加密后存 `password_enc`；老版本存的明文读一次就就地加密并删掉明文键（新增 `SecretBox.kt`）。
   - 收藏/历史认人改用「片名+年份+来源+源内 id」（`Library.identity`），同名同年的两部片不再互相覆盖；列表合并用的 `itemKey` 也加了粗分类。
   - 死代码 `Screens.kt`（483 行）删除；小字从 9sp/10sp 为主改成 11sp/12sp 为主，8sp 只剩 `letterSpacing`。
   - 新增 `android/app/src/test/java/app/yingyin/player/CoreLogicTest.kt`（同名不同源身份不同、同名同年不同分类不合并、类型词不当系列名、私密词过滤）和 Gradle wrapper。

## 实测

- 真机 0.3.21 首页右上角 `v0.3.21`；「继续观看」与「电影」3 张卡片（《哀乐中年》《偷自行车的人》《乌鸦与麻雀》）封面全部加载出图，没有灰块，也没有首字占位。
- 详情页《哀乐中年》：顶部背景大图和左侧竖版海报都出图，无占位。
- 「我的」页：`27 个源 · 电脑片库已连接`，片源统计 27；播放源管理页：全部源 26、内置 26。
- 服务端接口实测：`/api/curated` 20/20 条带 `hpic`；`/api/list?cat=movie&pg=1` 的 `pic` 是 `image.tmdb.org/t/p/w500/…`、`hpic` 是 `…/w1280/…`；`/api/detail` 的 `pic` 和 `hpic` 都是 w1280。
- 单测：`C:/Tools/gradle-8.7/bin/gradle.bat :app:testDebugUnitTest` → BUILD SUCCESSFUL；`CoreLogicTest` 4 tests / 0 skipped / 0 failures / 0 errors（2026-12-21 在 0.3.21 代码上复跑）。

## 构建

```bash
cd C:/AI/demo/yingyin-app/android
./gradlew assembleRelease --console=plain    # 或 C:/Tools/gradle-8.7/bin/gradle.bat :app:assembleRelease --console=plain
C:/Tools/android-sdk/platform-tools/adb.exe install -r app/build/outputs/apk/release/app-release.apk
cp app/build/outputs/apk/release/app-release.apk ../dist/yingyin-0.3.21.apk
sha256sum ../dist/yingyin-0.3.21.apk
```

APK 路径：`android/app/build/outputs/apk/release/app-release.apk`

## 怎么验证（adb 安装 + 截图检查点）

```bash
ADB=C:/Tools/android-sdk/platform-tools/adb.exe
$ADB install -r android/app/build/outputs/apk/release/app-release.apk
$ADB shell dumpsys package app.yingyin.player | grep -E "versionCode|versionName"
$ADB shell am force-stop app.yingyin.player; $ADB shell am start -n app.yingyin.player/.MainActivity
$ADB exec-out screencap -p > home.png
```

看图的地方：

- 首页右上角版本号应是 `v0.3.21`。
- 首页「电影」分组 3 张卡片的封面要有真实海报，不是灰底首字。
- 任一影片详情页：顶部大背景和左侧竖版海报都要出图。
- 「我的」页应显示 `27 个源 · 电脑片库已连接`。

## 发布链（已发 2026-12-21）

- GitHub Release tag `v0.3.21`，资产 `yingyin-0.3.21.apk`（3,165,774 B，SHA256 见 `dist/SHA256-0.3.21.txt`，与 `docs/yingyin-latest.apk` 同包）。
- Pages：`docs/version.json` → versionCode 26 / versionName 0.3.21、`apk` 指向 `releases/download/v0.3.21/yingyin-0.3.21.apk`；`docs/yingyin-latest.apk` 已换新包（3,165,774 B）；`docs/index.html` 静态文案同步成 0.3.21。
- App 内更新：冷启动拉 `version.json`，远端 `versionCode > 25` 时提示更新；0.3.19 可直接覆盖装 0.3.21。
- 推送到 GitHub 时本机 git 出口到 github.com 不稳（TLS 握手 / 连不上），所以本次用 GitHub REST API（`gh` 凭据）把本地改动写成一条提交叠在远端 main 上，再在本地 `git reset --hard origin/main` 对齐。

## 未做 / 下一版

- App 内置 TVBox 兼容层（type3 dex 爬虫）没做，属于 0.4 的爬虫层。
- 服务地址自动发现已在 0.3.22 加上（UDP 广播 8898 → 服务回 `{app:"yingyin",port}`，真机实测「自动找电脑」找到 192.168.5.4:8899 并填入、连接成功）。
- 详情页线路文案仍是「N 条线路 · M 集」，M 是各线路最大集数，歧义没改。
- 播放器内部选集/线路面板、UI 大改仍后置。

## 服务器端配套改动

- 高清海报全部在服务端出：`C:/AI/demo/yingyin/server.js` 的 `hdDecorate` / `hdWait` 挂在 `/api/list`、`/api/curated`、`/api/search`、`/api/detail`、`/api/detail-all` 上，命中条目会带上 `hpic`（w1280），列表的 `pic` 换成 w500。
- TMDB key 只在服务器：`C:/AI/demo/yingyin/data/tmdb_key.txt`（`data/*` 已被 git 忽略），App 里没有、也不该有 key。
- TMDB 接口走 `api.tmdb.org` **直连**（0.6–0.7s；`api.themoviedb.org` 直连不通），不需要代理；`image.tmdb.org` 图片由服务端 `/img` 抓进本地 `imgcache`。
- 结果缓存在 `data/poster_hd.json`；没 key 或查不到就保持源图，不编不猜；App 端 `hpic` 为空时自动回退源站图。
- 片源台账：27 条（26 采集源 + 小鸡本地源），本轮体检列表 20/27、可播 19/27，6 条旧源第一轮连不上；傍晚复测：`subocj.com`（速播）恢复（四步全过，但列表 11–16s、搜索偶发超时）；`qlys.cc` 原 maccms API 已 404（站改信息站）；`ffzy5.tv` / `api.maoyanapi.top` / `iqiyizyapi.com` / `jszyapi.com` 当前不可达（DNS 解析到可疑 IP、TCP 超时）。
- 网络地址：`/tvbox/index.json` 在本机以 127.0.0.1 访问时改用局域网 IP 拼订阅地址。
- 海报：TMDB 查询支持片名变体（季号/年份/副标题/方括号，剧集季号放宽开播年）；详情带 `srcpic`（源站原图）作最后兜底。
- 服务端这轮改动在网页端和 App 共用一份，网页端没有单独发版。
