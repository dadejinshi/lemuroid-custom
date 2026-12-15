# Lemuroid 定制版（个人修改）

基于开源模拟器 **[Lemuroid 1.17.0](https://github.com/Swordfish90/Lemuroid)**（GPL-3.0）的个人定制版，
主要使用场景为 GBA，内置 20 个 arm64 系统内核、可离线运行。

## 目录

- `lemuroid/` —— Lemuroid 源码（含本人的修改）
- `patches/libretrodroid-audio-fastforward.patch` —— 对 LibretroDroid（GPL-3）快进音频路径的改动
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

## 许可证

- Lemuroid：GPL-3.0（见 `lemuroid/COPYING`）
- LibretroDroid：GPL-3.0
- mGBA 内核：MPL-2.0
- 其余内核与第三方库各有其许可证

本仓库为上述项目的修改版本，按 GPL-3.0 的要求同样以 GPL-3.0 发布，并保留原始版权声明。
