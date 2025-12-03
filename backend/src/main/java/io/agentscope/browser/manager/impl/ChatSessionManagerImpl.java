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

package io.agentscope.browser.manager.impl;

import io.agentscope.browser.domain.ChatSession;
import io.agentscope.browser.manager.ChatSessionManager;
import io.agentscope.configuration.AppConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 聊天会话管理器实现类
 * 
 * 管理用户的聊天会话，支持单用户多会话场景。
 * 
 * 会话管理策略：
 * - 每个用户同时只有一个活跃会话
 * - 会话超时后（默认 30 分钟无活动），自动创建新会话
 * - 会话与 Sandbox 解耦，Sandbox 可跨会话复用
 */
@Component
public class ChatSessionManagerImpl implements ChatSessionManager {
    
    private static final Logger logger = LoggerFactory.getLogger(ChatSessionManagerImpl.class);
    
    /**
     * 用户到活跃会话的映射（userId -> sessionId）
     */
    private final Map<String, String> userActiveSession = new ConcurrentHashMap<>();
    
    /**
     * 会话存储（sessionId -> ChatSession）
     */
    private final Map<String, ChatSession> sessions = new ConcurrentHashMap<>();
    
    private final AppConfig appConfig;
    
    public ChatSessionManagerImpl(AppConfig appConfig) {
        this.appConfig = appConfig;
    }
    
    @PostConstruct
    public void init() {
        logger.info("初始化 ChatSessionManager: sessionTimeout={}ms", appConfig.getChatSessionTimeout());
    }
    
    /**
     * 获取或创建会话
     *
     * @param userId 用户 ID
     * @return ChatSession 会话实例
     */
    @Override
    public ChatSession getOrCreateSession(String userId) {
        logger.debug("获取或创建会话: userId={}", userId);
        
        // 1. 检查用户是否有活跃会话
        String activeSessionId = userActiveSession.get(userId);
        
        if (activeSessionId != null) {
            ChatSession session = sessions.get(activeSessionId);
            
            if (session != null) {
                // 2. 检查会话是否过期
                if (session.isExpired()) {
                    logger.info("会话已过期，创建新会话: userId={}, oldSessionId={}", userId, activeSessionId);
                    // 关闭旧会话
                    closeSessionInternal(activeSessionId);
                } else {
                    // 3. 复用现有会话
                    session.refresh(appConfig.getChatSessionTimeout());
                    logger.debug("复用现有会话: userId={}, sessionId={}", userId, activeSessionId);
                    return session;
                }
            } else {
                // 会话不存在，清理映射
                userActiveSession.remove(userId);
            }
        }
        
        // 4. 创建新会话
        return createNewSession(userId);
    }
    
    /**
     * 根据会话 ID 获取会话
     *
     * @param sessionId 会话 ID
     * @return ChatSession 会话实例，不存在则返回 null
     */
    @Override
    public ChatSession getSession(String sessionId) {
        return sessions.get(sessionId);
    }
    
    /**
     * 更新会话活动时间
     *
     * @param sessionId 会话 ID
     */
    @Override
    public void updateSessionActivity(String sessionId) {
        ChatSession session = sessions.get(sessionId);
        if (session != null) {
            session.refresh(appConfig.getChatSessionTimeout());
            logger.debug("更新会话活动时间: sessionId={}", sessionId);
        }
    }
    
    /**
     * 记录对话轮次
     *
     * @param sessionId 会话 ID
     */
    @Override
    public void recordTurn(String sessionId) {
        ChatSession session = sessions.get(sessionId);
        if (session != null) {
            session.incrementTurnCount();
            session.updateLastAccess();
            logger.debug("记录对话轮次: sessionId={}, turnCount={}", sessionId, session.getTurnCount());
        }
    }
    
    /**
     * 检查会话是否已过期
     *
     * @param sessionId 会话 ID
     * @return 是否已过期
     */
    @Override
    public boolean isSessionExpired(String sessionId) {
        ChatSession session = sessions.get(sessionId);
        return session == null || session.isExpired();
    }
    
    /**
     * 关闭会话
     *
     * @param sessionId 会话 ID
     */
    @Override
    public void closeSession(String sessionId) {
        closeSessionInternal(sessionId);
    }
    
    /**
     * 定期清理过期会话（每 5 分钟执行一次）
     *
     * @return 清理的会话数量
     */
    @Scheduled(fixedRate = 300000)
    @Override
    public int cleanupExpiredSessions() {
        logger.debug("开始清理过期会话...");
        int cleanedCount = 0;
        
        for (Map.Entry<String, ChatSession> entry : sessions.entrySet()) {
            ChatSession session = entry.getValue();
            if (session.isExpired() || !session.isActive()) {
                String sessionId = entry.getKey();
                logger.info("清理过期会话: sessionId={}, userId={}, duration={}ms",
                        sessionId, session.getUserId(), session.getDuration());
                closeSessionInternal(sessionId);
                cleanedCount++;
            }
        }
        
        if (cleanedCount > 0) {
            logger.info("清理完成，删除了 {} 个过期会话", cleanedCount);
        }
        
        return cleanedCount;
    }
    
    /**
     * 获取用户当前活跃会话数
     *
     * @param userId 用户 ID
     * @return 活跃会话数
     */
    @Override
    public int getActiveSessionCount(String userId) {
        String activeSessionId = userActiveSession.get(userId);
        if (activeSessionId != null) {
            ChatSession session = sessions.get(activeSessionId);
            if (session != null && !session.isExpired() && session.isActive()) {
                return 1;
            }
        }
        return 0;
    }
    
    /**
     * 获取总会话数
     *
     * @return 总会话数
     */
    @Override
    public int getTotalSessionCount() {
        return sessions.size();
    }
    
    /**
     * 创建新会话
     *
     * @param userId 用户 ID
     * @return ChatSession 新会话
     */
    private ChatSession createNewSession(String userId) {
        ChatSession session = new ChatSession(userId, appConfig.getChatSessionTimeout());
        
        sessions.put(session.getSessionId(), session);
        userActiveSession.put(userId, session.getSessionId());
        
        logger.info("创建新会话: userId={}, sessionId={}, timeout={}ms",
                userId, session.getSessionId(), appConfig.getChatSessionTimeout());
        
        return session;
    }
    
    /**
     * 内部关闭会话方法
     *
     * @param sessionId 会话 ID
     */
    private void closeSessionInternal(String sessionId) {
        ChatSession session = sessions.remove(sessionId);
        if (session != null) {
            session.setActive(false);
            
            // 清理用户活跃会话映射
            String userId = session.getUserId();
            String activeSessionId = userActiveSession.get(userId);
            if (sessionId.equals(activeSessionId)) {
                userActiveSession.remove(userId);
            }
            
            logger.debug("会话已关闭: sessionId={}, userId={}", sessionId, userId);
        }
    }
}

