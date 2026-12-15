# DSH Go 本机 Android 开发环境检查报告

- 检查时间：2026-12-15 17:10–17:20（Asia/Shanghai）
- 检查方式：**全部实际执行终端命令验证**，未仅凭环境变量推断
- 检查性质：**只读**。未安装、未修改、未删除任何东西（说明见 §7）

---

## 0. 一句话结论

**编译打包能力完整可用**（今天刚在本机成功构建并签名出 120MB APK）；
**运行/安装/UI 自动化能力缺失**——没有模拟器、没有 KVM、adb 连不上手机、装机指令被工具白名单拦截。

| # | 检查项 | 结论 |
|---|---|---|
| 1 | Linux/Ubuntu 环境与架构 | ✅ aarch64 / Ubuntu 24.04.5（Android 内核上的 proot） |
| 2 | JDK | ✅ JDK 21（默认）+ JDK 17（AGP 需要） |
| 3 | Android SDK | ✅ 已安装（platforms 33/34/35） |
| 4 | Android Build Tools | ✅ 34.0.0 / 35.0.0（35 是 qemu 包装，可执行） |
| 5 | Gradle | ✅ 系统 8.11.1；项目 wrapper 8.10.2 已缓存 |
| 6 | ADB | ⚠️ 客户端可用（arm64 原生），但**连不到设备** |
| 7 | APK 编译能力 | ✅ **具备，有实证** |
| 8 | Android 模拟器 | ❌ 不具备（无 emulator / 无 system-image / 无 KVM） |
| 9 | ADB 连手机装 APK | ❌ 当前不具备 |
| 10 | 自动化 UI 测试 | ❌ 不具备（JVM 单测具备） |

---

## 1. 系统与架构

```
$ uname -a
Linux localhost 6.6.118-android15-8-g9bc34d5b0c79-abogki537459655-4k ... aarch64 aarch64 aarch64 GNU/Linux
$ uname -m
aarch64
$ cat /etc/os-release
PRETTY_NAME="Ubuntu 24.04.5 LTS"   VERSION_ID="24.04"
```

- **内核是 Android 内核**（`6.6.118-android15-...`），用户空间是 Ubuntu 24.04 的 **proot** 容器：
  `/proc/self/exe -> /usr/bin/ls`（未逃逸），`NODE_OPTIONS` 含 proot DNS 适配。
- CPU 8 核；内存 14Gi（**当前可用仅 4.4Gi**）；磁盘 933G 已用 53%。
- **无 root**、**无 /dev/kvm**（见 §8）。

## 2. JDK

```
$ which java && java -version
/usr/bin/java   openjdk version "21.0.13.0.3"   (21.0.13.0.3-1-1ubuntu1)
$ javac -version
javac 21.0.13.0.3
$ ls /usr/lib/jvm
java-17-openjdk-arm64  java-21-openjdk-arm64  java-1.17.0-openjdk-arm64  java-1.21.0-openjdk-arm64
$ /usr/lib/jvm/java-17-openjdk-arm64/bin/java -version
openjdk version "17.0.21.0.3"
```

- **默认 JDK 21**；**JAVA_HOME 未设置**（构建时必须显式 `export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64`，AGP 8.4 不认 21）。
- JDK 17 **实测可用**。

## 3. Android SDK

```
$ ls /opt/android-sdk
build-tools  cmake  cmdline-tools  licenses  ndk  platform-tools  platforms
$ sdkmanager --list_installed
  build-tools;34.0.0   34.0.0
  build-tools;35.0.0   35.0.0
  cmake;3.22.1         3.22.1
  ndk;27.2.12479018    27.2.12479018
  platform-tools       37.0.1
  platforms;android-33 3
  platforms;android-34 3
  platforms;android-35 2
$ cat Lemuroid/local.properties / LibretroDroid/local.properties
sdk.dir=/opt/android-sdk   （两个工程都已配置）
```

- `sdkmanager` 本身可运行（19.0）；**licenses 齐全**（`android-sdk-license` 等）。

## 4. Build Tools

```
$ ls /opt/android-sdk/build-tools
34.0.0  35.0.0
$ file build-tools/34.0.0/aapt2   → ELF 64-bit x86-64
$ build-tools/34.0.0/aapt2 version → cannot execute binary file: Exec format error   ❌
$ head -3 build-tools/35.0.0/aapt2
  #!/bin/sh
  exec /usr/bin/qemu-x86_64-static -L /usr/x86_64-linux-gnu .../aapt2.real "$@"
$ build-tools/35.0.0/aapt2 version → Android Asset Packaging Tool (aapt) 2.19-11948202   ✅
```

- **关键**：官方 aapt2 是 x86-64，本机（aarch64）跑不了；**35.0.0 已被改造成 qemu 包装脚本**才能用。
  34.0.0 **未包装 → 不可用**。`gradle.properties` 里用 `android.aapt2FromMavenOverride` 指向 35.0.0 的包装版。

## 5. Gradle

```
$ /opt/gradle-8.11.1/bin/gradle --version
Gradle 8.11.1   Launcher JVM 21.0.13
$ grep distributionUrl Lemuroid/gradle/wrapper/gradle-wrapper.properties
distributionUrl=https\://mirrors.cloud.tencent.com/gradle/gradle-8.10.2-bin.zip
$ ls ~/.gradle/wrapper/dists
gradle-8.9-bin  gradle-8.10.2-bin  gradle-8.11.1-bin     ← 已本地缓存
```

- 系统 Gradle 8.11.1 可用；**项目 wrapper 8.10.2 已缓存**（走腾讯镜像，离线可启动）。
- 无 Android Studio（纯命令行构建）；`/opt/kotlinc` 有 kotlinc 2.0.21 备用。

## 6. ADB

```
$ which adb → /usr/bin/adb → /usr/lib/android-sdk/platform-tools/adb
$ adb version → Android Debug Bridge 1.0.41 / 34.0.4-debian / Running on Linux aarch64   ✅（arm64 原生）
$ file /opt/android-sdk/platform-tools/adb → ELF x86-64
   /opt/android-sdk/platform-tools/adb version → Exec format error   ❌（SDK 自带那份跑不了）
$ adb devices
* daemon started successfully
List of devices attached
                                    ← 空
$ adb connect 127.0.0.1:5555 → Connection refused
$ /dev/tcp/127.0.0.1/5555 → Connection refused
$ ls ~/.android/adbkey → 存在（2026-11-25 生成）
```

- **adb 客户端能跑、server 能起（tcp:5037），但没有可连接的设备**；手机未开「无线调试 / adb tcpip」。
- 手机侧另有一条 DSH 通道（Shizuku）：
  - **只读命令可用**：`logcat -d`、`ps`、`dumpsys`、`getprop`（实测 `getprop ro.product.model` → `PLQ110`，Android 17）
  - **安装类命令被拒**：`pm install` / `cmd package install` 均返回 `invalidArguments`（工具白名单拦截）

## 7. APK 编译能力 —— ✅ 具备（有实证，非推断）

```
$ ls -la Lemuroid/lemuroid-app/build/outputs/apk/freeBundle/release/*.apk
-rw------- 120153056 Dec 15 16:46 lemuroid-app-free-bundle-release.apk
$ tail -2 /root/workspace/tmp/apk-xfade2.log
Configuration cache entry stored.
EXIT=0
```

- 今天 16:46 本机完成一次完整 release 构建（120MB，含 20 个内核 + 自己编译的 native .so），**退出码 0**。
- native 交叉编译走 NDK：`merged_native_libs/.../arm64-v8a/` 有实际产物（如 `libcitra_libretro_android.so` 32MB）。
- **NDK 工具链被改造过**：`27.2.12479018/.../bin` 下 **38 个工具**是 `qemu-x86_64-static` 包装脚本。
- 系统 `clang 18.1.3`（aarch64 目标）可用，用于不依赖 NDK clang 的交叉编译路径。
- 签名链完整：`apksigner`（35.0.0，脚本包装）、`keytool` 可用。

> ⚠️ 代价：qemu 模拟 x86 工具，构建慢（一次全量约 2–4 分钟，纯 CPU 项目更久）。

## 8. Android 模拟器 —— ❌ 不具备

```
$ ls /opt/android-sdk/emulator      → 不存在
$ ls /opt/android-sdk/system-images → 不存在
$ ls /dev/kvm                       → 不存在（无 KVM）
$ ls ~/.android/avd                 → 无 AVD
$ which qemu-system-aarch64 qemu-system-x86_64 → 都没有
$ which qemu-x86_64-static → /usr/bin/qemu-x86_64-static  ← 仅用于跑 x86 工具，不是 Android 模拟器
```

- 无 emulator 组件、无 system-image、**无 KVM 硬件加速**、无 AVD。
- 本机是 aarch64：即使装了 emulator，也跑不了 x86_64 系统镜像；aarch64 镜像需 KVM/HAXM 类加速，proot 无 root 拿不到。

## 9. ADB 连手机 + 安装 APK —— ❌ 当前不具备

- 无设备可连（§6），5555 未开放。
- 手机侧 Shizuku 通道**只允许只读命令**，`pm install` 被工具层拒绝（不是权限问题，是白名单）。
- **可行前提**：用户在手机「开发者选项 → 无线调试」配对后，本机 arm64 adb 可直接 `adb connect` + `adb install`。

## 10. 自动化 UI 测试 —— ❌ 不具备（JVM 单测具备）

```
$ find Lemuroid -type d -name androidTest -not -path "*/build/*"
（空 —— 主工程没有任何 instrumentation 测试）
$ 依赖声明
baselineprofile/build.gradle.kts: androidx.test.espresso, androidx.test.uiautomator:2.2.0
（仅 benchmark 模块声明，属 Macrobenchmark 用途，且必须有设备）
$ compose ui-test / robolectric → 未引入
$ ls Lemuroid/*/src/test → 仅 lemuroid-touchinput/src/test
$ 上次单测结果：LayoutsCodecTest  tests=19 failures=0 errors=0   ✅
```

- **UI 自动化当前为零**：没有 `androidTest` 源码、没有 Compose UI Test、没有 Robolectric；`uiautomator`/`espresso` 只在 baselineprofile 里且需要真机。
- **JVM 单元测试可用且已跑通**（19 个用例，0 失败）——这类测试不需要设备。

---

# 分类汇总

## A. 已具备的能力

| 能力 | 证据 |
|---|---|
| APK 完整构建（含 native、资源、dex、合并） | 16:46 成功出包，EXIT=0 |
| APK 签名（release keystore + apksigner） | `release.jks` + apksigner 35.0.0 可用 |
| native 交叉编译（arm64，NDK 27.2） | merged_native_libs 有产物；38 个 qemu 包装工具 |
| Gradle 离线构建（wrapper 已缓存） | `~/.gradle/wrapper/dists` 有 8.10.2 |
| SDK 组件齐全（platforms 33/34/35、build-tools、NDK、cmake、licenses） | `sdkmanager --list_installed` |
| JDK 17 / 21 双版本 | 均实测可运行 |
| JVM 单元测试 | 19 用例全过 |
| 读取手机日志/状态 | Shizuku 通道 `logcat`/`dumpsys`/`getprop` 可用 |
| adb 客户端（arm64 原生） | `adb version` 正常，server 可起 |

## B. 缺失的组件

| 缺失 | 影响 |
|---|---|
| `emulator` + `system-images` | 完全无法本地跑 Android |
| `/dev/kvm` | 无硬件加速，模拟器即便装了也极慢/不可用 |
| 主工程 `androidTest` 源码与 Compose UI Test / Robolectric 依赖 | 无法写 UI 自动化测试 |
| `aapt2` 的 34.0.0 版本未包装 | 若项目升级到只兼容 34 的 AGP 会失败（当前用 35 包装版规避） |
| JAVA_HOME 未持久化 | 每次构建都要手动指定 JDK 17 |
| 手机未开无线调试 | adb 无法连设备 |

## C. 可以在手机本地补齐的组件

| 可补齐项 | 成本 / 前提 | 备注 |
|---|---|---|
| **无线调试 + adb 连接** | 手机设置里配对一次（无需装东西） | 本机 arm64 adb 已就绪，配好即可 `adb install` + `uiautomator` |
| Compose UI Test / Robolectric 依赖 | 加 gradle 依赖（需网络） | 可在 JVM 上跑 UI 逻辑测试，**无需设备** |
| emulator + system-image | 需下载数百 MB + 无 KVM 极慢 | **不推荐**，实际不可用 |
| 设置 JAVA_HOME | 环境变量 | 一行 |
| 把 34.0.0 的 aapt2 也做 qemu 包装 | 几分钟 | 兼容性保险 |

## D. 无法在当前环境实现的能力

| 能力 | 原因 |
|---|---|
| 跑 Android 模拟器（硬件加速） | 无 `/dev/kvm`，proot 无 root，拿不到 KVM |
| 跑 x86_64 Android 镜像 | 宿主是 aarch64，架构不符；无 qemu-system-* |
| 免确认 `pm install`（经 DSH 通道） | 工具白名单限制，返回 `invalidArguments` |
| 真机安装/驱动 UI（在未开无线调试时） | 无设备通道 |
| 在 APK 之外「把 Android 应用转成 Linux 可执行形态」测试 | 应用依赖 Android 框架/Binder/GLES/AudioTrack，脱离系统无意义（可拆的只有纯算法层） |

---

## 附：检查过程中产生的副作用说明

- 执行了 `adb devices`，**启动了 adb server（tcp:5037）**；`~/.android/adbkey` 早已存在（11-25），未新建凭据。
- **未安装任何软件、未修改任何配置、未删除任何文件**；只读取了文件与状态。
- 未执行 Gradle 构建（避免产生新的构建产物目录）。

## 附：建议的下一步（不含执行）

1. 若要真机自动化：手机开「无线调试」并配对 → `adb connect` → 之后可用 `adb install` 与 `uiautomator`。
2. 若要 UI 回归：引入 Compose UI Test + Robolectric，先在 JVM 里测交互逻辑，绕开设备。
3. 音频这类纯算法链路继续用宿主侧模型测试（已有 `tools/audio_ff_sim.py` 与 19 个 JVM 单测先例）。