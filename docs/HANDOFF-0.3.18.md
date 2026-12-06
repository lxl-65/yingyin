# 影视仓 0.3.18 交接（2026-12-06）

## 版本

- App `0.3.18`（versionCode 23），release APK **13,892,357 bytes**，SHA256 `55404471fe509969bb1ff1c3e886b3ef22184401fc68b3ae79bdce154b36f75b`。
- 本机日常机 `83e3caf8` 已装同包，`adb install -r` 返回 Success；启动页显示 `BETA 0.3.18`。
- 上一版公开包：`0.3.17`（22）。

## 这版交付

1. **筛选一次选完**：类型/地区/年份/排序只改草稿，不再每选一个 chip 发一次请求；点「应用筛选 · 立即刷新」或收起面板时才在本地底池上一次性过滤。连续选「地区→类型」不会再有两次 10 秒等待。
2. **冷启动先给一屏**：PC 服务端 `/api/list` 先返回已经到手的源，剩余源在后台继续汇总；实测冷请求 **2.235s** 返回首屏（`partial=true`），完整底池随后落缓存，后续同分类请求约 **0.003s**。
3. **底池缓存**：分类底池缓存 30 分钟，过期先用旧池顶一屏并后台刷新；筛选请求只在内存过滤，实测筛选 **0.002s** 返回。
4. **搜索相关性**：服务端与 App 本地搜索都剔除 1.0 分切片、解说/预告/花絮/合集和明显的衍生短剧；实测搜「庆余年」返回 5 条正片/季，不再是一屏 1.0 分切片。
5. **离线也不空等**：App 从服务端拿到分类底池后落本地缓存；PC 停服时直接按本地底池过滤，不再每个筛选项重新拉源。

## 实测

- `curl 'http://127.0.0.1:8899/api/list?cat=movie&page=1'` → `code=200 time=2.235098`，`items=96`，`partial=true`。
- 等后台汇总完成后再请求同 URL → `time=0.003020`，`items=98`，`partial=false`。
- 冷请求后立刻请求 `area=大陆`、再 `area=大陆&g=喜剧` → **0.002283s / 0.002354s**，不再各等 2–10 秒。
- 真机 0.3.18：进「分类→电影」约 3 秒显示 `95 部已加载 · 15/22 个源有回应`；打开筛选，选「地区 中国大陆 + 类型 喜剧」，列表保持原样并显示「待应用」；点应用后 **0.5 秒内**显示 4 部结果，无转圈、无二次等待。
- 搜「庆余年」服务端返回 5 条（第一季/第二季/特别版等），耗时约 2.8 秒。

## 构建

```bash
cd C:/AI/demo/yingyin-app/android
C:/Tools/gradle-8.7/bin/gradle.bat :app:assembleRelease --console=plain
C:/Apps/scrcpy/adb.exe install -r app/build/outputs/apk/release/app-release.apk
cp app/build/outputs/apk/release/app-release.apk ../dist/yingyin-0.3.18.apk
sha256sum ../dist/yingyin-0.3.18.apk
```

## 发布链

- Release tag：`v0.3.18`；资产：`yingyin-0.3.18.apk`。
- Pages：`docs/version.json`（versionCode 23 / Release 直链）、`docs/yingyin-latest.apk`、`docs/index.html` 同版。
- App 内更新：冷启动拉 `version.json`，远端 `versionCode > 22` 时提示更新；0.3.17 可直接覆盖装 0.3.18。

## 未做 / 下一版

- #6 封面灰块未动：剩余是源站本身无图，不是首页空的问题。
- 网页端 0.4.0 的发布链仍未做；本轮只发 App，网页端 `C:\AI\demo\yingyin` 的 `server.js` 改动已在 8899 生效但未单独发版。
- 播放器内部选集/线路面板、UI 大改仍后置。
