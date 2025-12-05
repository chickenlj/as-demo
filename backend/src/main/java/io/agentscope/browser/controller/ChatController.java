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

package io.agentscope.browser.controller;

import io.agentscope.browser.agent.AgentscopeBrowserUseAgent;
import io.agentscope.browser.domain.ChatSession;
import io.agentscope.browser.domain.SandboxInstance;
import io.agentscope.browser.manager.ChatSessionManager;
import io.agentscope.browser.manager.SandboxManager;
import io.agentscope.runtime.engine.schemas.message.MessageType;
import io.agentscope.runtime.engine.schemas.message.Content;
import io.agentscope.runtime.engine.schemas.message.DataContent;
import io.agentscope.runtime.engine.schemas.message.TextContent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * REST controller for browser agent chat endpoints
 * 
 * 支持单用户多会话场景，通过 X-User-Id 请求头识别用户
 */
@RestController
@CrossOrigin(origins = "*")
public class ChatController {

    private static final Logger logger = LoggerFactory.getLogger(ChatController.class);
    
    private static final String DEFAULT_USER_ID = "default_user";

    private final AgentscopeBrowserUseAgent agent;
    private final ChatSessionManager chatSessionManager;
    private final SandboxManager sandboxManager;

    public ChatController(AgentscopeBrowserUseAgent agent, 
                          ChatSessionManager chatSessionManager,
                          SandboxManager sandboxManager) {
        this.agent = agent;
        this.chatSessionManager = chatSessionManager;
        this.sandboxManager = sandboxManager;
        
        // 设置 SandboxManager 到 Agent
        agent.setSandboxManager(sandboxManager);
    }

    /**
     * Stream chat completions endpoint (OpenAI-compatible)
     * 
     * @param userId 用户 ID（从请求头获取，默认为 default_user）
     * @param request 请求体
     * @return SSE 流
     */
    @PostMapping(value = {"/v1/chat/completions", "/chat/completions"},
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<String> streamChatCompletions(
            @RequestHeader(value = "X-User-Id", defaultValue = DEFAULT_USER_ID) String userId,
            @RequestBody Map<String, Object> request) {
        
        logger.info("Received chat completion request: userId={}", userId);

        @SuppressWarnings("unchecked")
        List<Map<String, String>> messages = (List<Map<String, String>>) request.get("messages");

        if (messages == null || messages.isEmpty()) {
            return Flux.error(new IllegalArgumentException("No messages provided"));
        }

        // 1. 获取或创建会话
        ChatSession session = chatSessionManager.getOrCreateSession(userId);
        String sessionId = session.getSessionId();
        
        logger.info("Using session: userId={}, sessionId={}, turnCount={}", 
                userId, sessionId, session.getTurnCount());

        // 2. 确保 Sandbox 可用
        try {
            SandboxInstance instance = sandboxManager.getOrCreateInstance(userId);
            session.setSandboxInstanceId(instance.getInstanceId());
            logger.debug("Sandbox ready: userId={}, instanceId={}", userId, instance.getInstanceId());
        } catch (Exception e) {
            logger.error("Failed to get or create sandbox: userId={}", userId, e);
            return Flux.error(new RuntimeException("Failed to initialize sandbox: " + e.getMessage()));
        }

        // 3. 记录对话轮次
        chatSessionManager.recordTurn(sessionId);

        // 4. 获取 Sandbox 信息（用于前端同步 VNC）
        SandboxInstance currentInstance = sandboxManager.getOrCreateInstance(userId);
        String sandboxInfoJson = buildSandboxInfoEvent(currentInstance);
        
        // 5. 执行对话，首先发送 Sandbox 信息
        return Flux.just(sandboxInfoJson)
            .concatWith(agent.chat(userId, sessionId, messages)
                .doOnNext(message -> {
                    // 记录每个流式消息的详细信息
                    if (message != null) {
                        String contentPreview = "";
                        if (message.getContent() != null && !message.getContent().isEmpty()) {
                            for (Content item : message.getContent()) {
                                if (item instanceof TextContent) {
                                    contentPreview = ((TextContent) item).getText();
                                    if (contentPreview != null && contentPreview.length() > 100) {
                                        contentPreview = contentPreview.substring(0, 100) + "...";
                                    }
                                    break;
                                }
                            }
                        }
                        logger.info("[LLM Stream] userId={}, sessionId={}, type={}, content={}", 
                                userId, sessionId, message.getType(), contentPreview);
                    }
                })
                .flatMap(message -> {
                    if (message == null) {
                        return Flux.just(simpleYield("", "content", null, null, null, null));
                    }

                    // Get message type
                    MessageType messageType = message.getType();
                    
                    // Log message type for debugging
                    logger.debug("[Message Processing] userId={}, sessionId={}, messageType={}", 
                            userId, sessionId, messageType);

                    // If it's TOOL_CALL or TOOL_RESPONSE, extract tool information
                    if (messageType == MessageType.TOOL_CALL || messageType == MessageType.TOOL_RESPONSE) {
                        String toolName = null;
                        String toolId = null;
                        String toolInput = null;
                        String toolResult = null;

                        // Extract tool information from content
                        if (message.getContent() != null && !message.getContent().isEmpty()) {
                            for (Content item : message.getContent()) {
                                if (item instanceof TextContent) {
                                    TextContent textContent = (TextContent) item;
                                    String text = textContent.getText();
                                    if (text != null && !text.isEmpty()) {
                                        Map<String, String> toolInfo = parseToolInfo(text);
                                        if (toolInfo != null) {
                                            toolName = toolInfo.get("toolName");
                                            toolId = toolInfo.get("toolId");
                                            if (messageType == MessageType.TOOL_CALL) {
                                                toolInput = toolInfo.get("toolInput");
                                            } else {
                                                toolResult = toolInfo.get("toolResult");
                                            }
                                        }
                                    }
                                } else if (item instanceof DataContent) {
                                    DataContent dataContent = (DataContent) item;
                                    Map<String, Object> data = dataContent.getData();
                                    if (data != null) {
                                        toolName = data.containsKey("name") ? String.valueOf(data.get("name")) : null;
                                        toolId = data.containsKey("id") ? String.valueOf(data.get("id")) : null;
                                        if (messageType == MessageType.TOOL_CALL) {
                                            toolInput = data.containsKey("input") ? String.valueOf(data.get("input")) : null;
                                        } else {
                                            toolResult = data.containsKey("result") ? String.valueOf(data.get("result")) : null;
                                        }
                                    }
                                }
                            }
                        }

                        logger.info("[Tool Call Detected] userId={}, sessionId={}, messageType={}, toolName={}, toolId={}", 
                                userId, sessionId, messageType, toolName, toolId);
                        
                        return Flux.just(simpleYield("", "content", messageType.name(), toolName, toolId,
                                messageType == MessageType.TOOL_CALL ? toolInput : toolResult));
                    }

                    if (message.getContent() == null || message.getContent().isEmpty()) {
                        return Flux.just(simpleYield("", "content", messageType != null ? messageType.name() : null, null, null, null));
                    }

                    List<Content> contentList = message.getContent();
                    StringBuilder responseBuilder = new StringBuilder();

                    for (Content item : contentList) {
                        if (item instanceof TextContent) {
                            TextContent textContent = (TextContent) item;
                            String text = textContent.getText();
                            if (text != null && !text.isEmpty()) {
                                responseBuilder.append(text);
                            }
                        } else if (item instanceof DataContent) {
                            DataContent dataContent = (DataContent) item;
                            Map<String, Object> data = dataContent.getData();
                            if (data != null && data.containsKey("name")) {
                                String toolName = String.valueOf(data.get("name"));
                                responseBuilder.append("Using tool: ").append(toolName).append("\n");
                            }
                        }
                    }

                    String response = responseBuilder.toString();
                    if (!response.isEmpty()) {
                        return Flux.just(simpleYield(response, "content", messageType != null ? messageType.name() : null, null, null, null));
                    } else {
                        return Flux.just(simpleYield("", "content", messageType != null ? messageType.name() : null, null, null, null));
                    }
                })
                .doOnComplete(() -> {
                    // 5. 更新会话活动时间
                    chatSessionManager.updateSessionActivity(sessionId);
                }).doOnCancel(() -> {
                    logger.info("Chat completion stream cancelled: userId={}, sessionId={}", userId, sessionId);
                    })
                .onErrorResume(error -> {
                    logger.error("Error during chat completion: userId={}", userId, error);
                    return Flux.just(simpleYield("Error: " + error.getMessage(), "content", null, null, null, null));
                }));
    }

    /**
     * Simple chat completions endpoint
     * 
     * @param userId 用户 ID
     * @param userMessage 用户消息
     * @return SSE 流
     */
    @PostMapping(value = {"/v1/chatSimple/completions", "/chatSimple/completions"},
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<String> streamChatSimpleCompletions(
            @RequestHeader(value = "X-User-Id", defaultValue = DEFAULT_USER_ID) String userId,
            @RequestParam String userMessage) {
        
        logger.info("Received simple chat completion request: userId={}", userId);

        if (userMessage == null || userMessage.isEmpty()) {
            return Flux.error(new IllegalArgumentException("No messages provided"));
        }

        // 1. 获取或创建会话
        ChatSession session = chatSessionManager.getOrCreateSession(userId);
        String sessionId = session.getSessionId();

        // 2. 确保 Sandbox 可用
        try {
            SandboxInstance instance = sandboxManager.getOrCreateInstance(userId);
            session.setSandboxInstanceId(instance.getInstanceId());
        } catch (Exception e) {
            logger.error("Failed to get or create sandbox: userId={}", userId, e);
            return Flux.error(new RuntimeException("Failed to initialize sandbox: " + e.getMessage()));
        }

        // 3. 记录对话轮次
        chatSessionManager.recordTurn(sessionId);

        // 4. 获取 Sandbox 信息（用于前端同步 VNC）
        SandboxInstance currentInstance = sandboxManager.getOrCreateInstance(userId);
        String sandboxInfoJson = buildSandboxInfoEvent(currentInstance);

        return Flux.just(sandboxInfoJson)
            .concatWith(agent.chatSimple(userId, sessionId, userMessage)
                .doOnNext(message -> {
                    // 记录每个流式消息的详细信息
                    if (message != null) {
                        String contentPreview = "";
                        if (message.getContent() != null && !message.getContent().isEmpty()) {
                            for (Content item : message.getContent()) {
                                if (item instanceof TextContent) {
                                    contentPreview = ((TextContent) item).getText();
                                    if (contentPreview != null && contentPreview.length() > 100) {
                                        contentPreview = contentPreview.substring(0, 100) + "...";
                                    }
                                    break;
                                }
                            }
                        }
                        logger.info("[LLM Stream Simple] userId={}, sessionId={}, type={}, content={}", 
                                userId, sessionId, message.getType(), contentPreview);
                    }
                })
                .flatMap(message -> {
                    if (message == null) {
                        return Flux.just(simpleYield("", "content", null, null, null, null));
                    }

                    // Get message type
                    MessageType messageType = message.getType();

                    if (messageType == MessageType.TOOL_CALL || messageType == MessageType.TOOL_RESPONSE) {
                        String toolName = null;
                        String toolId = null;
                        String toolInput = null;
                        String toolResult = null;

                        if (message.getContent() != null && !message.getContent().isEmpty()) {
                            for (Content item : message.getContent()) {
                                if (item instanceof TextContent) {
                                    TextContent textContent = (TextContent) item;
                                    String text = textContent.getText();
                                    if (text != null && !text.isEmpty()) {
                                        Map<String, String> toolInfo = parseToolInfo(text);
                                        if (toolInfo != null) {
                                            toolName = toolInfo.get("toolName");
                                            toolId = toolInfo.get("toolId");
                                            if (messageType == MessageType.TOOL_CALL) {
                                                toolInput = toolInfo.get("toolInput");
                                            } else {
                                                toolResult = toolInfo.get("toolResult");
                                            }
                                        }
                                    }
                                } else if (item instanceof DataContent) {
                                    DataContent dataContent = (DataContent) item;
                                    Map<String, Object> data = dataContent.getData();
                                    if (data != null) {
                                        toolName = data.containsKey("name") ? String.valueOf(data.get("name")) : null;
                                        toolId = data.containsKey("id") ? String.valueOf(data.get("id")) : null;
                                        if (messageType == MessageType.TOOL_CALL) {
                                            toolInput = "";
                                        } else {
                                            toolResult = "";
                                        }
                                    }
                                }
                            }
                        }

                        return Flux.just(simpleYield("", "content", messageType.name(), toolName, toolId,
                                messageType == MessageType.TOOL_CALL ? toolInput : toolResult));
                    }

                    if (message.getContent() == null || message.getContent().isEmpty()) {
                        return Flux.just(simpleYield("", "content", messageType != null ? messageType.name() : null, null, null, null));
                    }

                    List<Content> contentList = message.getContent();
                    StringBuilder responseBuilder = new StringBuilder();

                    for (Content item : contentList) {
                        if (item instanceof TextContent) {
                            TextContent textContent = (TextContent) item;
                            String text = textContent.getText();
                            if (text != null && !text.isEmpty()) {
                                responseBuilder.append(text);
                            }
                        } else if (item instanceof DataContent) {
                            DataContent dataContent = (DataContent) item;
                            Map<String, Object> data = dataContent.getData();
                            if (data != null && data.containsKey("name")) {
                                String toolName = String.valueOf(data.get("name"));
                                responseBuilder.append("Using tool: ").append(toolName).append("\n");
                            }
                        }
                    }

                    String response = responseBuilder.toString();
                    if (!response.isEmpty()) {
                        return Flux.just(simpleYield(response, "content", messageType != null ? messageType.name() : null, null, null, null));
                    } else {
                        return Flux.just(simpleYield("", "content", messageType != null ? messageType.name() : null, null, null, null));
                    }
                })
                .doOnComplete(() -> {
                    chatSessionManager.updateSessionActivity(sessionId);
                })
                .onErrorResume(error -> {
                    logger.error("Error during chat completion: userId={}", userId, error);
                    return Flux.just(simpleYield("Error: " + error.getMessage(), "content", null, null, null, null));
                }));
    }

    /**
     * Get browser environment info for a specific user
     * 
     * 此接口会验证 sandbox 状态，如果不可用会尝试重建
     * 
     * @param userId 用户 ID
     * @return 环境信息
     */
    @GetMapping("/env_info")
    public ResponseEntity<Map<String, String>> getEnvInfo(
            @RequestHeader(value = "X-User-Id", defaultValue = DEFAULT_USER_ID) String userId) {
        
        logger.info("Received env_info request: userId={}", userId);

        try {
            // 使用验证方法获取或确保 Sandbox 可用
            SandboxManager.SandboxValidationResult validationResult = 
                    sandboxManager.validateAndEnsureInstance(userId);
            
            if (validationResult.ready() && validationResult.instance() != null) {
                SandboxInstance instance = validationResult.instance();
                String baseUrl = instance.getSandbox().getEndpoint().GetVNCEndpoint();
                
                Map<String, String> response = new HashMap<>();
                response.put("baseUrl", baseUrl);
                response.put("runtimeToken", baseUrl);
                response.put("sandboxId", instance.getSandbox().getSandboxId());
                response.put("instanceId", instance.getInstanceId());
                response.put("status", instance.getStatus().name());
                response.put("ready", "true");
                
                logger.info("Returning env_info: userId={}, sandboxId={}, status={}", 
                        userId, instance.getSandbox().getSandboxId(), validationResult.status());
                return ResponseEntity.ok(response);
            } else if (validationResult.valid() && validationResult.instance() != null) {
                // Sandbox 正在初始化中
                SandboxInstance instance = validationResult.instance();
                String baseUrl = instance.getSandbox().getEndpoint().GetVNCEndpoint();
                
                Map<String, String> response = new HashMap<>();
                response.put("baseUrl", baseUrl);
                response.put("runtimeToken", baseUrl);
                response.put("sandboxId", instance.getSandbox().getSandboxId());
                response.put("instanceId", instance.getInstanceId());
                response.put("status", validationResult.status());
                response.put("ready", "false");
                response.put("message", validationResult.message());
                
                logger.info("Sandbox initializing: userId={}, status={}, message={}", 
                        userId, validationResult.status(), validationResult.message());
                return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
            } else {
                // Sandbox 不可用
                Map<String, String> errorResponse = new HashMap<>();
                errorResponse.put("error", "Sandbox unavailable: " + validationResult.message());
                errorResponse.put("status", validationResult.status());
                errorResponse.put("ready", "false");
                
                logger.warn("Sandbox unavailable: userId={}, status={}, message={}", 
                        userId, validationResult.status(), validationResult.message());
                return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(errorResponse);
            }
        } catch (Exception e) {
            logger.error("Failed to get env_info: userId={}", userId, e);
            
            Map<String, String> errorResponse = new HashMap<>();
            errorResponse.put("error", "Failed to get sandbox info: " + e.getMessage());
            errorResponse.put("ready", "false");
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(errorResponse);
        }
    }

    /**
     * Get session info
     * 
     * @param userId 用户 ID
     * @return 会话信息
     */
    @GetMapping("/session_info")
    public ResponseEntity<Map<String, Object>> getSessionInfo(
            @RequestHeader(value = "X-User-Id", defaultValue = DEFAULT_USER_ID) String userId) {
        
        logger.info("Received session_info request: userId={}", userId);

        ChatSession session = chatSessionManager.getOrCreateSession(userId);
        
        Map<String, Object> response = new HashMap<>();
        response.put("sessionId", session.getSessionId());
        response.put("userId", session.getUserId());
        response.put("turnCount", session.getTurnCount());
        response.put("createdAt", session.getCreatedAt());
        response.put("lastAccessAt", session.getLastAccessAt());
        response.put("remainingTime", session.getRemainingTime());
        response.put("active", session.isActive());
        response.put("sandboxInstanceId", session.getSandboxInstanceId());
        
        return ResponseEntity.ok(response);
    }

    /**
     * 检查并确保 Sandbox 可用
     * 
     * 前端页面加载时调用此接口，验证 sandbox 真实状态：
     * - 如果 sandbox 不可用（404/403/已停止等），会自动重建
     * - 返回 sandbox 的最新状态和 VNC 连接信息
     *
     * @param userId 用户 ID
     * @param forceRecreate 是否强制重建（即使当前可用）
     * @return sandbox 状态和连接信息
     */
    @GetMapping("/sandbox/status")
    public ResponseEntity<Map<String, Object>> checkSandboxStatus(
            @RequestHeader(value = "X-User-Id", defaultValue = DEFAULT_USER_ID) String userId,
            @RequestParam(value = "forceRecreate", defaultValue = "false") boolean forceRecreate) {
        
        logger.info("检查 Sandbox 状态: userId={}, forceRecreate={}", userId, forceRecreate);

        Map<String, Object> response = new HashMap<>();
        response.put("userId", userId);
        response.put("timestamp", System.currentTimeMillis());

        try {
            SandboxManager.SandboxValidationResult validationResult;
            
            if (forceRecreate) {
                // 强制重建
                logger.info("强制重建 Sandbox: userId={}", userId);
                SandboxInstance newInstance = sandboxManager.recreateInstance(userId);
                validationResult = SandboxManager.SandboxValidationResult.ready(newInstance);
            } else {
                // 验证并确保可用
                validationResult = sandboxManager.validateAndEnsureInstance(userId);
            }

            response.put("ready", validationResult.ready());
            response.put("valid", validationResult.valid());
            response.put("status", validationResult.status());
            response.put("message", validationResult.message());

            if (validationResult.instance() != null) {
                SandboxInstance instance = validationResult.instance();
                response.put("sandboxId", instance.getSandbox().getSandboxId());
                response.put("instanceId", instance.getInstanceId());
                response.put("instanceStatus", instance.getStatus().name());
                
                // VNC 连接信息
                String vncUrl = instance.getSandbox().getEndpoint().GetVNCEndpoint();
                response.put("vncUrl", vncUrl);
                
                // 剩余时间信息
                response.put("remainingIdleTime", instance.getRemainingIdleTime());
                response.put("remainingMaxLifetime", instance.getRemainingMaxLifetime());
            }

            HttpStatus httpStatus = validationResult.ready() ? HttpStatus.OK : HttpStatus.ACCEPTED;
            logger.info("Sandbox 状态检查完成: userId={}, ready={}, status={}", 
                    userId, validationResult.ready(), validationResult.status());
            
            return ResponseEntity.status(httpStatus).body(response);

        } catch (Exception e) {
            logger.error("检查 Sandbox 状态异常: userId={}", userId, e);
            
            response.put("ready", false);
            response.put("valid", false);
            response.put("status", "Error");
            response.put("message", "Failed to check sandbox status: " + e.getMessage());
            response.put("error", e.getClass().getSimpleName());
            
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }

    /**
     * 强制重建 Sandbox
     * 
     * 当用户确认需要重建时调用
     *
     * @param userId 用户 ID
     * @return 新的 sandbox 信息
     */
    @PostMapping("/sandbox/recreate")
    public ResponseEntity<Map<String, Object>> recreateSandbox(
            @RequestHeader(value = "X-User-Id", defaultValue = DEFAULT_USER_ID) String userId) {
        
        logger.info("请求重建 Sandbox: userId={}", userId);

        Map<String, Object> response = new HashMap<>();
        response.put("userId", userId);
        response.put("timestamp", System.currentTimeMillis());

        try {
            SandboxInstance newInstance = sandboxManager.recreateInstance(userId);
            
            response.put("success", true);
            response.put("sandboxId", newInstance.getSandbox().getSandboxId());
            response.put("instanceId", newInstance.getInstanceId());
            response.put("status", newInstance.getStatus().name());
            response.put("vncUrl", newInstance.getSandbox().getEndpoint().GetVNCEndpoint());
            response.put("message", "Sandbox recreated successfully");

            logger.info("Sandbox 重建成功: userId={}, sandboxId={}", userId, newInstance.getSandbox().getSandboxId());
            return ResponseEntity.ok(response);

        } catch (Exception e) {
            logger.error("重建 Sandbox 异常: userId={}", userId, e);
            
            response.put("success", false);
            response.put("message", "Failed to recreate sandbox: " + e.getMessage());
            response.put("error", e.getClass().getSimpleName());
            
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }

    /**
     * 替换 Sandbox 实例
     * 
     * 当用户点击 reconnect 按钮时调用，会：
     * 1. 删除旧的 Sandbox 实例（包括云端 Sandbox 和本地 MCP Server）
     * 2. 创建新的 Sandbox 实例
     * 3. 返回新的 sandbox 信息
     *
     * @param userId 用户 ID
     * @return 新的 sandbox 信息
     */
    @PostMapping("/sandbox/replace")
    public ResponseEntity<Map<String, Object>> replaceSandbox(
            @RequestHeader(value = "X-User-Id", defaultValue = DEFAULT_USER_ID) String userId) {
        
        logger.info("请求替换 Sandbox: userId={}", userId);

        Map<String, Object> response = new HashMap<>();
        response.put("userId", userId);
        response.put("timestamp", System.currentTimeMillis());

        try {
            logger.info("准备替换 Sandbox: userId={}", userId);
            
            // recreateInstance 会：
            // 1. 从 instancePool 中移除旧实例
            // 2. 异步销毁旧实例（包括删除云端 Sandbox 和关闭 MCP Server）
            // 3. 创建新实例
            SandboxInstance newInstance = sandboxManager.recreateInstance(userId);
            
            response.put("success", true);
            response.put("sandboxId", newInstance.getSandbox().getSandboxId());
            response.put("instanceId", newInstance.getInstanceId());
            response.put("status", newInstance.getStatus().name());
            response.put("vncUrl", newInstance.getSandbox().getEndpoint().GetVNCEndpoint());
            response.put("message", "Sandbox replaced successfully");
            
            logger.info("Sandbox 替换成功: userId={}, newSandboxId={}", 
                    userId, newInstance.getSandbox().getSandboxId());
            
            return ResponseEntity.ok(response);

        } catch (Exception e) {
            logger.error("替换 Sandbox 异常: userId={}", userId, e);
            
            response.put("success", false);
            response.put("message", "Failed to replace sandbox: " + e.getMessage());
            response.put("error", e.getClass().getSimpleName());
            
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }

    /**
     * Format response as SSE (Server-Sent Events) compatible string
     * 
     * Note: Spring WebFlux automatically adds "data:" prefix and "\n\n" suffix
     * when using MediaType.TEXT_EVENT_STREAM_VALUE, so we only return the JSON payload.
     */
    private String simpleYield(String content, String ctype, String messageType, String toolName, String toolId, String toolData) {
        Map<String, Object> response = wrapAsOpenAIResponse(content, content, ctype, messageType, toolName, toolId, toolData);

        try {
            // Use simple JSON formatting
            // Spring WebFlux handles SSE formatting (data: prefix and \n\n suffix) automatically
            return toJson(response);
        } catch (Exception e) {
            logger.error("Error formatting response", e);
            return "{\"error\": \"" + e.getMessage() + "\"}";
        }
    }

    /**
     * Wrap content as OpenAI-compatible response
     */
    private Map<String, Object> wrapAsOpenAIResponse(String textContent, String cardContent, String ctype, String messageType, String toolName, String toolId, String toolData) {
        String contentType;

        switch (ctype) {
            case "think":
                contentType = "reasoning_content";
                break;
            case "site":
                contentType = "site_content";
                break;
            default:
                contentType = "content";
                break;
        }

        Map<String, Object> delta = new HashMap<>();
        delta.put(contentType, textContent);
        delta.put("cards", cardContent);
        // Add messageType to delta if present
        if (messageType != null) {
            delta.put("messageType", messageType);
        }
        // Add tool information if present
        if (toolName != null) {
            delta.put("toolName", toolName);
        }
        if (toolId != null) {
            delta.put("toolId", toolId);
        }
        if (toolData != null) {
            if (MessageType.TOOL_CALL.name().equals(messageType)) {
                delta.put("toolInput", toolData);
            } else if (MessageType.TOOL_RESPONSE.name().equals(messageType)) {
                delta.put("toolResult", toolData);
            }
        }

        Map<String, Object> choice = new HashMap<>();
        choice.put("delta", delta);
        choice.put("index", 0);
        choice.put("finish_reason", null);

        Map<String, Object> response = new HashMap<>();
        response.put("id", "chat_" + System.currentTimeMillis());
        response.put("object", "chat.completion.chunk");
        response.put("created", System.currentTimeMillis() / 1000);
        response.put("choices", java.util.Arrays.asList(choice));

        return response;
    }

    /**
     * Simple JSON serialization
     */
    private String toJson(Map<String, Object> map) {
        StringBuilder json = new StringBuilder("{");

        boolean first = true;
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            if (!first) {
                json.append(",");
            }
            first = false;

            json.append("\"").append(entry.getKey()).append("\":");
            json.append(toJsonValue(entry.getValue()));
        }

        json.append("}");
        return json.toString();
    }

    private String toJsonValue(Object value) {
        if (value == null) {
            return "null";
        } else if (value instanceof String) {
            return "\"" + escapeJson((String) value) + "\"";
        } else if (value instanceof Number) {
            return value.toString();
        } else if (value instanceof Boolean) {
            return value.toString();
        } else if (value instanceof List) {
            @SuppressWarnings("unchecked")
            List<Object> list = (List<Object>) value;
            StringBuilder json = new StringBuilder("[");
            boolean first = true;
            for (Object item : list) {
                if (!first) {
                    json.append(",");
                }
                first = false;
                json.append(toJsonValue(item));
            }
            json.append("]");
            return json.toString();
        } else if (value instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> map = (Map<String, Object>) value;
            return toJson(map);
        }
        return "\"" + value.toString() + "\"";
    }

    private String escapeJson(String str) {
        return str.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }

    /**
     * Build SANDBOX_INFO event for SSE stream
     * 
     * This is sent at the beginning of chat response to let frontend sync VNC connection
     */
    private String buildSandboxInfoEvent(SandboxInstance instance) {
        Map<String, Object> delta = new HashMap<>();
        delta.put("content", "");
        delta.put("cards", "");
        delta.put("messageType", "SANDBOX_INFO");
        
        if (instance != null && instance.getSandbox() != null) {
            delta.put("sandboxId", instance.getSandbox().getSandboxId());
            delta.put("instanceId", instance.getInstanceId());
            delta.put("vncUrl", instance.getSandbox().getEndpoint().GetVNCEndpoint());
        }

        Map<String, Object> choice = new HashMap<>();
        choice.put("delta", delta);
        choice.put("index", 0);
        choice.put("finish_reason", null);

        Map<String, Object> response = new HashMap<>();
        response.put("id", "sandbox_" + System.currentTimeMillis());
        response.put("object", "chat.completion.chunk");
        response.put("created", System.currentTimeMillis() / 1000);
        response.put("choices", java.util.Arrays.asList(choice));

        return toJson(response);
    }

    /**
     * Parse tool information from Map string format
     */
    private Map<String, String> parseToolInfo(String mapString) {
        if (mapString == null || !mapString.startsWith("{") || !mapString.endsWith("}")) {
            return null;
        }

        Map<String, String> result = new HashMap<>();
        try {
            // Remove outer braces
            String content = mapString.substring(1, mapString.length() - 1).trim();
            if (content.isEmpty()) {
                return result;
            }

            // Split by comma
            String[] pairs = content.split(",");
            for (String pair : pairs) {
                String[] keyValue = pair.split("=", 2);
                if (keyValue.length == 2) {
                    String key = keyValue[0].trim();
                    String value = keyValue[1].trim();
                    result.put(key, value);
                }
            }
        } catch (Exception e) {
            logger.warn("Failed to parse tool info from string: " + mapString, e);
            return null;
        }

        return result;
    }
}
