# Lemuroid 定制版 · 需求文档（交接用）

> 版本：v1 · 生成时间：2026-12-15
> 交付对象：接手开发的工程师
> 本文档只写**未完成 / 未达标**的需求。已完成的部分见 §6，仅用于理解架构，不要重复做。

---

## 1. 项目背景

基于开源模拟器 **Lemuroid 1.17.0**（GPL-3，https://github.com/Swordfish90/Lemuroid）做的定制版，
目标是成为一个可日常使用的多系统模拟器 APK，**GBA 是主要使用场景**。

- 包名：`com.swordfish.lemuroid`（与官方一致）
- 签名：使用本地 `release.jks`（配置见 `lemuroid-app/build.gradle.kts` 的 `signingConfigs.release`；
  **凭据由项目所有者通过安全渠道提供，不写入本文档**）
- ⚠️ **覆盖安装范围**：本定制版证书为本地自签（当前摘要 SHA-256 `f8b17f46…`），与官方 Lemuroid 证书
  **不同**，因此**只能覆盖安装本定制版的旧版本**（存档、游戏库保留），
  **不能覆盖官方 Lemuroid**。若要换装官方版，需先备份应用数据再卸载重装。
- 内核：**mGBA 为 Lemuroid 官方预编译版**，另有 20 个系统内核全部内置（arm64），离线可用

### 已完成（可正常使用，勿重复开发）

| 功能 | 说明 |
|---|---|
| 金手指 | 游戏菜单 →「金手指」，支持 GameShark V3/V2、Action Replay、CodeBreaker、VBA，按游戏持久化 |
| 内置 20 个内核 | GBA/GB/GBC/FC/SFC/MD/NDS/PS1/N64/PSP/街机 等，arm64 全齐 |
| 屏幕方向设置 | 设置页 → 屏幕方向（跟随系统/竖屏/横屏） |
| 快进倍速 2/4/8x | 游戏菜单 → 快进倍速，持久化 |
| 连击键（turbo） | 按键编辑器里给单个键开连击，按住每 60ms 翻转一次 |
| 新增按键 | 按键编辑器 →「新增按键」，可加 A/B/X/Y/L1/R1/L2/R2/Start/Select |

---

## 2. 环境与构建（**必读，否则一条命令都跑不起来**）

### 2.1 运行环境

这**不是** x86 开发机，是 **Android 手机上的 proot Ubuntu 24.04（aarch64）**，无 Root。

- 主项目：`/root/workspace/Lemuroid`
- LibretroDroid 源码：`/root/workspace/Lemuroid` 同级的 `/root/workspace/LibretroDroid`（**已检出 tag `0.14.0`，不要切回 master**，master 把 `GLRetroView` 重构成了 session API，Lemuroid 编不过）
- JDK：`/usr/lib/jvm/java-17-openjdk-arm64`（AGP 8.4.0 要求 17，别用默认的 21）

### 2.2 构建命令

```bash
cd /root/workspace/Lemuroid
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64
./gradlew assembleFreeBundleRelease
```

产物：`lemuroid-app/build/outputs/apk/freeBundle/release/lemuroid-app-free-bundle-release.apk`

### 2.3 三条硬约束

1. **改了 LibretroDroid 的 C++ 之后，必须重新发布到 mavenLocal，否则打包用的还是旧 AAR：**
   ```bash
   cd /root/workspace/LibretroDroid
   ./gradlew :libretrodroid:assembleRelease :libretrodroid:publishToMavenLocal
   ```
   依赖接线在 `Lemuroid/buildSrc/src/main/java/deps.kt:169`，现在指向
   `com.swordfish:libretrodroid:unspecified`（来自 `~/.m2`），根 `build.gradle.kts` 的
   `allprojects.repositories` 已含 `mavenLocal()`。

2. **arm64 环境的工具链是被改造过的**（否则 SDK/NDK 自带的 x86_64 二进制一条都跑不起来）：
   - `/opt/android-sdk/cmake/3.22.1/bin/{cmake,ninja}` 已换成系统 arm64 版（原文件备份为 `*.x86_64`）
   - NDK `27.2.12479018/.../bin` 下 38 个 x86_64 工具加了 `qemu-x86_64-static` 包装脚本（真身改名 `*.real`）
   - Gradle transform 里的 aapt2 8.4.0 同样是 qemu 包装，真身在 `/opt/aapt2-real/8.4.0/aapt2`
   - `Lemuroid/gradle.properties` 里有 `android.aapt2FromMavenOverride=/opt/android-sdk/build-tools/35.0.0/aapt2`
   - Gradle 发行版走腾讯镜像：`gradle/wrapper/gradle-wrapper.properties`

   **这些是全局共享的，别"清理"掉，清了构建直接挂。** 慢是正常的（qemu 模拟），耐心等。

3. **`/opt/android-sdk` 的平台/构建工具**：`platforms/android-35`、`build-tools/35.0.0`、NDK `27.2.12479018`。
   `local.properties` 里 `sdk.dir=/opt/android-sdk`。

---

## 3. 需求一：虚拟按键位置编辑（**当前不达标**）

### 3.1 目标

在游戏菜单 →「编辑触控按键」打开的编辑器里：

- **点选**某个按键 → 高亮选中
- **按住拖动** → 该按键移动到手指位置，松手落盘
- 重启游戏 / 重进游戏后**位置保留**
- 边界：不应能把按键拖到完全看不见、找不回来（需要钳制或提供可靠复位）

### 3.2 当前状态（**已实现但用户实测无效**）

- 数据层**已就绪**：`TouchControllerSettingsManager.Settings.offsets: Map<String, KeyOffset>`
  （单位 dp，带默认值，向后兼容），存 SharedPreferences，`ignoreUnknownKeys + runCatching` 兜底。
- 手势层**已写**：`lemuroid-touchinput/.../radial/edit/TouchEditState.kt` 里
  `Modifier.touchEditNode(id)` 会挂 `detectTapGestures`（选中）和 `detectDragGestures`（拖动），
  拖动回调 `onDrag(id, dx, dy)` → `MobileGameScreen.kt` 的 `TouchEditSession.dragNode()` 改 draft →
  松手 `commitDraft()` 落盘。
- 偏移**已应用**：`Modifier.offset { IntOffset(offset.x.dp.toPx(), ...) }`。
- **新增按键、连击、选中高亮实测可用；唯独拖动改位置不生效。**

### 3.3 根因分析（按可能性排序，**接手后先做这一步排查**）

**架构级约束（最重要）：**
按键的渲染和触摸处理来自**外部依赖 PadKit**：
`io.github.swordfish90:padkit-android:1.0.0-beta1`（**只有 AAR，没有源码在本仓库**）。
布局用的是 `gg.padkit.layouts.radial.LayoutRadial` —— **径向布局，子节点坐标由 PadKit 内部算法算出，
没有公开的"单键绝对坐标"API**。我们能拿到的只有全局量：`scale / marginX / marginY / rotation`。

因此 `Modifier.offset` 是**唯一**的外部干预手段，而它是否生效、以及拖动手势能否收到事件，
取决于 PadKit 内部的 modifier 链顺序。

**排查方向：**

1. **事件被 PadKit 抢先消费（最可能）**
   我们的链是 `modifier.touchEditNode(id)` 后传进 PadKit 控件。若 PadKit 内部写的是
   `Modifier.pointerInput{...}.then(传入的 modifier)`，它的手势就是**外层**，先拿到指针事件并
   `consume()`，我们的 `detectDragGestures` 永远收不到 → 拖不动。
   - 验证：在 `detectDragGestures` 的 `onDrag` 里加日志，看是否一次都没触发。
   - 若确认被抢：把 `touchEditNode` 改成**外层包裹**（在调用 PadKit 之前先包一层，
     或者用 `Modifier.pointerInput` 放到最外层），必要时在编辑态下用
     `Modifier.pointerInput` + `awaitEachGesture` 强制拦截并 `consume()`，不让 PadKit 看到。

2. **`Modifier.offset` 被径向布局重排覆盖**
   `LayoutRadial` 若在 `layout` 阶段按自己的坐标摆放子节点，子节点内部的 offset 可能视觉上移动了
   但**热区没跟着走**（或相反）。
   - 验证：给 offset 一个明显的大值（如 100dp），看视觉位置是否变化、点击热区是否跟着变。

3. **编辑态下事件没到**
   `MobileGameScreen.kt` 在编辑打开时会屏蔽游戏输入（`onInputEvents` 不转发），
   确认屏蔽逻辑没有把指针事件也一并吞掉。

**如果排查后确认 PadKit 结构性阻碍**，可选方案（按代价排序）：
- **方案 A**：编辑态下不用 PadKit 的控件，改画一层自绘的可拖拽热点（只在编辑态启用，游戏态仍用 PadKit）。
  改动局限在 `lemuroid-touchinput/.../edit/` + `MobileGameScreen.kt`，风险最低。
- **方案 B**：Fork PadKit（源码在 https://github.com/Swordfish90/padkit），给它加 per-node 坐标覆盖。
  彻底但要自己维护一个 fork。
- **方案 C**：放弃 PadKit，自绘整套虚拟按键。**不建议**，等于重写，工作量最大。

### 3.4 验收标准

1. 编辑器里点某个键 → 出现选中高亮；再点取消选中。
2. 按住已选中的键拖动 → 视觉位置**实时跟随**手指（不是松手才跳）。
3. 松手 → 退出编辑器、退出游戏、重启 App 后，位置**仍是拖到的地方**。
4. 拖动过程中**不会误触游戏**（不会发按键给模拟器）。
5. 全部键都能拖（方向键、脸键组、肩键、摇杆、新增键）。
6. 「重置位置」能把所有偏移清空回到默认布局。
7. 边界：拖不出屏幕外找不回，或提供明确的复位手段。
8. 老配置（没有 `offsets` 字段）打开不崩溃。

---

## 4. 需求二：多项布局（**未实现**）

### 4.1 目前状态

**完全没有"多套布局"的概念**，全仓 grep `layoutPreset / multiLayout / 切换布局` 零结果。
现在是**每个系统一套固定布局**：`lemuroid-touchinput/.../radial/layouts/` 下
`GBA.kt / GB.kt / SNES.kt / N64.kt ...`，硬编码。

### 4.2 目标（请按此实现）

用户可以保存并切换**多套虚拟按键布局**，例如：

- 「默认」「单手」「大按键」「双手拇指」等命名布局
- 每套布局包含：所有按键的位置偏移、新增的按键、每键连击开关、全局 scale/margin/rotation
- 可**新建 / 重命名 / 复制 / 删除 / 恢复默认**
- 当前系统记住最后一次选中的布局；切换立即生效
- 编辑器里改的是**当前选中布局**，不污染其他布局

### 4.3 建议实现

1. **数据结构**：把现在 `TouchControllerSettingsManager.Settings` 里的
   `offsets / extraButtons / turboKeys` 与全局 `scale/rotation/marginX/marginY` 打包成一个
   `LayoutProfile(name, ...)`,再存 `Map<String, LayoutProfile>`，外加 `activeLayoutId`。
   - **必须向后兼容**：老配置直接读成"名为『默认』的单布局"，`ignoreUnknownKeys + runCatching` 兜底，
     读失败回退默认，不能崩。
2. **存储**：继续用现有 SharedPreferences 文件（与金手指、倍速同一个 prefs），key 另起。
3. **UI**：
   - 按键编辑器顶部加布局选择（下拉 / chip 行）+ 新建/复制/删除/重命名
   - 或在游戏菜单加一个「布局」入口
4. **生效时机**：切换后立即刷新当前游戏画面的按键；`observeStoredSettings` 已有响应式通道可复用。

### 4.4 验收标准

1. 能建出至少 3 套布局，各自改按键位置后**互不干扰**。
2. 切换布局后游戏内按键**立即**变成该布局。
3. 重启 App / 重进游戏后，每套布局的内容和当前选中项都保留。
4. 老版本配置升级过来不崩，自动归到「默认」布局。
5. 删除当前正在用的布局 → 有明确回退（回到「默认」），不崩溃。
6. 中英文文案齐全（`values/strings.xml` 与 `values-zh-rCN/strings.xml`）。

---

## 5. 需求三：快进时音频保持原速（**已实现，但用户实测仍会加速**）

### 5.1 目标（**这是硬性验收，必须满足**）

> **快进时：画面按 N 倍速跑，音频必须保持 1 倍速的音调和节奏。**
> 即 2x/4x/8x 快进时，BGM 听起来与不快进时**完全一样**，不出现花栗鼠音、不提速。

### 5.2 原理（为什么这是难点）

GBA 的 BGM 不是独立音轨，是游戏代码 + 主机 APU **边跑边算**出来的，与游戏逻辑同一时钟。
所以"游戏加速但音乐不加速"**在模拟器层面物理上无法两全**：

- 快进时核心以 N 倍速产出音频采样（每真实秒产出 N×采样率）
- 若按 N 倍速消费 → 内容以 N 倍推进 → 音调和节奏都变快（**这是原始 bug**）
- 若按 1 倍速消费 → 内容以 1 倍推进 → **音调和节奏正确**，但每秒多出的 (N-1) 倍采样
  **必须丢弃**，否则积压无限增长

**唯一可行解**：消费端恒定 1x + 积压有界丢弃。丢弃会让 BGM 出现周期性跳段
（4x 时约每 133ms 播一段连续音频、跳过约 400ms 内容），但**音调始终正确**。
这是物理约束，不是实现缺陷——除非重写内核让 APU 与 CPU 解耦（不现实）。

### 5.3 当前实现位置（**已写，需验证为何无效**）

改动全部在 `/root/workspace/LibretroDroid/libretrodroid/src/main/cpp/`：

| 文件 | 内容 |
|---|---|
| `audio.h` | 新增 `std::atomic<unsigned> frameSpeed`、`std::atomic<bool> backlogClearRequested`、`kMaxBacklogSeconds`（0.45）、`maintainBacklog()`、`setFrameSpeed()` |
| `audio.cpp:139` | `maintainBacklog()`：积压 > 450ms 时把读指针前移，**丢最旧、留最新 50ms** |
| `audio.cpp:205` | `onAudioReady()`：`fastForwarding = frameSpeed>1` 时 `dynamicBufferFactor = 1.0`（旁路 PI 控制器），`playbackSpeed` 恒为 1.0 → **消费恒 1x** |
| `libretrodroid.cpp:514` | `setFrameSpeed()` → `updateAudioFrameSpeed()` → `audio->setFrameSpeed()`（**只改游戏帧速与积压策略，不再改消费速率**） |
| `libretrodroid.cpp` `step()` | 未改动：`for (i < frames * frameSpeed) retro_run()`，画面仍 N 倍速 |

另：FIFO 容量从约 266ms 扩到 1s（否则 450ms 阈值永远够不到），但 PI 控制器仍按**原容量一半**
调水位，正常播放延迟不变。

**编译已通过**，APK 内 `liblibretrodroid.so` 已确认含新符号
`Audio::setFrameSpeed` / `Audio::maintainBacklog` / `LibretroDroid::updateAudioFrameSpeed`。
**但用户实测反馈：音频仍会跟着加速。**

### 5.4 待排查（**接手后第一件事**）

静态看消费速率确实是 1x，所以问题在运行时。按顺序查：

1. **先确认装的是不是新包**
   最新包：`/sdcard/Download/DSH-Go/mGBA-Lemuroid-1.17.0-v2-*.apk`（2026-12-15 13:23）
   之前还有两个旧包（09:48 / 11:24），**旧包没有这个修复**。先 `md5sum` 核对，
   旧包 `9e25b437...` 是没有音频修复的。**这是最可能的原因。**

2. **确认 `frameSpeed` 真的传到了 `Audio`**
   在 `Audio::setFrameSpeed` 加日志（或 `__android_log_print`），游戏里开 4x 快进看是否打印、值是否为 4。
   注意 `LibretroDroid::setFrameSpeed` 里 `if (audio)` 才调用——**若 `audio` 尚未创建（流还没起来）就设了倍速，
   这个值会丢**，需要在 `afterGameLoad()` / 流创建后补一次同步。

3. **确认消费速率**
   在 `onAudioReady` 打印 `finalConversionFactor`、`frameSpeed`、`fifoBuffer` 可读帧数。
   快进时应看到：`frameSpeed=4`、`finalConversionFactor == baseConversionFactor`（即没被乘 4）、
   可读帧数持续上涨直到触发 `maintainBacklog`。

4. **确认 `maintainBacklog` 真的触发**
   若可读帧数一直涨却没丢，说明阈值/容量计算有问题（`min(0.45s×采样率, 90% FIFO容量)` 这个式子要复核）。

5. 若以上都对但听感仍提速 → 用录音 + 频谱比对：同一段 BGM 分别在 1x 和 4x 下录 10 秒，
   比对基频是否一致。**用客观数据判断，不要只凭耳朵。**

### 5.5 可调参数

`audio.h` 的 `kMaxBacklogSeconds`（当前 0.45）：
- 调大（0.8~1.0，**不得超过 FIFO 容量 1.0s 的 0.9**）→ 连续音频段更长、听感更顺，代价是音画延迟上限变大
- 调小 → 跳段更频繁，延迟更小

### 5.6 验收标准（**可测量**）

1. 同一段 BGM，1x 与 4x 快进各录 10 秒，**基频（pitch）一致**，无花栗鼠音。
2. 退出快进后**立即**恢复正常，无补播、无卡顿、无短暂变调。
3. 连续快进 60 秒，内存中音频积压**不无限增长**（用日志观察可读帧数有上界）。
4. 金手指、存读档、快进倍速切换等既有功能**不受影响**。
5. 2x 与 8x 都要过。

---

## 6. 架构速览（帮助理解，勿重复开发）

```
Lemuroid/
├── lemuroid-app/                    # 主 App（Kotlin + Compose）
│   ├── .../mobile/feature/settings/ # 软件设置页（方向、滤镜、HD 模式…）
│   ├── .../mobile/feature/gamemenu/ # 游戏内菜单（存档/读档/快进/倍速/金手指/编辑按键）
│   ├── .../mobile/feature/game/     # MobileGameScreen（游戏画面 + 编辑器挂载点）
│   ├── .../shared/game/             # BaseGameActivity / BaseGameScreenViewModel
│   └── .../shared/game/viewmodel/   # GameViewModelTouchControls（连击实现处）
├── lemuroid-touchinput/             # 虚拟按键模块 ★需求一/二主战场
│   └── .../radial/
│       ├── layouts/                 # 每系统一套布局（GBA.kt 等）
│       ├── controls/                # 按键/方向键/摇杆控件封装
│       ├── settings/                # TouchControllerSettingsManager（持久化）
│       └── edit/                    # ★ 编辑器（TouchEditState / TouchControlsEditorDialog / ExtraTouchButtons）
├── retrograde-app-shared/           # 数据层、GameSystem 定义、controller 工具
├── lemuroid-cores/                  # 20 个内核（符号链接汇总，别删）
└── buildSrc/src/main/java/deps.kt  # 依赖版本 ★LibretroDroid 接线在这

/root/workspace/LibretroDroid/      # ★ 需求三主战场（tag 0.14.0）
└── libretrodroid/src/main/cpp/     # audio.cpp / libretrodroid.cpp
```

**输入链路**：触摸 → `GameViewModelTouchControls.handleVirtualInputEvent` →
`GameViewModelInput.sendKeyEvent` → `LibretroDroid.onKeyEvent`（native）

**编辑链路**：`TouchControlsEditorDialog` → `TouchEditState`（`LocalTouchEditState` 下发）→
各控件的 `Modifier.touchEditNode(id)` → `MobileGameScreen.TouchEditSession`（draft/commit）

---

## 7. 通用注意事项

1. **`strings.xml` 是多处共改的高危文件**：只用 `edit` 精准插入，**绝不用 `write` 整文件覆盖**，
   插完立刻 `grep` 确认自己的条目还在（之前出现过互相覆盖）。`values/strings.xml` 与
   `values-zh-rCN/strings.xml` 都要加。
2. **行宽 120、import 字典序**（`.editorconfig` + ktlint 已配置）。CI 会跑 `ktlintCheck`。
3. **不要动这些全局环境**：`/opt/android-sdk` 下的 qemu 包装、`gradle.properties` 的 aapt2 覆盖、
   Gradle 镜像配置。清了构建直接挂。
4. **`LibretroDroid` 保持 tag `0.14.0`**，不要 `git checkout master`、不要 `git submodule update --init`
   （oboe / libretro-common 两个 submodule 是用 tarball 按 pinned SHA 解压进去的，目录里没有 `.git`，
   跑 submodule 命令会失败或覆盖）。
5. **别在 Lemuroid 里并行跑多个 gradle**：内存只有 14GB（可用约 3GB），Gradle 堆设的 2.5GB，
   并发会 OOM。
6. **改动要兼容老配置**：SharedPreferences 里的按键设置、金手指、倍速，老数据缺新字段必须回退默认值，
   不能崩。
7. **中英文文案都要加**，`values/` 和 `values-zh-rCN/`。

---

## 8. 交付要求

- 每项需求完成后，给出：改了哪些文件、每处做什么、**怎么自己验证的**、遗留风险。
- 必须真机验证过再交付，**不要只交"编译通过"**——需求一和需求三上次就是编译过了但实测不达标。
- 构建产物放 `/sdcard/Download/DSH-Go/`，命名带版本和日期。
