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
 * Sandbox 池统计信息
 */
@Getter
public class SandboxPoolStats {

    /**
     * 总数量
     */
    private int totalCount;

    /**
     * 活跃数量
     */
    private int activeCount;

    /**
     * 已过期数量
     */
    private int expiredCount;

    /**
     * 即将过期数量
     */
    private int expiringSoonCount;

    /**
     * 命中次数
     */
    private long hitCount;

    /**
     * 未命中次数
     */
    private long missCount;

    /**
     * 创建次数
     */
    private long createCount;

    /**
     * 删除次数
     */
    private long deleteCount;

    public SandboxPoolStats() {
    }

    /**
     * 计算命中率
     *
     * @return 命中率（0-1）
     */
    public double getHitRate() {
        long total = hitCount + missCount;
        return total == 0 ? 0.0 : (double) hitCount / total;
    }

    public void setTotalCount(int totalCount) {
        this.totalCount = totalCount;
    }

    public void setActiveCount(int activeCount) {
        this.activeCount = activeCount;
    }

    public void setExpiredCount(int expiredCount) {
        this.expiredCount = expiredCount;
    }

    public void setExpiringSoonCount(int expiringSoonCount) {
        this.expiringSoonCount = expiringSoonCount;
    }

    public void setHitCount(long hitCount) {
        this.hitCount = hitCount;
    }

    public void setMissCount(long missCount) {
        this.missCount = missCount;
    }

    public void setCreateCount(long createCount) {
        this.createCount = createCount;
    }

    public void setDeleteCount(long deleteCount) {
        this.deleteCount = deleteCount;
    }

    @Override
    public String toString() {
        return "SandboxPoolStats{" +
                "totalCount=" + totalCount +
                ", activeCount=" + activeCount +
                ", expiredCount=" + expiredCount +
                ", expiringSoonCount=" + expiringSoonCount +
                ", hitCount=" + hitCount +
                ", missCount=" + missCount +
                ", createCount=" + createCount +
                ", deleteCount=" + deleteCount +
                ", hitRate=" + String.format("%.2f%%", getHitRate() * 100) +
                '}';
    }
}

