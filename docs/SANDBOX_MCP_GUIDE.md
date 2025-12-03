# Sandbox 生命周期维护最佳实践

## 概述

本文档从端到端的角度，以用户对话场景为切入点，深入分析如何正确管理 Sandbox（云端浏览器沙箱）生命周期，以确保在用户对话期间浏览器资源始终可用。通过理解完整的用户交互流程，我们可以更好地掌握 Sandbox 的创建、复用、保活和清理机制，从而构建稳定可靠的浏览器自动化服务。

## 用户对话场景：端到端流程分析

### 典型用户对话场景

让我们从一个典型的用户对话场景开始，理解 Sandbox 在整个流程中的关键作用：

```
用户场景：用户在浏览器中与 AI Agent 对话，要求 Agent 打开网页、填写表单、点击按钮等操作

时间线：
10:00 - 用户首次发送消息："打开百度首页"
10:15 - 用户继续对话："搜索天气"
10:30 - 用户离开（无活动）
11:00 - 用户返回，继续对话："显示搜索结果"
```

在这个场景中，系统需要确保：
1. **首次对话**：快速创建 Sandbox，用户无需等待
2. **持续对话**：复用现有 Sandbox，保持浏览器状态
3. **长时间间隔**：即使会话过期，Sandbox 仍可复用
4. **资源清理**：在适当时机清理过期资源，避免浪费

### 系统架构与数据流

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

### 核心组件职责

| 组件 | 职责 | 在用户对话中的关键作用 |
|------|------|---------------------|
| **ChatController** | 接收 HTTP 请求，识别用户，协调会话和资源 | 确保每个用户请求都能获得正确的 Sandbox |
| **ChatSessionManager** | 管理用户会话生命周期，超时检测 | 会话过期不影响 Sandbox，新会话自动复用 |
| **SandboxManager** | 管理 SandboxInstance 池，心跳保活，过期清理 | 保证 Sandbox 在用户需要时始终可用 |
| **SandboxInstance** | 组合类，封装 Sandbox + McpClient | 用户专属的浏览器环境，保持状态一致性 |
| **SandboxService** | 与阿里云 AgentRun API 交互 | 创建/删除云端 Sandbox 资源 |

## Sandbox 生命周期管理：从用户对话视角

### 关键时间参数：平衡用户体验与资源成本

在用户对话场景中，我们需要平衡两个关键目标：
- **用户体验**：确保用户对话时 Sandbox 立即可用，无需等待创建
- **资源成本**：及时清理不活跃的 Sandbox，避免资源浪费

| 参数 | 默认值 | 用户场景影响 | 环境变量 |
|------|--------|------------|----------|
| **maxLifetime** | 6 小时 | 单个 Sandbox 最长存活时间，防止资源长期占用 | `SANDBOX_MAX_LIFETIME` |
| **idleTimeout** | 1 小时 | 用户无活动后多久销毁 Sandbox，平衡体验与成本 | `SANDBOX_IDLE_TIMEOUT` |
| **keepaliveInterval** | 30 分钟 | 定时检查频率，及时发现需要保活的实例 | `SANDBOX_KEEPALIVE_INTERVAL` |
| **keepaliveThreshold** | 10 分钟 | 提前保活阈值，在空闲超时前主动刷新 | `SANDBOX_KEEPALIVE_THRESHOLD` |
| **sessionTimeout** | 30 分钟 | 会话超时时间，过期后自动创建新会话 | `CHAT_SESSION_TIMEOUT` |
| **maxPoolSize** | 5 | 最大并发 Sandbox 数，控制资源上限 | `SANDBOX_POOL_MAX_SIZE` |

**最佳实践建议：**
- 如果用户经常在 30-60 分钟间隔后返回，建议将 `idleTimeout` 设置为 90 分钟
- 如果用户会话通常很短（< 10 分钟），可以适当降低 `idleTimeout` 到 30 分钟
- `keepaliveThreshold` 应该小于 `idleTimeout`，建议设置为 `idleTimeout` 的 1/3 到 1/2

### 用户首次对话：Sandbox 创建流程

**场景：** 用户首次发送消息 "打开百度首页"

```
用户点击发送按钮
    │
    ├── 1. 前端发送 HTTP POST 请求
    │       ├── URL: /v1/chat/completions
    │       ├── Header: X-User-Id: user_123
    │       └── Body: { messages: [...] }
    │
    ├── 2. ChatController 接收请求
    │       ├── 提取 X-User-Id: user_123
    │       └── 调用 ChatSessionManager.getOrCreateSession(user_123)
    │
    ├── 3. ChatSessionManager 处理会话
    │       ├── 检查：用户 user_123 是否有活跃会话？
    │       ├── 情况A：无会话 → 创建新会话
    │       │   └── 生成 sessionId，设置过期时间（30分钟后）
    │       └── 情况B：有会话但过期 → 创建新会话
    │           └── 旧会话标记为过期，不影响 Sandbox
    │
    ├── 4. SandboxManager.getOrCreateInstance(user_123)
    │       ├── 检查：用户 user_123 是否有 SandboxInstance？
    │       │
    │       ├── 情况A：存在且健康 → 复用（最佳情况）
    │       │   ├── 更新 lastAccessAt = now()
    │       │   ├── 刷新 idleExpireAt = now() + 1小时
    │       │   └── 返回现有实例（用户无需等待）
    │       │
    │       └── 情况B：不存在/不健康 → 创建新实例
    │           ├── 调用 SandboxService.createSandbox()
    │           │   └── 调用阿里云 API，创建云端 Sandbox（耗时 5-10秒）
    │           ├── 获取 CDP endpoint
    │           ├── 启动 MCP Server (npx @playwright/mcp)
    │           │   └── 连接到 CDP endpoint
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
            ├── 更新会话 lastAccessAt
            ├── 更新 SandboxInstance lastAccessAt
            └── 刷新 idleExpireAt（延长 1 小时）
```

**关键要点：**
- **首次创建**：用户需要等待 5-10 秒创建 Sandbox，这是不可避免的
- **后续复用**：如果用户在 1 小时内返回，Sandbox 立即可用，无需等待
- **VNC 同步**：通过 SANDBOX_INFO 消息确保前端 VNC 与后端 Sandbox 一致

### 用户长时间无活动：心跳保活机制

**场景：** 用户在 10:00 发送消息后离开，系统需要确保用户在 10:50 返回时 Sandbox 仍然可用

```
定时任务启动 (每 30 分钟执行一次)
    │
    ├── 遍历所有 SandboxInstance
    │
    ├── 检查：isIdleExpiringSoon(threshold=10分钟)
    │   │
    │   └── 示例：用户 user_123 的 Sandbox
    │       ├── 当前时间：10:50
    │       ├── idleExpireAt：11:00（1小时空闲超时）
    │       ├── 剩余时间：10 分钟
    │       └── 判断：10 分钟 < 10 分钟阈值？→ 需要保活
    │
    ├── 发送健康检查请求
    │   ├── GET 请求到 HealthCheckEndpoint
    │   ├── 成功（200 OK）→ 刷新 idleExpireAt = now() + 1小时
    │   │   └── 用户可以在 11:50 之前返回，Sandbox 仍然可用 ✅
    │   └── 失败（超时/错误）→ 标记为 ERROR 状态
    │       └── 下次用户请求时会自动重建
    │
    └── 日志记录：刷新了 N 个实例的过期时间
```

**最佳实践：**
- `keepaliveThreshold`（10 分钟）应该小于 `idleTimeout`（60 分钟）
- 这样可以在用户返回前主动保活，避免用户刚好在超时边界返回时遇到 Sandbox 被销毁
- 如果用户通常在 50-60 分钟间隔后返回，建议将 `keepaliveThreshold` 设置为 15-20 分钟

### 资源清理：及时释放不活跃的 Sandbox

**场景：** 用户长时间未返回，或 Sandbox 达到最大存活时间，需要清理资源

```
定时任务启动 (每 1 分钟执行一次)
    │
    ├── 遍历所有 SandboxInstance
    │
    ├── 检查清理条件
    │   │
    │   ├── 条件1：isMaxLifetimeExpired()
    │   │   └── 示例：Sandbox 创建于 10:00，当前时间 16:01
    │   │       └── 已超过 6 小时最大存活时间 → 需要清理
    │   │
    │   ├── 条件2：isIdleExpired()
    │   │   └── 示例：用户最后访问 10:00，当前时间 11:01
    │   │       └── 已超过 1 小时空闲超时 → 需要清理
    │   │
    │   └── 条件3：status == ERROR/DESTROYED
    │       └── Sandbox 处于错误状态 → 需要清理
    │
    ├── 执行清理操作
    │   ├── 从池中移除 SandboxInstance
    │   ├── 关闭 McpClient
    │   │   └── 终止 npx @playwright/mcp 进程
    │   └── 调用 SandboxService.deleteSandbox()
    │       └── 调用阿里云 API，删除云端 Sandbox 资源
    │
    └── 日志记录：清理了 N 个过期/错误实例
```

**最佳实践：**
- 清理频率（1 分钟）应该足够频繁，避免过期资源占用过久
- 但也不要过于频繁（如每 10 秒），避免不必要的系统开销
- 建议监控清理日志，了解资源使用模式，优化 `idleTimeout` 和 `maxLifetime` 参数

## 会话与 Sandbox 的关系：理解两层生命周期

### 用户场景：会话过期但 Sandbox 仍可用

**场景：** 用户在 10:00 开始对话，10:20 离开，10:51 返回继续对话

```
时间线分析：

10:00 - 用户首次对话
    ├── 创建 Session1 (过期时间：10:30)
    └── 创建 SandboxInstance (空闲超时：11:00，最大存活：16:00)

10:20 - 用户最后一条消息
    ├── Session1 仍然活跃（未超时）
    └── SandboxInstance 更新 lastAccessAt

10:30 - Session1 过期（30 分钟无活动）
    ├── Session1 标记为过期
    └── SandboxInstance 仍然存在（未达到空闲超时）

10:51 - 用户返回，发送新消息
    ├── 系统检测到 Session1 已过期
    ├── 自动创建 Session2（新会话）
    ├── 检查 SandboxInstance：仍然存在且健康 ✅
    └── 复用现有 SandboxInstance（用户无需等待创建）
```

### 设计原则：会话与 Sandbox 解耦

```
┌───────────────────────────────────────────────────────────────┐
│                      用户 A 的完整生命周期                       │
│                                                                │
│  会话层（ChatSession）- 管理对话上下文                          │
│  ┌──────────┐  ┌──────────┐  ┌──────────┐                     │
│  │ Session1 │  │ Session2 │  │ Session3 │                     │
│  │ 10:00    │  │ 10:51    │  │ 11:30    │                     │
│  │ (expired)│  │ (active) │  │ (active) │                     │
│  │ 过期时间  │  │ 过期时间  │  │ 过期时间  │                     │
│  │ 10:30    │  │ 11:21    │  │ 12:00    │                     │
│  └──────────┘  └──────────┘  └──────────┘                     │
│        │             │             │                           │
│        └─────────────┴─────────────┘                           │
│                      │                                         │
│                      ▼                                         │
│  资源层（SandboxInstance）- 管理浏览器环境                      │
│  ┌──────────────────────────────────────────────────────────┐ │
│  │              SandboxInstance (按用户复用)                 │ │
│  │  • 创建时间：10:00                                        │ │
│  │  • 空闲超时：11:00（1小时无活动）                          │ │
│  │  • 最大存活：16:00（6小时）                                │ │
│  │  • 状态：RUNNING                                          │ │
│  │                                                            │ │
│  │  关键：会话过期不影响 Sandbox，新会话自动复用              │ │
│  └──────────────────────────────────────────────────────────┘ │
└───────────────────────────────────────────────────────────────┘
```

**核心设计原则：**

1. **会话过期 ≠ Sandbox 销毁**
   - Session 过期只影响对话上下文（如消息历史）
   - Sandbox 按自己的生命周期独立管理
   - 用户返回时，新 Session 自动复用现有 Sandbox

2. **Sandbox 按用户分配**
   - 每个用户有且仅有一个活跃的 SandboxInstance
   - 多个 Session 可以共享同一个 SandboxInstance
   - 这确保了浏览器状态的连续性

3. **自动复用机制**
   - 新 Session 创建时，优先检查是否有可用的 SandboxInstance
   - 如果存在且健康，直接复用（用户无需等待）
   - 只有在 Sandbox 真正过期/错误时，才创建新实例

4. **资源优化**
   - 通过会话与 Sandbox 解耦，避免频繁创建/销毁 Sandbox
   - 用户可以在多个会话中保持浏览器状态
   - 只有在真正不活跃时才清理资源

## API 使用指南：何时使用哪些接口

### 1. 发起对话（主要接口）

**使用场景：** 用户发送消息，与 AI Agent 对话

```bash
# 发起对话请求（必须携带 X-User-Id 头）
curl -X POST http://localhost:8080/v1/chat/completions \
  -H "Content-Type: application/json" \
  -H "X-User-Id: user_123" \
  -d '{
    "messages": [
      {"role": "user", "content": "打开百度首页"}
    ]
  }'

# 响应：SSE 流
# 1. 首先发送 SANDBOX_INFO（包含 VNC URL）
# 2. 然后发送 AI 响应（THINKING, ASSISTANT, TOOL_CALL 等）
```

**最佳实践：**
- ✅ 这是**主要接口**，前端应该使用这个接口进行所有对话
- ✅ 不要在前端发送消息前调用 `/env_info` 获取 VNC URL
- ✅ VNC URL 应该从 SSE 流的 `SANDBOX_INFO` 消息中获取

### 2. 获取环境信息（调试/监控用）

**使用场景：** 调试、监控、或了解当前 Sandbox 状态

```bash
# 获取用户的浏览器 VNC 地址和 Sandbox 状态
curl http://localhost:8080/env_info \
  -H "X-User-Id: user_123"

# 响应示例
{
  "baseUrl": "wss://xxx.agentrun-data.cn-hangzhou.aliyuncs.com/sandboxes/xxx/ws/livestream?...",
  "runtimeToken": "...",
  "sandboxId": "01XXXXXX",
  "instanceId": "uuid-xxx",
  "status": "RUNNING"
}
```

**最佳实践：**
- ⚠️ **不要**在正常用户流程中使用这个接口
- ✅ 仅用于调试、监控或故障排查
- ⚠️ 如果用于获取 VNC URL，会导致时序问题（见 VNC 同步部分）

### 3. 获取会话信息（可选）

**使用场景：** 了解会话状态，监控会话是否即将过期

```bash
curl http://localhost:8080/session_info \
  -H "X-User-Id: user_123"

# 响应示例
{
  "sessionId": "uuid-xxx",
  "userId": "user_123",
  "turnCount": 5,
  "createdAt": 1234567890000,
  "lastAccessAt": 1234567890000,
  "remainingTime": 1500000,  // 剩余时间（毫秒）
  "active": true,
  "sandboxInstanceId": "uuid-xxx"
}
```

**最佳实践：**
- ✅ 可以用于监控会话状态，但**不是必需的**
- ✅ 会话过期不影响 Sandbox，系统会自动处理
- ⚠️ 不要因为会话过期而阻止用户操作

## 环境变量配置：根据用户使用模式优化

### 必需配置

```bash
# 阿里云认证（必需）
export ALIYUN_ACCESS_KEY_ID="your-access-key"
export ALIYUN_SECRET_KEY_ID="your-secret-key"
export ALIYUN_ACCOUNT_ID="your-account-id"
export AGENTRUN_TEMPLATE_NAME="browser-template"

# AI 模型（必需）
export DASHSCOPE_API_KEY="your-api-key"
```

### 生命周期配置：根据用户行为调整

**默认配置（适合大多数场景）：**

```bash
# Sandbox 生命周期（单位：毫秒）
export SANDBOX_MAX_LIFETIME=21600000      # 6 小时 - 单个 Sandbox 最长存活时间
export SANDBOX_IDLE_TIMEOUT=3600000       # 1 小时 - 空闲超时（无活动则销毁）
export SANDBOX_KEEPALIVE_INTERVAL=1800000 # 30 分钟 - 心跳检查间隔
export SANDBOX_KEEPALIVE_THRESHOLD=600000 # 10 分钟 - 提前保活阈值
export SANDBOX_POOL_MAX_SIZE=5            # 最大并发 Sandbox 数

# 会话配置
export CHAT_SESSION_TIMEOUT=1800000       # 30 分钟 - 会话超时时间
```

**配置建议：**

| 用户使用模式 | 推荐配置 | 说明 |
|------------|---------|------|
| **频繁使用**（用户经常在 30-60 分钟内返回） | `SANDBOX_IDLE_TIMEOUT=5400000` (90分钟) | 延长空闲超时，减少重建频率 |
| **偶尔使用**（用户通常在 1-2 小时后返回） | `SANDBOX_IDLE_TIMEOUT=3600000` (60分钟，默认) | 平衡体验与成本 |
| **很少使用**（用户通常间隔数小时） | `SANDBOX_IDLE_TIMEOUT=1800000` (30分钟) | 及时清理，节省资源 |
| **长时间使用**（用户单次会话 > 2 小时） | `SANDBOX_MAX_LIFETIME=43200000` (12小时) | 延长最大存活时间 |

**配置原则：**
- `keepaliveThreshold` 应该设置为 `idleTimeout` 的 1/3 到 1/2
- 如果用户通常在 50-60 分钟间隔后返回，建议 `keepaliveThreshold` 设置为 15-20 分钟
- `maxPoolSize` 应该根据预期并发用户数设置，避免资源浪费

### 端点配置

```bash
# 阿里云端点配置（可选，默认为预发环境）
export AGENTRUN_API_ENDPOINT="agentrun-pre.cn-hangzhou.aliyuncs.com"      # AgentRun API 端点
export SANDBOX_DATA_ENDPOINT="funagent-data-pre.cn-hangzhou.aliyuncs.com" # Sandbox 数据端点
```

| 环境变量 | 默认值 | 说明 |
|---------|--------|------|
| `AGENTRUN_API_ENDPOINT` | agentrun-pre.cn-hangzhou.aliyuncs.com | AgentRun API 端点，用于创建/查询/删除 Sandbox |
| `SANDBOX_DATA_ENDPOINT` | funagent-data-pre.cn-hangzhou.aliyuncs.com | Sandbox 数据端点，用于 CDP/VNC/健康检查 |

**生产环境切换：**

```bash
# 切换到生产环境
export AGENTRUN_API_ENDPOINT="agentrun.cn-hangzhou.aliyuncs.com"
export SANDBOX_DATA_ENDPOINT="funagent-data.cn-hangzhou.aliyuncs.com"
```

**注意事项：**
- 预发环境和生产环境的端点不同，确保使用正确的端点
- 切换环境后，需要重启应用才能生效

## 端到端最佳实践：确保 Sandbox 始终可用

### 1. 用户标识：确保正确的资源分配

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

**检查清单：**
- ✅ 所有 API 请求都包含 `X-User-Id` 头
- ✅ 用户 ID 在用户登录时获取并持久化
- ✅ 用户登出时清理本地存储的用户 ID

### 2. 会话超时：理解对用户体验的影响

**用户场景：** 用户对话 30 分钟后，会话过期，但 Sandbox 仍然可用

**最佳实践：**

```typescript
// 前端：监控会话状态，但不影响 Sandbox 使用
async function checkSessionStatus() {
  const sessionInfo = await fetch('/session_info', {
    headers: { 'X-User-Id': userId }
  }).then(r => r.json());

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

### 3. 错误处理：优雅处理 Sandbox 不可用的情况

**用户场景：** Sandbox 创建失败、池已满、或 Sandbox 处于错误状态

**最佳实践：**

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
        
        // Sandbox 池已满
        if (error.message?.includes('Sandbox 池已满')) {
          showError('系统繁忙，请稍后重试');
          await sleep(5000); // 等待 5 秒后重试
          continue;
        }
        
        // Sandbox 创建失败
        if (error.message?.includes('Sandbox 创建失败')) {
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

**错误处理策略：**
- **Sandbox 池已满**：提示用户稍后重试，系统会自动清理过期资源
- **Sandbox 创建失败**：自动重试，通常是由于临时网络问题
- **Sandbox 错误状态**：系统会自动重建，用户无需手动操作

### 4. VNC 与 Agent Sandbox 同步：确保用户看到正确的浏览器状态（关键实践）

**问题场景：** 用户看到 VNC 画面显示的是旧 Sandbox，但 Agent 实际操作的是新 Sandbox，导致用户困惑

**根本原因：**
1. 前端在发送消息前调用 `/env_info` 获取 VNC URL
2. 后端在处理 chat 请求时可能触发 Sandbox 重建（不健康或过期）
3. 时序问题：前端已连接旧 Sandbox 的 VNC，但后端使用的是新 Sandbox

**解决方案：** 后端在 SSE 流的**最开头**发送 `SANDBOX_INFO` 消息，前端据此更新 VNC 连接

**完整数据流程：**

```
用户点击发送按钮
    │
    ├── 1. 前端发送 POST /v1/chat/completions
    │       └── 不调用 /env_info（避免时序问题）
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
            ├── VNC 画面：显示 Agent 操作的浏览器 ✅
            └── 消息列表：显示对话内容 ✅
```

**后端实现（ChatController.java）：**

```java
// 构建 SANDBOX_INFO 事件
private String buildSandboxInfoEvent(SandboxInstance instance) {
    Map<String, Object> delta = new HashMap<>();
    delta.put("content", "");
    delta.put("messageType", "SANDBOX_INFO");
    
    if (instance != null && instance.getSandbox() != null) {
        delta.put("sandboxId", instance.getSandbox().getSandboxId());
        delta.put("instanceId", instance.getInstanceId());
        delta.put("vncUrl", instance.getSandbox().getEndpoint().GetVNCEndpoint());
    }
    // ... 构建完整 SSE 响应格式
    return buildSSEJson(delta);
}

// 在 chat SSE 流开头发送
public Flux<String> streamChatCompletions(
    @RequestHeader("X-User-Id") String userId,
    @RequestBody ChatRequest request
) {
    // 1. 获取/创建 SandboxInstance（可能触发重建）
    SandboxInstance currentInstance = sandboxManager.getOrCreateInstance(userId);
    
    // 2. 首先发送 SANDBOX_INFO（确保前端 VNC 同步）
    String sandboxInfoJson = buildSandboxInfoEvent(currentInstance);
    
    // 3. 然后发送 AI 响应
    return Flux.just(sandboxInfoJson)  // 首先发送 Sandbox 信息
        .concatWith(agent.chat(userId, sessionId, messages)
            // ... 其余 chat 逻辑
        );
}
```

**前端实现（App.tsx）：**

```typescript
// 处理 SSE 消息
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

**关键注意事项：**

1. **不要在前端发送消息前调用 `/env_info`**
   - 这会导致时序问题：前端获取的是旧 Sandbox 的 VNC URL
   - 后端可能重建 Sandbox，导致前端连接错误的 VNC

2. **VNC URL 应该完全通过 SSE 流的 `SANDBOX_INFO` 消息来更新**
   - 这是唯一可靠的同步机制
   - 确保前端 VNC 与后端 Sandbox 始终一致

3. **`SANDBOX_INFO` 消息只发送一次（在 SSE 流开头）**
   - 每次对话请求都会发送一次
   - 前端收到后立即更新，无需等待其他消息

4. **前端应该优雅处理 VNC 连接切换**
   - 断开旧连接，建立新连接
   - 显示加载状态，避免用户困惑

### 5. 监控与告警：及时发现 Sandbox 可用性问题

**监控指标：**

| 指标 | 说明 | 告警阈值 | 用户影响 |
|------|------|---------|---------|
| **Sandbox 池使用率** | 当前数量 / maxPoolSize | > 80% | 新用户可能无法创建 Sandbox |
| **心跳保活失败率** | 失败次数 / 总次数 | > 10% | 用户返回时 Sandbox 可能已过期 |
| **Sandbox 创建失败率** | 失败次数 / 总次数 | > 5% | 用户首次对话需要等待更久 |
| **Sandbox 平均创建时间** | 从请求到就绪的时间 | > 15秒 | 用户体验下降 |
| **空闲超时清理频率** | 每小时清理的实例数 | 异常波动 | 可能 idleTimeout 设置不当 |

**监控实现示例：**

```java
// 在 SandboxManager 中添加监控指标
@Component
public class SandboxManagerImpl implements SandboxManager {
    
    private final MeterRegistry meterRegistry;
    
    // 记录 Sandbox 创建
    public SandboxInstance createInstance(String userId) {
        Timer.Sample sample = Timer.start(meterRegistry);
        try {
            SandboxInstance instance = doCreateInstance(userId);
            meterRegistry.counter("sandbox.create.success").increment();
            return instance;
        } catch (Exception e) {
            meterRegistry.counter("sandbox.create.failure").increment();
            throw e;
        } finally {
            sample.stop(meterRegistry.timer("sandbox.create.duration"));
        }
    }
    
    // 记录心跳保活
    public void keepAlive() {
        int successCount = 0;
        int failureCount = 0;
        
        for (SandboxInstance instance : instances.values()) {
            if (isIdleExpiringSoon(instance)) {
                try {
                    refreshIdleExpireAt(instance);
                    successCount++;
                } catch (Exception e) {
                    failureCount++;
                }
            }
        }
        
        meterRegistry.counter("sandbox.keepalive.success").increment(successCount);
        meterRegistry.counter("sandbox.keepalive.failure").increment(failureCount);
    }
}
```

## 故障排查：从用户问题到根本原因

### 用户问题：Sandbox 不可用

**症状：** 用户反馈"浏览器无法操作"或"页面一直加载"

**排查步骤：**

1. **检查 Sandbox 状态**
   ```bash
   # 查看用户当前的 Sandbox 信息
   curl http://localhost:8080/env_info \
     -H "X-User-Id: user_123"
   
   # 检查返回的 status 字段
   # - RUNNING: 正常
   # - ERROR: 错误状态，需要重建
   # - DESTROYED: 已销毁
   ```

2. **检查 Sandbox 创建日志**
   ```bash
   # 查看应用日志
   grep "Sandbox 创建失败" application.log
   grep "Sandbox 池已满" application.log
   ```

3. **检查心跳保活日志**
   ```bash
   # 查看心跳保活是否成功
   grep "keepAlive" application.log | tail -20
   ```

### 常见问题与解决方案

#### 1. Sandbox 创建失败

**用户表现：** 首次对话等待很久，最终提示错误

**可能原因：**
- 阿里云认证信息错误
- 账号配额不足
- 网络连接问题

**排查步骤：**
```bash
# 1. 检查环境变量
echo $ALIYUN_ACCESS_KEY_ID
echo $ALIYUN_SECRET_KEY_ID
echo $ALIYUN_ACCOUNT_ID

# 2. 检查阿里云 API 调用日志
grep "createSandbox" application.log | tail -10

# 3. 手动测试创建 Sandbox
curl -X POST https://agentrun-pre.cn-hangzhou.aliyuncs.com/api/v1/sandboxes \
  -H "Authorization: ..." \
  -d '{"templateName": "browser-template"}'
```

**解决方案：**
- 验证阿里云认证信息是否正确
- 检查账号配额是否充足
- 检查网络连接和防火墙设置

#### 2. MCP Server 启动失败

**用户表现：** Sandbox 创建成功，但 Agent 无法操作浏览器

**可能原因：**
- Node.js 环境未安装
- npx 命令不可用
- CDP endpoint 连接失败

**排查步骤：**
```bash
# 1. 检查 Node.js 环境
node --version
npm --version
npx --version

# 2. 检查 MCP Server 进程
ps aux | grep "playwright/mcp"

# 3. 查看应用日志
grep "MCP Server" application.log | tail -20
```

**解决方案：**
- 确保 Node.js 环境已安装（建议 v18+）
- 确保 npx 可用
- 检查 CDP endpoint 是否正确且可访问

#### 3. 心跳保活失败

**用户表现：** 用户返回时发现 Sandbox 已过期，需要重新创建

**可能原因：**
- 网络连接问题
- HealthCheckEndpoint 不可访问
- Sandbox 已真正失效

**排查步骤：**
```bash
# 1. 检查心跳保活日志
grep "keepAlive" application.log | grep "失败" | tail -10

# 2. 手动测试健康检查端点
curl -X GET "https://xxx.agentrun-data.cn-hangzhou.aliyuncs.com/sandboxes/xxx/health"

# 3. 检查网络连接
ping agentrun-data-pre.cn-hangzhou.aliyuncs.com
```

**解决方案：**
- 检查网络连接和防火墙设置
- 验证 HealthCheckEndpoint 是否可访问
- 如果 Sandbox 真正失效，系统会自动重建（无需手动干预）

#### 4. 会话丢失但 Sandbox 仍可用

**用户表现：** 用户返回时发现对话历史丢失，但浏览器状态保持

**说明：** 这是**正常行为**，不是故障

**原因：**
- 会话超时（30 分钟无活动）导致对话上下文丢失
- 但 Sandbox 按自己的生命周期管理，仍然可用

**用户影响：**
- 对话历史丢失（这是预期的）
- 浏览器状态保持（这是设计的优势）

**无需处理：** 系统会自动创建新会话并复用 Sandbox

#### 5. VNC 画面与 Agent 操作不一致

**用户表现：** 用户看到 VNC 显示的是旧页面，但 Agent 操作的是新页面

**原因：** 前端 VNC 连接与后端 Sandbox 不同步

**排查步骤：**
```bash
# 1. 检查 SSE 流是否发送了 SANDBOX_INFO
# 在浏览器开发者工具中查看 Network -> EventStream

# 2. 检查前端是否正确处理 SANDBOX_INFO
# 在浏览器控制台查看日志
console.log("Received SANDBOX_INFO, updating VNC URL:", ...)
```

**解决方案：**
- 确保后端在 SSE 流开头发送 `SANDBOX_INFO` 消息
- 确保前端正确处理 `SANDBOX_INFO` 并更新 VNC 连接
- 不要在前端发送消息前调用 `/env_info`

## 文件结构

```
io.agentscope.browser/
├── agent/
│   └── AgentscopeBrowserUseAgent.java    # Agent 实现
├── controller/
│   └── ChatController.java               # REST 控制器
├── domain/
│   ├── ChatSession.java                  # 会话实体
│   ├── Sandbox.java                      # Sandbox 实体
│   ├── SandboxInstance.java              # Sandbox + MCP 组合类
│   ├── SandboxInstanceStatus.java        # 状态枚举
│   └── SandboxPoolStats.java             # 统计信息
├── manager/
│   ├── ChatSessionManager.java           # 会话管理接口
│   ├── SandboxManager.java               # Sandbox 管理接口
│   └── impl/
│       ├── ChatSessionManagerImpl.java   # 会话管理实现
│       └── SandboxManagerImpl.java       # Sandbox 管理实现
└── service/
    ├── SandboxService.java               # Sandbox 服务接口
    ├── SandboxEndpoint.java              # 端点工具类
    └── impl/
        └── SandboxServiceImpl.java       # 阿里云 API 集成

io.agentscope.configuration/
└── AppConfig.java                        # 应用配置（环境变量）
```

## 总结：保证 Sandbox 一直可用的关键要点

### 核心原则

1. **会话与 Sandbox 解耦**
   - 会话过期不影响 Sandbox 可用性
   - 新会话自动复用现有 Sandbox
   - 用户无需等待 Sandbox 创建（如果已存在）

2. **主动保活机制**
   - 定时心跳检查，在空闲超时前主动刷新
   - 避免用户在超时边界返回时遇到 Sandbox 被销毁
   - 根据用户使用模式调整 `keepaliveThreshold`

3. **VNC 同步机制**
   - 后端在 SSE 流开头发送 `SANDBOX_INFO` 消息
   - 前端据此更新 VNC 连接，确保显示正确的浏览器状态
   - 不要在前端发送消息前调用 `/env_info`

4. **资源及时清理**
   - 定时清理过期/错误的 Sandbox，避免资源浪费
   - 根据用户使用模式优化 `idleTimeout` 和 `maxLifetime`
   - 监控资源使用情况，动态调整配置

### 端到端检查清单

**前端开发：**
- ✅ 所有 API 请求都包含 `X-User-Id` 头
- ✅ 从 SSE 流的 `SANDBOX_INFO` 消息获取 VNC URL
- ✅ 不要在前端发送消息前调用 `/env_info`
- ✅ 优雅处理 Sandbox 创建失败和池已满的情况

**后端开发：**
- ✅ 在 SSE 流开头发送 `SANDBOX_INFO` 消息
- ✅ 确保心跳保活机制正常工作
- ✅ 及时清理过期/错误的 Sandbox
- ✅ 监控 Sandbox 池使用率和创建/销毁频率

**运维配置：**
- ✅ 根据用户使用模式优化生命周期参数
- ✅ 设置合适的 `maxPoolSize`，避免资源浪费
- ✅ 监控关键指标，及时发现和解决问题
- ✅ 确保网络连接和阿里云 API 可访问

### 用户场景验证

**场景1：用户首次对话**
- ✅ Sandbox 创建成功（5-10 秒）
- ✅ VNC 画面正确显示
- ✅ Agent 可以操作浏览器

**场景2：用户持续对话（30 分钟内）**
- ✅ 复用现有 Sandbox（无需等待）
- ✅ 浏览器状态保持
- ✅ VNC 画面与 Agent 操作一致

**场景3：用户返回（30 分钟 - 1 小时）**
- ✅ 会话过期，但 Sandbox 仍然可用
- ✅ 新会话自动创建并复用 Sandbox
- ✅ 用户无需等待，浏览器状态保持

**场景4：用户长时间无活动（> 1 小时）**
- ✅ Sandbox 被清理，释放资源
- ✅ 用户返回时自动创建新 Sandbox
- ✅ 系统资源得到有效利用

通过遵循以上最佳实践，我们可以确保 Sandbox 在用户需要时始终可用，同时有效控制资源成本。

