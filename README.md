# IdeaWork

面向 Minecraft **1.20.1** 的 Architectury 双端（**Fabric / Forge**）库模组，为 Java 和 Kotlin 模组开发者提供开箱即用的三层基础设施：

- **M1 运行时动态维度与生命周期管理**：按需创建、挂载、卸载、疏散、彻底销毁 `ideawork:*` 维度，支持 `PERSISTENT` / `EPHEMERAL` 生命周期、`OVERWORLD_LIKE` / `FLAT` / `VOID` / `NETHER_LIKE` / `END_LIKE` 预设、重连/重启自动恢复、ACL 权限控制与双端维度同步；
- **M2 分阶段实时创世管线**：不可变 `WorldBlueprint` + `GenerationStage` 纯数据预编译、区块空间排序批量写入、MSPT 自适应每 tick 预算收缩与阶段检查点断点续作；
- **M3 时间线与创世特效编排**：`GenesisTimeline` 统一协调创世阶段与视听事件，提供 `VfxRenderer` 分级扩展点及 **5 个开箱即用的内置创世特效预设**（纯粒子与本地音效默认通路，不依赖光影，兼容 Sodium/Embeddium + Iris/Oculus）。

> 完整业务能力需要**服务端与客户端均安装 IdeaWork**；服务端可单独加载运行。

---

## Maven 接入指南（`xm1221/maven`）

仓库地址：`https://xm1221.github.io/maven`（源码仓库：[github.com/xm1221/maven](https://github.com/xm1221/maven)）

### Gradle Kotlin DSL（`build.gradle.kts`）

```kotlin
repositories {
    maven("https://xm1221.github.io/maven")
}

// 1. common 模块
dependencies {
    modApi("cn.xm1221.ideawork:ideawork-common:0.1.0+1.20.1")
}

// 2. fabric 模块
dependencies {
    modImplementation("cn.xm1221.ideawork:ideawork-fabric:0.1.0+1.20.1")
}

// 3. forge 模块
dependencies {
    modImplementation("cn.xm1221.ideawork:ideawork-forge:0.1.0+1.20.1")
}
```

### Gradle Groovy DSL（`build.gradle`）

```groovy
repositories {
    maven { url = uri("https://xm1221.github.io/maven") }
}

dependencies {
    // 按对应子模块选择：
    modApi "cn.xm1221.ideawork:ideawork-common:0.1.0+1.20.1"
    // modImplementation "cn.xm1221.ideawork:ideawork-fabric:0.1.0+1.20.1"
    // modImplementation "cn.xm1221.ideawork:ideawork-forge:0.1.0+1.20.1"
}
```

> 运行时依赖：Minecraft `1.20.1`、Architectury API `9.2.14+`、Fabric Language Kotlin `1.10.20+kotlin.1.9.24`（Fabric）或 Kotlin for Forge `4.11.0`（Forge）。

---

## 快速上手示例

所有公开 API 均使用 Java 可调用签名（`@JvmStatic` / `@JvmOverloads` / Builder），Java 与 Kotlin 调用方式一致。

### 1. 创建、挂载并传送玩家进入私有个人维度（M1）

```kotlin
val dimId = ResourceLocation("ideawork", "personal/${player.uuid}")
val service = IdeaWork.dimensionService()

val spec = DimensionSpec.builder(dimId)
    .owner(player.uuid)
    .access(AccessMode.PRIVATE)
    .lifetime(DimensionLifetime.PERSISTENT)
    .preset(DimensionPreset.VOID)
    .mountImmediately(true)
    .build()

val created = service.create(spec)
if (created.isSuccess) {
    service.teleportPlayer(dimId, player)
}
```

### 2. 用 `GenesisTimeline` 编排创世浮空岛 + 同步特效（M2 + M3）

```kotlin
val origin = BlockPos(0, 64, 0)
val blueprint = WorldBlueprints.genesisIsland(maxRadius = 12)

val timeline = GenesisTimeline.builder(dimId, origin, seed = 20261215L)
    .addVfxAt(0, BuiltinVfxPresets.GENESIS_RIFT, radius = 8.0f, durationTicks = 50)
    .addBlueprintAt(20, blueprint, radius = 8)
    .addCallbackAt(80) { server ->
        // 阶段后置回调（已在服务端主线程执行）
    }
    .build()

val runId = IdeaWork.timelineService().launch(timeline)
```

### 3. 注册自定义客户端 `VfxRenderer`（带自动降级）

```kotlin
// 仅在客户端初始化阶段注册
VfxRendererRegistry.register(object : VfxRenderer {
    override val id = ResourceLocation("mymod", "shader_rift")
    override val priority = 100 // 高于内置默认渲染器 (priority = 0)

    override fun supports(presetId: ResourceLocation) =
        presetId == BuiltinVfxPresets.GENESIS_RIFT

    override fun isAvailable() = true // 可在此探测光影/渲染管线可用性

    override fun renderTick(context: VfxClientContext) {
        // 若此处不可用或抛出异常，ClientVfxManager 会自动回落到默认内置渲染器
    }
})
```

---

## 5 个内置创世特效预设

所有预设均位于 [BuiltinVfxPresets](common/src/main/kotlin/cn/xm1221/ideawork/api/vfx/BuiltinVfxPresets.kt)，服务端仅下发紧凑参数（锚点、半径、时长、曲线、强度、种子），客户端按粒子设置自动分级（`MINIMAL` / `STANDARD` / `ENHANCED`）：

| 预设 ID | 中文名 | 视觉与音效特征 | 适用场景 |
|---|---|---|---|
| `ideawork:genesis_rift` | 创世裂隙 | 向心汇聚螺旋（`REVERSE_PORTAL` / `PORTAL`）+ 中央升腾光柱（`END_ROD` / `SOUL_FIRE_FLAME`）+ 传送门触发与信标共鸣音 | 世界开启、创世前奏 |
| `ideawork:terra_pulse` | 大地脉冲 | 沿半径向外扩散的环形冲击波（`CLOUD` / `END_ROD` / `ELECTRIC_SPARK`）+ 充能与紫水晶共鸣音 | M2 地形基底铺设 |
| `ideawork:realm_shimmer` | 界域微光 | 盘面升腾的星尘与附魔微光（`ENCHANT` / `GLOW` / `END_ROD`）+ 紫水晶清脆谐音 | 地表材质、结构落成 |
| `ideawork:genesis_bloom` | 创世绽放 | 径向爆发光环 + 星辉余韵（`TOTEM_OF_UNDYING` / `END_ROD` / `GLOW`）+ 信标激活终音 | 创世完成、高潮节点 |
| `ideawork:dimensional_collapse` | 维度坍缩 | 向心收缩粒子旋涡（`REVERSE_PORTAL` / `DRAGON_BREATH` / `WITCH`）+ 信标关闭与末影消散音 | 维度卸载、销毁退场 |

---

## 配置与可关闭的内置测试套件

配置文件位于 `<configDir>/ideawork.json`（首次启动自动生成）：

```json
{
  "enableBuiltinTests": false,
  "autoRestorePersistentDimensions": true,
  "cleanupEphemeralDimensionsOnShutdown": true,
  "enforceAclOnDimensionChange": true
}
```

- `enableBuiltinTests`：开发环境默认 `true`，生产环境默认 `false`；
- 可使用 JVM 参数 `-Dideawork.builtinTests=true` 或 `-Dideawork.builtinTests=false` 覆盖配置文件；
- 关闭时 `/ideawork test ...` 命令树不会注册，`BuiltinTestSuite` 也不会执行任何测试。

### 命令速查

**生产命令（始终注册）：**
- `/ideawork info`：查看版本、加载器、协议版本、维度/任务/特效统计及内置测试状态
- `/ideawork list`：列出所有记录在清单中的 IdeaWork 维度与挂载状态
- `/ideawork status <dimension>`：查看单个维度状态
- `/ideawork access <dimension> public|private`：切换公开/私有权限
- `/ideawork allow <dimension> <player>` / `/ideawork deny <dimension> <player>`：管理信任白名单

**内置测试与预览命令（仅 `enableBuiltinTests = true` 时注册）：**
- `/ideawork test cases`：列出全部 9 个内置自测用例
- `/ideawork test run [caseId]`：运行全部或单个自清理自测用例
- `/ideawork test create <dimension> [public|private] [persistent|ephemeral] [overworld_like|flat|void]`
- `/ideawork test mount <dimension>` / `unmount <dimension> [evacuate]` / `destroy <dimension> [evacuate]`
- `/ideawork test enter <dimension>` / `leave`
- `/ideawork test vfx <genesis_rift|terra_pulse|realm_shimmer|genesis_bloom|dimensional_collapse|showcase>`
- `/ideawork test genesis [radius]`（仅可在 `ideawork:*` 维度内预览浮空岛生成）

---

## 客户端与双端实测步骤

```powershell
# 启动开发客户端（进入允许作弊的单人世界，或连入本地 :runServer）
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
.\gradlew.bat :fabric:runClient --no-daemon
# 或
.\gradlew.bat :forge:runClient --no-daemon
```

进服后在聊天栏依次执行：
1. `/ideawork info` 与 `/ideawork test run`（9 项自测应全部 PASS）；
2. `/ideawork test vfx showcase`（肉眼预览全部 5 个内置创世特效连播）；
3. `/ideawork test create ideawork:demo public persistent void` → `/ideawork test mount ideawork:demo` → `/ideawork test enter ideawork:demo` → `/ideawork test genesis 8`；
4. 测试离开/卸载/销毁：`/ideawork test leave` → `/ideawork test unmount ideawork:demo` → `/ideawork test destroy ideawork:demo`。

---

## 技术基线与本地构建

| 组件 | 版本 |
|---|---|
| Minecraft / JDK | 1.20.1 / 17 |
| Gradle Wrapper | 8.4 |
| Architectury Plugin / Loom / API | 3.4.164 / 1.3.358 / 9.2.14 |
| Fabric Loader / Fabric API | 0.15.11 / 0.92.2+1.20.1 |
| Fabric Language Kotlin | 1.10.20+kotlin.1.9.24 |
| Forge / Kotlin for Forge | 1.20.1-47.4.28 / 4.11.0 |
| Kotlin | 1.9.24 |

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
.\gradlew.bat clean build --no-daemon

# 本地发布 Release 版本到指定 Maven 目录
$env:RELEASE = 'true'
.\gradlew.bat publishMaven -PmavenRepo="path/to/maven-repo" --no-daemon
```

正式打包产物位于 `fabric/build/libs/` 与 `forge/build/libs/`。

## 开源许可

本项目采用 [MIT License](LICENSE)。
