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

import io.agentscope.browser.domain.Sandbox;
import io.agentscope.browser.domain.SandboxInstance;
import io.agentscope.browser.domain.SandboxInstanceStatus;
import io.agentscope.browser.domain.SandboxPoolStats;
import io.agentscope.browser.manager.SandboxManager;
import io.agentscope.browser.service.SandboxService;
import io.agentscope.configuration.AppConfig;
import io.agentscope.core.tool.mcp.McpClientWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Sandbox 管理器实现类
 *
 * 提供 Sandbox + MCP Server 统一生命周期管理：
 * - 基于用户 ID 管理 SandboxInstance
 * - 自动心跳保活，防止空闲超时
 * - 自动清理过期资源
 * - 支持单用户多会话（会话过期后 Sandbox 可复用）
 */
@Component
public class SandboxManagerImpl implements SandboxManager {

    private static final Logger logger = LoggerFactory.getLogger(SandboxManagerImpl.class);

    /**
     * 实例池（用户 ID -> SandboxInstance）
     */
    private final Map<String, SandboxInstance> instancePool = new ConcurrentHashMap<>();

    /**
     * 异步执行器（用于删除、保活等操作）
     */
    private final ExecutorService asyncExecutor = Executors.newFixedThreadPool(4,
            new ThreadFactory() {
                private final AtomicLong counter = new AtomicLong(0);

                @Override
                public Thread newThread(Runnable r) {
                    Thread thread = new Thread(r);
                    thread.setName("sandbox-async-" + counter.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                }
            });

    /**
     * 统计信息
     */
    private final AtomicLong hitCount = new AtomicLong(0);
    private final AtomicLong missCount = new AtomicLong(0);
    private final AtomicLong createCount = new AtomicLong(0);
    private final AtomicLong deleteCount = new AtomicLong(0);
    private final AtomicLong keepAliveCount = new AtomicLong(0);

    private final SandboxService sandboxService;
    private final AppConfig appConfig;

    public SandboxManagerImpl(SandboxService sandboxService, AppConfig appConfig) {
        this.sandboxService = sandboxService;
        this.appConfig = appConfig;
    }

    @PostConstruct
    public void init() {
        logger.info("初始化 SandboxManager: maxLifetime={}ms, idleTimeout={}ms, keepaliveInterval={}ms, keepaliveThreshold={}ms, maxPoolSize={}",
                appConfig.getSandboxMaxLifetime(),
                appConfig.getSandboxIdleTimeout(),
                appConfig.getSandboxKeepaliveInterval(),
                appConfig.getSandboxKeepaliveThreshold(),
                appConfig.getSandboxPoolMaxSize());
    }

    /**
     * 获取或创建 SandboxInstance
     *
     * @param userId 用户 ID
     * @return SandboxInstance 实例
     */
    @Override
    public SandboxInstance getOrCreateInstance(String userId) {
        logger.debug("获取 SandboxInstance: userId={}", userId);

        // 1. 检查是否存在可复用的实例
        SandboxInstance instance = instancePool.get(userId);

        if (instance != null) {
            // 2. 检查实例健康状态
            if (!instance.isHealthy()) {
                logger.info("SandboxInstance 不健康，将重建: userId={}, status={}", userId, instance.getStatus());
                asyncDestroyInstance(userId, instance);
                instancePool.remove(userId);
                missCount.incrementAndGet();
                instance = null;
            } else if (instance.isMaxLifetimeExpired()) {
                // 3. 检查是否超过最大存活时间
                logger.info("SandboxInstance 已超过最大存活时间，将重建: userId={}", userId);
                asyncDestroyInstance(userId, instance);
                instancePool.remove(userId);
                missCount.incrementAndGet();
                instance = null;
            } else {
                // 4. 复用现有实例
                instance.updateLastAccess();
                instance.refreshIdleTimeout(appConfig.getSandboxIdleTimeout());
                
                if (instance.getStatus() == SandboxInstanceStatus.IDLE) {
                    instance.setStatus(SandboxInstanceStatus.RUNNING);
                }
                
                hitCount.incrementAndGet();
                logger.debug("复用现有 SandboxInstance: userId={}, instanceId={}", userId, instance.getInstanceId());
                return instance;
            }
        } else {
            missCount.incrementAndGet();
        }

        // 5. 创建新的实例
        return createNewInstance(userId);
    }

    /**
     * 获取用户的 MCP Client
     *
     * @param userId 用户 ID
     * @return McpClientWrapper，如果不存在则返回 null
     */
    @Override
    public McpClientWrapper getMcpClient(String userId) {
        SandboxInstance instance = instancePool.get(userId);
        if (instance != null && instance.isHealthy()) {
            return instance.getMcpClient();
        }
        return null;
    }

    /**
     * 验证并确保 SandboxInstance 可用
     *
     * 通过调用云端 API 验证 sandbox 真实状态
     *
     * @param userId 用户 ID
     * @return 验证结果
     */
    @Override
    public SandboxValidationResult validateAndEnsureInstance(String userId) {
        logger.info("验证 SandboxInstance: userId={}", userId);

        // 1. 检查是否存在实例
        SandboxInstance instance = instancePool.get(userId);
        
        if (instance == null) {
            logger.info("用户没有 SandboxInstance，将创建新实例: userId={}", userId);
            try {
                instance = createNewInstance(userId);
                return SandboxValidationResult.ready(instance);
            } catch (Exception e) {
                logger.error("创建 SandboxInstance 失败: userId={}", userId, e);
                return SandboxValidationResult.invalid("Error", "Failed to create sandbox: " + e.getMessage());
            }
        }

        // 2. 基本健康检查
        if (!instance.isHealthy()) {
            logger.info("SandboxInstance 本地状态不健康，将重建: userId={}, status={}", userId, instance.getStatus());
            return recreateAndReturn(userId, instance, "Local instance unhealthy");
        }

        // 3. 调用云端 API 验证真实状态
        String sandboxId = instance.getSandbox().getSandboxId();
        io.agentscope.browser.service.SandboxService.SandboxValidationResult cloudValidation = 
                sandboxService.validateSandbox(sandboxId);

        if (cloudValidation.valid()) {
            // 云端验证通过
            instance.updateLastAccess();
            instance.refreshIdleTimeout(appConfig.getSandboxIdleTimeout());
            logger.info("SandboxInstance 云端验证通过: userId={}, sandboxId={}, status={}", 
                    userId, sandboxId, cloudValidation.status());
            return SandboxValidationResult.ready(instance);
        }

        // 4. 云端验证失败
        logger.warn("SandboxInstance 云端验证失败: userId={}, sandboxId={}, status={}, message={}, needsRecreate={}",
                userId, sandboxId, cloudValidation.status(), cloudValidation.message(), cloudValidation.needsRecreate());

        if (cloudValidation.needsRecreate()) {
            return recreateAndReturn(userId, instance, cloudValidation.message());
        } else {
            // 还在初始化中，返回等待状态
            return SandboxValidationResult.initializing(instance, cloudValidation.message());
        }
    }

    /**
     * 强制重建 SandboxInstance
     *
     * @param userId 用户 ID
     * @return 新创建的 SandboxInstance
     */
    @Override
    public SandboxInstance recreateInstance(String userId) {
        logger.info("强制重建 SandboxInstance: userId={}", userId);
        
        // 销毁旧实例
        SandboxInstance oldInstance = instancePool.remove(userId);
        if (oldInstance != null) {
            asyncDestroyInstance(userId, oldInstance);
        }
        
        // 创建新实例
        return createNewInstance(userId);
    }

    /**
     * 重建并返回验证结果
     */
    private SandboxValidationResult recreateAndReturn(String userId, SandboxInstance oldInstance, String reason) {
        logger.info("重建 SandboxInstance: userId={}, reason={}", userId, reason);
        
        // 异步销毁旧实例
        instancePool.remove(userId);
        asyncDestroyInstance(userId, oldInstance);
        
        try {
            // 创建新实例
            SandboxInstance newInstance = createNewInstance(userId);
            return SandboxValidationResult.ready(newInstance);
        } catch (Exception e) {
            logger.error("重建 SandboxInstance 失败: userId={}", userId, e);
            return SandboxValidationResult.invalid("Error", "Failed to recreate sandbox: " + e.getMessage());
        }
    }

    /**
     * 释放实例（标记为空闲）
     *
     * @param userId 用户 ID
     */
    @Override
    public void releaseInstance(String userId) {
        SandboxInstance instance = instancePool.get(userId);
        if (instance != null) {
            instance.updateLastAccess();
            instance.setStatus(SandboxInstanceStatus.IDLE);
            logger.debug("释放 SandboxInstance: userId={}", userId);
        }
    }

    /**
     * 强制移除实例
     *
     * @param userId 用户 ID
     * @return 是否删除成功
     */
    @Override
    public boolean removeInstance(String userId) {
        SandboxInstance instance = instancePool.remove(userId);
        if (instance != null) {
            asyncDestroyInstance(userId, instance);
            return true;
        }
        return false;
    }

    /**
     * 心跳保活定时任务
     * 
     * 检查所有活跃实例，对即将空闲超时的发送健康检查请求
     */
    @Scheduled(fixedRateString = "${sandbox.keepalive-interval:1800000}")
    @Override
    public void keepAliveInstances() {
        logger.debug("开始心跳保活检查...");
        int keepAliveCount = 0;

        for (Map.Entry<String, SandboxInstance> entry : instancePool.entrySet()) {
            String userId = entry.getKey();
            SandboxInstance instance = entry.getValue();

            // 检查是否即将空闲超时
            if (instance.isIdleExpiringSoon(appConfig.getSandboxKeepaliveThreshold())) {
                logger.info("SandboxInstance 即将空闲超时，发送心跳: userId={}, remainingIdleTime={}ms",
                        userId, instance.getRemainingIdleTime());
                
                asyncKeepAlive(userId, instance);
                keepAliveCount++;
            }
        }

        if (keepAliveCount > 0) {
            logger.info("心跳保活完成，刷新了 {} 个实例", keepAliveCount);
        }
    }

    /**
     * 定期清理过期实例（每分钟执行一次）
     */
    @Scheduled(fixedRate = 60000)
    @Override
    public int cleanupExpiredInstances() {
        logger.debug("开始清理过期 SandboxInstance...");
        int cleanedCount = 0;

        for (Map.Entry<String, SandboxInstance> entry : instancePool.entrySet()) {
            String userId = entry.getKey();
            SandboxInstance instance = entry.getValue();

            boolean shouldCleanup = false;
            String reason = "";

            // 检查最大存活时间
            if (instance.isMaxLifetimeExpired()) {
                shouldCleanup = true;
                reason = "超过最大存活时间";
            }
            // 检查状态
            else if (instance.getStatus() == SandboxInstanceStatus.ERROR ||
                     instance.getStatus() == SandboxInstanceStatus.DESTROYED) {
                shouldCleanup = true;
                reason = "状态异常: " + instance.getStatus();
            }

            if (shouldCleanup) {
                logger.info("清理 SandboxInstance: userId={}, instanceId={}, 原因={}",
                        userId, instance.getInstanceId(), reason);
                instancePool.remove(userId);
                asyncDestroyInstance(userId, instance);
                cleanedCount++;
            }
        }

        if (cleanedCount > 0) {
            logger.info("清理完成，删除了 {} 个 SandboxInstance", cleanedCount);
        }

        return cleanedCount;
    }

    /**
     * 获取池统计信息
     *
     * @return 统计信息
     */
    @Override
    public SandboxPoolStats getStats() {
        SandboxPoolStats stats = new SandboxPoolStats();

        int running = 0;
        int idle = 0;
        int expired = 0;
        int expiringSoon = 0;

        for (SandboxInstance instance : instancePool.values()) {
            if (instance.isMaxLifetimeExpired()) {
                expired++;
            } else if (instance.isMaxLifetimeExpiringSoon(appConfig.getSandboxExpiringThreshold())) {
                expiringSoon++;
            } else if (instance.getStatus() == SandboxInstanceStatus.RUNNING) {
                running++;
            } else if (instance.getStatus() == SandboxInstanceStatus.IDLE) {
                idle++;
            }
        }

        stats.setTotalCount(instancePool.size());
        stats.setActiveCount(running + idle);
        stats.setExpiredCount(expired);
        stats.setExpiringSoonCount(expiringSoon);
        stats.setHitCount(hitCount.get());
        stats.setMissCount(missCount.get());
        stats.setCreateCount(createCount.get());
        stats.setDeleteCount(deleteCount.get());

        return stats;
    }

    /**
     * 关闭管理器
     */
    @PreDestroy
    @Override
    public void shutdown() {
        logger.info("关闭 SandboxManager，清理所有资源...");

        // 停止异步执行器
        asyncExecutor.shutdown();

        try {
            if (!asyncExecutor.awaitTermination(10, TimeUnit.SECONDS)) {
                asyncExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            asyncExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }

        // 销毁所有实例
        for (Map.Entry<String, SandboxInstance> entry : instancePool.entrySet()) {
            try {
                String userId = entry.getKey();
                SandboxInstance instance = entry.getValue();
                
                // 销毁 MCP Client
                instance.destroy();
                
                // 删除云端 Sandbox
                sandboxService.deleteSandbox(instance.getSandbox().getSandboxId());
                
                logger.info("已清理 SandboxInstance: userId={}", userId);
            } catch (Exception e) {
                logger.error("清理 SandboxInstance 失败: userId={}", entry.getKey(), e);
            }
        }

        instancePool.clear();
        logger.info("SandboxManager 已关闭");
    }

    /**
     * 创建新的 SandboxInstance
     *
     * @param userId 用户 ID
     * @return SandboxInstance
     */
    private SandboxInstance createNewInstance(String userId) {
        // 检查池大小
        if (instancePool.size() >= appConfig.getSandboxPoolMaxSize()) {
            logger.warn("Sandbox 池已满，尝试清理过期实例");
            cleanupExpiredInstances();

            if (instancePool.size() >= appConfig.getSandboxPoolMaxSize()) {
                throw new IllegalStateException("Sandbox 池已满，无法创建新的实例，当前大小: " + instancePool.size());
            }
        }

        logger.info("创建新的 SandboxInstance: userId={}", userId);

        try {
            // 1. 创建云端 Sandbox
            Sandbox sandbox = sandboxService.createSandbox();
            if (sandbox == null) {
                throw new RuntimeException("创建 Sandbox 失败");
            }

            // 2. 创建 SandboxInstance（包含启动 MCP Server）
            SandboxInstance instance = SandboxInstance.create(
                    userId,
                    sandbox,
                    appConfig.getSandboxIdleTimeout(),
                    appConfig.getSandboxMaxLifetime()
            );

            // 3. 加入池
            instancePool.put(userId, instance);
            createCount.incrementAndGet();

            logger.info("SandboxInstance 创建成功: userId={}, instanceId={}, sandboxId={}",
                    userId, instance.getInstanceId(), sandbox.getSandboxId());

            return instance;

        } catch (Exception e) {
            logger.error("创建 SandboxInstance 异常: userId={}", userId, e);
            throw new RuntimeException("创建 SandboxInstance 异常", e);
        }
    }

    /**
     * 异步销毁实例
     *
     * @param userId 用户 ID
     * @param instance 实例
     */
    private void asyncDestroyInstance(String userId, SandboxInstance instance) {
        asyncExecutor.submit(() -> {
            try {
                logger.info("异步销毁 SandboxInstance: userId={}, instanceId={}", userId, instance.getInstanceId());
                
                // 1. 销毁 MCP Client
                instance.destroy();
                
                // 2. 删除云端 Sandbox
                String sandboxId = instance.getSandbox().getSandboxId();
                boolean success = sandboxService.deleteSandbox(sandboxId);
                
                if (success) {
                    deleteCount.incrementAndGet();
                    logger.info("SandboxInstance 销毁成功: userId={}, sandboxId={}", userId, sandboxId);
                } else {
                    logger.warn("删除云端 Sandbox 失败: sandboxId={}", sandboxId);
                }
            } catch (Exception e) {
                logger.error("异步销毁 SandboxInstance 异常: userId={}", userId, e);
            }
        });
    }

    /**
     * 异步发送心跳保活请求
     *
     * @param userId 用户 ID
     * @param instance 实例
     */
    private void asyncKeepAlive(String userId, SandboxInstance instance) {
        asyncExecutor.submit(() -> {
            try {
                // 发送健康检查请求
                boolean success = sandboxService.sendHealthCheck(instance.getSandbox());
                
                if (success) {
                    // 刷新空闲超时
                    instance.refreshIdleTimeout(appConfig.getSandboxIdleTimeout());
                    keepAliveCount.incrementAndGet();
                    logger.info("心跳保活成功: userId={}, instanceId={}", userId, instance.getInstanceId());
                } else {
                    logger.warn("心跳保活失败: userId={}, instanceId={}", userId, instance.getInstanceId());
                    // 标记为需要检查
                    instance.setStatus(SandboxInstanceStatus.ERROR);
                }
            } catch (Exception e) {
                logger.error("心跳保活异常: userId={}", userId, e);
            }
        });
    }
}
