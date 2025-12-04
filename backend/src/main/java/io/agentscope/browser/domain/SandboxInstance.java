/*
 * Copyright 2025 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.agentscope.browser.domain;

import io.agentscope.core.tool.mcp.McpClientBuilder;
import io.agentscope.core.tool.mcp.McpClientWrapper;
import lombok.Getter;
import lombok.Setter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;

/**
 * Sandbox 实例组合类
 * 
 * 封装 Sandbox（云端资源）和 McpClient（Playwright MCP Server）
 * 两者具有相同的生命周期，一起创建、一起销毁
 */
@Getter
public class SandboxInstance {
    
    private static final Logger logger = LoggerFactory.getLogger(SandboxInstance.class);
    
    /**
     * 实例唯一标识
     */
    private final String instanceId;
    
    /**
     * 用户 ID
     */
    private final String userId;
    
    /**
     * Sandbox 云端资源
     */
    private final Sandbox sandbox;
    
    /**
     * MCP Client（Playwright MCP Server 连接）
     */
    @Setter
    private McpClientWrapper mcpClient;
    
    /**
     * 创建时间戳（毫秒）
     */
    private final Long createdAt;
    
    /**
     * 最后访问时间戳（毫秒）
     */
    @Setter
    private Long lastAccessAt;
    
    /**
     * 空闲过期时间戳（毫秒）
     * 基于 idleTimeout 计算
     */
    @Setter
    private Long idleExpireAt;
    
    /**
     * 最大存活过期时间戳（毫秒）
     * 基于 maxLifetime 计算
     */
    private final Long maxLifetimeExpireAt;
    
    /**
     * 实例状态
     */
    @Setter
    private SandboxInstanceStatus status;
    
    /**
     * 私有构造函数，使用静态工厂方法创建
     */
    private SandboxInstance(String userId, Sandbox sandbox, long idleTimeout, long maxLifetime) {
        this.instanceId = UUID.randomUUID().toString();
        this.userId = userId;
        this.sandbox = sandbox;
        this.createdAt = System.currentTimeMillis();
        this.lastAccessAt = this.createdAt;
        this.idleExpireAt = this.createdAt + idleTimeout;
        this.maxLifetimeExpireAt = this.createdAt + maxLifetime;
        this.status = SandboxInstanceStatus.CREATING;
    }
    
    /**
     * 创建 SandboxInstance
     * 
     * 同步创建 Sandbox 和启动 MCP Server
     *
     * @param userId 用户 ID
     * @param sandbox 已创建的 Sandbox 资源
     * @param idleTimeout 空闲超时时间（毫秒）
     * @param maxLifetime 最大存活时间（毫秒）
     * @return SandboxInstance 实例
     */
    public static SandboxInstance create(String userId, Sandbox sandbox, long idleTimeout, long maxLifetime) {
        logger.info("创建 SandboxInstance: userId={}, sandboxId={}", userId, sandbox.getSandboxId());
        
        SandboxInstance instance = new SandboxInstance(userId, sandbox, idleTimeout, maxLifetime);
        
        try {
            // 获取 CDP endpoint
            String cdpEndpoint = sandbox.getEndpoint().GetCDPEndpoint();
            logger.info("CDP Endpoint: {}", cdpEndpoint);
            
            // 启动 MCP Server
            McpClientWrapper mcpClient = startMcpServer(userId, cdpEndpoint);
            instance.setMcpClient(mcpClient);
            instance.setStatus(SandboxInstanceStatus.RUNNING);
            
            logger.info("SandboxInstance 创建成功: instanceId={}, userId={}", instance.getInstanceId(), userId);
            
        } catch (Exception e) {
            logger.error("创建 MCP Server 失败: userId={}", userId, e);
            instance.setStatus(SandboxInstanceStatus.ERROR);
            throw new RuntimeException("创建 MCP Server 失败", e);
        }
        
        return instance;
    }
    
    /**
     * 启动 MCP Server（Playwright MCP）
     *
     * @param userId 用户 ID（用于命名）
     * @param cdpEndpoint CDP 端点地址
     * @return McpClientWrapper
     */
    private static McpClientWrapper startMcpServer(String userId, String cdpEndpoint) throws Exception {
        logger.info("启动 MCP Server: userId={}, cdpEndpoint={}", userId, cdpEndpoint);
        
        String command = "npx";
        String[] args = new String[] {
                "@playwright/mcp@latest",
                "--cdp-endpoint=" + cdpEndpoint
        };
        
        McpClientWrapper client = McpClientBuilder.create("mcp-" + userId)
                .stdioTransport(command, args)
                .buildAsync()
                .block();
        
        logger.info("MCP Server 启动成功: userId={}", userId);
        return client;
    }
    
    /**
     * 刷新空闲超时时间
     *
     * @param idleTimeout 空闲超时时间（毫秒）
     */
    public void refreshIdleTimeout(long idleTimeout) {
        this.lastAccessAt = System.currentTimeMillis();
        this.idleExpireAt = this.lastAccessAt + idleTimeout;
        
        if (this.status == SandboxInstanceStatus.IDLE) {
            this.status = SandboxInstanceStatus.RUNNING;
        }
        
        logger.debug("刷新空闲超时: instanceId={}, idleExpireAt={}", instanceId, idleExpireAt);
    }
    
    /**
     * 更新最后访问时间
     */
    public void updateLastAccess() {
        this.lastAccessAt = System.currentTimeMillis();
    }
    
    /**
     * 检查是否即将空闲过期
     *
     * @param thresholdMillis 提前阈值（毫秒）
     * @return 是否即将过期
     */
    public boolean isIdleExpiringSoon(long thresholdMillis) {
        return (idleExpireAt - System.currentTimeMillis()) < thresholdMillis;
    }
    
    /**
     * 检查是否已空闲过期
     *
     * @return 是否已过期
     */
    public boolean isIdleExpired() {
        return System.currentTimeMillis() > idleExpireAt;
    }
    
    /**
     * 检查是否即将达到最大存活时间
     *
     * @param thresholdMillis 提前阈值（毫秒）
     * @return 是否即将过期
     */
    public boolean isMaxLifetimeExpiringSoon(long thresholdMillis) {
        return (maxLifetimeExpireAt - System.currentTimeMillis()) < thresholdMillis;
    }
    
    /**
     * 检查是否已超过最大存活时间
     *
     * @return 是否已过期
     */
    public boolean isMaxLifetimeExpired() {
        return System.currentTimeMillis() > maxLifetimeExpireAt;
    }
    
    /**
     * 检查实例是否健康可用
     *
     * @return 是否健康
     */
    public boolean isHealthy() {
        // 状态检查
        if (status != SandboxInstanceStatus.RUNNING && status != SandboxInstanceStatus.IDLE) {
            return false;
        }
        
        // 未过期检查
        if (isMaxLifetimeExpired()) {
            return false;
        }
        
        // MCP Client 可用性检查
        if (mcpClient == null) {
            return false;
        }
        
        return true;
    }
    
    /**
     * 销毁实例
     * 
     * 关闭 MCP Server 连接（子进程会自动终止）
     */
    public void destroy() {
        logger.info("销毁 SandboxInstance: instanceId={}, userId={}", instanceId, userId);
        
        this.status = SandboxInstanceStatus.DESTROYING;
        
        try {
            // 关闭 MCP Client
            if (mcpClient != null) {
                logger.info("关闭 MCP Client: instanceId={}", instanceId);
                mcpClient.close();
                mcpClient = null;
            }
            
            this.status = SandboxInstanceStatus.DESTROYED;
            logger.info("SandboxInstance 销毁完成: instanceId={}", instanceId);
            
        } catch (Exception e) {
            logger.error("销毁 SandboxInstance 时发生异常: instanceId={}", instanceId, e);
            this.status = SandboxInstanceStatus.ERROR;
        }
    }
    
    /**
     * 获取剩余空闲时间（毫秒）
     *
     * @return 剩余时间，负数表示已过期
     */
    public long getRemainingIdleTime() {
        return idleExpireAt - System.currentTimeMillis();
    }
    
    /**
     * 获取剩余最大存活时间（毫秒）
     *
     * @return 剩余时间，负数表示已过期
     */
    public long getRemainingMaxLifetime() {
        return maxLifetimeExpireAt - System.currentTimeMillis();
    }
    
    @Override
    public String toString() {
        return "SandboxInstance{" +
                "instanceId='" + instanceId + '\'' +
                ", userId='" + userId + '\'' +
                ", sandboxId='" + (sandbox != null ? sandbox.getSandboxId() : "null") + '\'' +
                ", status=" + status +
                ", createdAt=" + createdAt +
                ", lastAccessAt=" + lastAccessAt +
                ", remainingIdleTime=" + getRemainingIdleTime() + "ms" +
                ", remainingMaxLifetime=" + getRemainingMaxLifetime() + "ms" +
                '}';
    }
}

