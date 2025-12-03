# Sandbox + MCP Server 统一管理设计文档

## 概述

本文档描述了 Sandbox（云端浏览器沙箱）和 MCP Server（Playwright MCP）的统一生命周期管理机制。该机制支持单用户多会话场景，确保用户对话期间浏览器资源始终可用。

## 架构设计

### 整体架构

```
┌────────────────────────────────────────────────────────────────────┐
│                         ChatController                              │
│                      (接收用户请求，X-User-Id)                        │
│                              │                                      │
│                              ▼                                      │
│                     ChatSessionManager                              │
│              (会话管理：超时检测、新建/复用会话)                        │
│                              │                                      │
│                              ▼                                      │
│  ┌──────────────────────────────────────────────────────────────┐  │
│  │                      SandboxManager                           │  │
│  │  ┌────────────────────────────────────────────────────────┐  │  │
│  │  │              SandboxInstance (用户A)                    │  │  │
│  │  │  ┌─────────────┐  ┌─────────────┐  ┌───────────────┐  │  │  │
│  │  │  │   Sandbox   │─▶│  McpClient  │  │   Metadata    │  │  │  │
│  │  │  │ (云端资源)   │  │(Playwright) │  │  userId       │  │  │  │
│  │  │  │ cdpEndpoint │  │  process    │  │  timestamps   │  │  │  │
│  │  │  └─────────────┘  └─────────────┘  └───────────────┘  │  │  │
│  │  └────────────────────────────────────────────────────────┘  │  │
│  │                                                               │  │
│  │  定时任务: keepAlive (30min) / cleanup (1min)                 │  │
│  └──────────────────────────────────────────────────────────────┘  │
└────────────────────────────────────────────────────────────────────┘
```

### 核心组件

| 组件 | 职责 |
|------|------|
| **ChatController** | 接收 HTTP 请求，识别用户，协调会话和资源 |
| **ChatSessionManager** | 管理用户会话生命周期，超时检测 |
| **SandboxManager** | 管理 SandboxInstance 池，心跳保活，过期清理 |
| **SandboxInstance** | 组合类，封装 Sandbox + McpClient |
| **SandboxService** | 与阿里云 AgentRun API 交互 |

## 生命周期管理

### 时间约束

| 参数 | 默认值 | 说明 | 环境变量 |
|------|--------|------|----------|
| maxLifetime | 6 小时 | Sandbox 最大存活时间 | `SANDBOX_MAX_LIFETIME` |
| idleTimeout | 1 小时 | 空闲超时（无请求则销毁） | `SANDBOX_IDLE_TIMEOUT` |
| keepaliveInterval | 30 分钟 | 心跳检查间隔 | `SANDBOX_KEEPALIVE_INTERVAL` |
| keepaliveThreshold | 10 分钟 | 提前刷新阈值 | `SANDBOX_KEEPALIVE_THRESHOLD` |
| sessionTimeout | 30 分钟 | 会话超时时间 | `CHAT_SESSION_TIMEOUT` |
| maxPoolSize | 5 | 最大实例数 | `SANDBOX_POOL_MAX_SIZE` |

### 完整生命周期流程

```
用户首次对话
    │
    ├── 1. ChatController 接收请求
    │       └── 从 X-User-Id 头获取用户 ID
    │
    ├── 2. ChatSessionManager.getOrCreateSession()
    │       ├── 检查用户是否有活跃会话
    │       ├── 会话存在且未过期 → 复用
    │       └── 否则 → 创建新会话
    │
    ├── 3. SandboxManager.getOrCreateInstance()
    │       ├── 检查用户是否有 SandboxInstance
    │       │
    │       ├── 存在且健康 → 复用
    │       │   ├── 更新 lastAccessAt
    │       │   └── 刷新 idleExpireAt
    │       │
    │       └── 不存在/不健康 → 创建新实例
    │           ├── 调用 SandboxService.createSandbox()
    │           ├── 获取 CDP endpoint
    │           ├── 启动 MCP Server (npx @playwright/mcp)
    │           └── 返回 SandboxInstance
    │
    ├── 4. 执行对话
    │       └── Agent 使用 McpClient 操作浏览器
    │
    └── 5. 请求完成
            └── 更新会话和实例活动时间
```

### 心跳保活流程

```
定时任务 (每 30 分钟)
    │
    ├── 遍历所有 SandboxInstance
    │
    ├── 检查 isIdleExpiringSoon(threshold=10min)
    │   │
    │   └── 距离空闲超时 < 10 分钟
    │       │
    │       └── 发送健康检查请求
    │           ├── GET 请求到 HealthCheckEndpoint
    │           ├── 成功 → 刷新 idleExpireAt
    │           └── 失败 → 标记为 ERROR 状态
    │
    └── 日志记录刷新的实例数量
```

### 过期清理流程

```
定时任务 (每 1 分钟)
    │
    ├── 遍历所有 SandboxInstance
    │
    ├── 检查清理条件
    │   ├── isMaxLifetimeExpired() → 超过 6 小时
    │   └── status == ERROR/DESTROYED
    │
    ├── 需要清理
    │   ├── 从池中移除
    │   ├── 关闭 McpClient (终止 npx 进程)
    │   └── 调用 SandboxService.deleteSandbox()
    │
    └── 日志记录清理的实例数量
```

## 会话管理

### Session 与 Sandbox 的关系

```
┌───────────────────────────────────────────────────────────────┐
│                      用户 A                                    │
│                                                                │
│  ┌──────────┐  ┌──────────┐  ┌──────────┐                     │
│  │ Session1 │  │ Session2 │  │ Session3 │  (会话层)            │
│  │ 10:00    │  │ 10:45    │  │ 11:30    │  ← 30min 超时后      │
│  │ (expired)│  │ (expired)│  │ (active) │    自动新建          │
│  └──────────┘  └──────────┘  └──────────┘                     │
│        │             │             │                           │
│        └─────────────┴─────────────┘                           │
│                      │                                         │
│                      ▼                                         │
│  ┌──────────────────────────────────────────────────────────┐ │
│  │              SandboxInstance (复用)                       │ │
│  │  Sandbox + McpClient                                      │ │
│  │  创建于 10:00，可存活至 16:00                              │ │
│  └──────────────────────────────────────────────────────────┘ │
└───────────────────────────────────────────────────────────────┘
```

**核心设计原则：**
- Session 过期只影响会话状态，不影响 Sandbox
- Sandbox 按用户分配，独立管理生命周期
- 新 Session 自动复用现有 Sandbox
- 只有 Sandbox 真正过期/销毁才重建

## API 使用指南

### 发起对话

```bash
# 发起对话请求（需要携带 X-User-Id 头）
curl -X POST http://localhost:8080/v1/chat/completions \
  -H "Content-Type: application/json" \
  -H "X-User-Id: user_123" \
  -d '{
    "messages": [
      {"role": "user", "content": "打开百度首页"}
    ]
  }'
```

### 获取环境信息

```bash
# 获取用户的浏览器 VNC 地址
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

### 获取会话信息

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
  "remainingTime": 1500000,
  "active": true,
  "sandboxInstanceId": "uuid-xxx"
}
```

## 环境变量配置

```bash
# 阿里云认证
export ALIYUN_ACCESS_KEY_ID="your-access-key"
export ALIYUN_SECRET_KEY_ID="your-secret-key"
export ALIYUN_ACCOUNT_ID="your-account-id"
export AGENTRUN_TEMPLATE_NAME="browser-template"

# 阿里云端点配置（可选，默认为预发环境）
export AGENTRUN_API_ENDPOINT="agentrun-pre.cn-hangzhou.aliyuncs.com"      # AgentRun API 端点
export SANDBOX_DATA_ENDPOINT="funagent-data-pre.cn-hangzhou.aliyuncs.com" # Sandbox 数据端点

# Sandbox 生命周期（单位：毫秒）
export SANDBOX_MAX_LIFETIME=21600000      # 6 小时
export SANDBOX_IDLE_TIMEOUT=3600000       # 1 小时
export SANDBOX_KEEPALIVE_INTERVAL=1800000 # 30 分钟
export SANDBOX_KEEPALIVE_THRESHOLD=600000 # 10 分钟
export SANDBOX_EXPIRING_THRESHOLD=300000  # 5 分钟
export SANDBOX_POOL_MAX_SIZE=5

# 会话配置
export CHAT_SESSION_TIMEOUT=1800000       # 30 分钟

# AI 模型
export DASHSCOPE_API_KEY="your-api-key"
```

### 端点配置说明

| 环境变量 | 默认值 | 说明 |
|---------|--------|------|
| `AGENTRUN_API_ENDPOINT` | agentrun-pre.cn-hangzhou.aliyuncs.com | AgentRun API 端点，用于创建/查询/删除 Sandbox |
| `SANDBOX_DATA_ENDPOINT` | funagent-data-pre.cn-hangzhou.aliyuncs.com | Sandbox 数据端点，用于 CDP/VNC/健康检查 |

**生产环境切换示例：**
```bash
# 切换到生产环境
export AGENTRUN_API_ENDPOINT="agentrun.cn-hangzhou.aliyuncs.com"
export SANDBOX_DATA_ENDPOINT="funagent-data.cn-hangzhou.aliyuncs.com"
```

## 最佳实践

### 1. 用户标识

始终在请求中携带 `X-User-Id` 头：

```java
// 前端示例
fetch('/v1/chat/completions', {
  method: 'POST',
  headers: {
    'Content-Type': 'application/json',
    'X-User-Id': currentUserId  // 使用登录用户 ID
  },
  body: JSON.stringify({ messages: [...] })
});
```

### 2. 会话超时处理

当会话超时（30 分钟无活动）后，系统会自动创建新会话。前端可以通过 `/session_info` 接口检测：

```javascript
// 检查会话是否过期
const sessionInfo = await fetch('/session_info', {
  headers: { 'X-User-Id': userId }
}).then(r => r.json());

if (sessionInfo.remainingTime < 60000) {
  // 会话即将过期，提示用户
  showWarning('会话即将过期，请继续对话以保持会话');
}
```

### 3. 错误处理

当 Sandbox 不可用时，系统会自动重建。但如果池已满，会返回错误：

```javascript
try {
  const response = await fetch('/v1/chat/completions', ...);
  // 处理响应
} catch (error) {
  if (error.message.includes('Sandbox 池已满')) {
    // 提示用户稍后重试
    showError('系统繁忙，请稍后重试');
  }
}
```

### 4. VNC 与 Agent Sandbox 同步（重要）

**问题背景：** 前端 VNC 连接的 Sandbox 和 Agent 实际使用的 Sandbox 可能不一致。这是因为：
- 前端在发送消息前调用 `/env_info` 获取 VNC URL
- 后端在处理 chat 请求时可能触发 Sandbox 重建（不健康或过期）
- 导致用户看到的 VNC 画面和 Agent 操作的浏览器不是同一个

**解决方案：** 后端在 SSE 流的**最开头**发送 `SANDBOX_INFO` 消息，包含当前正在使用的 Sandbox 信息，前端据此更新 VNC 连接。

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
    // ... 构建完整响应
}

// 在 chat SSE 流开头发送
public Flux<String> streamChatCompletions(...) {
    SandboxInstance currentInstance = sandboxManager.getOrCreateInstance(userId);
    String sandboxInfoJson = buildSandboxInfoEvent(currentInstance);
    
    return Flux.just(sandboxInfoJson)  // 首先发送 Sandbox 信息
        .concatWith(agent.chat(userId, sessionId, messages)
            // ... 其余 chat 逻辑
        );
}
```

**前端实现（App.tsx）：**

```typescript
// 处理 SSE 消息时，优先处理 SANDBOX_INFO
if (messageType === "SANDBOX_INFO") {
  const newVncUrl = delta.vncUrl;
  if (newVncUrl) {
    const baseVncPath = '/vnc/vnc_lite.html';
    const encodedBaseUrl = encodeURIComponent(newVncUrl);
    const constructedVncUrl = `${baseVncPath}?baseUrl=${encodedBaseUrl}`;
    console.log("Received SANDBOX_INFO, updating VNC URL:", newVncUrl);
    setVncUrl(constructedVncUrl);  // 立即更新 VNC 连接
  }
  continue; // 不需要更新消息列表
}
```

**数据流程（修复后）：**

```
1. 用户发送消息
   ↓
2. 后端接收请求，获取/创建 SandboxInstance
   ↓
3. 后端首先发送 SANDBOX_INFO 消息（包含当前 Sandbox 的 VNC URL）
   ↓
4. 前端收到 SANDBOX_INFO，立即更新 VNC 连接
   ↓
5. 后端继续发送 AI 响应（THINKING, ASSISTANT, TOOL_CALL 等）
   ↓
6. 前端显示的 VNC 和 Agent 操作的 Sandbox 保证是同一个 ✅
```

**注意事项：**
- 不要在前端发送消息前调用 `/env_info`，这会导致时序问题
- VNC URL 应该完全通过 SSE 流的 `SANDBOX_INFO` 消息来更新
- `SANDBOX_INFO` 消息只发送一次（在 SSE 流开头），前端收到后立即更新

### 5. 监控建议

建议监控以下指标：
- Sandbox 池使用率（当前数量 / maxPoolSize）
- 心跳保活成功/失败率
- Sandbox 创建/销毁频率
- 会话超时率

## 故障排查

### 常见问题

1. **Sandbox 创建失败**
   - 检查阿里云认证信息是否正确
   - 检查账号配额是否充足

2. **MCP Server 启动失败**
   - 确保 Node.js 环境已安装
   - 确保 npx 可用
   - 检查 CDP endpoint 是否正确

3. **心跳保活失败**
   - 检查网络连接
   - 检查 HealthCheckEndpoint 是否可访问

4. **会话丢失**
   - 检查是否超过 30 分钟无活动
   - 检查 X-User-Id 是否一致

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

