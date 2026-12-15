# IdeaWork

IdeaWork 是面向 Minecraft **1.20.1** 的 Architectury 双端（Fabric / Forge）库模组，目标是给 Java 和 Kotlin 模组开发者提供：

- 运行时动态维度挂载与生命周期管理，支撑“个人世界”这类场景；
- 实时分阶段的世界生成与可选的隔离预览；
- 服务端编排、客户端分级渲染的创世特效 API。

> **当前交付阶段：M0。** 仓库里已经有一条可构建、可启动、可双向握手的双端工程骨架；维度、世界生成和特效的业务 API 还没有实现，也没有用空壳类假装实现。后续范围与设计边界见 [架构与路线图](docs/architecture.md)。

## 当前已实现的能力

- `common`、`fabric`、`forge` 三模块工程、Gradle Wrapper、版本目录和 JDK 17 编译目标。
- Fabric 和 Forge 各自正确的元数据、入口、平台期望桥接与发布打包。
- Kotlin 初始化门面 `IdeaWork`：在两个加载器上各初始化一次，并记录加载器与真实模组版本。
- 一个真实的协议通道 `ideawork:protocol`：
  - 服务端在玩家加入时发送 `ServerHello`；
  - 客户端做协议版本与能力协商，回传 `ClientAck`；
  - 服务端记录协商结果并写日志；
  - 协议不兼容时禁用能力并告警，不以异常踢人代替协议处理。
- 5 个不依赖 Minecraft 启动的协议协商单元测试。

完整的业务能力需要**服务端和客户端都安装 IdeaWork**；服务端可以独立启动，但当前不承诺原版客户端能进入后续运行时创建的维度。M0 的握手只会在双方都有 IdeaWork 时完成。

## 技术基线

所有工具链依赖都锁定了具体版本，不使用 `SNAPSHOT`：

| 组件 | 版本 |
|---|---|
| Minecraft / JDK | 1.20.1 / 17 |
| Gradle Wrapper | 8.4（带官方 SHA-256 校验） |
| Architectury Plugin / Loom | 3.4.164 / 1.3.358 |
| Architectury API | 9.2.14 |
| Fabric Loader | 0.15.11 |
| Fabric API | 0.92.2+1.20.1 |
| Fabric Language Kotlin | 1.10.20+kotlin.1.9.24 |
| Forge | 1.20.1-47.4.28 |
| Kotlin for Forge | 4.11.0 |
| Kotlin | 1.9.24 |
| Shadow | 7.1.2 |

两个容易踩的兼容性点已经处理并固定在构建里：

1. **Kotlin 版本必须同代。** Fabric Language Kotlin 从 `1.11.0` 起使用 Kotlin 2.0.0；本项目需要 Kotlin 1.9.24，因此对应使用 `1.10.20+kotlin.1.9.24`、Kotlin for Forge 4.11.0 和 Kotlin 1.9.24，不改其中单独一个。
2. **Fabric API 与 Fabric Loader 不能随意混用。** Fabric API `0.92.13+1.20.1` 要求 Loader ≥ 0.16.10；该 Loader 需要比 Loom 1.3 默认提供的新版本 Mixin。M0 保持 Loom / Gradle 基线，锁定 Fabric API `0.92.2+1.20.1` 与 Loader 0.15.11。`fabric/build.gradle.kts` 还把开发运行时的 `net.fabricmc:sponge-mixin` 对齐到 Loader 自带的 `0.13.3+mixin.0.8.5`，否则开发客户端会在启动时因缺少 `JAVA_22` 枚举而崩溃。这个约束只影响开发运行；正式运行时的 Mixin 由加载器提供。以后要升级 Loom / Loader，必须一起升级并重新验证，不能只改一个版本号。

依赖由启动器和语言提供模组在运行时提供，发布包不包含 Kotlin 标准库、Fabric Language Kotlin、Kotlin for Forge 或 Architectury API。

## 构建与开发运行

需要 **JDK 17**。本机 PATH 默认可能是 Java 25，因此下面的示例显式设置 `JAVA_HOME`；请把路径换成你自己的 JDK 17 安装位置。项目的 IDE 设置里也应把 **Gradle JVM** 设为 JDK 17，不要把机器路径写进构建文件。

Windows PowerShell：

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'

.\gradlew.bat clean build
.\gradlew.bat :common:test

# 启动带内置服务端的开发客户端；进入一个单人世界后触发握手
.\gradlew.bat :fabric:runClient
.\gradlew.bat :forge:runClient
```

Linux / macOS 把 `gradlew.bat` 换成 `./gradlew` 即可。首次运行会下载 Gradle、Minecraft、映射和开发依赖，可能需要几分钟。开发客户端使用离线开发身份；日志里的 Mojang 认证 401 是离线开发环境的正常现象。

构建产物：

- Fabric：`fabric/build/libs/ideawork-fabric-0.1.0-SNAPSHOT.jar`
- Forge：`forge/build/libs/ideawork-forge-0.1.0-SNAPSHOT.jar`

带 `dev`、`dev-shadow`、`sources` 后缀的产物用于开发或调试，不作为发行包。

## 目录与语言边界

```text
common/src/main/kotlin/cn/xm1221/ideawork/
├── IdeaWork.kt                       # 加载器无关的初始化门面
└── protocol/                         # M0 协议协商、消息和通道（内部实现）
common/src/main/java/cn/xm1221/ideawork/platform/
└── IdeaWorkExpectPlatform.java       # @ExpectPlatform，纯 Java
common/src/test/kotlin/               # JUnit 5 测试
fabric/src/main/java/.../platform/fabric/
└── IdeaWorkExpectPlatformImpl.java
forge/src/main/java/.../platform/forge/
└── IdeaWorkExpectPlatformImpl.java
docs/architecture.md                  # 架构边界、后续路线和未验证项
```

public API 默认用 Kotlin 写，但签名以 Java 可调用为基准：显式类型、`@JvmStatic` / `@JvmOverloads`、Builder 或 Spec 对象，Kotlin 专属 DSL 以后只放在 `api.dsl`。加载器入口、平台期望桥接、Mixin 和访问拓宽保留在 Java；后续不会出现第二套 Java 业务实现。M0 没有创建任何空的 `api.dimension`、`api.worldgen` 或 `api.vfx` 类，也没有无作用的 Mixin，这些会跟 M1–M3 的真实实现一起出现。

## 握手日志

进入世界后，服务端与客户端各应出现一条类似日志（玩家名和实际版本会不同）：

```text
[Render thread/INFO] [ideawork/network]: Received IdeaWork greeting from server (mod 0.1.0-SNAPSHOT, protocol 1, capabilities handshake); negotiation succeeded with capabilities handshake
[Server thread/INFO] [ideawork/network]: IdeaWork protocol handshake with <player> succeeded (client mod 0.1.0-SNAPSHOT, protocol 1, capabilities handshake)
```

协议常量的当前值为：通道 `ideawork:protocol`、协议版本 `1`、能力位 `HANDSHAKE`。破坏性协议变化必须增加协议版本；能力位只追加，不复用含义。协商失败时，服务端会记录不兼容的客户端/服务端协议并将会话能力置空，不会抛出异常或强制断开连接。

## M0 验证记录（2026-12-15，本机 Windows / JDK 17）

- `.\gradlew.bat clean build` 成功。
- `:common:test` 的 5 个 JUnit 5 测试全部通过。
- Fabric 开发客户端进入单人世界：服务端和客户端均完成 `ServerHello → ClientAck` 握手，日志出现 `protocol handshake ... succeeded`。
- Forge 开发客户端进入单人世界：同样完成双向握手；Kotlin for Forge 正常接管 Kotlin 初始化。
- 已检查两个正式产物的条目和元数据：没有相反加载器的元数据，也没有 Kotlin 标准库 / 语言提供器 / Architectury API 的重复类。

**未验证项：** 专用服务端联机握手。`runServer` 需要接受 Minecraft EULA，本次没有代替项目作者接受 EULA，也没有自动写入 `eula=true`。当前验证使用的是两个加载器开发客户端内的内置服务端，网络收发代码路径相同，但这不等同于专用服务端联机验证。

## 后续文档与许可

维度生命周期、运行时注册边界、世界生成和特效的分层约定见 [docs/architecture.md](docs/architecture.md)。这些是后续 M1–M3 的设计边界，不是已经可调用的 API。

项目采用 [MIT License](LICENSE)。工程骨架参考了 Architectury 官方 1.20.1 模板（CC0）；后续架构参考了 Fantasy（LGPL-3.0）和 Infiniverse（MIT）的公开设计，M0 **没有复制它们的代码**。后续若复用 Infiniverse 的代码，会保留 MIT 版权与许可声明；LGPL-3.0 的 Fantasy 代码不能在不处理许可证兼容性的情况下直接并入本项目。
