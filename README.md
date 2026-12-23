# 影视仓 App

Android 端影视聚合播放器，包名 `app.yingyin.player`。

## 运行方式

- **独立模式（默认）**：手机直接访问 26 个内置采集源，首页、分类、搜索、详情、播放都不需要家里电脑。连上 PC 后按服务端返回的 27 个源显示（26 条采集源 + 小鸡本地源），所以「我的」可能出现 26 / 27 两种口径。
- **家庭增强模式（可选）**：如果手机和 PC 在同一个 Wi-Fi，App 启动时会用 1.5 秒探测 PC 的 `http://192.168.5.4:8899`（可在「我的 → PC 放映厅」改地址）。探测成功才使用 PC 的精选片单、分类和小鸡 4K 线路；失败自动完全走本地，不拖慢。
- 手机/平板浏览器也打开启动日志里的「手机/平板（同一 Wi-Fi）」地址；不要用 `100.x` 的 Tailscale 地址，除非手机上也装了并登录同一个 Tailscale 账号。
- 朋友手机没有 PC、IP 变化、PC 关机，都走独立模式。

## 关键行为

- 搜索：26 个源并发，单源最多 3.6 秒，先回来的先显示；同一关键词缓存 10 分钟；新搜索会取消旧搜索。
- 分类：按 `docs/sub.json` 的 `map` 抓每个源真实子分类，最多同时抓 3 个子类；筛选支持类型/地区/年份。
- 详情：同一部片的多源同时展开，合并线路；每条线路探测第一集，健康的按延迟排前面。
- 播放：跳过体检坏线；缓冲中播放位置超过 8 秒没有前进就自动换下一条（不是只看位置是否为 0）；暂停状态切线路后保持暂停。
- 私密：默认关闭，首页/分类/搜索/详情都不显示；设置里手动打开才出现。
- 海报（0.3.21 起）：高清图由服务端统一提供 —— 服务器按「片名+年份」查 TMDB，列表给 w500、详情/背景给 w1280，字段 `hpic`；App 端大图/详情背景优先用 `hpic`，小卡用 `pic`，没有 `hpic` 就回退源站图。PC 放映厅不在时仍走源站原图。

## 发版规则

- 每次公开发布只加 **0.0.1**（`0.3.21 → 0.3.22`），`versionCode` 同步 +1；不跳号、不复用旧号。
- GitHub Release 标题用 `影视仓 x.y.z · <一句话>`，说明同一句即可；没有大改动就写「优化：<一句话>」，不再堆长文。
- 历史里 `0.1.2 → 0.3.3`、`0.3.9 → 0.3.17` 是早期未发布的内部迭代；`0.3.20` 也只在本机装过、未发布，直接发 `0.3.21`，之后按顺序连续发。
- 升序版本表见 `docs/RELEASES.md`；最近一版的交接说明见 `docs/HANDOFF-0.3.32.md`。

## 构建

```bash
cd android
./gradlew assembleRelease --console=plain   # 首次会用 gradle-wrapper.properties 的镜像下载 Gradle 8.7
```

APK：`android/app/build/outputs/apk/release/app-release.apk`

## 发版检查

```bash
node tools/qa/standalone_sources.mjs
python tools/qa/phone_smoke.py
./gradlew testDebugUnitTest
```

详见 `docs/SOURCES.md`。

---

## 许可

本仓库采用 **MIT + NO CLAUDE License (MITNC-1.0)**。

[![License: MITNC-1.0](https://img.shields.io/badge/License-MITNC--1.0-red.svg)](LICENSE)

- 对**除 Anthropic, PBC 以外**的任何人：MIT 式自由授权——可使用、修改、合并、再分发、再许可、售卖。
- 对 **Anthropic, PBC**（含其关联方、代其行事的人员、其爬虫/模型/产品以及训练、后训练、蒸馏、评测管线）：不授予任何权利，并明示保留全部文本与数据挖掘权。
- 这是 source-available 许可，不是 OSI 开源许可（OSD 第 5 条不允许针对特定主体设限）；协议原文见 [LICENSE](LICENSE)，通用文本来自 https://github.com/the-shop/mitnc 。
