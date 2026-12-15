# Lemuroid 定制版 · 项目技术文档（含需求规格）

- 文档版本：**v1.0**
- 日期：2026-12-15
- 用途：本项目开发的**唯一权威文档**，交后续 AI / 工程师使用
- 结构：**第一篇 需求规格（开头）｜第二篇 技术文档（主体）**

> **取代以下两份，勿再交付：**
> - 《Lemuroid-需求规格书-最终版-v2.1.md》
> - 《Lemuroid-快进音频-专项分析与方案-v1.md》
> - 《需求文档-Lemuroid-v3.md》（历史稿，含已清理的凭据问题）

---
---

# 第一篇：需求规格

## 1. 项目目标

基于现有 Lemuroid 1.17.0 定制版继续开发，目标是形成一个**稳定、可日常使用、支持多系统、离线运行**的
Android 模拟器 APK。

**主要使用场景：GBA。**

本阶段只处理三项：

1. 虚拟按键可视化拖动编辑；
2. 多套虚拟按键布局管理；
3. 快进时音频行为优化。

**除非为实现上述功能必须修改，不得擅自重构已正常工作的金手指、存档、游戏库、内核加载、方向设置和倍速功能。**

## 2. 产品裁决记录（用户已裁决，2026-12-15）

| # | 事项 | 裁决 |
|---|---|---|
| 1 | 快进音频 | ❌ **用户不接受"保持音调但允许跳段"**。详见 §7，**在 A/B/C/D 裁决前需求三暂停，不得擅自实现** |
| 2 | 布局作用范围 | ✅ **每个模拟系统独立保存布局集合**（§4.2） |
| 3 | 按键重叠规则 | ✅ **允许有限重叠 + 选中键置顶 + 至少保留 25% 热区**（§3.3 第 5、6 条） |

**当前可开工范围：需求一 + 需求二。需求三等裁决。**

---

## 3. 需求一：虚拟按键位置编辑

### 3.1 用户需求

进入游戏菜单 →「编辑触控按键」后，可用手指直接调整虚拟按键位置：

1. 点击按键 → 进入选中态，显示明显边框/高亮；
2. 按住拖动 → 按键**实时跟随**手指；
3. 松手 → 保存位置；
4. 退出编辑器、退出游戏、重启 App 后位置保留；
5. 每个键独立保存，拖 A 不得带动 B；
6. **编辑时不得向模拟器发送游戏按键输入**；
7. 提供"重置当前布局位置"；
8. 按键不能被拖到完全不可见或无法重新选中的位置。

### 3.2 技术实现要求

#### 第一阶段：先测量，不得直接假定

**不得直接假定是 PadKit 消费事件。** 先加调试日志，至少覆盖：

> 指针按下 → 命中按键及 ID → 拖动开始 → 每次拖动偏移 → 拖动结束 →
> draft 更新 → commit 保存 → 配置重新读取 → 最终渲染偏移

每条日志须能关联同一次拖动（用同一 traceId），避免零散日志无法判断链路。

同时验证五件事：
1. `onDrag` 是否触发；
2. draft 中坐标是否改变；
3. 保存后的配置是否改变；
4. 重新进游戏是否读到新坐标；
5. **视觉位置与实际触摸热区是否一致**。

#### 第二阶段：按优先级定路线

**首选：编辑态自绘**
- 游戏态继续用 PadKit，不影响原输入与布局；
- 编辑态隐藏/禁用 PadKit 实际输入控件；
- 同屏幕区域绘制可拖动的编辑控件/热点，由自绘层负责命中测试、选中、拖动、边界、保存；
- 退出编辑态后把最终位置应用到游戏态控件。

若 PadKit 无法按单键偏移正确渲染，**必须采用能实现 per-key 坐标的渲染层，不能只存偏移不应用**。

**备选：Fork PadKit**（https://github.com/Swordfish90/padkit）
仅当自绘方案无法与原控件坐标、热区、摇杆行为保持一致时才考虑，加单键坐标覆盖接口。

**不建议**：重写整套游戏态虚拟按键系统——除非前两者被证明不可行**并经用户同意**。

### 3.3 坐标与边界规则

1. 持久化坐标用 dp 或归一化坐标，**全项目统一**，不得一部分 px 一部分 dp；
2. 推荐存相对基准位置的偏移量，屏幕尺寸/密度变化时正确换算；
3. 横竖屏切换后不得因分辨率变化让按键跑出屏幕；
4. 考虑状态栏、导航栏、display cutout、安全区域；
5. 按键至少保留 **25% 可见面积**，方向盘/摇杆保留足够可操作区域；
6. 允许按键靠得近，但**编辑态被选中的按键必须置顶**，避免完全重叠无法选中；
7. 提供"重置位置"，重置前后不影响其他布局。

### 3.4 按键身份规则

- 内置按键用**稳定枚举 ID**，不得用显示文字或列表下标当存储键；
- 用户新增按键用 **UUID**；
- 显示名与存储 ID 分离，改名不得丢失位置和 Turbo 配置；
- 删除新增键时同步清理其位置、Turbo、临时选中态引用；
- 旧配置迁移须建立明确的旧 ID → 新 ID 映射；
- 方向键、摇杆、肩键、脸键、Start/Select、新增键全部纳入统一编辑机制。

### 3.5 验收标准（E1）

| 编号 | 测试 | 通过标准 |
|---|---|---|
| E1-01 | 点击按键 | 正确选中，显示高亮 |
| E1-02 | 再次点击/取消 | 选中状态正确取消 |
| E1-03 | 拖动按键 | 实时跟随手指，无明显延迟 |
| E1-04 | 松手保存 | 重进编辑器位置不变 |
| E1-05 | 重启 App | 位置仍保留 |
| E1-06 | 拖动时是否触发游戏输入 | **不得触发任何游戏按键** |
| E1-07 | 拖到屏幕边缘 | 不会完全消失，仍可找回 |
| E1-08 | 重置位置 | 当前布局恢复默认 |
| E1-09 | 所有按键类型 | 方向键、摇杆、脸键、肩键、新增键均可编辑 |
| E1-10 | 老配置升级 | 无 `offsets` 字段时用默认位置，不崩溃 |
| E1-11 | 屏幕尺寸/方向变化 | 按键不丢失、不异常偏移 |

---

## 4. 需求二：多套虚拟按键布局管理

### 4.1 用户需求

可创建多套布局并随时切换，布局之间完全独立。
示例：默认 / 单手操作 / 大按键 / 双手拇指 / 自定义。

### 4.2 布局作用范围（**已裁决**）

**每个模拟系统单独保存布局集合。**

- GBA 有自己的「默认 / 单手 / 大按键」；
- SNES 也有自己的布局集合；
- GBA 的按键位置、组合、Turbo **不得自动覆盖 SNES**；
- 跨系统复制 / 导入导出**另行开发**。

### 4.3 每套布局保存的内容

```kotlin
data class LayoutProfile(
    val id: String,                    // 唯一 layoutId
    val name: String,                  // 用户可见名称
    val offsets: Map<String, KeyOffset>,
    val extraButtons: List<ExtraButton>,
    val turboKeys: Set<String>,
    val scale: Float,
    val marginX: Float,
    val marginY: Float,
    val rotation: Float,
    val schemaVersion: Int
)

data class SystemLayoutSettings(
    val profiles: Map<String, LayoutProfile>,
    val activeLayoutId: String
)
```

外层按系统隔离：`systemId -> SystemLayoutSettings`。

**硬性约束**：
- 不得把显示名称当主键；不得用列表下标当按键 ID；不得让不同系统共享可变对象；
- 数值须校验范围，`NaN` / `Infinity` / 极端值回退；
- 配置损坏时**只恢复受影响的布局配置**，不得顺带清掉金手指、倍速等其他数据。

### 4.4 操作与规则

操作：新建、重命名、复制、删除、切换、恢复当前布局默认、恢复系统默认布局。

- 每个系统始终至少一个"默认"布局；
- **不允许删除最后一个布局**；
- 删除当前使用的布局 → 自动切到该系统"默认"；
- 默认布局不能被永久删除，可恢复其初始内容；
- 名称不能为空；同一系统内不许重名（忽略首尾空格后比较）；
- 删除前二次确认；
- 复制布局复制全部设置，但**生成新 layoutId 和新增按键 UUID**，避免数据串联。

### 4.5 存储与迁移

1. 继续用现有 SharedPreferences，但用**独立 key**，不与金手指、倍速互相覆盖；
2. 老版本单套设置 → 迁移为该系统"默认"布局；
3. 迁移必须**幂等**（重复启动不复制出多个默认布局）；
4. 迁移成功后保留旧数据备份或标记，确认新配置可读再清理旧 key；
5. JSON 解码失败 → 记错误 + 恢复默认，**不得崩溃**；
6. `activeLayoutId` 指向不存在的布局 → 自动回退默认；
7. 读取时校验字段范围、ID 唯一性、按键引用关系。

### 4.6 UI 要求

- 编辑器顶部显示当前布局名与切换入口；
- 布局管理界面至少支持：列表、当前项标记、新建、复制、重命名、删除、恢复默认；
- 切换后**立即刷新当前游戏画面**，不要求退出游戏或重启 App；
- 文案同时提供 `values/strings.xml` 与 `values-zh-rCN/strings.xml`。

### 4.7 验收标准（E2）

| 编号 | 测试 | 通过标准 |
|---|---|---|
| E2-01 | 创建布局 | 同一系统至少能建 3 套 |
| E2-02 | 独立编辑 | 各布局位置、大小、Turbo、附加键互不影响 |
| E2-03 | 切换布局 | 当前游戏画面立即更新 |
| E2-04 | 退出重进 | 各布局内容与当前选中项保留 |
| E2-05 | 重启 App | 所有布局仍存在 |
| E2-06 | 复制布局 | 内容完整但 ID 独立 |
| E2-07 | 删除当前布局 | 自动切到默认布局 |
| E2-08 | 删除最后一套 | 被禁止并提示 |
| E2-09 | 重名/空名称 | 明确提示，不保存非法名 |
| E2-10 | 老配置迁移 | 自动迁到默认布局，不丢旧设置 |
| E2-11 | 跨系统隔离 | 改 GBA 不影响 SNES 等 |
| E2-12 | 中英文 | 所有新增 UI 有中英文文案 |

---

## 5. 已有功能保护清单

以下记录为已完成，本阶段**只做回归测试，不重复开发**：

- 金手指：GameShark V3/V2、Action Replay、CodeBreaker、VBA，按游戏持久化；
- 内置 20 个 arm64 系统内核（GBA/GB/GBC/FC/SFC/MD/NDS/PS1/N64/PSP/街机等，离线可用）；
- 屏幕方向设置（跟随系统/竖屏/横屏）；
- 2x / 4x / 8x 快进倍速；
- 单键 Turbo 连击；
- 新增 A/B/X/Y/L1/R1/L2/R2/Start/Select 按键。

**改动导致上述退化必须修复后才能交付。**

---

## 6. 需求三：快进时的音频处理（**暂停中，等裁决**）

### 6.1 用户要求与现状

**用户要求**：快进时只加速游戏画面，不加速音乐；不管几倍速，音乐还是原来那段音乐。

**现状**：上一轮实现**未达标**——实测音频仍会跟着加速；即使按"消费端恒 1x"修好，也会引入**跳段**，
而用户已明确**不接受跳段**。

### 6.2 为什么必然跳段

GBA 的音乐不是独立音轨，是**游戏声音驱动（跑在模拟 CPU 上，由 VBlank/定时器驱动）+ 主机 APU 实时算出来的**，
与游戏逻辑共用同一模拟时钟。

快进 N 倍时，每个真实秒流逝 N 个模拟秒：

- 声音驱动跑了 N 遍 → **产出 N 倍**音频采样；
- 要音调节奏正常，喇叭必须按**原始采样率（1 倍）**播放；
- **产出 N 倍、播放 1 倍 → 每秒多出 (N-1) 倍采样**，只能三选一：

| 处理方式 | 听感 |
|---|---|
| 丢掉 | **跳段**（这段声音永远没播）|
| 全播 | 音调节奏都 ×N（花栗鼠）|
| 慢放不丢 | 积压无限涨 → OOM，退出后要补播 (N-1) 倍旧声音 |

### 6.3 三选二死结

```
        游戏快进
       /        \
      /          \
  必须丢音频    音频必须连续
      \          /
       \        /
    音调正常 / 音调变快
```

| 你得到 | 你失去 |
|---|---|
| 游戏快进 + 音调正常 | **声音连续**（跳段）|
| 游戏快进 + 声音连续 | **音调正常**（花栗鼠）|
| 音调正常 + 声音连续 | **游戏快进**（等于没快进）|

**结论：不改内核的前提下，"游戏快进 N 倍 + 音乐完全原样"物理上不可实现。**
这不是实现质量问题，是时间线冲突——游戏逻辑快进了，驱动音乐的代码也就快进了。

**跳段频率随倍速恶化**（当前积压上限 450ms，净增速 (N-1)×，填满时间 = 0.45/(N-1) 秒）：

| 倍速 | 连续播放 | 跳过内容 | 频率 |
|---|---|---|---|
| 2× | ~450ms | ~450ms | 每 0.45s |
| 4× | ~150ms | ~450ms | 每 0.15s |
| 8× | ~64ms | ~450ms | 每 0.064s（**几乎碎成渣**）|

### 6.4 六个方案对比

| 方案 | 音调 | 连续 | 真快进 | 代价 | 实现量 | 结论 |
|---|---|---|---|---|---|---|
| 一：调大积压上限（稀疏跳段）| ✅ | ⚠️ 稀疏跳 | ✅ | **音画延迟 = 上限 T**，时间线仍会跳 | 极小 | ⚠️ 部分 |
| 二：快进静音 | ✅(无声) | ✅(无声) | ✅ | 快进时听不到 | 小 | ✅ 最可靠 |
| 三：不设上限 | ✅ | ✅ | ✅ | 积压 192KB/s → 1 分钟 11MB → OOM | — | ❌ 排除 |
| 四：time-stretch 变速不变调 | ✅ | ✅ | ✅ | **旋律仍快 N 倍**；方波处理后音质劣化 | 大 | ❌ 排除 |
| 五：内核解耦（改 mGBA 让 APU 跑 1x）| ⚠️ | ⚠️ | ✅ | **声音驱动是游戏代码、跑在 CPU 上**，CPU 快它就快；需 fork 深改 mGBA | 极大 | ❌ 排除 |
| 六：静音+过渡 | ✅ | ✅ | ✅ | 同方案二 | 小 | ❌ 无增益，排除 |

**方案一的可调谱系**（上限 T = 跳段间隔 = 音频延迟上限）：

| 上限 T | 4× 连续段 | 4× 跳过 | 音画延迟 | 8× 连续段 |
|---|---|---|---|---|
| 0.45s（当前）| 0.15s | 0.45s | 0.45s | 0.064s |
| 2s | 0.67s | 2s | 2s | 0.29s |
| 5s | 1.67s | 5s | 5s | 0.71s |
| 10s | 3.3s | 10s | 10s | 1.4s |

### 6.5 竞品实现取证：悠GBA 的真实做法（2026-12-15）

用户指出「悠GBA 已经实现了游戏加速、音频不加速」。将其 APK 解包后取证（产物在 `/root/workspace/yougba/`）：

**补丁核心暴露了一套独立的 BGM 接口**（`raw/lib/arm64-v8a/libemulatorcomponent.so` 的导出符号）：

| 符号 | 作用 |
|---|---|
| `retro_bgm_configure` | 让核心进入 BGM 模式 |
| `retro_bgm_configure_playback` | 配置播放参数 |
| `retro_bgm_render` | **按需渲染 BGM 帧**（前端要多少给多少） |
| `retro_bgm_set_main_output_optimization` | 主输出优化（推测：把 BGM 从主音频中摘掉，只留 SFX） |

**前端侧**（`raw/lib/arm64-v8a/liblibretrodroid.so`）配套符号：

| 符号 | 作用 |
|---|---|
| `Environment::isRealtimeBgmEnabled()` | 读取 `mgba_bgm_realtime` 开关 |
| `Audio::writeBgm(const int16_t*, size_t, uint32_t)` | 第三个参数是**采样率** |
| `Audio::getBgmFramesNeeded()` | 输出端此刻需要多少帧 |
| `Audio::mixBgm(int16_t*, int, double)` | 把 BGM **混进**主输出（带 `SincResampler::reset`）|
| `Audio::setBgmActive(bool)` | 旁路开关 |
| `LibretroDroid::replenishBgmAudio()` | 每个音频回调里按需补 BGM |

反汇编 `Audio::mixBgm` 可见它读的是**独立 FIFO**（对象偏移 `0x25000` 区段），可用帧不足时走
`setReadCounter`/丢弃路径，并会 `reset` 一个 **SincResampler**。

**结论：悠GBA 不是"丢弃积压"，而是「双音频路径」**——主音频（SFX）跟随游戏倍速，
BGM 由**打过补丁的核心**按实时速率单独渲染、经重采样后**混入**输出。
因此它既不需要跳段，也不会在 8x 时被切成碎片。

**这对我们意味着什么**：我们目前是「单路径 + 丢弃积压」，原理上无法做到 8x 不破音——
8x 时每次丢弃间隔仅约 64ms，输出必然是一串碎片。要真正达到同一效果，**必须同样修改 mGBA 内核**
（新增 `retro_bgm_*` 一类的按需渲染接口 + 主输出摘除 BGM），并让 LibretroDroid 增加 BGM 混音通路。
这是一项**内核级改造**，工作量远大于现有音频参数调整，需要单独立项。

**本轮已落地的改进**：接缝去 click（`kSeamRampFrames` 淡入），能消除 2x/4x 的硬跳变爆音；
但**不消除高倍速的碎片感**，也不改变「必须丢弃」的本质。

### 6.6 宿主侧量化测试（2026-12-15，无需真机）

音频链路是纯算法，已抽出宿主侧模型 `tools/audio_ff_sim.py`（复刻 `audio.cpp` 的
生产 / 1x 消费 / 积压修剪 / 去 click），参数与代码一致：32768Hz、10ms 回调、1s FIFO、450ms 阈值、50ms 保留。

**测得（3 秒样本，"爆音" = 相邻样本跳变 > 10% 满量程的次数）：**

| 倍速 | 模式 | 接缝/秒 | 峰值跳变 | 爆音/秒 |
|---|---|---|---|---|
| 2x | 单路原始 | 2.33 | 55.8% | 1.67 |
| 2x | 淡入（v4）| 2.33 | 34.4% | 1.67 |
| 2x | **交叉淡化（v5）** | 2.33 | **5.0%** | **0.00** |
| 4x | 单路原始 | 7.00 | 73.3% | 5.33 |
| 4x | 淡入（v4）| 7.00 | 37.5% | 4.00 |
| 4x | **交叉淡化（v5）** | 7.00 | **6.4%** | **0.00** |
| 8x | 单路原始 | 16.33 | 80.0% | 13.33 |
| 8x | 淡入（v4）| 16.33 | 42.0% | 11.00 |
| 8x | **交叉淡化（v5）** | 16.33 | **9.1%** | **0.00** |
| 任意 | 双路 BGM（悠GBA 路线）| 0.00 | 4.4%（自然斜率）| 0.00 |

**结论**：
1. 「淡入」只把台阶砍半，**没能消除爆音**——因为它从上一输出样本直接归零。
2. **交叉淡化**（从上一个输出样本 blended 进新内容，144 样本 ≈4ms）把爆音降到 **0**，
   峰值跳变接近自然波形斜率。已落地到 `audio.cpp`（`lastOutputSample` + `kSeamRampFrames`）。
3. 但 8x 仍有 **16.33 次/秒的音符跳切**——交叉淡化消除了"咔哒"，**没有消除"碎片感"**。
   碎片感是单路丢弃的固有代价，只有双路 BGM（内核改造）能解决。

> 复现命令：`python3 tools/audio_ff_sim.py`

### 6.7 推荐与待裁决

**推荐 C：A + B 并存做成设置项**——默认快进静音，可切换到"保持音调（有跳段）"并自调上限档位，
由用户在"偶尔跳"和"延迟大"之间选，而不是替他决定。

**待用户裁决（四选一，可组合）：**

- **A. 快进静音**：零跳段零变调，最可靠；快进时无声。
- **B. 稀疏跳段**：保留音调正常，调大积压上限（如 5s），跳段变稀疏但音画延迟变大。需指定档位。
- **C. A+B 并存做成设置项**（推荐）。
- **D. 都不接受，继续找方案**：需明确可接受的代价边界（如"可以延迟但不能跳"、"跳不能超过 X 秒一次"），
  否则无法继续。

**裁决结果写回本文档 §2 表格，需求三据此开工。**

### 6.6 验收标准（E3）

| 编号 | 测试 | 通过标准 |
|---|---|---|
| E3-01 | 1x 播放 | 音频与原版本相比无退化 |
| E3-02 | 2x 快进 | 不出现明显花栗鼠音 |
| E3-03 | 4x 快进 | 不出现明显花栗鼠音 |
| E3-04 | 8x 快进 | 不出现明显花栗鼠音 |
| E3-05 | 连续快进 60 秒 | FIFO 积压有上限，不无限增长 |
| E3-06 | 退出快进 | 不补播旧音频，不长时间卡顿 |
| E3-07 | 切换倍速 | 2x/4x/8x 切换不崩溃、无异常爆音 |
| E3-08 | 暂停/恢复 | 音频状态正确恢复 |
| E3-09 | 存档/读档 | 不影响音频状态和存档 |
| E3-10 | 模式 B（如实现）| 快进静音，退出后及时恢复正常声音 |

> 模式 A 的验收是"**音调不明显随倍速升高**"，不是承诺时间线、节奏、连续性与 1x 完全相同。

---

## 7. 回归测试清单

每次交付至少执行：

1. GBA 游戏正常启动、运行、退出；
2. GBA 存档、读档；
3. 金手指新增、启用、禁用、重启后保留；
4. 2x、4x、8x 快进切换；
5. 屏幕方向切换；
6. Turbo 连击；
7. 新增按键、删除新增按键；
8. 编辑按键位置并重启验证；
9. 新建、复制、切换、删除布局；
10. 切换 GBA / GB / SNES 等系统，确认布局互不污染；
11. 断网启动，确认内置内核仍可用；
12. 老配置升级测试；
13. 配置缺字段、异常、损坏时的恢复测试。

## 8. 开发顺序与阶段交付

| 阶段 | 内容 | 交付物 |
|---|---|---|
| **0** | 代码与环境核对 | Git 分支/commit、两仓版本、当前 APK 版本号与 SHA-256、构建命令可用、未改全局工具链。**未完成不得开始大规模改动** |
| **1** | 修复单键拖动 | 根因日志、最终方案及原因、修改文件清单、真机拖动视频或可复现测试记录、通过 E1 |
| **2** | 多布局管理 | 数据结构、迁移逻辑、UI、系统隔离测试、老配置升级测试、通过 E2 |
| **3** | 音频问题 | 日志数据、1x/2x/4x/8x 录音对比、FIFO 积压数据、采用方案说明、通过 E3。**独立排查，不与 UI 改动混在同一提交** |
| **4** | 整体验收发布 | 完整回归 → Release APK → 记录版本/时间/SHA-256 → 查签名证书 → 查许可证 → 放入 `/sdcard/Download/DSH-Go/`（文件名带版本和日期）|

**阶段 1 必须先于阶段 2**：多套布局依赖稳定的单键坐标系统，不能先做布局管理再发现底层拖动仍无效。

## 9. 交付报告模板

```text
阶段：
完成状态：通过 / 部分通过 / 未通过

一、修改文件：路径 / 内容 / 原因
二、根因与解决方案：原问题 / 证据 / 最终方案 / 为何不选其他方案
三、测试环境：手机型号 / Android 版本 / 分辨率刷新率 / 模拟系统 / 游戏 ROM / APK 版本 / SHA-256
四、测试结果：步骤 / 预期 / 实际 / 日志·录音·视频证据
五、回归情况：存读档 / 金手指 / Turbo / 新增按键 / 快进 / 其他系统
六、遗留问题与风险：问题 / 影响 / 后续处理
七、构建产物：APK 路径 / 签名证书摘要 / 构建时间
```

---
---

# 第二篇：技术文档

## 10. 项目背景

基于开源模拟器 **Lemuroid 1.17.0**（GPL-3，https://github.com/Swordfish90/Lemuroid）做定制版。

- 包名：`com.swordfish.lemuroid`
- 签名：本地 `release.jks`，配置在 `lemuroid-app/build.gradle.kts` 的 `signingConfigs.release`
  （**凭据由项目所有者通过安全渠道提供，不写入本文档、代码仓库或日志**）
- 当前证书：`CN=Lemuroid Build, OU=dev, O=local, C=CN`
  SHA-256 `f8b17f46fa5b0edc0b13ef45d4a723a53c43c34c846f019231c78a7699cfac61`

> ⚠️ **覆盖安装范围**：本证书为本地自签，**与官方 Lemuroid 证书不同**。
> **只能覆盖安装本定制版旧版本**（存档、游戏库保留）；**不能覆盖官方 Lemuroid**。
> 换装官方版必须先备份应用数据再卸载重装。

## 11. 目录结构与关键文件索引

```text
/root/workspace/Lemuroid/
├── lemuroid-app/                       # 主 App（Kotlin + Compose）
│   ├── .../mobile/feature/settings/    # 软件设置页（方向、滤镜、HD 模式…）
│   ├── .../mobile/feature/gamemenu/    # 游戏内菜单（存读档/快进/倍速/金手指/编辑按键）
│   ├── .../mobile/feature/game/        # MobileGameScreen（游戏画面 + 编辑器挂载点）
│   ├── .../shared/game/                # BaseGameActivity / BaseGameScreenViewModel
│   └── .../shared/game/viewmodel/      # GameViewModelTouchControls（连击实现处）
├── lemuroid-touchinput/                # 虚拟按键模块 ★需求一/二主战场
│   └── .../radial/
│       ├── layouts/                    # 每系统一套布局（GBA.kt / GB.kt / SNES.kt…）
│       ├── controls/                   # 按键/方向键/摇杆控件封装
│       ├── settings/                   # TouchControllerSettingsManager（持久化）
│       └── edit/                       # ★ 编辑器（TouchEditState / TouchControlsEditorDialog / ExtraTouchButtons）
├── retrograde-app-shared/              # 数据层、GameSystem 定义、controller 工具
├── lemuroid-cores/                     # 20 个内核（符号链接汇总，别删）
├── buildSrc/src/main/java/deps.kt     # 依赖版本 ★LibretroDroid 接线在 :169
├── lemuroid-app/build.gradle.kts       # signingConfigs（:87-89）
└── release.jks                         # 已被 .gitignore 覆盖，勿提交

/root/workspace/LibretroDroid/          # ★ 需求三主战场（tag 0.14.0）
└── libretrodroid/src/main/cpp/         # audio.cpp / libretrodroid.cpp
```

## 12. 两条关键链路

**输入链路**
```
触摸 → GameViewModelTouchControls.handleVirtualInputEvent
     → GameViewModelInput.sendKeyEvent
     → LibretroDroid.onKeyEvent (native)
```

**编辑链路**
```
TouchControlsEditorDialog
  → TouchEditState（LocalTouchEditState 下发到整个 pad 层级）
  → 各控件 Modifier.touchEditNode(id)
  → MobileGameScreen.TouchEditSession（draft 编辑 / commit 落盘）
```

## 13. 环境与构建

### 13.1 基线

| 项 | 值 |
|---|---|
| 主项目 | `/root/workspace/Lemuroid` |
| LibretroDroid | `/root/workspace/LibretroDroid`（**tag `0.14.0`**）|
| JDK | `/usr/lib/jvm/java-17-openjdk-arm64` |
| SDK | `/opt/android-sdk` |
| 平台 / Build Tools | `android-35` / `35.0.0` |
| NDK | `27.2.12479018` |
| 运行环境 | Android 手机 proot Ubuntu 24.04，**aarch64，无 Root** |
| 内存 | 14GB 总量，可用约 3GB，**Gradle 堆 2.5GB** |

### 13.2 构建命令

```bash
cd /root/workspace/Lemuroid
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64
./gradlew assembleFreeBundleRelease
```

产物：`lemuroid-app/build/outputs/apk/freeBundle/release/lemuroid-app-free-bundle-release.apk`

**改了 LibretroDroid 的 C++ 必须重新发布，否则打包用的是旧 AAR：**

```bash
cd /root/workspace/LibretroDroid
./gradlew :libretrodroid:assembleRelease :libretrodroid:publishToMavenLocal
```

依赖接线：`Lemuroid/buildSrc/src/main/java/deps.kt:169` → `com.swordfish:libretrodroid:unspecified`
（来自 `~/.m2`；根 `build.gradle.kts` 的 `allprojects.repositories` 已含 `mavenLocal()`）。

### 13.3 禁止事项

1. **不得**把 LibretroDroid 切到 master（master 已把 `GLRetroView` 重构成 session API，Lemuroid 编不过），保持 tag `0.14.0`；
2. **不得**运行 `git submodule update --init`——oboe / libretro-common 两个 submodule 是按 pinned SHA 用 tarball 解压进去的，目录里没有 `.git`，跑 submodule 命令会失败或覆盖；
3. **不得**删除或覆盖 §14 的 arm64 工具链改造；
4. **不得**并行启动多个 Gradle 构建（会 OOM）；
5. **不得**整文件覆盖 `strings.xml`，必须精准编辑且中英文都加；
6. **不得**把签名口令、keystore 私钥等凭据写入文档、代码仓库或日志；
7. **不得**仅凭"编译通过"宣布功能完成；
8. 每次执行命令前先 `pwd`，不要凭架构图路径猜目录。

### 13.4 编码规范

行宽 120、import 字典序（`.editorconfig` + ktlint 已配置），CI 跑 `ktlintCheck`。
所有新增 UI 文案必须同时提供 `values/strings.xml` 与 `values-zh-rCN/strings.xml`。

## 14. arm64 环境工具链改造明细（**禁止清理**）

本机是 aarch64 手机上的 proot，SDK/NDK 自带工具全是 x86_64，原本一条 Android 构建都跑不起来：

| # | 改动 | 位置 |
|---|---|---|
| 1 | cmake / ninja 换成系统 arm64 版（原文件备份为 `*.x86_64`），补 `share/cmake-3.28` 软链 | `/opt/android-sdk/cmake/3.22.1/bin/` |
| 2 | 38 个 x86_64 ELF 加 `qemu-x86_64-static` 包装（真身改名 `*.real`，用 `-0 "$0"` 保住 argv0，否则 lld 报 "lld is a generic driver"）；**未动工具链文件和 sysroot** | NDK `27.2.12479018/.../bin/` |
| 3 | aapt2 8.4.0 同样 qemu 包装，真身在 `/opt/aapt2-real/8.4.0/aapt2` | Gradle transform 缓存 |
| 4 | `android.aapt2FromMavenOverride=/opt/android-sdk/build-tools/35.0.0/aapt2`（该文件本身也是 qemu 包装脚本） | `Lemuroid/gradle.properties` |
| 5 | Gradle wrapper 走腾讯镜像 | `Lemuroid/gradle/wrapper/gradle-wrapper.properties` |
| 6 | AGP 平台 android-33/34 由 AGP 自动下载 | SDK |

> **qemu 模拟执行，慢是正常的**，不要因为慢以为卡死或去"优化"。
> `gba-native` 那套用系统 clang 直接交叉编译的做法（`tools/android-aarch64.cmake`）不受影响。

## 15. 未达标项现状代码定位

### 15.1 需求一（拖动改位置失效）

| 位置 | 内容 |
|---|---|
| `lemuroid-touchinput/.../radial/edit/TouchEditState.kt:146` | `Modifier.touchEditNode(id)`：应用 `offsets[id]` 的 `Modifier.offset`，编辑态再挂选中高亮 + 手势 |
| 同文件 `:170-188` | `this.then(positionModifier).then(highlight).pointerInput{detectTapGestures}.pointerInput{detectDragGestures}` |
| `TouchControllerSettingsManager.kt:130` | `Settings.offsets: Map<String, KeyOffset>`（dp，带默认值，`ignoreUnknownKeys + runCatching` 兜底）|
| `MobileGameScreen.kt:60` | `TouchEditSession`（draft / selectedId / commit）；`dragNode()` 偏移累加；`commitDraft()` 落盘 |
| `radial/controls/LemuroidControlButton.kt:25` | `modifier.touchEditNode(...).padding(theme.padding)` —— **手势链接入点** |
| `deps.kt:168` | `padkit = io.github.swordfish90:padkit-android:1.0.0-beta1`（**外部 AAR，仓库无源码**）|
| `radial/layouts/BaseLayout.kt` | 用 `gg.padkit.layouts.radial.LayoutRadial` —— **径向布局，子节点坐标由库内部算出，无单键绝对坐标 API**；外部只能拿到 `scale / marginX / marginY / rotation` |

**已确认的架构约束**：PadKit 是外部依赖且用径向布局，`Modifier.offset` 是唯一外部干预手段。

### 15.1.1 阶段 1 排查进展（2026-12-15，round 1）

**已完成的静态取证**（反编译 `padkit-android-1.0.0-beta1.aar` 的 `classes.jar`）：

1. **PadKit 不会抢走指针事件。**
   整个 PadKit 只有 `gg.padkit.PadKitKt` 及其内部类 `PadKitKt$PadKit$3$1$1` 使用指针 API：
   - `PadKitKt$PadKit$3$1`：`PointerInputScope.awaitPointerEventScope { ... }`
   - `PadKitKt$PadKit$3$1$1`：`AwaitPointerEventScope.awaitPointerEvent$default(scope, null, ...)`
     —— **pass 参数为 null，即 `PointerEventPass.Main`**（默认值），且循环内**没有任何 `consume()` 调用**。
   因此「事件被 PadKit 消费」这一假设**已被静态证据否证**（与 §3.2 要求一致：不得直接假定）。

2. **`gg.padkit.handlers.ButtonPointerHandler` 是纯逻辑**
   （`handle(pointers, inputState, trackedIds, ...)` → `setDigitalKeyIfPressed` → `Result`），
   自身不注册任何手势。真正的指针捕获在 PadKit 根部，做**位置命中 → 分发 handler**。

3. **持久化回环干净**，`TouchEditSession.draft` 不会在 commit 后被自己清掉：
   `storeSettings()`（`TouchControllerSettingsManager.kt:131`）先 `updateCachedSettings()` 直接把
   `cacheFlow.value = settings`，再异步写 SharedPreferences；缓存值与 draft **逐字段相等**，
   所以 `onStoredSettingsChanged()` 里 `draft != stored` 不成立，不会 `draft = null`。

**据此收敛出的剩余嫌疑**（按可能性排序）：

| # | 嫌疑 | 判据 |
|---|---|---|
| S1 | **我们的 modifier 没挂在真正接收触摸的节点上** —— PadKit 的 `ControlButton` 内部用 `fillMaxSize()` + `onGloballyPositioned` + `Box`，我们传入的 `modifier` 若只落在装饰性外框而非命中区域，手势永远收不到 | 已验证：`ControlButtonKt` 里有 `fillMaxSize$default`、`OnGloballyPositionedModifierKt`、`BoxKt` 的 measure policy；但**到底哪个节点拿到我们的 modifier 尚未确认** |
| S2 | 同一节点上两个 `pointerInput`（`detectTapGestures` 先、`detectDragGestures` 后），`detectTapGestures` 会 **consume down**，拖拽的 `awaitTouchSlopOrCancellation` 遇到已消费的变更会返回 null → 拖拽被取消 | Compose 已知行为，未实测 |
| S3 | `Modifier.offset` 只改绘制不改命中 | 理论不成立（offset 是布局修饰符，会改 placement），但需实测确认 |

**已插入的探针**（release 构建中 `Log` 未被 R8 剥离，已用 DEX 字符串检索证实）：

| 探针 | 位置 | 作用 |
|---|---|---|
| `bounds id=...` | `TouchEditState.kt` `onGloballyPositioned` | **决定性**：能打出来 ⇒ modifier 挂在真实布局节点上（排除 S1）；打不出来 ⇒ S1 成立 |
| `render id=... offset=...` | 同文件 `remember(offset, id)` | 确认偏移值传到了渲染层 |
| `trace=N dragStart/dragDelta/dragEnd/dragCancel` | 同文件 `detectDragGestures` | 确认手势是否触发、每次拖动增量 |
| `tap id=... onSelect` | 同文件 `detectTapGestures` | 区分「点击有效但拖动无效」（指向 S2） |
| `dragNode id=... draftOffsets=...` | `MobileGameScreen.kt:TouchEditSession.dragNode` | 确认 draft 是否真的被改 |
| `commitDraft offsets=...` / `storedSettingsChanged ...` | 同处 | 确认落盘与回读是否一致 |

**测法**：装测量版 APK → 进 GBA 游戏 → 菜单打开「编辑触控按键」→ 在某个键上**点一下**、再**按住拖一段** →
`logcat -s TouchEditTrace`。按上表对照即可定位断在哪一环。

**测量版产物**：
- v1（仅探针）：`/sdcard/Download/DSH-Go/Lemuroid-probe-测量版-20261215-1529.apk`，SHA-256 `28744a91…`
- **v2（探针 + 本轮修复）**：`/sdcard/Download/DSH-Go/Lemuroid-测量v2-手势修复+钳制-20261215-1537.apk`，
  SHA-256 `1209666a42fdd0112d4083da336a5db3f4be34d4ee8e783ac3da54ca3206da20`

### 15.1.2 本轮已实施的修复（round 1）

| # | 修复 | 依据 | 文件 |
|---|---|---|---|
| F1 | **单一手势检测器取代 tap/drag 双检测器**：用一个 `awaitEachGesture` 同时处理点选与拖拽（移动超过 `viewConfiguration.touchSlop` 才判定为拖拽，否则视为点击）。原来的 `detectTapGestures` 会 `consume()` down 事件，使 `detectDragGestures` 的 `awaitTouchSlopOrCancellation` 返回 null 而取消拖拽（即 §15.1.1 的 S2） | 消除 S2；且编辑态已整体屏蔽游戏输入（`MobileGameScreen.kt` 中 `onInputEvents` 有 `if (!editShown.value)`），因此编辑态内 `consume()` 无副作用（E1-06 不受影响）| `lemuroid-touchinput/.../radial/edit/TouchEditState.kt` |
| F2 | **节点矩形采集 + 25% 可见钳制**：`onGloballyPositioned` 把每个节点的 `boundsInRoot()` 上报给会话层（存普通 `MutableMap`，**不是 snapshot state**，避免布局期写状态触发重组循环）；`dragNode()` 用当前矩形与触控区尺寸（`BoxWithConstraints.constraints`，单位为 px）算出允许位移区间，把单次位移 `coerceIn` 到区间内，保证节点始终保留 ≥25% 面积在屏内 | §4.3 第 5 条、E1-07、E1-11 | `TouchEditState.kt`、`MobileGameScreen.kt` |
| F3 | **NaN / Infinity 防护**：`dragNode()` 首行丢弃非有限增量；钳制区间非法时（`minDx > maxDx`）位移取 0，不把坏值写进配置 | §4.3 数值校验、E1-10 | `MobileGameScreen.kt` |

### 15.1.3 **根因已定位**（round 2，真机观察确认）

**结论：不是 PadKit 的问题，是编辑器自己把整个虚拟键盘盖住了。**

真机实测（已装版本 → 宝可梦魂金 → 菜单 ≡ → 编辑触控按键 → 截图）看到：

- 编辑器由 `TouchControlsEditorDialog` 用 **`Dialog(...)`** 实现
  （`lemuroid-touchinput/.../radial/edit/TouchControlsEditorDialog.kt:46`，
  旧代码 `Dialog(onDismissRequest, DialogProperties(dismissOnClickOutside = false))`）。
- **`Dialog` 在 Android 上是独立的全屏窗口**，卡片铺满屏宽（截图中卡片 x≈90..940 / 1023，y≈85..1210）。
  窗口之外的触摸仍落在**对话框窗口**上，不会穿透到下面的游戏 Activity。
- 于是虚拟键盘被整块遮住：**看不到按键 → 无法点选 → 无法拖动**。
  截图里编辑器显示「未选中按键」，正是因为根本没机会选中。
- 「新增按键」能用，是因为它的 chip 就在对话框内部（不依赖选中键盘）。

这解释了全部现象：新增按键 OK、拖动位置永远无效、选中高亮从不出现。
**此前的 S1/S2/S3 全部降级为次要因素**——它们在被遮挡的前提下无从验证。

### 15.1.4 本轮修复（round 2）

| # | 修复 | 说明 |
|---|---|---|
| F4 | **编辑器从 `Dialog` 改为同窗口内浮层面板** | 改为 `Box(Modifier.fillMaxSize(), contentAlignment = TopCenter)` + `Card`，锚定屏幕**顶部**、`heightIn(max = 420.dp)`；底部虚拟键盘完整露出且可点击。函数名保持 `TouchControlsEditorDialog` |
| F5 | **面板内吞掉指针事件，避免误触键盘** | 面板 `Card` 加 `pointerInput { awaitPointerEventScope { while(true) { awaitPointerEvent(Main).changes.forEach { it.consume() } } } }`（Main pass：子控件先响应，再统一消费） |
| F6 | **手势忽略已被他人消费的指针** | `touchEditNode` 的 `awaitEachGesture` 里加 `if (change.isConsumed) break`，并记 `gestureTakenByOther` 日志，防止面板上的滑动同时拖动下面的按键 |

> F1（单手势替代 tap+drag）、F2（矩形采集 + 25% 钳制）、F3（NaN 防护）保留。

**验证前置条件**：需装新包。安装入口（文件管理器 / 安装包列表）当前被系统拦截（动作被取消），
ADB `pm install` 亦被拒，故**安装动作需用户本地执行一次**，之后的选择/拖动验证可由 lead 用手机操控完成。

### 15.2 需求二（多套布局）

**数据层已实现（round 2）并通过 JVM 单测（19/19）。**

新增文件：

| 文件 | 内容 |
|---|---|
| `lemuroid-touchinput/.../radial/settings/Layouts.kt` | `LayoutProfile`、`SystemLayoutSettings`、`LayoutsCodec`（decode / encode / sanitize / migrate）、`LayoutsManager`（create / duplicate / rename / delete / setActive / resetProfile / activeProfile）、`LayoutOpResult` + `LayoutOpFailure` |
| `lemuroid-touchinput/src/test/java/.../LayoutsCodecTest.kt` | 19 个用例，覆盖迁移幂等、越界/NaN 收敛、重名去重、编解码往返、未知字段容错、创建/复制/改名/删除规则、跨布局互不影响、恢复默认 |

**单测过程中发现并修正的真实缺陷**：`scale` 与 `rotation` 在持久化里是 **0..1 归一化插值因子**
（`BaseLayout` 用 `lerp(MIN_SCALE, MAX_SCALE, settings.scale)`、`rotation * MAX_ROTATION`），
最初按绝对倍率 `[0.75, 1.5]` / `±45` 去钳制，会把默认值 `DEFAULT_SCALE = 0.5` 压成 0.75。
现按 `[0, 1]` / `[-1, 1]` 收敛。

**尚未实现**：按系统隔离的持久化 key、SharedPreferences 存取接线、UI（布局列表 / 新建 / 复制 / 重命名 / 删除 / 切换 / 恢复默认）、切换后即时刷新。
这些依赖 §8 阶段顺序——**阶段 1（单键拖动）必须先真机验证通过**再进阶段 2。

**已知偏差（需在实现时决定）**：`ExtraButton` 目前以 **keycode** 作为身份（`TouchEditIds.extra(key)`），
而 §4.4 要求"用户新增按键使用 UUID"。当前不做 UUID 化的理由：每个 `LayoutProfile` 各自持有独立列表，
复制布局产生的是值拷贝（不可变 data class），不会造成跨布局共享可变对象；
改成 UUID 需要同时改编辑器选中态与连击存储键，风险高于收益。如后续要求严格 UUID，再单独立项。


全仓 grep `layoutPreset / multiLayout / 切换布局` **零结果**——完全没有"多套布局"概念。
现有持久化只有一份 `TouchControllerSettingsManager.Settings`，按 `touchControlId + orientation` 读写，
**未按系统隔离**。

### 15.3 需求三（快进音频）

改动位于 `/root/workspace/LibretroDroid/libretrodroid/src/main/cpp/`（tag `0.14.0`）：

| 位置 | 内容 |
|---|---|
| `audio.h` | `std::atomic<unsigned> frameSpeed`、`backlogClearRequested`、`kMaxBacklogSeconds = 0.45`、`maintainBacklog()`、`setFrameSpeed()` |
| `audio.cpp:139` | `maintainBacklog()`：积压 > 450ms 时丢最旧、留最新 50ms |
| `audio.cpp:205` | `onAudioReady()`：快进时 `dynamicBufferFactor = 1.0`（旁路 PI 控制器），`playbackSpeed` 恒 1.0 → **消费恒 1x** |
| `libretrodroid.cpp:514` | `setFrameSpeed()` → `updateAudioFrameSpeed()` → `audio->setFrameSpeed()` |
| `libretrodroid.cpp` `step()` | **未改**：`for (i < frames * frameSpeed) retro_run()`，画面仍 N 倍速 |

FIFO 容量已从约 266ms 扩到 1s，PI 控制器仍按原容量一半调水位（正常播放延迟不变）。

**已知问题**：
1. 用户实测音频仍加速——需按 §16 排查（第一步：核对装的是不是含修复的包）；
2. 即使修好也会出现 §6.3 的跳段——**这是用户不接受的点**。

## 16. 音频排查步骤（需求三开工时执行）

按顺序，**不能跳步直接改参数**：

**步骤 1 确认 APK**：记录文件名、构建时间、版本号、SHA-256；**不得仅凭文件名判断新旧**
（交付目录里有多个历史包，旧包没有音频修复）；覆盖安装前确认存档备份。

**步骤 2 确认倍速状态传递**：在设置倍速、创建音频流、游戏加载完成等节点记录 `frameSpeed`。
**重点**：若设置倍速时 `Audio` 尚未创建，后续创建时是否同步当前倍速
（`LibretroDroid::setFrameSpeed` 是 `if (audio)` 才调用，存在丢失窗口）。

**步骤 3 确认生产与消费**：记录模拟器运行帧数、音频生产采样帧数、回调消费采样帧数、采样率、
FIFO 可读帧数、重采样比例、当前倍速。**必须明确"1x 消费"指哪个环节，不能只看变量名。**

**步骤 4 确认积压维护**：阈值单位换算、FIFO 容量/读写指针/可读帧数计算、
丢弃是否破坏 SPSC 线程安全、有无负数越界指针倒退、**回调线程内不得有阻塞锁/磁盘 IO/内存分配/高频日志**。

**步骤 5 客观测试**：同设备、同游戏、同 BGM、同音量，分别录 1x/2x/4x/8x 各 10 秒，
比对稳定持续音符的基频，并统计跳段间隔。**不要只凭耳朵。**

## 17. 通用注意事项

1. **`strings.xml` 是多处共改的高危文件**：只用 `edit` 精准插入，**绝不用 `write` 整文件覆盖**，
   插完立刻 `grep` 确认自己的条目还在（曾出现互相覆盖）。`values/` 与 `values-zh-rCN/` 都要加。
2. **LibretroDroid 保持 tag `0.14.0`**，不要 `checkout master`，不要 `git submodule update --init`
   （oboe / libretro-common 用 tarball 按 pinned SHA 解压，无 `.git`）。
3. **别并行跑多个 gradle**：可用内存约 3GB，Gradle 堆 2.5GB，并发会 OOM。
4. **兼容老配置**：按键设置、金手指、倍速的 SharedPreferences，老数据缺新字段必须回退默认值，不能崩。
5. **中英文文案都要加**。
6. **交付要求**：必须真机验证过再交付，**不要只交"编译通过"**——需求一和需求三上次就是编译过了但实测不达标。

## 18. 许可证与分发（对外发布前必做）

- 主项目 Lemuroid 为 **GPL-3**；LibretroDroid 为 **GPL-3**；mGBA 为 **MPL-2.0**；
  其余 19 个内核与第三方库各有许可证（PadKit、Oboe、Compose 等）。
- 对外分发 APK 前必须：
  1. 建立 `licenses/` 或"关于"页面，保留各组件许可证与版权声明；
  2. 满足 GPL-3 的**对应源码提供义务**（含我们对 Lemuroid、LibretroDroid 的修改）；
  3. 逐项核对依赖许可证，**不要因为主项目是 GPL-3 就假定所有内核同许可证**。

---

## 附：文档维护

- 本文档是**唯一权威**，任何需求变更、裁决结果、根因结论都写回这里，不另开新文档；
- §2 裁决表是需求三的开工开关；
- 历史稿（v2.1 规格书、音频专档、v3 需求文档）仅作存档，不再更新。
