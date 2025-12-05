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

package io.agentscope.browser.agent;

import io.agentscope.browser.BrowserAgentApplication;
import io.agentscope.browser.constants.Prompts;
import io.agentscope.browser.domain.SandboxInstance;
import io.agentscope.browser.manager.SandboxManager;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.formatter.dashscope.DashScopeChatFormatter;
import io.agentscope.core.memory.InMemoryMemory;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.mcp.McpClientBuilder;
import io.agentscope.core.tool.mcp.McpClientWrapper;
import io.agentscope.runtime.engine.Runner;
import io.agentscope.runtime.engine.agents.agentscope.AgentScopeAgent;
import io.agentscope.runtime.engine.memory.context.ContextComposer;
import io.agentscope.runtime.engine.memory.context.ContextManager;
import io.agentscope.runtime.engine.schemas.message.MessageType;
import io.agentscope.runtime.engine.memory.persistence.memory.service.InMemoryMemoryService;
import io.agentscope.runtime.engine.memory.persistence.session.InMemorySessionHistoryService;
import io.agentscope.runtime.engine.memory.service.MemoryService;
import io.agentscope.runtime.engine.memory.service.SessionHistoryService;
import io.agentscope.runtime.engine.schemas.agent.AgentRequest;
import io.agentscope.runtime.engine.schemas.message.Event;
import io.agentscope.runtime.engine.schemas.message.Message;
import io.agentscope.runtime.engine.schemas.message.TextContent;
import io.agentscope.runtime.engine.service.EnvironmentManager;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;

/**
 * AgentScope browser use agent implementation in Java
 * 
 * 支持多用户场景，每个用户有独立的 Sandbox 和 MCP Client
 */
public class AgentscopeBrowserUseAgent {

    private static final Logger logger = LoggerFactory.getLogger(AgentscopeBrowserUseAgent.class);

    private static final String DEFAULT_USER_ID = "default_user";
    private static final String DEFAULT_SESSION_ID = "default_session";

    private ConcurrentMap<String, Runner> userRunners = new ConcurrentHashMap<>();

    private String apiKey;

    private ContextManager contextManager;
    private EnvironmentManager environmentManager;
    private MemoryService memoryService;
    private SessionHistoryService sessionHistoryService;
    
    private final BrowserAgentApplication.RunnerHolder runnerHolder;
    
    /**
     * SandboxManager 用于管理 Sandbox 和 MCP Client
     */
    private SandboxManager sandboxManager;
    
    /**
     * 已注册 MCP Client 的用户（userId -> instanceId）
     * 用于检测 Sandbox 重建并刷新 MCP Client
     */
    private final Map<String, String> registeredMcpInstances = new ConcurrentHashMap<>();
    
    /**
     * 全局 Toolkit（共享）
     * 包含 SSE MCP Client 和所有用户的 Playwright MCP Client
     */
    private Toolkit globalToolkit;
    
    /**
     * SSE MCP Client（共享的，如天气服务等）
     */
    private McpClientWrapper sharedSseMcpClient;

    public AgentscopeBrowserUseAgent(BrowserAgentApplication.RunnerHolder runnerHolder) {
        this.runnerHolder = runnerHolder;
    }
    
    /**
     * 设置 SandboxManager
     * 
     * @param sandboxManager SandboxManager 实例
     */
    public void setSandboxManager(SandboxManager sandboxManager) {
        this.sandboxManager = sandboxManager;
    }

    /**
     * Connect and initialize the agent
     */
    public void connect() throws Exception {
        logger.info("Initializing AgentscopeBrowserUseAgent...");

        buildContextManager();

        // 初始化共享的 SSE MCP Client
        try {
            sharedSseMcpClient = configureSseMcp();
        } catch (Exception e) {
            logger.warn("Failed to connect to SSE MCP server, continuing without it: {}", e.getMessage());
        }

        // Initialize chat model
        this.apiKey = checkEnv();

        // 创建全局 Toolkit（包含共享的 SSE MCP Client）
        globalToolkit = new Toolkit();
        globalToolkit.registerMcpClient(configureSseMcp()).block();
        if (sharedSseMcpClient != null) {
            globalToolkit.registerMcpClient(sharedSseMcpClient).block();
        }

    }

    public synchronized Runner getRunner(String userId) {
        if (userRunners.get(userId) != null) {
            return userRunners.get(userId);
        }

        // Create Agent
        AgentScopeAgent agent = buildAgentScopeAgent(apiKey, globalToolkit);

        // Initialize runner
        Runner runner = Runner.builder()
                .agent(agent)
                .contextManager(contextManager)
                .environmentManager(environmentManager)
                .build();

        // Set runner to the holder so it can be accessed as a bean
        runnerHolder.setRunner(runner);
        userRunners.put(userId, runner);

        logger.info("AgentscopeBrowserUseAgent initialized successfully");
        return runner;
    }


    private void buildContextManager() throws InterruptedException, ExecutionException {
        // Initialize session history service
        sessionHistoryService = new InMemorySessionHistoryService();
        // Create default session
        sessionHistoryService.createSession(DEFAULT_USER_ID, Optional.of(DEFAULT_SESSION_ID)).get();
        // Initialize memory service
        memoryService = new InMemoryMemoryService();

        // Initialize context manager
        contextManager = new ContextManager(
                ContextComposer.class,
                sessionHistoryService,
                memoryService
        );
        contextManager.start().get();
    }

    @NotNull
    private static String checkEnv() {
        String apiKey = System.getenv("DASHSCOPE_API_KEY");
        if (apiKey == null || apiKey.isEmpty()) {
            apiKey = System.getenv("AI_DASHSCOPE_API_KEY");
        }

        if (apiKey == null || apiKey.isEmpty()) {
            throw new RuntimeException("DASHSCOPE_API_KEY or AI_DASHSCOPE_API_KEY environment variable not set");
        }
        return apiKey;
    }

    private static AgentScopeAgent buildAgentScopeAgent(String apiKey, Toolkit toolkit) {
        ReActAgent.Builder agentBuilder =
                ReActAgent.builder()
                        .name("Assistant")
                        .sysPrompt(Prompts.SYSTEM_PROMPT)
                        .model(
                                io.agentscope.core.model.DashScopeChatModel.builder()
                                        .apiKey(apiKey)
                                        .modelName("qwen-plus")
                                        .stream(true)
                                        .enableThinking(true)
                                        .formatter(new DashScopeChatFormatter())
                                        .defaultOptions(
                                                GenerateOptions.builder()
                                                        .thinkingBudget(1024)
                                                        .build())
                                        .build())
                        .memory(new InMemoryMemory())
                        .toolkit(toolkit);

        AgentScopeAgent agent = AgentScopeAgent.builder()
                .agent(agentBuilder)
                .build();
        return agent;
    }

    /**
     * 确保用户的 MCP Client 已注册到全局 Toolkit
     * 
     * 在每次请求前调用：
     * - 如果用户的 MCP Client 还没注册，则注册
     * - 如果 SandboxInstance 已重建（instanceId 变化），则重新注册
     * 
     * @param userId 用户 ID
     */
    public void ensureUserMcpClientRegistered(String userId) {
        if (sandboxManager == null || globalToolkit == null) {
            logger.warn("SandboxManager or globalToolkit not initialized");
            return;
        }
        
        try {
            // 获取或创建 SandboxInstance
            SandboxInstance instance = sandboxManager.getOrCreateInstance(userId);
            if (instance == null || instance.getMcpClient() == null) {
                logger.warn("No MCP Client available for user: {}", userId);
                return;
            }
            
            String currentInstanceId = instance.getInstanceId();
            String registeredInstanceId = registeredMcpInstances.get(userId);
            
            // 检查是否需要（重新）注册
            if (registeredInstanceId == null) {
                // 首次注册
                registerMcpClient(userId, instance);
            } else if (!registeredInstanceId.equals(currentInstanceId)) {
                // SandboxInstance 已重建，需要重新注册
                logger.info("SandboxInstance rebuilt for user: {}, re-registering MCP Client. Old instanceId={}, new instanceId={}",
                        userId, registeredInstanceId, currentInstanceId);
                registerMcpClient(userId, instance);
            } else {
                logger.debug("MCP Client already registered for user: {}, instanceId={}", userId, currentInstanceId);
            }
            
        } catch (Exception e) {
            logger.error("Failed to ensure MCP Client for user: {}", userId, e);
        }
    }
    
    /**
     * 注册 MCP Client 到全局 Toolkit
     */
    private void registerMcpClient(String userId, SandboxInstance instance) {
        logger.info("Registering MCP Client for user: {}, instanceId={}", userId, instance.getInstanceId());
        
        try {
            globalToolkit.registerMcpClient(instance.getMcpClient()).block();
            registeredMcpInstances.put(userId, instance.getInstanceId());
            logger.info("Successfully registered MCP Client for user: {} to global Toolkit", userId);
        } catch (Exception e) {
            logger.error("Failed to register MCP Client for user: {}", userId, e);
            throw new RuntimeException("Failed to register MCP Client", e);
        }
    }
    
    /**
     * 刷新用户的 MCP Client（当 Sandbox 重建时调用）
     * 
     * 移除已注册记录，下次请求时会重新注册
     * 
     * @param userId 用户 ID
     */
    public void refreshUserMcpClient(String userId) {
        logger.info("Marking MCP Client refresh needed for user: {}", userId);
        registeredMcpInstances.remove(userId);
    }

    private static McpClientWrapper configureSseMcp() {
        String weatherMcpUrl = System.getenv("WEATHER_MCP_ENDPOINT");
        if (weatherMcpUrl == null || weatherMcpUrl.isEmpty()) {
            weatherMcpUrl = "http://47.98.196.120/mcp-servers/agentscope-mcp-provider/sse";
        }

        logger.info("Using weather mcp url: {}", weatherMcpUrl);

        McpClientBuilder builder = McpClientBuilder.create("mcp-sse")
                .sseTransport(weatherMcpUrl);

        logger.info("Connecting to SSE MCP server...");

        try {
            McpClientWrapper client = builder.buildSync();
            logger.info("Connected to SSE MCP server");
            return client;

        } catch (Exception e) {
            logger.error("Failed to connect to SSE MCP server: {}", e.getMessage());
            throw e;
        }
    }

    /**
     * Simple chat with default user
     */
    public Flux<Message> chatSimple(String userMessage) {
        return chatSimple(DEFAULT_USER_ID, DEFAULT_SESSION_ID, userMessage);
    }

    /**
     * Simple chat with specified user and session
     * 
     * @param userId 用户 ID
     * @param sessionId 会话 ID
     * @param userMessage 用户消息
     * @return 响应消息流
     */
    public Flux<Message> chatSimple(String userId, String sessionId, String userMessage) {
        // 确保用户的 MCP Client 已注册
        ensureUserMcpClientRegistered(userId);
        
        // 确保用户有会话
        ensureUserSession(userId, sessionId);
        
        // Convert chat messages to agent request format
        List<Message> convertedMessages = new ArrayList<>();

        Message message = new Message();
        message.setType(MessageType.USER);

        TextContent textContent = new TextContent();
        textContent.setText(userMessage);
        message.setContent(List.of(textContent));

        convertedMessages.add(message);

        // Create agent request
        AgentRequest request = new AgentRequest();
        request.setSessionId(sessionId);
        request.setUserId(userId);
        request.setInput(convertedMessages);

        // Stream query
        Flux<Event> eventStream = getRunner(userId).streamQuery(request);

        // Transform events to message content
        return eventStream
                .doOnNext(event -> {
                    // 记录每个流式事件
                    if (event instanceof Message) {
                        Message msg = (Message) event;
                        logger.debug("[Stream Token] userId={}, sessionId={}, type={}, content={}", 
                                userId, sessionId, msg.getType(), 
                                msg.getContent() != null ? msg.getContent().toString() : "null");
                    } else {
                        logger.debug("[Stream Event] userId={}, sessionId={}, eventClass={}", 
                                userId, sessionId, event.getClass().getSimpleName());
                    }
                })
                .filter(event -> event instanceof Message)
                .map(event -> (Message) event);
    }

    /**
     * Chat with the agent (default user)
     * 
     * @param chatMessages List of chat messages
     * @return Flux of response messages
     */
    public Flux<Message> chat(List<Map<String, String>> chatMessages) {
        return chat(DEFAULT_USER_ID, DEFAULT_SESSION_ID, chatMessages);
    }

    /**
     * Chat with the agent
     * 
     * @param userId 用户 ID
     * @param sessionId 会话 ID
     * @param chatMessages List of chat messages
     * @return Flux of response messages
     */
    public Flux<Message> chat(String userId, String sessionId, List<Map<String, String>> chatMessages) {
        // 确保用户的 MCP Client 已注册
        ensureUserMcpClientRegistered(userId);
        
        // 确保用户有会话
        ensureUserSession(userId, sessionId);
        
        // Convert chat messages to agent request format
        List<Message> convertedMessages = new ArrayList<>();

        Message message = new Message();
        message.setType(MessageType.USER);

        TextContent textContent = new TextContent();
        textContent.setText(chatMessages.get(chatMessages.size()-1).get("content"));
        message.setContent(List.of(textContent));

        convertedMessages.add(message);

        logger.debug("Chat request: userId={}, sessionId={}, message={}", userId, sessionId, 
                chatMessages.get(chatMessages.size()-1).get("content"));

        // Create agent request
        AgentRequest request = new AgentRequest();
        request.setSessionId(sessionId);
        request.setUserId(userId);
        request.setInput(convertedMessages);

        // Stream query
        Flux<Event> eventStream = getRunner(userId).streamQuery(request);

        // Transform events to message content
        return eventStream
                .doOnNext(event -> {
                    // 记录每个流式事件
                    if (event instanceof Message) {
                        Message msg = (Message) event;
                        logger.debug("[Stream Token] userId={}, sessionId={}, type={}, content={}", 
                                userId, sessionId, msg.getType(), 
                                msg.getContent() != null ? msg.getContent().toString() : "null");
                    } else {
                        logger.debug("[Stream Event] userId={}, sessionId={}, eventClass={}", 
                                userId, sessionId, event.getClass().getSimpleName());
                    }
                })
                .filter(event -> event instanceof Message)
                .map(event -> (Message) event);
    }
    
    /**
     * 确保用户有会话
     */
    private void ensureUserSession(String userId, String sessionId) {
        try {
            // 检查会话是否存在，不存在则创建
            sessionHistoryService.createSession(userId, Optional.of(sessionId)).get();
        } catch (Exception e) {
            // 会话可能已存在，忽略错误
            logger.debug("Session may already exist: userId={}, sessionId={}", userId, sessionId);
        }
    }

    /**
     * Get base URL for a user
     * 
     * @param userId 用户 ID
     * @return VNC URL
     */
    public String getBaseUrl(String userId) {
        if (sandboxManager != null) {
            try {
                SandboxInstance instance = sandboxManager.getOrCreateInstance(userId);
                if (instance != null && instance.getSandbox() != null) {
                    return instance.getSandbox().getEndpoint().GetVNCEndpoint();
                }
            } catch (Exception e) {
                logger.warn("Failed to get base URL for user: {}", userId, e);
            }
        }
        
        // Fallback to environment variable
        String baseUrl = System.getenv("BROWSER_BASE_URL");
        return baseUrl != null ? baseUrl : "";
    }
    
    /**
     * Get base URL (default user)
     */
    public String getBaseUrl() {
        return getBaseUrl(DEFAULT_USER_ID);
    }

    /**
     * Get runtime token for a user
     * 
     * @param userId 用户 ID
     * @return Runtime token
     */
    public String getRuntimeToken(String userId) {
        if (sandboxManager != null) {
            try {
                SandboxInstance instance = sandboxManager.getOrCreateInstance(userId);
                if (instance != null && instance.getSandbox() != null) {
                    return instance.getSandbox().getEndpoint().GetVNCEndpoint();
                }
            } catch (Exception e) {
                logger.warn("Failed to get runtime token for user: {}", userId, e);
            }
        }
        return getBaseUrl(userId);
    }
    
    /**
     * Get runtime token (default user)
     */
    public String getRuntimeToken() {
        return getRuntimeToken(DEFAULT_USER_ID);
    }

    /**
     * Close and cleanup resources
     */
    public void close() throws Exception {
        logger.info("Closing AgentscopeBrowserUseAgent...");

        if (memoryService != null) {
            memoryService.stop().get();
        }

        if (sessionHistoryService != null) {
            sessionHistoryService.stop().get();
        }

        // 关闭共享的 SSE MCP Client
        if (sharedSseMcpClient != null) {
            try {
                sharedSseMcpClient.close();
            } catch (Exception e) {
                logger.warn("Failed to close SSE MCP Client: {}", e.getMessage());
            }
        }

        // 清理用户注册记录
        registeredMcpInstances.clear();

        logger.info("AgentscopeBrowserUseAgent closed");
    }
}
