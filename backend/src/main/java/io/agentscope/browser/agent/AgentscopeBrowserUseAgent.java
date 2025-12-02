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
import io.agentscope.core.ReActAgent;
import io.agentscope.core.formatter.dashscope.DashScopeChatFormatter;
import io.agentscope.core.memory.InMemoryMemory;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.mcp.McpClientBuilder;
import io.agentscope.core.tool.mcp.McpClientWrapper;
import io.agentscope.runtime.engine.Runner;
import io.agentscope.runtime.engine.agents.agentscope.AgentScopeAgent;
import io.agentscope.runtime.engine.agents.agentscope.tools.ToolkitInit;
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
import io.agentscope.runtime.engine.service.impl.DefaultEnvironmentManager;
import io.agentscope.runtime.sandbox.manager.SandboxManager;
import io.agentscope.runtime.sandbox.manager.client.config.AgentRunClientConfig;
import io.agentscope.runtime.sandbox.manager.client.config.BaseClientConfig;
import io.agentscope.runtime.sandbox.manager.client.config.DockerClientConfig;
import io.agentscope.runtime.sandbox.manager.client.config.KubernetesClientConfig;
import io.agentscope.runtime.sandbox.manager.model.ManagerConfig;

import io.agentscope.runtime.sandbox.manager.model.container.ContainerModel;
import io.agentscope.runtime.sandbox.manager.model.container.SandboxType;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;

/**
 * AgentScope browser use agent implementation in Java
 */
public class AgentscopeBrowserUseAgent {

    private static final Logger logger = LoggerFactory.getLogger(AgentscopeBrowserUseAgent.class);

    private static final String USER_ID = "user_2";
    private static final String SESSION_ID = "session_002";  // Using a fixed ID for simplicity

    private Runner runner;
    private ContextManager contextManager;
    private EnvironmentManager environmentManager;
    private MemoryService memoryService;
    private SessionHistoryService sessionHistoryService;
    private String browserWebSocketUrl;
    private String baseUrl;
    private String runtimeToken;
    private final BrowserAgentApplication.RunnerHolder runnerHolder;

    public AgentscopeBrowserUseAgent(BrowserAgentApplication.RunnerHolder runnerHolder) {
        this.runnerHolder = runnerHolder;
    }

    /**
     * Connect and initialize the agent
     */
    public void connect() throws Exception {
        logger.info("Initializing AgentscopeBrowserUseAgent...");

        buildContextManager();

//        buildK8sEnv();
//        buildAgentRunEnv();

        Toolkit toolkit = new Toolkit();
//        toolkit.registerTool(ToolkitInit.BrowserNavigateTool());
        toolkit.registerMcpClient(configureSseMcp()).block();
//        toolkit.registerMcpClient(configureStdioMcp()).block();

        // Initialize chat model
        String apiKey = checkEnv();

        // Create SaaAgent
        AgentScopeAgent agent = buildAgentScopeAgent(apiKey, toolkit);

        // Initialize runner
        runner = Runner.builder().agent(agent).contextManager(contextManager).environmentManager(environmentManager).build();
        // Set runner to the holder so it can be accessed as a bean
        runnerHolder.setRunner(runner);

        // Get browser WebSocket URL and VNC info
        getBrowserUrlAndVncInfo();

        logger.info("AgentscopeBrowserUseAgent initialized successfully");
    }

    private void buildContextManager() throws InterruptedException, ExecutionException {
        // Initialize session history service
        sessionHistoryService = new InMemorySessionHistoryService();
        // Create session
        sessionHistoryService.createSession(USER_ID, Optional.of(SESSION_ID)).get();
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
                        .sysPrompt("You are a helpful AI assistant. Be friendly and concise.")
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

    private static McpClientWrapper configureStdioMcp() throws Exception {
        try {
            String cdpEndpoint = System.getenv("CDP_ENDPOINT");
            if (cdpEndpoint == null || cdpEndpoint.isEmpty()) {
                throw new RuntimeException("CDP_ENDPOINT environment variable not set");
            }
            
            String command = "npx";
            String[] args = new String[] {
                    "@playwright/mcp@latest",
                    "--cdp-endpoint=" + cdpEndpoint
            };
            McpClientWrapper client =
                    McpClientBuilder.create("mcp")
                            .stdioTransport(command, args)
                            .buildAsync()
                            .block();

            System.out.println(" ✓ Connected!\n");
            return client;

        } catch (Exception e) {
            System.err.println(" ✗ Failed to connect");
            System.err.println("Error: " + e.getMessage());
            System.err.println(
                    "\nMake sure the MCP server is installed. For filesystem server, run:");
            System.err.println("  npm install -g @modelcontextprotocol/server-filesystem");
            throw e;
        }
    }

    private static McpClientWrapper configureSseMcp() throws Exception {

        String mcpEndpoint = System.getenv("WEATHER_MCP_ENDPOINT");
        if (mcpEndpoint == null || mcpEndpoint.isEmpty()) {
            mcpEndpoint = "http://47.98.196.120/mcp-servers/agentscope-mcp-provider/sse";
            logger.error("WEATHER_MCP_ENDPOINT environment variable not set, will use default: {}", mcpEndpoint);
        }

        McpClientBuilder builder = McpClientBuilder.create("mcp").sseTransport(mcpEndpoint);

        System.out.print("\nConnecting to MCP server...");

        try {
            McpClientWrapper client = builder.buildSync();
            System.out.println(" ✓ Connected!\n");
            return client;

        } catch (Exception e) {
            System.err.println(" ✗ Failed to connect");
            System.err.println("Error: " + e.getMessage());
            throw e;
        }
    }


    public Flux<Message> chatSimple(String userMessage) {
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
        request.setSessionId(SESSION_ID);
        request.setUserId(USER_ID);
        request.setInput(convertedMessages);

        // Stream query
        Flux<Event> eventStream = runner.streamQuery(request);

        // Transform events to message content
        return eventStream
                .filter(event -> event instanceof Message)
                .map(event -> (Message) event);
    }

    /**
     * Chat with the agent
     * @param chatMessages List of chat messages
     * @return Flux of response messages
     */
    public Flux<Message> chat(List<Map<String, String>> chatMessages) {
        // Convert chat messages to agent request format
        List<Message> convertedMessages = new ArrayList<>();

        Message message = new Message();
        message.setType(MessageType.USER);

        TextContent textContent = new TextContent();
        textContent.setText(chatMessages.get(chatMessages.size()-1).get("content"));
        message.setContent(List.of(textContent));

        convertedMessages.add(message);

        System.out.println("Converted: ");
        System.out.println(convertedMessages);

        // Create agent request
        AgentRequest request = new AgentRequest();
        request.setSessionId(SESSION_ID);
        request.setUserId(USER_ID);
        request.setInput(convertedMessages);

        // Stream query
        Flux<Event> eventStream = runner.streamQuery(request);

        // Transform events to message content
        return eventStream
                .filter(event -> event instanceof Message)
                .map(event -> (Message) event);
    }

    private void buildAgentRunEnv() {
        AgentRunClientConfig agentRunConfig = AgentRunClientConfig.builder()
                .agentRunAccessKeyId(System.getenv("AGENTRUN_AK"))
                .agentRunAccessKeySecret(System.getenv("AGENTRUN_SK"))
                .agentRunAccountId(System.getenv("AGENTRUN_ACCOUNT"))
                .agentRunRegionId("cn-hangzhou")
                .agentRunCpu(4.0f)
                .agentRunMemory(4096)
                .build();

        ManagerConfig managerConfig = ManagerConfig.builder()
                .containerDeployment(agentRunConfig)
                .build();

        this.environmentManager = new DefaultEnvironmentManager(new SandboxManager(managerConfig));
    }

    private void buildDockerEnv() {
        BaseClientConfig clientConfig = DockerClientConfig.builder().build();
        ManagerConfig managerConfig = ManagerConfig.builder()
                .containerDeployment(clientConfig)
                .build();

        SandboxManager sandboxManager = new SandboxManager(managerConfig);
        this.environmentManager = new DefaultEnvironmentManager(sandboxManager);
    }

    private void buildK8sEnv() {
        BaseClientConfig clientConfig = KubernetesClientConfig.builder().build();
        ManagerConfig managerConfig = ManagerConfig.builder()
                .containerDeployment(clientConfig)
                .build();

        SandboxManager sandboxManager = new SandboxManager(managerConfig);
        this.environmentManager = new DefaultEnvironmentManager(sandboxManager);
    }

    private void getBrowserUrlAndVncInfo() {
        try {
            // Connect to browser sandbox
            if (environmentManager != null) {
                ContainerModel sandboxInfo = environmentManager.getSandboxManager().getSandbox(SandboxType.BROWSER, USER_ID, SESSION_ID);

                if (sandboxInfo != null ) {
                    browserWebSocketUrl = sandboxInfo.getFrontBrowserWS();
                    baseUrl = sandboxInfo.getBaseUrl();
                    runtimeToken = sandboxInfo.getRuntimeToken();
                    logger.info("Browser WebSocket URL: {}", browserWebSocketUrl);
                    logger.info("Base URL: {}", baseUrl);
                    logger.info("Runtime Token: {}", runtimeToken);
                } else {
                    browserWebSocketUrl = "";
                    baseUrl = "";
                    runtimeToken = "";
                    logger.warn("No browser sandbox info found");
                }
            } else {
                this.baseUrl = System.getenv("BROWSER_BASE_URL");
                if (this.baseUrl == null) {
                    System.err.println("BROWSER_BASE_URL env not set, using default");
                    this.baseUrl = "wss://1760720386195983.agentrun-data.cn-hangzhou.aliyuncs.com/sandboxes/01KAZGXYJNRJV2869NSRXY85KK/ws/livestream?recording=false&tenantId=1760720386195983&Authorization=Eop5Yg0CEHXb3Z7InVgc1OnoMyuoI1C85aXxHHgXTuMaqjGE4laLvpnmBrCXCHLo";
                }
                this.runtimeToken = this.baseUrl;
            }
        } catch (Exception e) {
            logger.warn("Failed to get browser sandbox info: {}", e.getMessage());
            browserWebSocketUrl = "";
            baseUrl = "";
            runtimeToken = "";
        }
    }

    /**
     * Get base URL
     */
    public String getBaseUrl() {
        return baseUrl;
    }

    /**
     * Get runtime token
     */
    public String getRuntimeToken() {
        return runtimeToken;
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

        // Cleanup sandboxes
        try {
            if (environmentManager != null) {
                environmentManager.getSandboxManager().cleanupAllSandboxes();
            }
        } catch (Exception e) {
            logger.warn("Failed to cleanup sandboxes: {}", e.getMessage());
        }

        logger.info("AgentscopeBrowserUseAgent closed");
    }
}


