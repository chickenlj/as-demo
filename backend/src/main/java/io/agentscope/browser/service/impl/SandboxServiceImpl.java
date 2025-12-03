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

import com.aliyun.agentrun20250910.Client;
import com.aliyun.agentrun20250910.models.GetAccessTokenRequest;
import com.aliyun.agentrun20250910.models.GetAccessTokenResponseBody;
import com.aliyun.tea.TeaException;
import io.agentscope.browser.domain.Sandbox;
import io.agentscope.browser.service.SandboxEndpoint;
import io.agentscope.browser.service.SandboxService;
import io.agentscope.configuration.AppConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;

/**
 * Sandbox 服务实现类 - 与阿里云 AgentRun API 集成
 */
@Service
public class SandboxServiceImpl implements SandboxService {

    private static final Logger logger = LoggerFactory.getLogger(SandboxServiceImpl.class);

    @Autowired
    private AppConfig appConfig;

    private Client agentRunClient;

    /**
     * 初始化服务，创建阿里云 AgentRun 客户端
     */
    @PostConstruct
    public void init() throws Exception {
        logger.info("初始化 Sandbox 服务与阿里云 AgentRun API 集成...");

        try {
            // 从配置获取阿里云认证信息
            String accessKeyId = appConfig.getAliyunAccessKeyId();
            String accessKeySecret = appConfig.getAliyunAccessKeySecret();
            String accountId = appConfig.getAliyunAccountId();

            if (accessKeyId == null || accessKeySecret == null || accountId == null) {
                logger.error("阿里云认证信息未完全配置，请设置环境变量: DASHSCOPE_ALIYUN_ACCESS_KEY_ID, DASHSCOPE_ALIYUN_SECRET_KEY_ID, DASHSCOPE_ALIYUN_ACCOUNT_ID");
                throw new IllegalStateException("阿里云认证信息缺失");
            }

            // 配置阿里云客户端
            String apiEndpoint = appConfig.getAgentrunApiEndpoint();
            logger.info("使用 AgentRun API 端点: {}", apiEndpoint);
            
            com.aliyun.teaopenapi.models.Config config = new com.aliyun.teaopenapi.models.Config()
                    .setAccessKeyId(accessKeyId)
                    .setAccessKeySecret(accessKeySecret)
                    .setEndpoint(apiEndpoint)
                    .setRegionId("cn-hangzhou");

            // 确认配置可用
            agentRunClient = new Client(config);
            logger.info("Sandbox 服务与阿里云 AgentRun API 集成初始化成功");

        } catch (Exception e) {
            logger.error("Sandbox 服务初始化失败: {}", e.getMessage(), e);
            throw e;
        }
    }


    private String getAccessToken(String sandboxId) throws Exception {


        GetAccessTokenRequest getAccessTokenRequest = new GetAccessTokenRequest();
        getAccessTokenRequest.setResourceId(sandboxId);
        getAccessTokenRequest.setResourceType("sandbox");
        // 调用获取凭证接口
        com.aliyun.agentrun20250910.models.GetAccessTokenResponse response = agentRunClient.getAccessToken(getAccessTokenRequest);

        if (response != null && response.getBody() != null) {
            GetAccessTokenResponseBody.GetAccessTokenResponseBodyData data = response.getBody().getData();
            return data.getAccessToken();
        }

        if (response != null) {
            logger.error("get access token failed, http status: {}", response.getStatusCode());
        } else {
            logger.error("get access token failed, http status is null");
        }

        throw new RuntimeException("getAccessToken failed");

    }

    /**
     * 创建 Sandbox - 调用阿里云 AgentRun API
     *
     * @return Sandbox 响应
     */
    @Override
    public Sandbox createSandbox() {

        try {
            // 创建创建 Sandbox 请求
            com.aliyun.agentrun20250910.models.CreateSandboxRequest createRequest =
                    new com.aliyun.agentrun20250910.models.CreateSandboxRequest();
            com.aliyun.agentrun20250910.models.CreateSandboxInput input = new com.aliyun.agentrun20250910.models.CreateSandboxInput();


            // 使用默认浏览器模板
            input.setTemplateName(appConfig.getAgentrunTemplateName());

            createRequest.setBody(input);

            Map<String, String> header = new HashMap<>();
            header.put("Content-Type", "application/json");

            // 调用创建沙箱 API
            com.aliyun.agentrun20250910.models.CreateSandboxResponse response =
                    agentRunClient.createSandbox(createRequest);

            if (response == null || response.getBody() == null || response.getBody().getData() == null) {
                throw new RuntimeException("createSandbox failed");
            }

            String sandboxId = response.body.getData().getSandboxId();
            String status = response.body.getData().getStatus();
            String createdAt = response.body.getData().getCreatedAt();
            // 获取鉴权凭证
            String accessToken = getAccessToken(sandboxId);
            SandboxEndpoint endpoint = new SandboxEndpoint(
                    appConfig.getAliyunAccountId(), 
                    sandboxId, 
                    accessToken,
                    appConfig.getSandboxDataEndpoint()
            );
            Sandbox sandbox = new Sandbox(
                    sandboxId,
                    status,
                    createdAt,
                    endpoint);

            logger.info("Sandbox 创建请求已发送: id={}, status={}", sandbox.getSandboxId(), sandbox.getStatus());
            return sandbox;

        } catch (TeaException e) {
            logger.error("调用阿里云 API 创建 Sandbox 失败，错误码: {}, 信息: {}", e.getCode(), e.getMessage(), e);
            throw e;
        } catch (Exception e) {
            logger.error("创建 Sandbox 异常", e);
           throw new RuntimeException(e);
        }
    }

    /**
     * 查询 Sandbox - 调用阿里云 AgentRun API
     *
     * @param sandboxId Sandbox ID
     * @return Sandbox 响应
     */
    @Override
    public Sandbox getSandbox(String sandboxId) {
        logger.info("调用阿里云 API 查询 Sandbox: sandboxId={}", sandboxId);

        try {
            // 调用查询沙箱 API
            com.aliyun.agentrun20250910.models.GetSandboxResponse response =
                    agentRunClient.getSandbox(sandboxId);

            if (response == null || response.getBody() == null) {
                throw new RuntimeException("getSandbox failed");
            }

            // 创建响应对象
            com.aliyun.agentrun20250910.models.Sandbox body = response.getBody().getData();
            // 获取鉴权凭证
            String accessToken = getAccessToken(sandboxId);
            SandboxEndpoint endpoint = new SandboxEndpoint(
                    appConfig.getAliyunAccountId(), 
                    sandboxId, 
                    accessToken,
                    appConfig.getSandboxDataEndpoint()
            );
            Sandbox  sandbox = new Sandbox(
                    body.getSandboxId(),
                    body.getStatus(),
                    body.getCreatedAt(),
                    endpoint);


            logger.info("Sandbox 查询成功: id={}, status={}", sandbox.getSandboxId(), sandbox.getStatus());
            return sandbox;

        } catch (TeaException e) {
            logger.error("调用阿里云 API 查询 Sandbox 失败，错误码: {}, 信息: {}", e.getCode(), e.getMessage(), e);
            throw e;
        } catch (Exception e) {
            logger.error("查询 Sandbox 异常", e);
            throw new RuntimeException(e);
        }
    }

    /**
     * 删除 Sandbox - 调用阿里云 AgentRun API
     *
     * @param sandboxId Sandbox ID
     * @return 是否成功
     */
    @Override
    public boolean deleteSandbox(String sandboxId) {
        logger.info("调用阿里云 API 删除 Sandbox: sandboxId={}", sandboxId);

        try {
            // 调用删除沙箱 API
            com.aliyun.agentrun20250910.models.DeleteSandboxResponse response =
                    agentRunClient.deleteSandbox(sandboxId);

            logger.info("Sandbox 删除请求已发送: id={}", sandboxId);
            return response != null; // 代表请求成功发送

        } catch (TeaException e) {
            logger.error("调用阿里云 API 删除 Sandbox 失败，错误码: {}, 信息: {}", e.getCode(), e.getMessage(), e);
            return false;
        } catch (Exception e) {
            logger.error("删除 Sandbox 异常", e);
            return false;
        }
    }

    /**
     * 发送健康检查请求
     * 
     * 通过向 HealthCheckEndpoint 发送 GET 请求来刷新 sandbox 的空闲超时时间
     *
     * @param sandbox Sandbox 实例
     * @return 是否成功
     */
    @Override
    public boolean sendHealthCheck(Sandbox sandbox) {
        if (sandbox == null || sandbox.getEndpoint() == null) {
            logger.warn("无法发送健康检查：sandbox 或 endpoint 为空");
            return false;
        }

        String healthCheckUrl = sandbox.getEndpoint().GetHealthCheckEndpoint();
        logger.debug("发送健康检查请求: sandboxId={}, url={}", sandbox.getSandboxId(), healthCheckUrl);

        HttpURLConnection connection = null;
        try {
            URL url = new URL(healthCheckUrl);
            connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(10000); // 10 秒连接超时
            connection.setReadTimeout(10000);    // 10 秒读取超时
            
            int responseCode = connection.getResponseCode();
            
            if (responseCode >= 200 && responseCode < 300) {
                logger.info("健康检查成功: sandboxId={}, responseCode={}", sandbox.getSandboxId(), responseCode);
                return true;
            } else {
                logger.warn("健康检查返回非成功状态码: sandboxId={}, responseCode={}", sandbox.getSandboxId(), responseCode);
                return false;
            }

        } catch (Exception e) {
            logger.error("健康检查请求异常: sandboxId={}", sandbox.getSandboxId(), e);
            return false;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /**
     * 验证 Sandbox 是否真正可用
     * 
     * 通过调用云端 API 查询 sandbox 状态
     *
     * @param sandboxId Sandbox ID
     * @return 验证结果
     */
    @Override
    public SandboxValidationResult validateSandbox(String sandboxId) {
        if (sandboxId == null || sandboxId.isEmpty()) {
            return SandboxValidationResult.invalid(null, "Sandbox ID is empty", true);
        }

        logger.info("验证 Sandbox 状态: sandboxId={}", sandboxId);

        try {
            // 调用云端 API 查询 sandbox 状态
            com.aliyun.agentrun20250910.models.GetSandboxResponse response =
                    agentRunClient.getSandbox(sandboxId);

            if (response == null || response.getBody() == null || response.getBody().getData() == null) {
                logger.warn("Sandbox 查询返回空结果: sandboxId={}", sandboxId);
                return SandboxValidationResult.invalid(null, "Sandbox not found or query returned empty", true);
            }

            com.aliyun.agentrun20250910.models.Sandbox sandboxData = response.getBody().getData();
            String status = sandboxData.getStatus();

            logger.info("Sandbox 状态查询结果: sandboxId={}, status={}", sandboxId, status);

            // 根据状态判断是否可用
            // 常见状态: Running, Pending, Creating, Stopping, Stopped, Error, Deleted
            if ("Running".equalsIgnoreCase(status)) {
                return SandboxValidationResult.valid(status);
            } else if ("Pending".equalsIgnoreCase(status) || "Creating".equalsIgnoreCase(status)) {
                // 还在创建中，暂时不可用但不需要重建
                return SandboxValidationResult.invalid(status, "Sandbox is still initializing", false);
            } else if ("Stopped".equalsIgnoreCase(status) || "Stopping".equalsIgnoreCase(status)) {
                // 已停止，需要重建
                return SandboxValidationResult.invalid(status, "Sandbox is stopped", true);
            } else if ("Deleted".equalsIgnoreCase(status) || "Error".equalsIgnoreCase(status)) {
                // 已删除或错误，需要重建
                return SandboxValidationResult.invalid(status, "Sandbox is deleted or in error state", true);
            } else {
                // 未知状态，标记为需要重建
                logger.warn("Sandbox 状态未知: sandboxId={}, status={}", sandboxId, status);
                return SandboxValidationResult.invalid(status, "Unknown sandbox status: " + status, true);
            }

        } catch (TeaException e) {
            String errorCode = e.getCode();
            logger.error("验证 Sandbox 时阿里云 API 错误: sandboxId={}, code={}, message={}", 
                    sandboxId, errorCode, e.getMessage());
            
            // 常见错误码处理
            if ("NotFound".equalsIgnoreCase(errorCode) || "InvalidSandboxId.NotFound".equalsIgnoreCase(errorCode)
                    || "404".equals(errorCode)) {
                return SandboxValidationResult.invalid(null, "Sandbox not found (404)", true);
            } else if ("Forbidden".equalsIgnoreCase(errorCode) || "403".equals(errorCode)) {
                return SandboxValidationResult.invalid(null, "Access forbidden (403)", true);
            } else {
                return SandboxValidationResult.invalid(null, "API error: " + e.getMessage(), true);
            }

        } catch (Exception e) {
            logger.error("验证 Sandbox 异常: sandboxId={}", sandboxId, e);
            return SandboxValidationResult.invalid(null, "Validation error: " + e.getMessage(), true);
        }
    }

    public void setAppConfig(AppConfig appConfig) {
        this.appConfig = appConfig;
    }

    // 确保客户端能够访问
    public Client getAgentRunClient() {
        return agentRunClient;
    }
}
