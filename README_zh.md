# ViaBedrockUtility

NeoForge 客户端 Mod，为通过 [ViaProxy](https://github.com/ViaVersion/ViaProxy) + [ViaBedrock](https://github.com/RaphiMC/ViaBedrock) 连接 Bedrock 服务器的 Java 版客户端提供增强渲染能力。

灵感来源于 [BedrockSkinUtility](https://github.com/Camotoy/BedrockSkinUtility)，部分代码复用自 ViaBedrock。

[English](README.md)

## 功能

- **自定义实体渲染** — 解析 Bedrock 几何模型、渲染控制器和骨骼动画，在 Java 版客户端渲染 Bedrock 自定义实体
- **自定义玩家皮肤** — 支持 Bedrock 自定义几何皮肤模型、披风和动态皮肤覆盖（眨眼动画等）
- **Bedrock Camera API** — 相机预设、位置/旋转缓动、淡入淡出、相机抖动
- **动画 LOD 系统** — 基于距离的动画细节层级，优化远距离实体的性能

## 整体架构

```
Bedrock 服务器
    ↓ Bedrock Protocol
ViaProxy (代理)
    ├── ViaBedrock (协议转换)
    │       ↓ Custom Payload
    └── ViaBedrockUtility (NeoForge Mod, 本项目)
            ├── 自定义实体渲染
            ├── 自定义玩家皮肤
            └── Bedrock Camera API
                    ↓
                BECamera (NeoForge Mod, 相机库)
```

### 通信链路

ViaBedrock 在代理端完成 Bedrock → Java 协议转换，同时将 Java 版无法原生表达的数据（自定义实体模型、Bedrock 皮肤、相机指令等）通过 **Custom Payload** 通道转发给客户端 Mod：

| 通道 | 方向 | 用途 |
|------|------|------|
| `viabedrockutility:data` | S→C | 实体模型请求、动画数据、皮肤/披风数据 |
| `becamera:data` | S→C | 相机预设、指令、抖动 |

## 模块说明

### 自定义实体渲染

| 组件 | 说明 |
|------|------|
| `CustomEntityTicker` | 每个自定义实体的状态机，管理 MoLang 作用域、渲染控制器评估、动画条件计算 |
| `CustomEntityRenderer` | 实体渲染器，管理 Animator 实例，支持多模型混合动画 |
| `CustomEntityModel` | 模型包装，支持 Bedrock 骨骼可见性控制 |
| `McBoneModel` / `ModelPartBoneTarget` | 适配层，将 Minecraft ModelPart 包装为 BedrockMotion 的 IBoneModel/IBoneTarget |
| `GeometryUtil` | Bedrock 几何模型 → Minecraft Model 转换，处理坐标系差异和 UV 缩放 |

**渲染流程**：
1. ViaBedrock 发送 `MODEL_REQUEST` payload（实体标识、变体、皮肤 ID 等）
2. `CustomEntityTicker` 根据实体定义评估渲染控制器，确定当前使用的模型/材质/纹理
3. `CustomEntityRenderer` 每帧评估动画条件（MoLang 表达式作为混合权重），驱动骨骼动画
4. 通过 LOD 系统按距离降低远处实体的动画更新频率

客户端模组可用 `ModQueries.publish(entity, Map.of("animation_full_rate", 1.0))` 标记少量关键自定义实体。可见时每帧更新骨骼和姿态网格，跳过 VBU 的距离裁剪与两项预算，仍受视锥和游戏实体追踪范围限制。角色切换时用 `ModQueries.remove(entity, Set.of("animation_full_rate"))` 撤回，恢复玩家的 LOD 设置。

远端玩家的连续动作可用 `ModQueries.shouldSampleMotion(entity, frame)` 按镜头距离抽样。每帧所有人共用同一帧号，按实体编号错开更新。首次发布、切换角色和撤回时不跳帧。

### 自定义玩家皮肤

| 组件 | 说明 |
|------|------|
| `PayloadHandler` | 管理皮肤数据的分块接收和组装 |
| `CustomPlayerRenderer` | 自定义玩家渲染器，支持自定义纹理和动画覆盖 |
| `AnimatedSkinOverlay` | 动态皮肤覆盖，支持 LINEAR（逐帧）和 BLINKING（自动眨眼）两种播放模式 |
| `PlayerAnimationRuntime` | 执行合并后的基岩玩家脚本和根控制器，并应用逐玩家动画别名覆盖 |
| `PlayerSkinBuilder` | 跨版本兼容的 SkinTextures 构建器 |

**皮肤数据流**：
1. `SKIN_INFORMATION` — 皮肤尺寸、几何 JSON、分块数
2. `SKIN_DATA` × N — 分块传输 RGBA 纹理数据
3. `CAPE` — 披风纹理（可选）
4. `SKIN_ANIMATION_INFO` + `SKIN_ANIMATION_DATA` — 动态覆盖层（可选）

### Bedrock Camera API

| 组件 | 说明 |
|------|------|
| `CameraPayloadHandler` | 处理相机指令、抖动和预设 |
| `CameraPresetsPayload` | 解码服务端注册的相机预设（含 parent 继承） |
| `CameraInstructionPayload` | 相机设置（位置/旋转/缓动）、清除、淡入淡出 |
| `CameraShakePayload` | 位置型/旋转型相机抖动 |

底层由 [BECamera](https://github.com/EaseCation/BECamera) 库实现相机状态管理和 Mixin 注入。

### 配置系统

当前 NeoForge 客户端构建提供以下配置项：

- **动画 LOD 预设**：HIGH_QUALITY（无 LOD）、BALANCED、PERFORMANCE、CUSTOM
- **自定义分级**：按距离阈值和帧间隔控制动画更新频率

## 依赖链

```
CubeConverter          ← Bedrock 几何模型解析
    ↓
BedrockMotion          ← 骨骼动画引擎 (MoLang/动画控制器/渲染控制器)
    ↓
ViaBedrockUtility      ← 本项目
    ↓
BECamera               ← Bedrock Camera API 库 (相机控制/路径插值)
```

| 依赖 | 版本 | 来源 | 说明 |
|------|------|------|------|
| [CubeConverter](https://github.com/EaseCation/CubeConverter) | 1.3 | mavenLocal / JitPack | Bedrock 几何模型解析 |
| [BedrockMotion](https://github.com/EaseCation/BedrockMotion) | 1.0.0 | mavenLocal / JitPack | 骨骼动画引擎 |
| [BECamera](https://github.com/EaseCation/BECamera) | 1.2.0 | mavenLocal | Bedrock Camera API |
| [BEParticle](https://github.com/EaseCation/BEParticleNeoForge) | 1.0.0 | 本地工作区 / Maven | NeoForge 客户端粒子引擎 |
| NeoForge | 21.8.52 | Maven | 客户端 Mod 运行时 |
| Lombok | 1.18.36 | Maven | 编译期注解处理 |

## 支持的 Minecraft 版本

当前 NeoForge 工作区目标版本：**1.21.8**。

## 搭配使用

### 必需组件

1. **ViaProxy** — 代理服务器，Java 客户端通过它连接 Bedrock 服务器
2. **ViaBedrock** — ViaProxy 插件，执行 Java ↔ Bedrock 协议转换
3. **ViaBedrockUtility** — 本 Mod，安装在 NeoForge 客户端

### 可选组件

- 可按需叠加其他 NeoForge 客户端优化或界面类 Mod

### 安装

1. 安装适用于 Minecraft 1.21.8 的 NeoForge 21.8.52
2. 将 `viabedrockutility-1.0.0.jar`、`bedrockcameralib-1.2.0.jar` 和 `beparticle-1.0.0.jar` 放入客户端 `mods/` 目录
3. 配置 ViaProxy 连接 Bedrock 服务器
4. 启动游戏，通过 ViaProxy 代理连接

## 构建

### 前置条件

- JDK 21+
- 已检出当前 NeoForge 工作区及其本地配套项目

### 本地构建

```bash
# 1. 构建并发布 CubeConverter
cd CubeConverter && ./gradlew publishToMavenLocal

# 2. 构建并发布 BedrockMotion
cd BedrockMotion && ./gradlew publishToMavenLocal

# 3. 构建并发布 BECameraNeoForge
cd BECameraNeoForge && ./gradlew publishToMavenLocal

# 4. 构建并发布 BEParticleNeoForge
cd BEParticleNeoForge && ./gradlew publishToMavenLocal

# 5. 构建 ViaBedrockUtilityNeoForge
cd ViaBedrockUtilityNeoForge && ./gradlew build
```

构建产物位于 `build/libs/viabedrockutility-1.0.0.jar`。

### CI 构建

GitHub Actions 自动从源码构建所有依赖（绕过 JitPack 缓存问题）：

```
CubeConverter → BedrockMotion → BECamera → ViaBedrockUtility
```

每个依赖先发布到 `mavenLocal`，然后执行 NeoForge 工作区构建。

## 许可证

请参阅 [LICENSE](LICENSE) 文件。
