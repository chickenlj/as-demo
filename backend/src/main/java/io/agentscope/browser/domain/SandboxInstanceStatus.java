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

/**
 * Sandbox 实例状态枚举
 */
public enum SandboxInstanceStatus {
    
    /**
     * 创建中 - 正在创建 Sandbox 和 MCP Server
     */
    CREATING,
    
    /**
     * 运行中 - Sandbox 和 MCP Server 都正常运行
     */
    RUNNING,
    
    /**
     * 空闲 - 当前没有活跃的请求，但资源仍然可用
     */
    IDLE,
    
    /**
     * 即将过期 - 接近最大存活时间，需要准备重建
     */
    EXPIRING_SOON,
    
    /**
     * 已过期 - 超过最大存活时间，需要销毁
     */
    EXPIRED,
    
    /**
     * 销毁中 - 正在关闭 MCP Server 和销毁 Sandbox
     */
    DESTROYING,
    
    /**
     * 已销毁 - 资源已完全清理
     */
    DESTROYED,
    
    /**
     * 错误 - 发生异常，需要处理
     */
    ERROR
}

