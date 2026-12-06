# 影视仓 0.3.19 交接（2026-12-06）

## 版本

- App `0.3.19`（versionCode 24），release APK **13,894,273 bytes**，SHA256 `9fd86a644f2157ea358a3332d93954ec4000c06f0219619738fa3062a564b0d8`。
- 本机日常机 `83e3caf8` 已装同包，`adb install -r` 返回 Success；启动页显示 `BETA 0.3.19`。
- 上一版公开包：`0.3.18`（23）。

## 这版交付

1. **筛选结果先本地、后台补**：点「应用筛选」后先用手机本地底池命中的几部立刻上屏，再把当前筛选条件带到服务端，按第 1–6 页逐页补；每补一页就追加并去重，不覆盖已经显示的结果。
2. **不会再只剩几部**：之前筛选只过滤本地第一屏，且 `loadMore` 只在结果 ≥30 部时才触发；现在结果只有 4 部时也会主动后台补页。实测同条件「中国大陆 + 喜剧」唯一结果从 4 部补到 **29 部**。
3. **过渡可见**：补页期间标题显示「后台补充中…」，补完自动去掉；用户先看到本地结果，随后数量增长，不会盯空屏。
4. **取消旧刷新覆盖**：初次分类的 2.6 秒静默补池如果撞上用户刚应用筛选，不再把筛选结果覆盖回未筛选首页。
5. 0.3.18 的筛选一次选完、服务端冷启动先回首屏、底池缓存、搜索相关性剔除都保留。

## 实测

- 服务端 `/api/list?cat=movie&page=1` 冷请求 `2.235s` 返回首屏；完整底池缓存后约 `0.003s`。
- 筛选请求：`area=大陆`、`area=大陆&g=喜剧` 各 `0.002s` 级。
- 服务端同条件分页结果（去重）：`p1 5 / p2 12 / p3 3 / p4 10 / p5 6 / p6 13 / p7 8 / p8 7`，唯一片名 **29**；App 最终显示 **29 部已加载**。
- 真机 0.3.19：电影页 `117 部已加载 · 21/22 个源有回应`；选「类型 喜剧 + 地区 中国大陆」并应用，最终 `29 部已加载 · 22/22 个源有回应`，筛选栏保持「类型 喜剧 / 地区 中国大陆」。

## 构建

```bash
cd C:/AI/demo/yingyin-app/android
C:/Tools/gradle-8.7/bin/gradle.bat :app:assembleRelease --console=plain
C:/Apps/scrcpy/adb.exe install -r app/build/outputs/apk/release/app-release.apk
cp app/build/outputs/apk/release/app-release.apk ../dist/yingyin-0.3.19.apk
sha256sum ../dist/yingyin-0.3.19.apk
```

## 发布链

- Release tag：`v0.3.19`；资产：`yingyin-0.3.19.apk`。
- Pages：`docs/version.json`（versionCode 24 / Release 直链）、`docs/yingyin-latest.apk`、`docs/index.html` 同版。
- App 内更新：冷启动拉 `version.json`，远端 `versionCode > 23` 时提示更新；0.3.18 可直接覆盖装 0.3.19。

## 未做 / 下一版

- #6 封面灰块未动：剩余是源站本身无图，不是首页空的问题。
- 网页端 0.4.0 的发布链仍未做；本轮只发 App，网页端 `C:\AI\demo\yingyin` 的 `server.js` 改动已在 8899 生效但未单独发版。
- 播放器内部选集/线路面板、UI 大改仍后置。
