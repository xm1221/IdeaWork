# IdeaWork 架构与实施记录

本文档记录 IdeaWork 当前的工程架构边界与 M0–M3 的实现结构。

## 1. 分层与语言边界

- **公开 API（`cn.xm1221.ideawork.api.*`）**：全部采用 Kotlin 编写并以 Java 可调用签名为基准（显式类型、`@JvmStatic`、`@JvmOverloads`、不可变 Spec/Cue 与 Builder）。
- **Java 边界代码**：Fabric/Forge 入口（`IdeaWorkFabric`、`IdeaWorkForge`、`IdeaWorkForgeEvents`）、`@ExpectPlatform` 桥接（`IdeaWorkExpectPlatform`）以及注册表/关卡表平台适配器（`FabricPlatformDimensionBridge`、`ForgePlatformDimensionBridge`）保留纯 Java。`IdeaWorkForge` 构造函数不触碰任何 Kotlin 类，所有公共初始化统一在 `FMLCommonSetupEvent` 阶段进入 `IdeaWork.initialize()`。
- **服务端/客户端隔离**：客户端同步与渲染逻辑严格隔离在 `ClientDimensionSyncHandler`、`ClientVfxManager` 和 `DefaultBuiltinVfxRenderer`，仅通过 `EnvExecutor.runInEnv(Env.CLIENT)` 调用，服务端永不加载 `net.minecraft.client.*` 类。

## 2. M0–M1：网络协议与运行时维度

- **协议通道 `ideawork:protocol`（协议版本 `1`）**：
  - 能力位：`HANDSHAKE`（bit 0）、`DIMENSION_SYNC`（bit 1）、`VFX_SYNC`（bit 2）。
  - 玩家加入时完成 `ServerHello -> ClientAck` 协商；成功且支持 `DIMENSION_SYNC` 时自动下发当前已挂载的 `ideawork:*` 维度键；运行时动态挂载/卸载实时向在线协商会话广播 `DimensionSyncPacket`。
- **运行时维度（`IdeaWorkDimensionRuntime` + `DefaultDimensionService`）**：
  - 每次注册必定构造全新 `LevelStem(type, generator)` 实例，避免 `MappedRegistry` 内部基于对象身份的 `byValue` / `toId` 映射与原版主世界冲突；
  - `ServerLevel` 使用 `Util.backgroundExecutor()` 与非空 `NoOpChunkProgressListener`，并在挂载/卸载期间跟踪管理 `DelegateBorderChangeListener`；
  - 支持 `PERSISTENT` / `EPHEMERAL` 生命周期、`ideawork-dimensions.json`（formatVersion 2，兼容读取 v1）原子落盘、启动自动恢复、关服清理临时维度、强制疏散与 `DimensionDiskCleaner` 路径校验删盘；
  - 通过 `PlayerEvent.CHANGE_DIMENSION` 对进入 `ideawork:*` 维度的玩家执行 ACL 校验。

## 3. M2：分阶段创世（`api.worldgen` & `worldgen`）

- `WorldBlueprint` 由有序 `GenerationStage` 组成，提交前先纯数据预编译并按区块 `(chunkX, chunkZ, y, x, z)` 排序，限制最大半径与总方块上限；
- `AdaptiveTickBudget` 按默认 `3.5ms` / `512` 方块基线运行，当服务器最近 MSPT 超过 `35ms` 时平滑收缩至最低预算（`0.5ms` / `32` 方块），接近 `50ms` 时降到最低值；
- `DefaultWorldGenService` 使用 `Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE` 写入真实方块，在每阶段完成后原子保存 `WorldGenCheckpoint`，断点续作自动跳过已完成阶段。

## 4. M3：统一时间线与创世特效（`api.vfx` & `vfx`）

- `GenesisTimeline` 在同一服务端 tick 时间轴上编排世界生成蓝图、特效提示与阶段回调；
- `DefaultVfxService` 与 `VfxSubscriptionTracker` 仅向同维度、可视距内、通过 ACL 校验且具备 `VFX_SYNC` 能力的玩家下发紧凑 `VfxEventPacket`（包含 `elapsedTicks`），离开范围或卸载时发送 `CANCEL`；
- 客户端 `ClientVfxManager` 通过 `VfxRendererRegistry` 按优先级解析渲染器，高优先级渲染器不可用或异常时自动降级至 `DefaultBuiltinVfxRenderer`（使用原版粒子与本地音效，不修改全局着色器或帧缓冲，兼容 Sodium/Embeddium + Iris/Oculus）。
- 内置 5 个创世特效预设：`ideawork:genesis_rift`、`ideawork:terra_pulse`、`ideawork:realm_shimmer`、`ideawork:genesis_bloom`、`ideawork:dimensional_collapse`。

## 5. 可关闭内置测试套件

- 由 `IdeaWorkConfig.enableBuiltinTests` 控制（`config/ideawork.json`，可用 `-Dideawork.builtinTests=true|false` 覆盖）；
- 包含 9 个自清理测试用例（5 个纯 JVM 用例 + 4 个服务端全链路用例），关闭时不注册 `/ideawork test ...` 命令树且拒绝执行测试。
