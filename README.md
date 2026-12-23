# 影视仓

Android 影视聚合播放器，包名 `app.yingyin.player`。手机端可独立使用，也可在同一个 Wi-Fi 下连接家里 PC 的「放映厅」服务，获得精选片单和更稳定的线路。

## 功能

- **独立模式（默认）**：手机直接访问内置采集源，首页、分类、搜索、详情、播放不依赖家里电脑。
- **家庭增强模式（可选）**：启动时短暂探测局域网内的 PC 服务；探测成功才使用 PC 的精选片单、分类和增强线路，失败自动回退到本地，不拖慢启动。
- **多源聚合**：同一部片合并多个采集源的线路；搜索并发请求，先返回先显示；详情统一展示线路。
- **片源实测排序**：以真实可播放为前提，按实测分辨率优先；低码率假高清会按档位折算降档；同一清晰度档内保留码率达到最高码率 70% 及以上的线路，再选起播最快的；速度差在 300ms 内时码率高者优先。全部线路测完前只显示「测速中 x/y · 当前最优」，不提前宣称最优。
- **播放体验**：续播、换线后保持进度、暂停语义、字幕/音轨、自动连播、失败分类与重试、媒体会话与耳机拔出暂停。
- **浏览**：分类筛选与分页、收藏与历史、高清海报、自定义源。
- **隐私**：私密内容默认关闭，需在设置里手动开启。

## 构建

```bash
cd android
./gradlew assembleRelease --console=plain
```

APK 输出：`android/app/build/outputs/apk/release/app-release.apk`

单元测试：

```bash
cd android
./gradlew testDebugUnitTest --console=plain
```

## 发版节奏

- **按批次发布**：一组相关改动完成、验收通过后，才发一次公开版本；不再为每个小修复单独发 Release，也不在一天内连续发多个小版本。
- 批次进行中的修复只记录在 `CHANGELOG.md` 和交接文档；批次结束后统一递增版本号、更新 APK 与 `docs/version.json`，再发 GitHub Release。
- GitHub Releases **只保留最新稳定版**；历史版本的说明按主题归档在 [docs/RELEASES.md](docs/RELEASES.md)，不再保留旧的 Release 和 tag。
- 版本号格式 `x.y.z`；版本号在同一批次内不重复使用。

## 目录

- `android/`：Android 工程（Kotlin / Jetpack Compose / Media3）
- `docs/`：版本记录、交接说明、安装包与更新清单
- `tools/qa/`：真机冒烟脚本
- `prototype/`：早期原型与验证小样

## 许可

本仓库采用 **MIT + NO CLAUDE License (MITNC-1.0)**，详见 [LICENSE](LICENSE)。
