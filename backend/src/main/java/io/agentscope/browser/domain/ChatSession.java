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

import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

/**
 * 聊天会话实体
 * 
 * 管理用户的对话会话，支持单用户多会话场景。
 * 会话超时后会自动创建新会话，但 Sandbox 可以复用。
 */
@Getter
public class ChatSession {
    
    /**
     * 会话唯一标识
     */
    private final String sessionId;
    
    /**
     * 用户 ID
     */
    private final String userId;
    
    /**
     * 关联的 SandboxInstance ID
     */
    @Setter
    private String sandboxInstanceId;
    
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
     * 会话过期时间戳（毫秒）
     */
    @Setter
    private Long expireAt;
    
    /**
     * 是否活跃
     */
    @Setter
    private boolean active;
    
    /**
     * 对话轮次计数
     */
    @Setter
    private int turnCount;
    
    /**
     * 创建新会话
     *
     * @param userId 用户 ID
     * @param sessionTimeout 会话超时时间（毫秒）
     */
    public ChatSession(String userId, long sessionTimeout) {
        this.sessionId = UUID.randomUUID().toString();
        this.userId = userId;
        this.createdAt = System.currentTimeMillis();
        this.lastAccessAt = this.createdAt;
        this.expireAt = this.createdAt + sessionTimeout;
        this.active = true;
        this.turnCount = 0;
    }
    
    /**
     * 检查会话是否已过期
     *
     * @return 是否已过期
     */
    public boolean isExpired() {
        return System.currentTimeMillis() > expireAt;
    }
    
    /**
     * 检查会话是否即将过期
     *
     * @param thresholdMillis 提前阈值（毫秒）
     * @return 是否即将过期
     */
    public boolean isExpiringSoon(long thresholdMillis) {
        return (expireAt - System.currentTimeMillis()) < thresholdMillis;
    }
    
    /**
     * 更新最后访问时间并刷新过期时间
     *
     * @param sessionTimeout 会话超时时间（毫秒）
     */
    public void refresh(long sessionTimeout) {
        this.lastAccessAt = System.currentTimeMillis();
        this.expireAt = this.lastAccessAt + sessionTimeout;
    }
    
    /**
     * 更新最后访问时间（不刷新过期时间）
     */
    public void updateLastAccess() {
        this.lastAccessAt = System.currentTimeMillis();
    }
    
    /**
     * 增加对话轮次
     */
    public void incrementTurnCount() {
        this.turnCount++;
    }
    
    /**
     * 获取剩余有效时间（毫秒）
     *
     * @return 剩余时间，负数表示已过期
     */
    public long getRemainingTime() {
        return expireAt - System.currentTimeMillis();
    }
    
    /**
     * 获取会话持续时间（毫秒）
     *
     * @return 持续时间
     */
    public long getDuration() {
        return System.currentTimeMillis() - createdAt;
    }
    
    @Override
    public String toString() {
        return "ChatSession{" +
                "sessionId='" + sessionId + '\'' +
                ", userId='" + userId + '\'' +
                ", sandboxInstanceId='" + sandboxInstanceId + '\'' +
                ", createdAt=" + createdAt +
                ", lastAccessAt=" + lastAccessAt +
                ", expireAt=" + expireAt +
                ", active=" + active +
                ", turnCount=" + turnCount +
                ", remainingTime=" + getRemainingTime() + "ms" +
                '}';
    }
}

