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

import io.agentscope.browser.domain.ChatSession;

/**
 * 聊天会话管理器接口
 * 
 * 负责管理用户的聊天会话，支持单用户多会话场景。
 * 
 * 核心功能：
 * 1. 获取或创建会话 - 如果用户有活跃会话则复用，否则创建新会话
 * 2. 会话超时检测 - 超时后自动创建新会话
 * 3. 会话活动更新 - 每次对话更新活动时间
 * 4. 过期会话清理 - 定期清理无效会话
 */
public interface ChatSessionManager {
    
    /**
     * 获取或创建会话
     * 
     * 如果用户已有活跃且未过期的会话，则复用；
     * 否则创建新的会话。
     *
     * @param userId 用户 ID
     * @return ChatSession 会话实例
     */
    ChatSession getOrCreateSession(String userId);
    
    /**
     * 根据会话 ID 获取会话
     *
     * @param sessionId 会话 ID
     * @return ChatSession 会话实例，不存在则返回 null
     */
    ChatSession getSession(String sessionId);
    
    /**
     * 更新会话活动时间
     * 
     * 刷新会话的最后访问时间和过期时间
     *
     * @param sessionId 会话 ID
     */
    void updateSessionActivity(String sessionId);
    
    /**
     * 记录对话轮次
     *
     * @param sessionId 会话 ID
     */
    void recordTurn(String sessionId);
    
    /**
     * 检查会话是否已过期
     *
     * @param sessionId 会话 ID
     * @return 是否已过期
     */
    boolean isSessionExpired(String sessionId);
    
    /**
     * 关闭会话
     *
     * @param sessionId 会话 ID
     */
    void closeSession(String sessionId);
    
    /**
     * 清理过期会话
     *
     * @return 清理的会话数量
     */
    int cleanupExpiredSessions();
    
    /**
     * 获取用户当前活跃会话数
     *
     * @param userId 用户 ID
     * @return 活跃会话数
     */
    int getActiveSessionCount(String userId);
    
    /**
     * 获取总会话数
     *
     * @return 总会话数
     */
    int getTotalSessionCount();
}

