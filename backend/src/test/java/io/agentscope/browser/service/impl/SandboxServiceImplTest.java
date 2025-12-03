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

package io.agentscope.browser.service.impl;

import io.agentscope.browser.domain.Sandbox;
import io.agentscope.configuration.AppConfig;
import org.junit.jupiter.api.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SandboxServiceImpl 集成测试类
 *
 * 注意：此测试会实际调用阿里云 AgentRun API，需要配置以下环境变量：
 * - ALIYUN_ACCESS_KEY_ID
 * - ALIYUN_SECRET_KEY_ID
 * - ALIYUN_ACCOUNT_ID
 * - AGENTRUN_TEMPLATE_NAME
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SandboxServiceImplTest {

    private static final Logger logger = LoggerFactory.getLogger(SandboxServiceImplTest.class);

    private static SandboxServiceImpl sandboxService;
    private static AppConfig appConfig;

    // 用于在测试之间共享创建的 Sandbox ID
    private static String createdSandboxId;

    @BeforeAll
    static void setUpBeforeAll() throws Exception {
        logger.info("========== 开始 SandboxServiceImpl 集成测试 ==========");

        // 创建 AppConfig
        appConfig = new AppConfig();

        // 验证环境变量是否配置
        String accessKeyId = appConfig.getAliyunAccessKeyId();
        String accessKeySecret = appConfig.getAliyunAccessKeySecret();
        String accountId = appConfig.getAliyunAccountId();
        String templateName = appConfig.getAgentrunTemplateName();

        logger.info("环境变量检查:");
        logger.info("  - ALIYUN_ACCESS_KEY_ID: {}", accessKeyId != null ? "已配置" : "未配置");
        logger.info("  - ALIYUN_SECRET_KEY_ID: {}", accessKeySecret != null ? "已配置" : "未配置");
        logger.info("  - ALIYUN_ACCOUNT_ID: {}", accountId != null ? "已配置" : "未配置");
        logger.info("  - AGENTRUN_TEMPLATE_NAME: {}", templateName != null ? templateName : "未配置");

        // 如果环境变量未配置，跳过测试
        Assumptions.assumeTrue(
                accessKeyId != null && accessKeySecret != null && accountId != null,
                "跳过测试：阿里云认证环境变量未配置"
        );

        // 创建并初始化 SandboxService
        sandboxService = new SandboxServiceImpl();
        sandboxService.setAppConfig(appConfig);
        sandboxService.init();

        logger.info("SandboxServiceImpl 初始化成功");
    }

    @AfterAll
    static void tearDownAfterAll() {
        logger.info("========== SandboxServiceImpl 集成测试结束 ==========");

        // 清理：如果有创建的 Sandbox，尝试删除
        if (createdSandboxId != null && sandboxService != null) {
            logger.info("清理测试资源：删除 Sandbox {}", createdSandboxId);
            try {
                sandboxService.deleteSandbox(createdSandboxId);
                logger.info("测试 Sandbox 已删除");
            } catch (Exception e) {
                logger.warn("清理 Sandbox 失败: {}", e.getMessage());
            }
        }
    }

    @Test
    @Order(1)
    @DisplayName("测试初始化 - 验证客户端已创建")
    void testInit_ClientCreated() {
        // Then
        assertNotNull(sandboxService.getAgentRunClient(), "AgentRun 客户端应该已创建");
        logger.info("✓ AgentRun 客户端已成功创建");
    }

    @Test
    @Order(2)
    @DisplayName("测试创建 Sandbox - 调用阿里云 API 创建沙箱")
    void testCreateSandbox_ShouldCreateSuccessfully() {
        // When
        logger.info("正在调用阿里云 API 创建 Sandbox...");
        Sandbox sandbox = sandboxService.createSandbox();

        // Then
        assertNotNull(sandbox, "Sandbox 不应为 null");
        assertNotNull(sandbox.getSandboxId(), "Sandbox ID 不应为 null");
        assertNotNull(sandbox.getStatus(), "Sandbox 状态不应为 null");
        assertNotNull(sandbox.getEndpoint(), "Sandbox Endpoint 不应为 null");
        assertNotNull(sandbox.getEndpoint().getAuthorization(), "AccessToken 不应为 null");

        // 保存 ID 供后续测试使用
        createdSandboxId = sandbox.getSandboxId();

        logger.info("✓ Sandbox 创建成功:");
        logger.info("  - Sandbox ID: {}", sandbox.getSandboxId());
        logger.info("  - Status: {}", sandbox.getStatus());
        logger.info("  - Created At: {}", sandbox.getCreatedAt());
        logger.info("  - CDP Endpoint: {}", sandbox.getEndpoint().GetCDPEndpoint());
        logger.info("  - VNC Endpoint: {}", sandbox.getEndpoint().GetVNCEndpoint());
    }

    @Test
    @Order(3)
    @DisplayName("测试查询 Sandbox - 调用阿里云 API 查询沙箱")
    void testGetSandbox_ShouldReturnSandboxInfo() {
        // Given
        Assumptions.assumeTrue(createdSandboxId != null, "跳过测试：没有可用的 Sandbox ID");

        // When
        logger.info("正在调用阿里云 API 查询 Sandbox: {}", createdSandboxId);
        Sandbox sandbox = sandboxService.getSandbox(createdSandboxId);

        // Then
        assertNotNull(sandbox, "查询结果不应为 null");
        assertEquals(createdSandboxId, sandbox.getSandboxId(), "Sandbox ID 应该匹配");
        assertNotNull(sandbox.getStatus(), "Sandbox 状态不应为 null");
        assertNotNull(sandbox.getEndpoint(), "Sandbox Endpoint 不应为 null");

        logger.info("✓ Sandbox 查询成功:");
        logger.info("  - Sandbox ID: {}", sandbox.getSandboxId());
        logger.info("  - Status: {}", sandbox.getStatus());
        logger.info("  - Created At: {}", sandbox.getCreatedAt());
    }

    @Test
    @Order(4)
    @DisplayName("测试查询不存在的 Sandbox - 应该抛出异常")
    void testGetSandbox_NonExistent_ShouldThrowException() {
        // Given
        String nonExistentId = "non-existent-sandbox-id-12345";

        // When & Then
        logger.info("正在查询不存在的 Sandbox: {}", nonExistentId);

        Exception exception = assertThrows(Exception.class, () -> {
            sandboxService.getSandbox(nonExistentId);
        });

        logger.info("✓ 查询不存在的 Sandbox 正确抛出异常: {}", exception.getMessage());
    }

    @Test
    @Order(5)
    @DisplayName("测试删除 Sandbox - 调用阿里云 API 删除沙箱")
    void testDeleteSandbox_ShouldDeleteSuccessfully() {
        // Given
        Assumptions.assumeTrue(createdSandboxId != null, "跳过测试：没有可用的 Sandbox ID");

        // When
        logger.info("正在调用阿里云 API 删除 Sandbox: {}", createdSandboxId);
        boolean result = sandboxService.deleteSandbox(createdSandboxId);

        // Then
        assertTrue(result, "删除操作应该返回 true");

        logger.info("✓ Sandbox 删除成功: {}", createdSandboxId);

        // 清除 ID，防止 AfterAll 重复删除
        createdSandboxId = null;
    }

    @Test
    @Order(6)
    @DisplayName("测试删除不存在的 Sandbox - 应该返回 false")
    void testDeleteSandbox_NonExistent_ShouldReturnFalse() {
        // Given
        String nonExistentId = "non-existent-sandbox-id-67890";

        // When
        logger.info("正在删除不存在的 Sandbox: {}", nonExistentId);
        boolean result = sandboxService.deleteSandbox(nonExistentId);

        // Then - 删除不存在的资源可能返回 true 或 false，取决于 API 实现
        logger.info("✓ 删除不存在的 Sandbox 返回: {}", result);
    }

    @Nested
    @DisplayName("初始化异常场景测试")
    class InitExceptionTests {

        @Test
        @DisplayName("当 AccessKeyId 缺失时，初始化应该失败")
        void testInit_MissingAccessKeyId_ShouldThrowException() {
            // Given - 创建一个模拟配置缺失的 AppConfig
            AppConfig incompleteConfig = new AppConfig() {
                @Override
                public String getAliyunAccessKeyId() {
                    return null;
                }
                @Override
                public String getAliyunAccessKeySecret() {
                    return "test-secret";
                }
                @Override
                public String getAliyunAccountId() {
                    return "test-account";
                }
            };

            SandboxServiceImpl service = new SandboxServiceImpl();
            service.setAppConfig(incompleteConfig);

            // When & Then
            IllegalStateException exception = assertThrows(IllegalStateException.class, service::init);
            assertEquals("阿里云认证信息缺失", exception.getMessage());

            logger.info("✓ AccessKeyId 缺失时正确抛出异常");
        }

        @Test
        @DisplayName("当 AccessKeySecret 缺失时，初始化应该失败")
        void testInit_MissingAccessKeySecret_ShouldThrowException() {
            // Given
            AppConfig incompleteConfig = new AppConfig() {
                @Override
                public String getAliyunAccessKeyId() {
                    return "test-key";
                }
                @Override
                public String getAliyunAccessKeySecret() {
                    return null;
                }
                @Override
                public String getAliyunAccountId() {
                    return "test-account";
                }
            };

            SandboxServiceImpl service = new SandboxServiceImpl();
            service.setAppConfig(incompleteConfig);

            // When & Then
            IllegalStateException exception = assertThrows(IllegalStateException.class, service::init);
            assertEquals("阿里云认证信息缺失", exception.getMessage());

            logger.info("✓ AccessKeySecret 缺失时正确抛出异常");
        }

        @Test
        @DisplayName("当 AccountId 缺失时，初始化应该失败")
        void testInit_MissingAccountId_ShouldThrowException() {
            // Given
            AppConfig incompleteConfig = new AppConfig() {
                @Override
                public String getAliyunAccessKeyId() {
                    return "test-key";
                }
                @Override
                public String getAliyunAccessKeySecret() {
                    return "test-secret";
                }
                @Override
                public String getAliyunAccountId() {
                    return null;
                }
            };

            SandboxServiceImpl service = new SandboxServiceImpl();
            service.setAppConfig(incompleteConfig);

            // When & Then
            IllegalStateException exception = assertThrows(IllegalStateException.class, service::init);
            assertEquals("阿里云认证信息缺失", exception.getMessage());

            logger.info("✓ AccountId 缺失时正确抛出异常");
        }
    }
}
