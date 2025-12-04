package io.agentscope.browser.domain;

import io.agentscope.browser.service.SandboxEndpoint;
import lombok.AllArgsConstructor;
import lombok.Getter;

@AllArgsConstructor
@Getter
public class Sandbox {
    /**
     * Sandbox ID
     */
    private String sandboxId;

    /**
     * 状态
     */
    private String status;

    /**
     * 创建时间
     */
    private String createdAt;

    /**
     * 访问地址
     */
    private SandboxEndpoint endpoint;
}
