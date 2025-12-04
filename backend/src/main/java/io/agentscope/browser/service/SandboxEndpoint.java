package io.agentscope.browser.service;

import lombok.Getter;

/**
 * Sandbox 端点工具类
 * 
 * 生成访问 Sandbox 所需的各种端点 URL
 */
@Getter
public class SandboxEndpoint {
    
    /**
     * 账户 ID（租户 ID）
     */
    private final String mainId;
    
    /**
     * Sandbox ID
     */
    private final String sandboxId;
    
    /**
     * 访问授权 Token
     */
    private final String authorization;
    
    /**
     * 数据端点域名
     * 用于 CDP、VNC、健康检查等数据通道
     */
    private final String dataEndpoint;

    /**
     * 创建 SandboxEndpoint
     *
     * @param mainId 账户 ID
     * @param sandboxId Sandbox ID
     * @param accessToken 访问 Token
     * @param dataEndpoint 数据端点域名（如 funagent-data-pre.cn-hangzhou.aliyuncs.com）
     */
    public SandboxEndpoint(String mainId, String sandboxId, String accessToken, String dataEndpoint) {
        this.mainId = mainId;
        this.sandboxId = sandboxId;
        this.authorization = accessToken;
        this.dataEndpoint = dataEndpoint;
    }

    /**
     * 获取 CDP（Chrome DevTools Protocol）端点
     * 用于 Playwright MCP 连接浏览器
     *
     * @return WebSocket URL
     */
    public String GetCDPEndpoint() {
        String format = "wss://%s.%s/sandboxes/%s/ws/automation?tenantId=%s&Authorization=%s";
        return String.format(format, mainId, dataEndpoint, sandboxId, mainId, authorization);
    }

    /**
     * 获取 VNC 端点
     * 用于浏览器画面直播
     *
     * @return WebSocket URL
     */
    public String GetVNCEndpoint() {
        String format = "wss://%s.%s/sandboxes/%s/ws/livestream?tenantId=%s&Authorization=%s";
        return String.format(format, mainId, dataEndpoint, sandboxId, mainId, authorization);
    }

    /**
     * 获取健康检查端点
     * 用于心跳保活，刷新 idleTimeout
     *
     * @return HTTPS URL
     */
    public String GetHealthCheckEndpoint() {
        String format = "https://%s.%s/sandboxes/%s/ws/livestream?tenantId=%s&Authorization=%s";
        return String.format(format, mainId, dataEndpoint, sandboxId, mainId, authorization);
    }
}

