# 贡献指南

## 法律前提

本项目基于 AGPL v3 授权（见 `LICENSE` / `NOTICE.md`）。**你提交的任何贡献，
均视为以 AGPL v3 授权给本项目及所有下游使用者**，无需额外协议。

## 开发环境

- Android Studio Ladybug+ / NDK r26+ / JDK 17+
- 首次构建：直接 `./gradlew :app:assembleDebug`（leveldb-mcpe 已 vendor，无需额外克隆）

## 提交规范

- 一个 PR 聚焦一件事；涉及存档格式解析的改动**必须附带单元测试**
  （参考 `app/src/test/.../PaletteSubChunkTest.kt` 与 Python 对拍脚本思路）。
- 涉及渲染颜色表的改动，请附真实存档子区块的 hex dump 佐证。

## 优先方向（欢迎认领）

1. 调色板方块名 → 颜色映射表扩充（当前 30 种，目标覆盖主流方块）
2. 1.21+ 新数据组件（block states 之外的 custom components）
3. SAF 模式的世界名解析（复用 `Nbt.readLevelDat`）
4. 地图多线程瓦片渲染
5. iOS / 桌面端（核心 `core/` 包已做无 Android 依赖设计，KMP 可行）

## 行为准则

尊重原版作者 @protolambda 及社区逆向贡献者；引用他人逆向成果请注明出处。
