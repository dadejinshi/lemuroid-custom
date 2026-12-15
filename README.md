# Lemuroid 定制版（个人修改）

基于开源模拟器 **[Lemuroid 1.17.0](https://github.com/Swordfish90/Lemuroid)**（GPL-3.0）的个人定制版，
主要使用场景为 GBA，内置 20 个 arm64 系统内核、可离线运行。

## 目录

- `lemuroid/` —— Lemuroid 源码（含本人的修改）
- `libretrodroid/` —— **LibretroDroid 完整源码**（GPL-3，检出 tag `0.14.0` 后加入音频改动），
  含 `oboe` / `libretro-common` 依赖，可直接构建
- `patches/libretrodroid-audio-fastforward.patch` —— 音频改动的独立补丁（便于快速审阅，内容已包含在 `libretrodroid/` 中）
- `docs/` —— 项目技术文档、需求规格、环境检查报告
- `tools/audio_ff_sim.py` —— 快进音频链路的宿主侧可复现模拟/量化脚本

## 本版新增/修改的内容

1. **金手指**：游戏菜单内可增删/启用 GameShark V3/V2、Action Replay、CodeBreaker、VBA 代码，按游戏持久化
2. **屏幕方向设置**：跟随系统 / 竖屏 / 横屏
3. **快进倍速**：2x / 4x / 8x 可选（原版固定 2x）
4. **虚拟按键编辑**：编辑器改为同窗口顶部面板（原实现是全屏 Dialog，把虚拟键盘整体遮住，导致按键无法点选/拖动）；
   单手势统一处理点选与拖拽；节点矩形采集 + 25% 可见钳制
5. **连击键（turbo）**：单键可开启自动连发
6. **新增按键**：可添加 A/B/X/Y/L1/R1/L2/R2/Start/Select
7. **快进音频**：消费侧恒定 1x（保持音调）+ 积压有界丢弃 + 接缝交叉淡化（消除爆音）
8. **多套按键布局**：数据层与规则已实现并有 JVM 单测（UI 待接入）

## 构建

```bash
cd lemuroid
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64   # AGP 8.4 需要 JDK 17
./gradlew assembleFreeBundleRelease
```

需要 Android SDK（platforms 33/34/35）、build-tools 35、NDK 27.2。内核二进制不在此仓库内，
构建前需从 [LemuroidCores](https://github.com/Swordfish90/LemuroidCores) 获取。

### LibretroDroid（含音频改动）

本仓库的 `libretrodroid/` 是构建 Lemuroid 所需的源码版本。改过其中的 C++ 之后必须重新发布到
mavenLocal，否则 Lemuroid 打包仍会用旧的 AAR：

```bash
cd libretrodroid
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64
./gradlew :libretrodroid:assembleRelease :libretrodroid:publishToMavenLocal
```

Lemuroid 侧依赖坐标为 `com.swordfish:libretrodroid:unspecified`（`lemuroid/buildSrc/src/main/java/deps.kt`）。

### 快进音频的行为说明

快进时消费侧恒定 1x（保持音调），积压超过 450ms 时丢弃最旧、保留最新 50ms，并在丢弃接缝处做
4ms 交叉淡化以消除爆音。实测（`tools/audio_ff_sim.py`）：2x/4x/8x 的爆音从
1.67 / 5.33 / 13.33 次每秒降到 **0**。
注意：高倍速下仍有约 16 次/秒的音符跳切（碎片感），这是「单音频路径 + 丢弃」的固有限制；
要做到完全不跳，需要在 mGBA 内核里把 BGM 拆成独立的 1x 渲染通道（参考 `docs/` 中的取证记录）。

## 许可证

- Lemuroid：GPL-3.0（见 `lemuroid/COPYING`）
- LibretroDroid：GPL-3.0
- mGBA 内核：MPL-2.0
- 其余内核与第三方库各有其许可证

本仓库为上述项目的修改版本，按 GPL-3.0 的要求同样以 GPL-3.0 发布，并保留原始版权声明。
