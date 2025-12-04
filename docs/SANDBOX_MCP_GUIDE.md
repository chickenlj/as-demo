# Sandbox 生命周期维护最佳实践

## 概述

本文档从端到端的角度，以用户对话场景为切入点，深入分析如何正确管理 Sandbox（云端浏览器沙箱）生命周期，以确保在用户对话期间浏览器资源始终可用。通过理解完整的用户交互流程，我们可以更好地掌握 Sandbox 的创建、复用、保活和清理机制，从而构建稳定可靠的浏览器自动化服务。

---

# 一、问题定义

## 1.1 典型用户对话场景

让我们从一个典型的用户对话场景开始，理解 Sandbox 在整个流程中的关键作用：

```
用户场景：用户在浏览器中与 AI Agent 对话，要求 Agent 打开网页、填写表单、点击按钮等操作

时间线：
10:00 - 用户首次发送消息："打开百度首页"
10:15 - 用户继续对话："搜索天气"
10:20 - 用户发送最后一条消息
10:30 - 用户离开（无活动）
10:50 - 会话过期（最后活动时间 + 30分钟会话超时）
11:00 - 用户返回，继续对话："显示搜索结果"
```

在这个场景中，系统需要确保：

| 阶段 | 核心问题 | 期望行为 |
|------|----------|----------|
| **首次对话** (10:00) | 用户需要等待 Sandbox 创建 | 快速创建 Sandbox（5-10秒） |
| **持续对话** (10:15-10:20) | 如何复用现有 Sandbox | 复用现有 Sandbox，保持浏览器状态 |
| **会话过期** (10:50) | 会话过期是否影响 Sandbox | 会话过期不影响 Sandbox 可用性 |
| **用户返回** (11:00) | 长时间间隔后 Sandbox 是否可用 | Sandbox 仍可复用（未超过空闲超时） |
| **资源清理** | 何时清理不活跃的 Sandbox | 超过空闲超时或最大存活时间后清理 |

---

## 1.2 限制约束：为什么需要本文档

在使用云端浏览器沙箱服务时，我们面临以下**硬性限制约束**，这是撰写本文档的核心原因：

### 云端 Sandbox 的生命周期限制

| 限制类型 | 限制值 | 说明 | 来源 |
|----------|--------|------|------|
| **空闲超时 (idleTimeout)** | 用户自行配置 | Sandbox 在无任何活动后，超过此时间将被云端**自动销毁** | 云端服务端限制 |
| **最大存活时间 (TTL Timeout)** | 固定 6 小时 | 无论 Sandbox 是否活跃，超过此时间都将被云端**强制销毁** | 云端服务端限制 |

### 这些限制带来的挑战

```
挑战场景分析（基于 1.1 用户场景）：

场景 1：用户离开后返回（空闲超时问题）
┌─────────────────────────────────────────────────────────────────────┐
│ 10:00 用户开始对话                                                    │
│ 10:20 用户离开（去开会）                                              │
│ ...（无活动）...                                                      │
│ 11:21 用户返回 → Sandbox 已被销毁（空闲超时 1 小时）                  │
│       用户需要等待 5-10 秒重新创建 Sandbox                             │
│       之前的浏览器状态（已打开的页面、登录状态等）全部丢失              │
└─────────────────────────────────────────────────────────────────────┘

场景 2：用户长时间持续使用（TTL 限制问题）
┌─────────────────────────────────────────────────────────────────────┐
│ 10:00 用户开始对话                                                    │
│ ... 用户持续活跃使用 ...                                              │
│ 16:01 Sandbox 被强制销毁（超过 6 小时 TTL）                          │
│       即使用户正在操作，Sandbox 也会被销毁                             │
│       用户体验严重受损                                                │
└─────────────────────────────────────────────────────────────────────┘
```

### 本文档要解决的核心问题

基于以上限制约束，本文档旨在解决以下问题：

| 问题 | 解决方案 | 文档章节 |
|------|----------|----------|
| **如何延长 Sandbox 使用时间？** | 心跳保活机制：定期发送健康检查请求，刷新空闲超时时间 | 技术细节 - 心跳保活 |
| **如何在 Sandbox 销毁时平滑重建？** | VNC 同步机制：通过 SSE 流实时同步 Sandbox 信息 | 最佳实践 - VNC 同步 |
| **如何平衡用户体验与资源成本？** | 会话与 Sandbox 解耦：会话过期不销毁 Sandbox | 概念澄清 - 解耦设计 |
| **如何根据使用模式优化配置？** | 参数配置建议：根据用户行为调整超时参数 | 最佳实践 - 参数配置 |

> **关键认知**：空闲超时是可以通过心跳保活延长的，但 TTL 是硬性限制无法绕过。因此，对于超过 6 小时的长会话，系统必须能够优雅处理 Sandbox 重建。

---

## 1.3 完整时间线分析

> 以下场景设定为：
> 1. 用户对话Session 过期时间为 30 分钟
> 2. Sandbox 的 idleTimeout 为 1 小时

```
时间线详细分析：

10:00 - 用户首次对话 "打开百度首页"
    ├── 创建 Session1（过期时间：10:30）
    ├── 创建 SandboxInstance
    │   ├── 空闲超时：11:00（1 小时后）
    │   └── 最大存活：16:00（6 小时后）
    └── 返回 SANDBOX_INFO 给前端

10:15 - 用户继续对话 "搜索天气"
    ├── Session1 更新（过期时间：10:45）
    └── SandboxInstance 更新（空闲超时：11:15）

10:20 - 用户最后一条消息
    ├── Session1 更新（过期时间：10:50）
    └── SandboxInstance 更新（空闲超时：11:20）

10:30 - 用户离开（无活动）
    └── Session1 和 SandboxInstance 均不变

10:50 - Session1 过期（10:20 + 30分钟会话超时）
    ├── Session1 标记为过期
    └── SandboxInstance 仍然存在（11:20 才空闲超时）

11:00 - 用户返回，发送新消息
    ├── 系统检测到 Session1 已过期
    ├── 自动创建 Session2（过期时间：11:30）
    ├── 检查 SandboxInstance：仍然存在且健康
    └── 复用现有 SandboxInstance（用户无需等待）

11:20+ - 如果用户一直未返回
    └── SandboxInstance 空闲超时，被清理任务销毁
```

---

# 二、概念澄清

## 2.1 会话（Session）vs Sandbox 的区别

系统中存在两个独立的生命周期概念，理解它们的区别是正确使用系统的前提：

| 概念 | 管理对象 | 生命周期 | 过期影响 |
|------|----------|----------|----------|
| **ChatSession（会话）** | 对话上下文、消息历史 | 30 分钟（可配置） | 对话历史丢失，但不影响 Sandbox |
| **SandboxInstance（沙箱实例）** | 云端浏览器环境、MCP Client | 1 小时空闲超时 / 6 小时最大存活 | 浏览器环境销毁，需重新创建 |

**核心设计原则：会话与 Sandbox 解耦**

```
┌───────────────────────────────────────────────────────────────┐
│                      用户 A 的完整生命周期                       │
│                                                                │
│  会话层（ChatSession）- 管理对话上下文                          │
│  ┌──────────┐  ┌──────────┐  ┌──────────┐                     │
│  │ Session1 │  │ Session2 │  │ Session3 │                     │
│  │ 10:00    │  │ 11:00    │  │ 13:30    │                     │
│  │ (expired)│  │ (expired)│  │ (active) │                     │
│  │ 过期时间  │  │ 过期时间  │  │ 过期时间  │                     │
│  │ 10:50    │  │ 11:30    │  │ 14:00    │                     │
│  └──────────┘  └──────────┘  └──────────┘                     │
│        │             │             │                           │
│        └─────────────┴─────────────┘                           │
│                      │                                         │
│                      ▼                                         │
│  资源层（SandboxInstance）- 管理浏览器环境                      │
│  ┌──────────────────────────────────────────────────────────┐ │
│  │              SandboxInstance (按用户复用)                 │ │
│  │  • 创建时间：10:00                                        │ │
│  │  • 空闲超时：动态更新（每次活动后延长 1 小时）              │ │
│  │  • 最大存活：16:00（6 小时）                               │ │
│  │  • 状态：READY                                          │ │
│  │                                                            │ │
│  │  关键：会话过期不影响 Sandbox，新会话自动复用              │ │
│  └──────────────────────────────────────────────────────────┘ │
└───────────────────────────────────────────────────────────────┘
```

## 2.2 为什么要解耦？

1. **用户体验优化**
   - 会话过期只丢失对话历史，浏览器状态保持
   - 用户返回时无需等待 Sandbox 创建

2. **资源成本控制**
   - 会话频繁创建/销毁，成本低
   - Sandbox 创建成本高（5-10秒），应尽可能复用

3. **灵活的配置策略**
   - 可以设置较短的会话超时（30分钟）保护对话隐私
   - 同时设置较长的 Sandbox 空闲超时（1小时）提升复用率


## 2.3 关键时间参数说明

| 参数 | 默认值 | 含义 | 环境变量 |
|------|--------|------|----------|
| **sandboxTTL** | 6 小时 | 单个 Sandbox 最长存活时间，防止资源长期占用 | `SANDBOX_TTL` |
| **sandboxIdleTimeout** | 1 小时 | 用户无活动后多久销毁 Sandbox | `SANDBOX_IDLE_TIMEOUT` |
| **keepaliveInterval** | 30 分钟 | 定时心跳检查频率 | `SANDBOX_KEEPALIVE_INTERVAL` |
| **keepaliveThreshold** | 10 分钟 | 提前保活阈值，在空闲超时前主动刷新 | `SANDBOX_KEEPALIVE_THRESHOLD` |
| **sessionTimeout** | 30 分钟 | 会话超时时间，过期后自动创建新会话 | `CHAT_SESSION_TIMEOUT` |
| **maxPoolSize** | 5 | 最大并发 Sandbox 数，控制资源上限 | `SANDBOX_POOL_MAX_SIZE` |

**参数关系图（基于典型用户场景）：**

```
时间轴：10:00 -------- 10:20 -------- 10:50 -------- 11:00 -------- 11:20
         │             │              │              │              │
         │  用户活动期  │              │              │              │
         ├──────────────┤              │              │              │
         │                            │              │              │
         │    会话超时（30分钟）      │              │              │
         │<──────────────────────────>│              │              │
         │                 最后活动 10:20 + 30min = 10:50 过期     │
         │                                           │              │
         │           Sandbox 空闲超时（1小时）       │              │
         │<────────────────────────────────────────────────────────>│
                       最后活动 10:20 + 60min = 11:20 超时

用户 11:00 返回时：
  - Session1 已过期 → 创建 Session2
  - SandboxInstance 未过期 → 直接复用
```



---

# 三、最佳实践

## 3.1 用户标识：确保正确的资源分配

最佳实践：前端需要生成 UserId 用来标识用户身份，该 UserId 应该是持久的，不会过期的。

**问题：** 如果前端不发送 `X-User-Id`，系统无法识别用户，可能导致：
- 无法复用用户的 Sandbox
- 每次请求都创建新 Sandbox（浪费资源）
- 用户看到错误的浏览器状态

**最佳实践：**

```typescript
// 前端：始终在请求中携带用户 ID
async function sendMessage(message: string) {
  const response = await fetch('/v1/chat/completions', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'X-User-Id': getCurrentUserId()  // 必须：从登录状态获取
    },
    body: JSON.stringify({ messages: [{ role: 'user', content: message }] })
  });
  return response;
}
```

## 3.2 确保 VNC 与 Agent Sandbox 同步

最佳实践：提前连接渲染的 VNC 界面并不可靠，需要以用户发出消息时获取的 sandbox vnc 地址作为链接地址

**问题场景：** 用户看到 VNC 画面显示的是旧 Sandbox，但 Agent 实际操作的是新 Sandbox，导致用户困惑

**根本原因：**
1. 前端在发送消息前提前获取 Sandbox 信息并连接 VNC
2. 后端在处理对话请求时可能触发 Sandbox 重建（不健康或过期）
3. 时序问题：前端已连接旧 Sandbox 的 VNC，但后端使用的是新 Sandbox

**解决方案：** 后端在 SSE 流的**最开头**发送 `SANDBOX_INFO` 消息，前端据此更新 VNC 连接

**完整数据流程：**

```
用户点击发送按钮
    │
    ├── 1. 前端发送对话请求 POST /v1/chat/completions
    │       └── 不提前获取 Sandbox 信息（避免时序问题）
    │
    ├── 2. 后端接收请求
    │       ├── 获取/创建 SandboxInstance
    │       └── 可能触发 Sandbox 重建（如果旧的不健康）
    │
    ├── 3. 后端开始 SSE 流
    │       └── 首先发送 SANDBOX_INFO 消息
    │           ├── sandboxId: "01XXXXXX"
    │           ├── instanceId: "uuid-xxx"
    │           └── vncUrl: "wss://xxx.../livestream?..."
    │
    ├── 4. 前端收到 SANDBOX_INFO
    │       └── 立即更新 VNC 连接（断开旧连接，连接新 URL）
    │
    ├── 5. 后端继续发送 AI 响应
    │       ├── THINKING: "正在思考..."
    │       ├── TOOL_CALL: "调用浏览器工具"
    │       └── ASSISTANT: "操作完成"
    │
    └── 6. 前端显示
            ├── VNC 画面：显示 Agent 操作的浏览器
            └── 消息列表：显示对话内容
```

**前端实现要点：**

```typescript
// 处理 SSE 消息流
function handleSSEMessage(event: MessageEvent) {
  const data = JSON.parse(event.data);
  const delta = data.delta || {};
  const messageType = delta.messageType;

  // 优先处理 SANDBOX_INFO（在消息列表更新之前）
  if (messageType === "SANDBOX_INFO") {
    const newVncUrl = delta.vncUrl;
    if (newVncUrl) {
      const baseVncPath = '/vnc/vnc_lite.html';
      const encodedBaseUrl = encodeURIComponent(newVncUrl);
      const constructedVncUrl = `${baseVncPath}?baseUrl=${encodedBaseUrl}`;
      
      console.log("Received SANDBOX_INFO, updating VNC URL:", newVncUrl);
      setVncUrl(constructedVncUrl);  // 立即更新 VNC 连接
    }
    return; // 不更新消息列表
  }

  // 处理其他消息类型（THINKING, ASSISTANT, TOOL_CALL 等）
  // ...
}
```

**关键要点：**
- 前端应该优先处理 `SANDBOX_INFO` 消息，确保 VNC 连接与后端 Sandbox 同步
- 收到 `SANDBOX_INFO` 后立即更新 VNC 连接，不要等待其他消息
- 不要在发送消息前提前获取 Sandbox 信息，避免时序问题

## 3.3 正确处理会话超时

最佳实践：前端应该提示用户当前会话已经超时用户可以继续但上下文可能无法持续或沙箱状态无法保持。

**用户场景（基于统一时间线）：** 用户在 10:00 开始对话，10:20 发送最后消息，11:00 返回继续对话

```typescript
// 前端：监控会话状态，但不影响 Sandbox 使用
async function checkSessionStatus() {
  // 通过会话状态查询接口获取会话信息
  const sessionInfo = await fetchSessionInfo(userId);

  // 会话即将过期（剩余时间 < 1 分钟）
  if (sessionInfo.remainingTime < 60000 && sessionInfo.remainingTime > 0) {
    // 可选：提示用户会话即将过期
    // 注意：这不会影响 Sandbox，用户继续对话会自动创建新会话
    showInfo('会话即将过期，但浏览器状态会保持');
  }
  
  // 会话已过期
  if (!sessionInfo.active) {
    // 用户下次发送消息时，系统会自动创建新会话
    // Sandbox 仍然可用，无需担心
    console.log('会话已过期，但 Sandbox 仍然可用');
  }
}
```

**关键理解：**
- 会话过期**不影响** Sandbox 可用性
- 用户继续对话时，系统自动创建新会话并复用 Sandbox
- 前端无需特殊处理，系统会自动处理

## 3.4 应当正确进行错误处理

最佳实践：后端可预先创建 sandbox进行池化管理提升体验，可在遇到异常时快速替换；前端也应该正确处理异常，即使请求后端替换

**用户场景：** Sandbox 创建失败、池已满、或 Sandbox 处于错误状态

```typescript
// 前端：处理 Sandbox 相关错误
async function sendMessageWithRetry(message: string, retries = 3) {
  for (let i = 0; i < retries; i++) {
    try {
      const response = await fetch('/v1/chat/completions', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'X-User-Id': userId
        },
        body: JSON.stringify({ messages: [{ role: 'user', content: message }] })
      });

      if (!response.ok) {
        const error = await response.json();
        
        // Sandbox 暂时不可用（如资源池已满）
        if (isSandboxUnavailableError(error)) {
          showError('系统繁忙，请稍后重试');
          await sleep(5000); // 等待 5 秒后重试
          continue;
        }
        
        // Sandbox 创建失败
        if (isSandboxCreationError(error)) {
          showError('浏览器环境初始化失败，请重试');
          await sleep(3000);
          continue;
        }
        
        throw new Error(error.message || '请求失败');
      }

      return response;
    } catch (error) {
      if (i === retries - 1) {
        showError('请求失败，请稍后重试');
        throw error;
      }
      await sleep(2000 * (i + 1)); // 指数退避
    }
  }
}
```

## 3.5 使用 API 创建、查询、删除 Sandbox， 而非控制台手动创建填入

最佳实践：所有 Sandbox 的生命周期管理都应该通过程序化的 API 调用完成，而不是在控制台手动创建和管理。

### 为什么必须使用 API？

| 方式 | 问题 | 影响 |
|------|------|------|
| **控制台手动创建** | 无法实现自动化生命周期管理 | - 无法自动保活、无法自动清理、无法按用户分配 |
| **API 程序化管理** | 完整的生命周期控制 | - 自动创建、保活、清理，支持多用户并发 |

### 核心问题场景

```
错误做法：手动创建 Sandbox
┌─────────────────────────────────────────────────────────────────────┐
│ 1. 开发人员在云端服务控制台手动创建一个 Sandbox                      │
│ 2. 将 Sandbox ID 和 VNC URL 硬编码到配置文件中                       │
│ 3. 应用启动时使用这个固定的 Sandbox                                  │
│                                                                     │
│ 问题：                                                              │
│ - Sandbox 空闲 1 小时后被自动销毁，无法自动重建                    │
│ - Sandbox 超过 6 小时 TTL 被强制销毁，应用无法感知                   │
│ - 无法支持多用户并发（所有用户共享同一个 Sandbox）                  │
│ - 无法实现心跳保活机制                                              │
│ - 无法实现资源池管理                                                │
└─────────────────────────────────────────────────────────────────────┘

正确做法：API 程序化管理
┌─────────────────────────────────────────────────────────────────────┐
│ 1. 应用启动时通过 SandboxService.createSandbox() API 创建 Sandbox    │
│ 2. 用户请求时通过 SandboxManager.getOrCreateInstance() 按需创建     │
│ 3. 定时任务通过健康检查 API 实现心跳保活                              │
│ 4. 定时任务通过 deleteSandbox() API 清理过期资源                     │
│                                                                     │
│ 优势：                                                              │
│ - 自动管理 Sandbox 生命周期（创建、保活、清理）                      │
│ - 支持多用户并发（每个用户独立的 Sandbox）                           │
│ - 自动处理 Sandbox 过期和重建                                       │
│ - 实现资源池管理，控制并发数量                                       │
└─────────────────────────────────────────────────────────────────────┘
```

### API 使用示例

**正确实现：通过 API 程序化管理**

```java
// 正确：通过 API 创建 Sandbox
public class SandboxService {
    
    public Sandbox createSandbox() {
        // 调用云端服务 API 创建 Sandbox
        CreateSandboxRequest request = CreateSandboxRequest.builder()
            .templateName("browser-template")
            .idleTimeout(3600000)  // 1 小时空闲超时
            .build();
        
        CreateSandboxResponse response = cloudServiceClient.createSandbox(request);
        return convertToSandbox(response);
    }
    
    public void deleteSandbox(String sandboxId) {
        // 调用云端服务 API 删除 Sandbox
        cloudServiceClient.deleteSandbox(sandboxId);
    }
    
    public SandboxStatus querySandbox(String sandboxId) {
        // 调用云端服务 API 查询 Sandbox 状态
        return cloudServiceClient.getSandboxStatus(sandboxId);
    }
}
```

**错误示例（不要这样做）：**

```java
// 错误：硬编码 Sandbox ID
public class SandboxService {
    private static final String SANDBOX_ID = "01XXXXXX";  // 手动创建后硬编码
    private static final String VNC_URL = "wss://xxx..."; // 手动获取后硬编码
    
    public Sandbox getSandbox() {
        // 问题：无法处理 Sandbox 过期、无法支持多用户
        return new Sandbox(SANDBOX_ID, VNC_URL);
    }
}
```

---

## 3.6 参数配置建议

| 用户使用模式 | 推荐配置 | 说明 |
|------------|---------|------|
| **频繁使用**（用户经常在 30-60 分钟内返回） | `SANDBOX_IDLE_TIMEOUT=5400000` (90分钟) | 延长空闲超时，减少重建频率 |
| **偶尔使用**（用户通常在 1-2 小时后返回） | `SANDBOX_IDLE_TIMEOUT=3600000` (60分钟，默认) | 平衡体验与成本 |
| **很少使用**（用户通常间隔数小时） | `SANDBOX_IDLE_TIMEOUT=1800000` (30分钟) | 及时清理，节省资源 |
| **长时间使用**（用户单次会话 > 2 小时） | `SANDBOX_MAX_LIFETIME=21600000` (6小时) | 延长最大存活时间 |

**配置原则：**
- `keepaliveThreshold` 应该设置为 `idleTimeout` 的 1/3 到 1/2
- 如果用户通常在 50-60 分钟间隔后返回，建议 `keepaliveThreshold` 设置为 15-20 分钟
- `maxPoolSize` 应该根据预期并发用户数设置，避免资源浪费

---

# 四、技术细节

**以下是一个参考架构设计及相关实现，用户可以根据实际情况酌情调整**

## 4.1 系统架构与数据流

```
┌────────────────────────────────────────────────────────────────────┐
│  用户前端                                                           │
│  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐            │
│  │ 发送消息      │  │ 接收SSE流    │  │ 显示VNC画面  │            │
│  │ (X-User-Id)  │→ │ (SANDBOX_INFO)│→ │ (实时同步)   │            │
│  └──────────────┘  └──────────────┘  └──────────────┘            │
└────────────────────────────────────────────────────────────────────┘
                              │
                              ▼ HTTP/SSE
┌────────────────────────────────────────────────────────────────────┐
│                         ChatController                              │
│  1. 接收请求，提取 X-User-Id                                        │
│  2. 协调会话和 Sandbox 资源                                         │
│  3. 发送 SANDBOX_INFO 确保前端 VNC 同步                             │
└────────────────────────────────────────────────────────────────────┘
                              │
                ┌─────────────┴─────────────┐
                ▼                           ▼
┌──────────────────────────┐  ┌──────────────────────────┐
│  ChatSessionManager      │  │  SandboxManager          │
│  • 会话超时检测 (30min)   │  │  • 实例池管理            │
│  • 会话复用/新建          │  │  • 健康检查与保活        │
│  • 会话状态维护           │  │  • 过期清理 (1min)       │
└──────────────────────────┘  └──────────────────────────┘
                                        │
                                        ▼
┌────────────────────────────────────────────────────────────────────┐
│                    SandboxInstance (按用户分配)                      │
│  ┌─────────────┐  ┌─────────────┐  ┌───────────────┐             │
│  │   Sandbox   │─▶│  McpClient  │  │   Metadata    │             │
│  │ (云端资源)   │  │(Playwright) │  │  • userId      │             │
│  │ • CDP端点   │  │ • npx进程   │  │  • 时间戳      │             │
│  │ • VNC端点   │  │ • 浏览器控制 │  │  • 状态        │             │
│  └─────────────┘  └─────────────┘  └───────────────┘             │
│                                                                     │
│  定时任务:                                                          │
│  • keepAlive (30min) - 心跳保活，防止空闲超时                       │
│  • cleanup (1min) - 清理过期/错误实例                              │
└────────────────────────────────────────────────────────────────────┘
```

## 4.2 核心组件职责

| 组件 | 职责 | 在用户对话中的关键作用 |
|------|------|---------------------|
| **ChatController** | 接收 HTTP 请求，识别用户，协调会话和资源 | 确保每个用户请求都能获得正确的 Sandbox |
| **ChatSessionManager** | 管理用户会话生命周期，超时检测 | 会话过期不影响 Sandbox，新会话自动复用 |
| **SandboxManager** | 管理 SandboxInstance 池，心跳保活，过期清理 | 保证 Sandbox 在用户需要时始终可用 |
| **SandboxInstance** | 组合类，封装 Sandbox + McpClient | 用户专属的浏览器环境，保持状态一致性 |
| **SandboxService** | 与云端服务 API 交互 | 创建/删除云端 Sandbox 资源 |

## 4.3 详细流程说明

### 4.3.1 用户首次对话：Sandbox 创建流程

**场景（基于统一时间线）：** 用户 10:00 首次发送消息 "打开百度首页"

```
用户点击发送按钮 (10:00)
    │
    ├── 1. 前端发送对话请求
    │       ├── 请求头：包含用户标识（X-User-Id: user_123）
    │       └── 请求体：包含对话消息列表
    │
    ├── 2. ChatController 接收请求
    │       ├── 提取 X-User-Id: user_123
    │       └── 调用 ChatSessionManager.getOrCreateSession(user_123)
    │
    ├── 3. ChatSessionManager 处理会话
    │       ├── 检查：用户 user_123 是否有活跃会话？
    │       ├── 情况A：无会话 → 创建新会话
    │       │   └── 生成 sessionId，设置过期时间（10:30）
    │       └── 情况B：有会话但过期 → 创建新会话
    │           └── 旧会话标记为过期，不影响 Sandbox
    │
    ├── 4. SandboxManager.getOrCreateInstance(user_123)
    │       ├── 检查：用户 user_123 是否有 SandboxInstance？
    │       │
    │       ├── 情况A：存在且健康 → 复用（最佳情况）
    │       │   ├── 更新 lastAccessAt = 10:00
    │       │   ├── 刷新 idleExpireAt = 11:00（1小时后）
    │       │   └── 返回现有实例（用户无需等待）
    │       │
    │       └── 情况B：不存在/不健康 → 创建新实例
    │           ├── 调用 SandboxService.createSandbox()
    │           │   └── 调用云端服务 API，创建云端 Sandbox（耗时 3-7秒）
    │           ├── 获取 CDP endpoint
    │           ├── 启动 MCP Server (npx @playwright/mcp)
    │           │   └── 连接到 CDP endpoint
    │           ├── 设置 idleExpireAt = 11:00（1小时后）
    │           ├── 设置 sandboxTTLExpireAt = 16:00（6小时后）
    │           └── 返回 SandboxInstance
    │
    ├── 5. 发送 SANDBOX_INFO 消息（关键步骤）
    │       ├── 在 SSE 流最开头发送
    │       ├── 包含：sandboxId, instanceId, vncUrl
    │       └── 前端收到后立即更新 VNC 连接
    │
    ├── 6. Agent 执行对话
    │       ├── 使用 McpClient 操作浏览器
    │       ├── 调用 Playwright MCP 工具
    │       └── 实时返回操作结果
    │
    └── 7. 请求完成
            ├── 更新会话 lastAccessAt = 10:00
            ├── 更新 SandboxInstance lastAccessAt = 10:00
            └── idleExpireAt 保持为 11:00
```

### 4.3.2 用户持续对话：Sandbox 复用

**场景（基于统一时间线）：** 用户 10:15 继续对话 "搜索天气"

```
用户发送消息 (10:15)
    │
    ├── 1. 前端发送请求（同上）
    │
    ├── 2. ChatSessionManager 检查会话
    │       └── Session1 存在且未过期（过期时间 10:30）
    │           └── 更新 Session1 过期时间 = 10:45
    │
    ├── 3. SandboxManager 检查实例
    │       └── SandboxInstance 存在且健康
    │           ├── 更新 lastAccessAt = 10:15
    │           └── 刷新 idleExpireAt = 11:15
    │
    └── 4-7. 同上（发送 SANDBOX_INFO，执行对话，完成请求）
```

### 4.3.3 用户返回（会话过期但 Sandbox 可用）

**场景（基于统一时间线）：** 用户 11:00 返回，发送 "显示搜索结果"

```
用户发送消息 (11:00)
    │
    ├── 1. 前端发送请求（同上）
    │
    ├── 2. ChatSessionManager 检查会话
    │       ├── Session1 存在但已过期（过期时间 10:50 < 当前时间 11:00）
    │       ├── 标记 Session1 为过期
    │       └── 创建 Session2（过期时间 11:30）
    │
    ├── 3. SandboxManager 检查实例
    │       └── SandboxInstance 存在且健康
    │           ├── idleExpireAt = 11:20 > 当前时间 11:00 → 未过期
    │           ├── 更新 lastAccessAt = 11:00
    │           └── 刷新 idleExpireAt = 12:00
    │
    └── 4-7. 同上（用户无需等待 Sandbox 创建）
```

### 4.3.4 心跳保活机制

**场景：** 定时任务检查并保活即将过期的 Sandbox

```
定时任务启动 (每 30 分钟执行一次)
    │
    ├── 遍历所有 SandboxInstance
    │
    ├── 检查：isIdleExpiringSoon(threshold=10分钟)
    │   │
    │   └── 示例：用户 user_123 的 Sandbox
    │       ├── 当前时间：11:10
    │       ├── idleExpireAt：11:20
    │       ├── 剩余时间：10 分钟
    │       └── 判断：10 分钟 ≤ 10 分钟阈值 → 需要保活
    │
    ├── 发送健康检查请求
    │   ├── GET 请求到 HealthCheckEndpoint
    │   ├── 成功（200 OK）→ 刷新 idleExpireAt = 12:10
    │   │   └── 用户可以在 12:10 之前返回，Sandbox 仍然可用
    │   └── 失败（超时/错误）→ 标记为 ERROR 状态
    │       └── 下次用户请求时会自动重建
    │
    └── 日志记录：刷新了 N 个实例的过期时间
```

### 4.3.5 资源清理

**场景：** 用户长时间未返回，或 Sandbox 达到最大存活时间

```
定时任务启动 (每 1 分钟执行一次)
    │
    ├── 遍历所有 SandboxInstance
    │
    ├── 检查清理条件
    │   │
    │   ├── 条件1：issandboxTTLExpired()
    │   │   └── 示例：Sandbox 创建于 10:00，当前时间 16:01
    │   │       └── 已超过 6 小时最大存活时间 → 需要清理
    │   │
    │   ├── 条件2：isIdleExpired()
    │   │   └── 示例：用户最后访问 10:20，当前时间 11:21
    │   │       └── 已超过 1 小时空闲超时 → 需要清理
    │   │
    │   └── 条件3：status == TERMINATED/ERROR
    │       └── Sandbox 处于错误状态 → 需要清理
    │
    ├── 执行清理操作
    │   ├── 从池中移除 SandboxInstance
    │   └── 调用 SandboxService.deleteSandbox()
    │       └── 调用云端服务 API，删除云端 Sandbox 资源
    │
    └── 日志记录：清理了 N 个过期/错误实例
```



## 4.4 API 使用指南

### 4.4.1 发起对话（主要接口）

**使用场景：** 用户发送消息，与 AI Agent 对话

**请求格式：**
- 方法：POST
- 请求头：必须包含用户标识（如 `X-User-Id`）
- 请求体：包含对话消息列表

**响应格式：** SSE 流
1. 首先发送 `SANDBOX_INFO`（包含 VNC URL）
2. 然后发送 AI 响应（THINKING, ASSISTANT, TOOL_CALL 等）

**最佳实践：**
- 这是**主要接口**，前端应该使用这个接口进行所有对话
- 不要在前端发送消息前调用其他接口获取 Sandbox 信息
- VNC URL 应该从 SSE 流的 `SANDBOX_INFO` 消息中获取

### 4.4.2 获取 Sandbox 状态（调试/监控用）

**使用场景：** 调试、监控、或了解当前 Sandbox 状态

**最佳实践：**
- **不要**在正常用户流程中使用这个接口
- 仅用于调试、监控或故障排查
- 如果用于获取 VNC URL，会导致时序问题

### 4.4.3 获取会话信息（可选）

**使用场景：** 了解会话状态，监控会话是否即将过期

**最佳实践：**
- 可以用于监控会话状态，但**不是必需的**
- 会话过期不影响 Sandbox，系统会自动处理
- 不要因为会话过期而阻止用户操作

## 4.5 故障排查

### 4.5.1 Sandbox 创建失败

**用户表现：** 首次对话等待很久，最终提示错误

**可能原因：**
- 云端服务认证信息错误
- 账号配额不足
- 网络连接问题

**排查步骤：**
```bash
# 1. 检查环境变量配置
echo $CLOUD_ACCESS_KEY_ID
echo $CLOUD_SECRET_KEY_ID
echo $CLOUD_ACCOUNT_ID

# 2. 检查 API 调用日志
grep "createSandbox" application.log | tail -10

# 3. 检查网络连接
ping <cloud-service-endpoint>
```

### 4.5.2 心跳保活失败

**用户表现：** 用户返回时发现 Sandbox 已过期，需要重新创建

**可能原因：**
- 网络连接问题
- 健康检查端点不可访问
- Sandbox 已真正失效

**排查步骤：**
```bash
# 1. 检查心跳保活日志
grep "keepAlive" application.log | grep "失败" | tail -10

# 2. 手动测试健康检查端点
curl -X GET "<health-check-endpoint>"

# 3. 检查网络连接
ping <data-endpoint>
```

### 4.5.3 VNC 画面与 Agent 操作不一致

**用户表现：** 用户看到 VNC 显示的是旧页面，但 Agent 操作的是新页面

**原因：** 前端 VNC 连接与后端 Sandbox 不同步


**解决方案：**
**方案 1：后端修复（系统级）**

- 确保后端在 SSE 流开头发送 `SANDBOX_INFO` 消息
- 确保前端正确处理 `SANDBOX_INFO` 并更新 VNC 连接
- 不要在前端发送消息前提前获取 Sandbox 信息并连接 VNC

**方案 2：使用前端手动重置按钮（推荐）**

可以在前端提供检查机制和重置按钮来解决不一致问题，如：

| 按钮 | 功能 | 使用场景 |
|------|------|----------|
| **Reconnect** | 强制 VNC 重连 | VNC 连接断开，但 Sandbox 仍然可用 |
| **Replace** | 替换 Sandbox（删除旧的创建新的） | VNC 与 Agent Sandbox 不一致，需要完全重建 |

**操作步骤：**
1. 通过前端提供的检查机制（如调试面板），确认 Sandbox ID 不一致
2. 点击 **Replace** 按钮，系统会：
   - 删除旧的 Sandbox
   - 创建新的 Sandbox
   - 自动更新 VNC 连接
   - Agent 下次请求时会使用新的 Sandbox
3. 等待 Replace 完成后，再次检查确认 Sandbox ID 已一致

**预防措施：**

- 始终从 SSE 流的 `SANDBOX_INFO` 消息获取 VNC URL
- 前端收到 `SANDBOX_INFO` 后立即更新 VNC 连接
- 定期使用前端提供的检查机制验证一致性
- 发现不一致时，及时使用 Replace 按钮修复

### 4.5.4 会话丢失但 Sandbox 仍可用

**用户表现：** 用户返回时发现对话历史丢失，但浏览器状态保持

**说明：** 这是**正常行为**，不是故障

**原因：**
- 会话超时（30 分钟无活动）导致对话上下文丢失
- 但 Sandbox 按自己的生命周期管理，仍然可用

**无需处理：** 系统会自动创建新会话并复用 Sandbox

---

# 总结

## 核心原则

1. **会话与 Sandbox 解耦**
   - 会话过期不影响 Sandbox 可用性
   - 新会话自动复用现有 Sandbox
   - 用户无需等待 Sandbox 创建（如果已存在）

2. **主动保活机制**
   - 定时心跳检查，在空闲超时前主动刷新
   - 避免用户在超时边界返回时遇到 Sandbox 被销毁

3. **VNC 同步机制**
   - 后端在 SSE 流开头发送 `SANDBOX_INFO` 消息
   - 前端据此更新 VNC 连接，确保显示正确的浏览器状态
   - 不要在前端发送消息前提前获取 Sandbox 地址来连接 VNC，因为可能与 Agent 实际使用的 Sandbox 不一致

4. **资源及时清理**
   - 定时清理过期/错误的 Sandbox，避免资源浪费
   - 根据用户使用模式优化 `idleTimeout` 和 `sandboxTTL`
   - 监控资源使用情况，动态调整配置
