# 影视仓 0.3.17 交接（2026-12-06）

## 版本

- App `0.3.17`（versionCode 22），release APK 13,890,330 bytes，SHA256 `1d709c276e031fc36882574e9f662a312b7a3f7fb6d3bc4b8c44be90d138e49b`。
- 本机日常机 `83e3caf8` 已装同包；`dumpsys package app.yingyin.player` 回读 `versionCode=22`、`versionName=0.3.17`。
- 上一版公开包：`0.3.9`（14）。

## 这版交付

1. **首页今日冷门**：继续观看下面新增电影/电视剧/动漫/纪录片四组，每组 5 部，按日期换一批；片池来自手工冷门/老片，解析到站内片源后才展示，不按外部评分排序。
2. **离线片单**：PC 在线时把服务端片单落 SharedPreferences；PC 停服后冷启动仍显示「上次的冷门」20 部，点开走手机本地源聚合。
3. **累积修复**（0.3.10–0.3.16）：分类/详情线路入口上移并显示当前线路、播放器只保留一个「下一集」、删除收藏二次确认、搜索优先 PC 22 源、地区统一、类型去源名、封面 `/img` 代理与探活失败不缓存。

## 实测

- 冷启动 `TotalTime=718ms`；在线首页 UI dump：四组各 5 部，`今日冷门 20 部`。
- 点《哀乐中年》进详情，线上 6 条线路；停掉 8899 后重开 App，仍显示「上次的冷门」20 部，点开约 12 秒后聚合出 10 条本地线路。
- `aapt2 dump badging`：`package: name='app.yingyin.player' versionCode='22' versionName='0.3.17'`。

## 构建

```bash
cd C:/AI/demo/yingyin-app/android
C:/Tools/gradle-8.7/bin/gradle.bat assembleRelease --no-daemon -q
C:/Apps/scrcpy/adb.exe install -r app/build/outputs/apk/release/app-release.apk
cp app/build/outputs/apk/release/app-release.apk ../docs/yingyin-latest.apk
sha256sum ../docs/yingyin-latest.apk
```

## 发布链

- Release tag：`v0.3.17`；资产：`yingyin-0.3.17.apk`。
- Pages：`docs/version.json`（versionCode 22 / Release 直链）、`docs/yingyin-latest.apk`、`docs/index.html` 同版。
- App 内更新：冷启动拉 `version.json`，只有远端 `versionCode > 22` 才弹窗；旧版 0.3.9 没有更新 UI，需要手动装一次本版。

## 未做 / 下一版

- 封面灰块（源站无图占位）未处理。
- 搜索相关性过滤（正片优先/过滤短剧和低分）未处理。
- `/api/list` 冷缓存 6519ms 的 stale-while-revalidate 未做。
- 播放器内部选集/线路面板、UI 大改仍后置。
