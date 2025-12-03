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

/**
 * Sandbox 池化条目
 */
@Getter
public class SandboxPoolEntry {

    /**
     * Sandbox ID
     */
    private String sandboxId;

    /**
     * Session ID
     */
    private String sessionId;

    /**
     * 创建时间戳（毫秒）
     */
    private Long createdAt;

    /**
     * 最后访问时间戳（毫秒）
     */
    private Long lastAccessedAt;

    /**
     * 过期时间戳（毫秒）
     */
    private Long expiresAt;

    /**
     * 是否活跃
     */
    private boolean active;

    /**
     * Sandbox 响应数据
     */
    private Sandbox sandbox;

    public SandboxPoolEntry() {
    }

    public SandboxPoolEntry(String sandboxId, String sessionId, Long ttlMillis) {
        this.sandboxId = sandboxId;
        this.sessionId = sessionId;
        this.createdAt = System.currentTimeMillis();
        this.lastAccessedAt = this.createdAt;
        this.expiresAt = this.createdAt + ttlMillis;
        this.active = true;
    }

    /**
     * 检查是否已过期
     *
     * @return 是否已过期
     */
    public boolean isExpired() {
        return System.currentTimeMillis() > expiresAt;
    }

    /**
     * 检查是否即将过期（在指定阈值内）
     *
     * @param thresholdMillis 阈值（毫秒）
     * @return 是否即将过期
     */
    public boolean isExpiringSoon(long thresholdMillis) {
        return (expiresAt - System.currentTimeMillis()) < thresholdMillis;
    }

    /**
     * 更新最后访问时间
     */
    public void updateLastAccessed() {
        this.lastAccessedAt = System.currentTimeMillis();
    }

    /**
     * 续期
     *
     * @param ttlMillis TTL（毫秒）
     */
    public void renew(long ttlMillis) {
        this.expiresAt = System.currentTimeMillis() + ttlMillis;
        this.lastAccessedAt = System.currentTimeMillis();
    }

    public void setSandboxId(String sandboxId) {
        this.sandboxId = sandboxId;
    }

    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    public void setCreatedAt(Long createdAt) {
        this.createdAt = createdAt;
    }

    public void setLastAccessedAt(Long lastAccessedAt) {
        this.lastAccessedAt = lastAccessedAt;
    }

    public void setExpiresAt(Long expiresAt) {
        this.expiresAt = expiresAt;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public void setSandbox(Sandbox sandbox) {
        this.sandbox = sandbox;
    }

    @Override
    public String toString() {
        return "SandboxPoolEntry{" +
                "sandboxId='" + sandboxId + '\'' +
                ", sessionId='" + sessionId + '\'' +
                ", createdAt=" + createdAt +
                ", lastAccessedAt=" + lastAccessedAt +
                ", expiresAt=" + expiresAt +
                ", active=" + active +
                '}';
    }
}

