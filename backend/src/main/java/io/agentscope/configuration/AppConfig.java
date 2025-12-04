package io.agentscope.configuration;

import lombok.Getter;
import org.springframework.context.annotation.Configuration;

/**
 * 应用配置类
 * 
 * 所有配置参数均支持通过环境变量覆盖
 */
@Getter
@Configuration
public class AppConfig {
    
    // ==================== 阿里云配置（必填） ====================
    
    /**
     * 阿里云 Access Key ID
     * 环境变量：ALIYUN_ACCESS_KEY_ID（必填）
     */
    private final String aliyunAccessKeyId = requireString("ALIYUN_ACCESS_KEY_ID");
    
    /**
     * 阿里云 Access Key Secret
     * 环境变量：ALIYUN_SECRET_KEY_ID（必填）
     */
    private final String aliyunAccessKeySecret = requireString("ALIYUN_SECRET_KEY_ID");
    
    /**
     * 阿里云账号 ID
     * 环境变量：ALIYUN_ACCOUNT_ID（必填）
     */
    private final String aliyunAccountId = requireString("ALIYUN_ACCOUNT_ID");
    
    /**
     * AgentRun 模板名称
     * 环境变量：AGENTRUN_TEMPLATE_NAME（必填）
     */
    private final String agentrunTemplateName = requireString("AGENTRUN_TEMPLATE_NAME");
    
    /**
     * AgentRun 凭证名称
     * 环境变量：AGENTRUN_CREDENTIAL（必填）
     */
    private final String agentrunCredentialName = requireString("AGENTRUN_CREDENTIAL");
    
    // ==================== 阿里云端点配置 ====================
    
    /**
     * AgentRun API 端点
     * 用于创建、查询、删除 Sandbox 的 API 地址
     * 默认：agentrun-pre.cn-hangzhou.aliyuncs.com
     * 环境变量：AGENTRUN_API_ENDPOINT
     */
    private final String agentrunApiEndpoint = parseString("AGENTRUN_API_ENDPOINT", "agentrun-pre.cn-hangzhou.aliyuncs.com");
    
    /**
     * Sandbox 数据端点
     * 用于 CDP、VNC、健康检查等数据通道的地址
     * 默认：funagent-data-pre.cn-hangzhou.aliyuncs.com
     * 环境变量：SANDBOX_DATA_ENDPOINT
     */
    private final String sandboxDataEndpoint = parseString("SANDBOX_DATA_ENDPOINT", "funagent-data-pre.cn-hangzhou.aliyuncs.com");
    
    // ==================== Sandbox 生命周期配置 ====================
    
    /**
     * Sandbox 最大存活时间（毫秒）
     * 默认：6 小时 (21600000ms)
     * 环境变量：SANDBOX_MAX_LIFETIME
     */
    private final long sandboxMaxLifetime = parseLong("SANDBOX_MAX_LIFETIME", 21600000L);
    
    /**
     * Sandbox 空闲超时时间（毫秒）
     * 如果在此时间内没有请求，sandbox 将被云端销毁
     * 默认：1 小时 (3600000ms)
     * 环境变量：SANDBOX_IDLE_TIMEOUT
     */
    private final long sandboxIdleTimeout = parseLong("SANDBOX_IDLE_TIMEOUT", 3600000L);
    
    /**
     * 心跳保活检查间隔（毫秒）
     * 定时任务检查并刷新即将空闲超时的 sandbox
     * 默认：30 分钟 (1800000ms)
     * 环境变量：SANDBOX_KEEPALIVE_INTERVAL
     */
    private final long sandboxKeepaliveInterval = parseLong("SANDBOX_KEEPALIVE_INTERVAL", 1800000L);
    
    /**
     * 空闲超时提前刷新阈值（毫秒）
     * 当距离空闲超时小于此值时，发送心跳刷新
     * 默认：10 分钟 (600000ms)
     * 环境变量：SANDBOX_KEEPALIVE_THRESHOLD
     */
    private final long sandboxKeepaliveThreshold = parseLong("SANDBOX_KEEPALIVE_THRESHOLD", 600000L);
    
    /**
     * Sandbox 最大存活时间提前刷新阈值（毫秒）
     * 当距离最大存活时间小于此值时，标记为即将过期
     * 默认：5 分钟 (300000ms)
     * 环境变量：SANDBOX_EXPIRING_THRESHOLD
     */
    private final long sandboxExpiringThreshold = parseLong("SANDBOX_EXPIRING_THRESHOLD", 300000L);
    
    // ==================== Sandbox 池配置 ====================
    
    /**
     * Sandbox 池最大容量
     * 默认：5
     * 环境变量：SANDBOX_POOL_MAX_SIZE
     */
    private final int sandboxPoolMaxSize = parseInt("SANDBOX_POOL_MAX_SIZE", 5);
    
    // ==================== 会话配置 ====================
    
    /**
     * 聊天会话超时时间（毫秒）
     * 如果用户在此时间内没有继续对话，则创建新会话
     * 默认：30 分钟 (1800000ms)
     * 环境变量：CHAT_SESSION_TIMEOUT
     */
    private final long chatSessionTimeout = parseLong("CHAT_SESSION_TIMEOUT", 1800000L);
    
    // ==================== 工具方法 ====================
    
    /**
     * 解析环境变量为 long 类型，支持默认值
     *
     * @param envKey 环境变量名
     * @param defaultValue 默认值
     * @return 配置值
     */
    private static long parseLong(String envKey, long defaultValue) {
        String value = System.getenv(envKey);
        if (value != null && !value.isEmpty()) {
            try {
                return Long.parseLong(value);
            } catch (NumberFormatException e) {
                return defaultValue;
            }
        }
        return defaultValue;
    }
    
    /**
     * 解析环境变量为 int 类型，支持默认值
     *
     * @param envKey 环境变量名
     * @param defaultValue 默认值
     * @return 配置值
     */
    private static int parseInt(String envKey, int defaultValue) {
        String value = System.getenv(envKey);
        if (value != null && !value.isEmpty()) {
            try {
                return Integer.parseInt(value);
            } catch (NumberFormatException e) {
                return defaultValue;
            }
        }
        return defaultValue;
    }
    
    /**
     * 解析环境变量为 String 类型，支持默认值
     *
     * @param envKey 环境变量名
     * @param defaultValue 默认值
     * @return 配置值
     */
    private static String parseString(String envKey, String defaultValue) {
        String value = System.getenv(envKey);
        if (value != null && !value.isEmpty()) {
            return value;
        }
        return defaultValue;
    }
    
    /**
     * 获取必填的环境变量，如果未配置则抛出异常
     *
     * @param envKey 环境变量名
     * @return 配置值
     * @throws IllegalStateException 如果环境变量未配置
     */
    private static String requireString(String envKey) {
        String value = System.getenv(envKey);
        if (value == null || value.isEmpty()) {
            throw new IllegalStateException(
                    String.format("必填环境变量 [%s] 未配置，请设置后重新启动应用", envKey)
            );
        }
        return value;
    }
}
