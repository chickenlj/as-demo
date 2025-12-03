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

package io.agentscope.browser.manager;

import io.agentscope.browser.domain.SandboxInstance;
import io.agentscope.browser.domain.SandboxPoolStats;
import io.agentscope.core.tool.mcp.McpClientWrapper;

/**
 * Sandbox 管理器接口
 *
 * 负责统一管理 Sandbox 和 MCP Server 的生命周期，提供以下功能：
 * 1. 根据用户 ID 管理 SandboxInstance（Sandbox + MCP Server）
 * 2. 自动管理资源生命周期（心跳保活、过期清理）
 * 3. 支持单用户多会话场景（会话过期后 Sandbox 可复用）
 * 4. 异步删除已过期的资源
 */
public interface SandboxManager {

    /**
     * 获取或创建 SandboxInstance
     *
     * 如果用户对应的 SandboxInstance 存在且健康，则复用；
     * 否则创建新的 SandboxInstance（包括 Sandbox 和 MCP Server）
     *
     * @param userId 用户 ID
     * @return SandboxInstance 实例
     */
    SandboxInstance getOrCreateInstance(String userId);

    /**
     * 验证并确保 SandboxInstance 可用
     *
     * 通过调用云端 API 验证 sandbox 真实状态：
     * 1. 如果 sandbox 不存在或不可用，自动重建
     * 2. 如果正在初始化，返回等待状态
     * 3. 如果健康可用，直接返回
     *
     * @param userId 用户 ID
     * @return 验证结果
     */
    SandboxValidationResult validateAndEnsureInstance(String userId);

    /**
     * 强制重建 SandboxInstance
     *
     * 无论当前状态如何，都会销毁旧实例并创建新实例
     *
     * @param userId 用户 ID
     * @return 新创建的 SandboxInstance
     */
    SandboxInstance recreateInstance(String userId);

    /**
     * Sandbox 验证结果（用于 SandboxManager）
     */
    record SandboxValidationResult(
        boolean ready,
        boolean valid,
        String status,
        String message,
        SandboxInstance instance
    ) {
        public static SandboxValidationResult ready(SandboxInstance instance) {
            return new SandboxValidationResult(true, true, "Running", "Sandbox is ready", instance);
        }

        public static SandboxValidationResult initializing(SandboxInstance instance, String message) {
            return new SandboxValidationResult(false, true, "Initializing", message, instance);
        }

        public static SandboxValidationResult invalid(String status, String message) {
            return new SandboxValidationResult(false, false, status, message, null);
        }

        public static SandboxValidationResult recreating(String message) {
            return new SandboxValidationResult(false, true, "Recreating", message, null);
        }
    }

    /**
     * 获取用户的 MCP Client
     *
     * 用于 Agent 执行浏览器操作
     *
     * @param userId 用户 ID
     * @return McpClientWrapper，如果不存在则返回 null
     */
    McpClientWrapper getMcpClient(String userId);

    /**
     * 释放 SandboxInstance（标记为空闲，但不销毁）
     *
     * @param userId 用户 ID
     */
    void releaseInstance(String userId);

    /**
     * 强制移除 SandboxInstance（销毁 Sandbox 和关闭 MCP Server）
     *
     * @param userId 用户 ID
     * @return 是否删除成功
     */
    boolean removeInstance(String userId);

    /**
     * 心跳保活所有活跃的 SandboxInstance
     *
     * 定时任务调用，检查并刷新即将空闲超时的实例
     */
    void keepAliveInstances();

    /**
     * 清理所有过期的 SandboxInstance
     *
     * @return 清理的数量
     */
    int cleanupExpiredInstances();

    /**
     * 获取池统计信息
     *
     * @return 统计信息
     */
    SandboxPoolStats getStats();

    /**
     * 关闭管理器，清理所有资源
     */
    void shutdown();
}

