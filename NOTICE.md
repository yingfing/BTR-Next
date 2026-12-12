# NOTICE / 署名与开源合规说明

本项目 **BTR Next** 是 [Blocktopograph](https://github.com/protolambda/blocktopograph)
（作者 [@protolambda](https://twitter.com/protolambda)，2016）的重写项目。

## 许可证

- 本项目整体以 **GNU Affero General Public License v3.0**（`LICENSE`）发布。
- 原 Blocktopograph 采用 AGPL v3，依据其许可证条款，本衍生作品必须：
  1. 以相同 AGPL v3 开源（已满足，见 `LICENSE`）；
  2. 保留原作者署名（本文件即履行此义务）。

## 署名链

| 项目 | 关系 | 作者 |
|------|------|------|
| Blocktopograph（原版） | 逆向成果与架构参考来源 | @protolambda |
| leveldb-mcpe（vendored 于 `app/src/main/cpp/`） | Mojang 魔改版 LevelDB | Mojang / 社区 fork |
| BTR（汉化衍生版，包名 `rbq2012.blocktopograph`） | 中文社区发行版 | 社区 |
| **BTR Next（本项目）** | Jetpack Compose 重写 + 新版调色板格式支持 + Shizuku 存档访问 | 本项目贡献者 |

## 其他组件

- [Shizuku API](https://github.com/RikkaApps/Shizuku-API) — Apache License 2.0（依赖，未修改）
- [Jetpack Compose / Material 3](https://developer.android.com/jetpack/compose) — Apache License 2.0（谷歌开源 UI 工具包）
- [TileView 思路参考] — 原版依赖，本项目以自研 Canvas 手势实现替代

## 免责声明

本项目为社区粉丝工具，与 Mojang/Microsoft 无关联。使用本工具修改存档前请做好备份；
对存档的误操作导致的损失由使用者自行承担。
