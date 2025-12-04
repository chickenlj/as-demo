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

package io.agentscope.browser.service;

import io.agentscope.browser.domain.Sandbox;

/**
 * Sandbox 服务接口
 */
public interface SandboxService {

    /**
     * 创建 Sandbox
     *
     * @return Sandbox 实例
     */
    Sandbox createSandbox();

    /**
     * 查询 Sandbox
     *
     * @param sandboxId Sandbox ID
     * @return Sandbox 实例
     */
    Sandbox getSandbox(String sandboxId) throws Exception;

    /**
     * 删除 Sandbox
     *
     * @param sandboxId Sandbox ID
     * @return 是否成功
     */
    boolean deleteSandbox(String sandboxId);

    /**
     * 发送健康检查请求
     * 
     * 用于刷新 Sandbox 的空闲超时时间（idleTimeout）
     * 通过向 HealthCheckEndpoint 发送 GET 请求实现
     *
     * @param sandbox Sandbox 实例
     * @return 是否成功
     */
    boolean sendHealthCheck(Sandbox sandbox);

    /**
     * 验证 Sandbox 是否真正可用
     * 
     * 通过调用云端 API 查询 sandbox 状态，确保其真正可用
     * 此方法会进行实际的网络调用来验证
     *
     * @param sandboxId Sandbox ID
     * @return 验证结果，包含是否可用和详细状态信息
     */
    SandboxValidationResult validateSandbox(String sandboxId);

    /**
     * Sandbox 验证结果
     */
    record SandboxValidationResult(
        boolean valid,
        String status,
        String message,
        boolean needsRecreate
    ) {
        public static SandboxValidationResult valid(String status) {
            return new SandboxValidationResult(true, status, "Sandbox is available", false);
        }

        public static SandboxValidationResult invalid(String status, String message, boolean needsRecreate) {
            return new SandboxValidationResult(false, status, message, needsRecreate);
        }
    }
}
