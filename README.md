# BTR Next — 用谷歌开源 UI（Jetpack Compose + Material 3）重写的 Blocktopograph

> [![License: AGPL v3](https://img.shields.io/badge/License-AGPL_v3-blue.svg)](./LICENSE)
> [![Min API](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-green.svg)](https://developer.android.com)
> [![Build](https://img.shields.io/badge/%E7%8A%B6%E6%80%81-%E5%B7%B2%E9%AA%8C%E8%AF%81%E7%BC%96%E8%AF%91%E2%9C%85-brightgreen.svg)](#四构建步骤已在沙箱环境完整验证-)
>
> 基于《BTR编辑器原理与开发研究报告》（同级目录）对原版 `protolambda/blocktopograph` 的逆向分析，
> 用 Kotlin + Jetpack Compose（谷歌开源的声明式 UI 工具包）+ Material 3 从零重写。
> 原版两大顽疾——**新版地图一片黑**、**编辑数值莫名卡顿**——在新架构中已从根上修复（原理见下文）。
>
> 开源合规：AGPL v3（继承自原版），署名义务见 [NOTICE.md](./NOTICE.md)，贡献指南见 [CONTRIBUTING.md](./CONTRIBUTING.md)。

---

## 一、为什么原版会有这两个 Bug

### 1. 新版地图一片黑
原版 `chunk/Version.java` 的版本枚举最高只支持字节值 `4`（v1.1，2016 年）：

```java
V1_1("v1.1.0", ..., 4, 16, 16);
public static final int LATEST_SUPPORTED_VERSION = V1_1.id;
```

而基岩版 1.16 起子区块改成了**调色板（palette）编码**（版本字节 `8`/`9`），1.18 又把子区块
高度从 16 提到 24（版本 `9` 带 y-offset 头）。旧解析器读到版本字节 8/9 直接抛
`VersionException` → 渲染器回落到 ERROR 图层 → **整片黑**。

### 2. 编辑数值莫名卡顿
原版 `nbt/EditorFragment.java` 中**没有任何线程/异步代码**（`grep Thread|AsyncTask` = 0）。
也就是说：每次改一个 Tag 值，都在 UI 主线程同步完成
「重新序列化整棵 NBT 树 → `db.put` 写 LevelDB → 重建 ListView 全量刷新」，
存档一大（几十 MB、数万节点）必然卡顿掉帧。

## 二、新架构怎么修

### 修复 1：支持调色板区块格式（黑图 → 正常渲染）
`core/PaletteSubChunk.kt` 完整实现 bedrock.dev 的 SubChunk 记录格式：

| 版本字节 | 格式 | 支持 |
|---|---|---|
| 1~4 | 旧版定长字节布局 | ✅ 兼容（LegacySubChunk） |
| 8 | `[ver][layers]{ [bitsPerBlock][位压缩索引][LE-NBT 调色板] }` | ✅ 新增 |
| 9 | 同 8 + `[yOffset]`，1.18 的 16×N×16 立体子区块 | ✅ 新增 |

- 位压缩解码：4096 个方块索引按 `bitsPerBlock`（1/2/4/6/8/16，取双数对齐）打包进
  32 位小端字；每字容纳 `floor(32/bits)` 个索引，末位填充位跳过。
- 调色板项是**小端 NBT Compound**（`name`、`states`、`version`），解析到层末尾为止，
  数量由「剩余字节数 ÷ NBT 记录」推断，不显式存储。
- 方块索引布局：`index = (x << 8) | (z << 4) | y`。
- `BlockColorTable.kt` 把调色板里的**方块注册名**（如 `minecraft:stone`）映射为渲染颜色，
  不再依赖旧版的数字 ID 表——这正是旧版对新版世界必然全黑/全错的第二个原因
  （新版根本不再存数字 ID，只存名称+状态）。

### 修复 2：全异步 + 缓存 + 防抖（卡顿 → 零感知）
`data/WorldRepository.kt` 是唯一的数据出口：

1. **所有 LevelDB / NBT 序列化操作都在 `Dispatchers.IO`**，UI 线程只碰内存状态。
2. **DB 句柄只开一次**（原版每次编辑都可能重新 open）。
3. **子区块解码结果缓存**：编辑只使被改的那个子区块缓存失效，其余直接复用。
4. **防抖写盘**：NBT 编辑只更新内存快照（Compose State，重组零成本），停止输入 500ms
   后才序列化+写库，且**只写被改的键**，不重写整个 level.dat。
5. **NBT 树用 `LazyColumn` 虚拟化**（原版 ListView 嵌套，数万节点全量构建）。

### UI 层：谷歌开源全家桶
- **Jetpack Compose**（谷歌开源的声明式 UI 工具包，Apache 2.0）
- **Material 3**（Material Design 开源实现）
- 页面：世界列表 → 地图（双指缩放/拖动）→ NBT 编辑器（树形 + 对话框编辑）

## 三、工程结构

```
app/src/main/
├── cpp/                    # JNI：leveldb-mcpe（Mojang 官方魔改版已 vendor 进来）
│   ├── CMakeLists.txt
│   ├── leveldb-jni.cpp
│   └── leveldb-mcpe/       # vendored（1.2MB，含 zlib 压缩支持）
└── java/com/btr/next/
    ├── MainActivity.kt     # Compose 导航入口（Shizuku 授权→扫描→同步→打开全链路）
    ├── core/
    │   ├── ChunkKey.kt          # 区块键编码（X/Z/维度/Tag/子区块，小端）
    │   ├── LevelDbStore.kt      # LevelDB JNI 封装（句柄单例）
    │   ├── SubChunk.kt          # 版本分派：legacy / palette
    │   ├── LegacySubChunk.kt    # 版本 1~4 定长布局（兼容旧存档）
    │   ├── PaletteSubChunk.kt   # ★ 版本 8/9 调色板格式（修黑图核心）
    │   ├── BlockColorTable.kt   # 方块注册名 → 颜色（修黑图第二环）
    │   ├── ChunkRenderer.kt     # 地表/洞穴/X光/高度图 渲染到 IntArray
    │   ├── Nbt.kt               # 完整 NBT：LE/BE 双端 读写 + level.dat 头封装
    │   ├── shizuku/ShizukuAccess.kt  # ★ App 内嵌 rish（高版本直读存档）
    │   └── blueprint/           # ★ 建筑放置系统（对标 Buildings for Minecraft）
    │       ├── Blueprint.kt         # 蓝图模型 + .bpb 二进制格式（调色板 + RLE）
    │       ├── BlueprintImport.kt   # .mcstructure / .schem(Sponge v2/v3) 导入器
    │       └── StructureWriter.kt   # 存档写入器：调色板编码/安装/撤销/长方体/区块重生
    ├── data/
    │   ├── WorldRepository.kt   # ★ 全异步 + 缓存 + 防抖（修卡顿核心）
    │   └── WorldScanner.kt      # ★ Shizuku 主路径 + SAF 兜底的世界扫描
    └── ui/
        ├── theme/Theme.kt
        ├── WorldListScreen.kt
        ├── MapScreen.kt
        ├── BuildingLibraryScreen.kt  # ★ 建筑库：导入/等距3D预览/定位安装/撤销
        └── NbtEditorScreen.kt
app/src/test/java/com/btr/next/core/PaletteSubChunkTest.kt  # 调色板算法单测
```

## 三点五、建筑放置系统（对标 Buildings for Minecraft）

竞品验证了「存档直改」的百万级用户可行性，BTR Next 以**开放格式**路线实现同一功能集：

| 能力 | 实现 |
|------|------|
| 蓝图格式 | 自研 `.bpb`（magic + 调色板 + RLE，百万方块秒开）；同时吃下两大生态存量：`.mcstructure`（基岩版结构方块，含水体双层合并）与 `.schem`（Sponge v2/v3，WorldEdit/FAWE 全系） |
| 一键安装 | 蓝图按 (cx,cz,子区块Y) 聚合 → 解码旧子区块 → 调色板复用/追加 → 覆盖索引 → 重编码写回；删除 DATA_2D 让游戏重算高度图 |
| 可撤销 | 安装前对每个受影响子区块做**字节级快照**，一键整体还原；快照另持久化到 DB（`btrundo_` 前缀），进程被杀备份不丢 |
| 3D 预览 | 纯 Compose Canvas 等距投影（顶/左/右三面光照着色），超 32³ 自动抽稀 |
| 世界编辑 | 单方块设置、闭区间长方体填充、区块删除重生（游戏进入时自动再生成） |
| 安全设计 | 事务语义（全部算好再落盘，失败不留半成品）；旧版区块格式（版本 1~4）明确报错提示先升级存档；Y 越界拒绝 |

### 跨存档搬运建筑（竞品招牌功能的完全体）

手机版基岩没有结构方块导出（`.mcstructure` 导出按钮只有 Windows 版才有），
BTR Next 用存档直读绕开了这个平台限制：

```
世界 A：地图页「截取建筑」→ 输入两个角坐标 → 区域方块抽取为 .bpb 蓝图
   ↓（蓝图存在 App 私有目录，跨世界共享）
世界 B：建筑库 → 选中蓝图 → 3D 预览定位 → 一键安装（字节级可撤销）
```

配套能力：`.mcworld` 导入（手机版可导出整个世界，导入后无需 Shizuku 直接打开编辑），
配合截取可以从任何分享的世界里收割建筑。

验证：31 项 JVM 断言全过（新增截取回环 / 越界安全），
期间抓出并修复区块聚合键位字段重叠 bug（坐标非零时写错区块——此前所有测试恰好都用 0 坐标才没暴露）。

## 四、构建步骤（已在沙箱环境完整验证 ✅）

本工程已完成 **真机级验证**：APK 编译成功（`BTR-Next-debug.apk`，20MB，含 arm64/x86_64 原生库），
并在 Android 11 (API 30) x86_64 模拟器上安装启动成功（QEMU TCG 软件模拟，无 KVM 环境）。

### 沙箱/无 Google Maven 环境的构建要点

1. **Maven 镜像**：`settings.gradle.kts` 已配置阿里云/腾讯镜像优先（`dl.google.com` 被墙时仍可构建）。
2. **原生依赖**：`leveldb-mcpe` 已 vendor 进 `app/src/main/cpp/`（protolambda 原仓库已 404，
   使用 Mojang 魔改版镜像，CMakeLists 已处理 `DLLX` 宏、zlib 头 shim、排除 boost/win/C-API 文件）。
3. **Gradle**：8.9 + AGP 8.5 + Kotlin 2.0 + Compose BOM 2024.09。
4. 构建命令：`./gradlew :app:assembleDebug`。

### 在无 KVM 的容器里跑模拟器（TCG 逃生舱）

新版模拟器对 x86_64 镜像强制 KVM，但留了环境变量后门：

```bash
export ANDROID_I_WANT_MY_TCG=yes
emulator -avd <avd> -no-window -no-audio -accel off -gpu swiftshader_indirect
```

API 30 AOSP ATD 镜像（谷歌无头 CI 精简版）在纯 TCG 下约 **170 秒**完成开机。
注意：TCG 下 `screencap` 截图可能是全黑（截图管线问题），用 `adb shell uiautomator dump`
验证 UI（本仓库附 `emulator-ui-dump.xml` 实证：世界列表页正常渲染，含 Shizuku 未授权降级提示）。

### 真机部署

1. 安装 [Shizuku](https://shizuku.rikka.dev/)（无线调试/adb 启动）→ 授权 BTR Next →
   App 自动以 shell 权限扫描并复制 MCPE 存档（详见下节）。
2. 低版本/已 root：SAF 选择 `minecraftWorlds` 目录兜底。

> 注意：修改存档前 App 会先在 MCPE 目录做时间戳备份（`<world>.btrbak-<ts>`），
> 再把编辑后的存档写回——比原版"备份让体积翻倍且需手动"更安全。

## 五、Shizuku / RISH：高版本 Android 直读存档

Android 11+ 的 scoped storage 下，MCPE 存档位于其他应用私有目录：
`/storage/emulated/0/Android/data/com.mojang.minecraftpe/files/games/com.mojang/minecraftWorlds`，
SAF 文件树也拿不到完整读写权。本工程的方案（`core/shizuku/ShizukuAccess.kt`）：

- **原理**：Shizuku 由 adb/root 启动一个常驻服务进程，App 经 binder 以 shell(uid 2000)
  身份执行命令——效果等同把 `rish`（Shizuku 的远程 shell）内嵌进 App。
- **权限流**：`ShizukuProvider` 注册在 Manifest → 首次启动 `Shizuku.requestPermission` →
  授权后自动重扫世界列表（`MainActivity` 中监听 `OnRequestPermissionResultListener`）。
- **数据流**：
  1. `ls` 列出世界目录，`du/stat` 取体积与修改时间，`level.dat` 经 base64 流式拉取解析世界名；
  2. 点开世界 → `cp -a` 整体复制到应用私有缓存（LevelDB 需要 mmap 真实文件路径，
     一次性 I/O 代价，之后读改写零权限障碍）；
  3. 编辑落盘 → `cp -a` 写回 MCPE 目录（写前自动时间戳备份）。
- **降级路径**：Shizuku 未装/未授权时提示用户，回退 SAF 模式（扫描本地副本目录）。

核心算法已通过 **Kotlin 编译器真编译 + JVM 运行验证**（`PaletteSubChunkTest` 单测 + 独立 JVM harness，20 项断言全过）：
调色板 4 组用例（版本 8 单层 / 版本 9 y-offset / 17 项大调色板 6 bits / 多层边界判定）、
NBT LE 写读回环（含嵌套 Compound/List/Float）、level.dat 8 字节头回环。

> 验证过程中实际抓出并修复了 3 个真实 bug：
> 1. `blockName` 把方块索引直接当调色板下标用（缺 `indices[]` 二段映射）——这正是"新版地图全黑"的同类问题；
> 2. `Reader.duplicate()` 导致调色板解析的 buffer 位置检查失效；
> 3. 位打包编码 `word or x shl s` 的中缀运算符优先级问题。

## 六、许可证

延续原版 **AGPL v3**：本项目衍生自 Blocktopograph 的逆向成果，修改必须开源。
