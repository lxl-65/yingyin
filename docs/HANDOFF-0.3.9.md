# 0.3.9 交接（2026-11-29）

## 版本

- App `0.3.9`（versionCode 14），签名的 release 包。
- 安装包：`dist/yingyin-0.3.9.apk`（13,882,896 bytes，SHA256 `a2bddcdbe8bae423fbdf3e8903a21bcd3597aa8803ccb57ca20ca4b9fee0e2a4`）。
- 已装日常机 `83e3caf8`；`dumpsys package` 回读 `versionCode=14`、`versionName=0.3.9`。

## 这版只做两件

1. **局域网密码**：服务端 `server.js` 已支持 `X-Yingyin-Password` 与 HTTP Basic；本机免密，局域网设备需密码。密码由 `node tools/set-password.js --random` 生成，存 `data/auth.json`，明文副本 `data/密码.txt`。
2. **统一数字口径**：网页首页真话行固定为「8 可播 · 6 后端 · 12 未测 · 1 明确失败 · 15:36 · 部分数据」；未测不再算失败，明确失败由 `总数 − 可播 − 未测 − local_skip` 计算。

## 实测

- 8899 正式实例：本机 `/api/meta` 200；局域网无凭据 401；带正确密码 200；错误密码 401；Basic 200；网页无凭据 401；有凭据 200。
- 连续 16 次错误密码后返回 429；正确密码仍 200。
- App：输入密码后「PC 放映厅」显示「已连接」；强杀重开后仍「已连接」。

## 未做（按约定后置）

- 7 秒慢请求的异步化测量。
- 播放中自动换源。
- 播放器内部选集/线路面板、UI 美化。

## 构建

```bash
C:/Tools/gradle-8.7/bin/gradle.bat -p android assembleRelease --console=plain
cp android/app/build/outputs/apk/release/app-release.apk dist/yingyin-0.3.9.apk
```
