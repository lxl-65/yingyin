# 0.3.8 交接（2026-11-29）

## 当前状态

- Android App：`0.3.8`（versionCode 13），已构建、已装到日常机 `83e3caf8`。
- 安装包：`dist/yingyin-0.3.8.apk`（13,872,634 bytes，SHA256 `5a11acc86edaaf22b6c6f3111d01ae3fba75bd28c8cf8e9cd6c5ff7233c64e6b`）。
- 真机安装包与 `dist` 的 SHA256 完全一致（从手机 `base.apk` 拉回比对）。
- Release：https://github.com/lxl-65/yingyin/releases/tag/v0.3.8
- 更新通道：`docs/version.json` 为 13 / 0.3.8，APK 指向 v0.3.8 Release 资产。

## 本次改动

1. 首页只保留「继续观看」，去掉「最新上线 / 推荐」；首页不再显示会过期的编辑推荐。
2. App 读取订阅 `display_name`，旧订阅缺字段时回退 `name`；订阅 v5 的 21 个源显示中文名。
3. `XJ_BASE` 跟随 `SERVER_BASE`，不再每部片先打一个失效地址白等约 3 秒。

## 真机验收

- 首页：`继续观看` 可见，页面无「最新上线 / 推荐」区块；底部为首页 / 分类 / 搜索 / 我的。
- 我的：显示 `21 个源 · 手机直连片库`。
- 我的 → 播放源 → 管理：21 个源全部为中文名（光速资源、非凡5、360资源、百度资源、非凡资源、猫眼资源、暴风资源、魔都资源、豪华资源等），`内置` 标记正常。
- 安装后 `dumpsys package` 回读 `versionCode=13`、`versionName=0.3.8`、`lastUpdateTime=2026-11-29 16:40:51`。

## 体检口径（run_20261129T153654）

- 可播：8 个源 / 6 个后端。
- 超时未测：12 条（11 条读超时 + 1 条握手超时）。
- 明确失败：1 条（`iqy`，`no_seg`：播放表可读但找不到首段）。
- 本机跳过：1 条（`xj`，`local_skip`，不进 App 订阅）。
- App 订阅 21 条 = 8 可播 + 12 未测 + 1 明确失败；网页台账 22 条 = App 21 条 + `local_skip`。
- `run_status=partial`，`checked_at=2026-11-29 15:36:54`，`stale_after_hours=30`。

## 发布命令（复现用）

```bash
cd /c/AI/demo/yingyin-app
JAVA_HOME='C:/Tools/jdk-21' ANDROID_HOME='C:/Tools/android-sdk' \
  C:/Tools/gradle-8.7/bin/gradle.bat assembleRelease --console=plain
ADB=C:/Apps/scrcpy/adb.exe
$ADB install -r android/app/build/outputs/apk/release/app-release.apk
$ADB shell dumpsys package app.yingyin.player | grep -E 'versionCode|versionName'
cp android/app/build/outputs/apk/release/app-release.apk dist/yingyin-0.3.8.apk
sha256sum dist/yingyin-0.3.8.apk
HTTPS_PROXY=http://127.0.0.1:7890 \
  git -c http.sslBackend=openssl push origin main
HTTPS_PROXY=http://127.0.0.1:7890 \
  gh release create v0.3.8 dist/yingyin-0.3.8.apk \
  --title '0.3.8 · 首页只留继续观看 + 源名中文' \
  --notes-file <release-notes.md> --latest
```

发布后必须回读：

```bash
curl -fsSL https://lxl-65.github.io/yingyin/version.json
HTTPS_PROXY=http://127.0.0.1:7890 gh release view v0.3.8 --json tagName,isDraft,isPrerelease,assets
```

## 已知问题 / 下一步

- 每日 04:00 体检任务已建，但 0.3.8 发布时尚未跑过首轮；11-30 04:00 后查任务结果与 ledger。
- 图片缓存当前约 429MB；自动清理每 6 小时一次，继续观察，不要把它当成“已很小”。
- 0.3.9 只做局域网密码 + 统一“好坏”口径；密码是服务端 + App 双端改动。异步化先用慢请求日志测量，再决定改哪几处。
- 0.4 做「播放器 + 片单」，内置源降为示例；自己加源/订阅（P7）是前提。
- 播放器内部选集/线路面板、UI 大改仍等用户明确要求。
