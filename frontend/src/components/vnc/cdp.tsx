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

import React, { useState, useRef, useCallback } from 'react';
import { BrowserSession } from '../../_types/browserModel';
import { Input, Select, Button } from 'antd';

interface CdpState {
    isConnected: boolean;
    isConnecting: boolean;
    cdpUrl: string;
    client: WebSocket | null;
    error: string | null;
    onConnect: () => void;
    onDisconnect: () => void;
}

interface CDPCommand {
    id: string;
    name: string;
    description: string;
    method: string;
    params?: any;
    requiresInput?: boolean;
    inputType?: 'url' | 'text' | 'number';
    inputLabel?: string;
    inputPlaceholder?: string;
}

interface CommandResult {
    id: string;
    command: string;
    result: any;
    timestamp: Date;
}

// 预定义的 CDP 命令
const CDP_COMMANDS: CDPCommand[] = [
    {
        id: 'navigate',
        name: '导航到URL',
        description: '导航到指定的网页地址',
        method: 'Page.navigate',
        requiresInput: true,
        inputType: 'url',
        inputLabel: '目标URL',
        inputPlaceholder: 'https://www.example.com',
    },
    {
        id: 'reload',
        name: '刷新页面',
        description: '刷新当前页面',
        method: 'Page.reload',
    },
    {
        id: 'goBack',
        name: '后退',
        description: '返回上一页',
        method: 'Page.goBack',
    },
    {
        id: 'goForward',
        name: '前进',
        description: '前进到下一页',
        method: 'Page.goForward',
    },
    {
        id: 'screenshot',
        name: '截图',
        description: '捕获当前页面的截图',
        method: 'Page.captureScreenshot',
    },
    {
        id: 'getTitle',
        name: '获取页面标题',
        description: '获取当前页面的标题',
        method: 'Runtime.evaluate',
        params: { expression: 'document.title' },
    },
    {
        id: 'getUrl',
        name: '获取当前URL',
        description: '获取当前页面的URL',
        method: 'Runtime.evaluate',
        params: { expression: 'window.location.href' },
    },
    {
        id: 'clickElement',
        name: '点击元素',
        description: '点击页面上的指定元素',
        method: 'Runtime.evaluate',
        requiresInput: true,
        inputType: 'text',
        inputLabel: 'CSS选择器',
        inputPlaceholder: '#button-id 或 .class-name',
    },
    {
        id: 'typeText',
        name: '输入文本',
        description: '在指定元素中输入文本',
        method: 'Runtime.evaluate',
        requiresInput: true,
        inputType: 'text',
        inputLabel: 'CSS选择器和文本 (格式: selector|text)',
        inputPlaceholder: '#input-field|Hello World',
    },
    {
        id: 'scrollToBottom',
        name: '滚动到底部',
        description: '将页面滚动到底部',
        method: 'Runtime.evaluate',
        params: { expression: 'window.scrollTo(0, document.body.scrollHeight)' },
    },
    {
        id: 'scrollToTop',
        name: '滚动到顶部',
        description: '将页面滚动到顶部',
        method: 'Runtime.evaluate',
        params: { expression: 'window.scrollTo(0, 0)' },
    },
    {
        id: 'getViewportSize',
        name: '获取视口大小',
        description: '获取当前页面的视口大小',
        method: 'Runtime.evaluate',
        params: { expression: '{width: window.innerWidth, height: window.innerHeight}' },
    },
];

interface CdpProps {
    selectedSession: BrowserSession | null;
    cdpState: CdpState;
    cdpSessionId: string | null;
    setCdpSessionId: (sessionId: string | null) => void;
    initializeCdpSession: () => Promise<string>;
    commandIdRef: React.MutableRefObject<number>;
    pendingCommandsRef: React.MutableRefObject<Map<number, { resolve: (value: any) => void; reject: (reason: any) => void }>>;
}

const Cdp: React.FC<CdpProps> = ({
    selectedSession,
    cdpState,
    cdpSessionId,
    setCdpSessionId,
    initializeCdpSession,
    commandIdRef,
    pendingCommandsRef,
}) => {
    const [selectedCommand, setSelectedCommand] = useState<CDPCommand | null>(null);
    const [commandInput, setCommandInput] = useState('');
    const [commandResults, setCommandResults] = useState<CommandResult[]>([]);
    const [isSendingCommand, setIsSendingCommand] = useState(false);

    // 发送CDP命令
    const handleSendCommand = useCallback(async () => {
        if (!selectedCommand || !cdpState.client || !cdpState.isConnected) {
            return;
        }

        if (selectedCommand.requiresInput && !commandInput.trim()) {
            return;
        }

        if (isSendingCommand) {
            return;
        }

        setIsSendingCommand(true);

        try {
            // 确保有session，如果没有则初始化
            let currentSessionId = cdpSessionId;
        // CDP 命令发送前的状态检查
            if (!currentSessionId) {
                // Session 初始化需要
                currentSessionId = await initializeCdpSession();
                console.log('初始化后获得sessionId:', currentSessionId);
            }

            const commandId = commandIdRef.current++;
            let params = selectedCommand.params || {};

            // 处理需要输入的命令
            if (selectedCommand.requiresInput && commandInput.trim()) {
                if (selectedCommand.id === 'navigate') {
                    let url = commandInput.trim();
                    // 如果 URL 没有协议前缀，自动添加 https://
                    if (!url.match(/^https?:\/\//)) {
                        url = `https://${url}`;
                    }
                    params = { url };
                } else if (selectedCommand.id === 'clickElement') {
                    params = {
                        expression: `document.querySelector('${commandInput.trim()}')?.click()`,
                    };
                } else if (selectedCommand.id === 'typeText') {
                    const [selector, text] = commandInput.split('|');
                    if (selector && text) {
                        params = {
                            expression: `document.querySelector('${selector.trim()}').value = '${text.trim()}'`,
                        };
                    } else {
                        throw new Error('输入格式错误，请使用: selector|text');
                    }
                }
            }

            // 使用flat protocol，直接在命令中添加sessionId
            const command = {
                id: commandId,
                method: selectedCommand.method,
                params,
                ...(currentSessionId && { sessionId: currentSessionId }),
            };

            console.log('发送 CDP 命令:', command);

            // 创建Promise等待响应，添加10秒超时
            const responsePromise = new Promise((resolve, reject) => {
                const timeout = setTimeout(() => {
                    pendingCommandsRef.current.delete(commandId);
                    reject(new Error('命令执行超时'));
                }, 10000); // 10秒超时

                pendingCommandsRef.current.set(commandId, {
                    resolve: (value) => {
                        clearTimeout(timeout);
                        resolve(value);
                    },
                    reject: (reason) => {
                        clearTimeout(timeout);
                        reject(reason);
                    },
                });
            });

            // 发送命令
            cdpState.client.send(JSON.stringify(command));

            // 添加命令到结果列表（发送记录）
            setCommandResults((prev) => [{
                id: `sent-${commandId}-${Date.now()}`,
                command: `${selectedCommand.name} (${selectedCommand.method})`,
                result: { sent: command, status: '已发送' },
                timestamp: new Date(),
            }, ...prev]);

            // 等待响应
            try {
                const response = await responsePromise;
                console.log('收到CDP命令响应:', response);

                // 添加成功响应到结果列表
                setCommandResults((prev) => [{
                    id: `success-${commandId}-${Date.now()}`,
                    command: `${selectedCommand.name} (${selectedCommand.method})`,
                    result: {
                        success: true,
                        response: response,
                        data: (response as any).result?.result || (response as any).result
                    },
                    timestamp: new Date(),
                }, ...prev]);
            } catch (err: any) {
                console.error('CDP命令执行失败:', err);

                // 检查是否是session失效错误，如果是则尝试重新初始化并重试
                if (err.message === 'SESSION_INVALID' && currentSessionId) {
                    console.log('session失效，尝试重新初始化并重试命令...');

                    try {
                        // 重新初始化session
                        const newSessionId = await initializeCdpSession();
                        console.log('session重新初始化成功，重试命令:', newSessionId);

                        // 使用新的sessionId重新发送命令
                        const retryCommandId = commandIdRef.current++;
                        const retryCommand = {
                            id: retryCommandId,
                            method: selectedCommand.method,
                            params,
                            sessionId: newSessionId,
                        };

                        // 创建重试的Promise
                        const retryPromise = new Promise((resolve, reject) => {
                            const timeout = setTimeout(() => {
                                pendingCommandsRef.current.delete(retryCommandId);
                                reject(new Error('重试命令执行超时'));
                            }, 10000);

                            pendingCommandsRef.current.set(retryCommandId, {
                                resolve: (value) => {
                                    clearTimeout(timeout);
                                    resolve(value);
                                },
                                reject: (reason) => {
                                    clearTimeout(timeout);
                                    reject(reason);
                                },
                            });
                        });

                        // 发送重试命令
                        console.log('重新发送 CDP 命令:', retryCommand);
                        cdpState.client.send(JSON.stringify(retryCommand));

                        // 添加重试记录到结果列表
                        setCommandResults((prev) => [{
                            id: `retry-${retryCommandId}-${Date.now()}`,
                            command: `${selectedCommand.name} (重试)`,
                            result: { sent: retryCommand, status: '已重试发送' },
                            timestamp: new Date(),
                        }, ...prev]);

                        // 等待重试结果
                        const retryResponse = await retryPromise;
                        console.log('重试命令成功:', retryResponse);

                        // 添加重试成功响应到结果列表
                        setCommandResults((prev) => [{
                            id: `retry-success-${retryCommandId}-${Date.now()}`,
                            command: `${selectedCommand.name} (重试成功)`,
                            result: {
                                success: true,
                                response: retryResponse,
                                data: (retryResponse as any).result?.result || (retryResponse as any).result
                            },
                            timestamp: new Date(),
                        }, ...prev]);
                    } catch (retryErr: any) {
                        console.error('重试命令也失败了:', retryErr);
                        // 添加重试失败的错误到结果列表
                        setCommandResults((prev) => [{
                            id: `retry-error-${Date.now()}`,
                            command: `${selectedCommand.name} (重试失败)`,
                            result: { error: { message: retryErr.message, code: 'RETRY_FAILED' } },
                            timestamp: new Date(),
                        }, ...prev]);
                    }
                } else {
                    // 非session失效错误，正常处理
                    setCommandResults((prev) => [{
                        id: `error-${commandId}-${Date.now()}`,
                        command: `${selectedCommand.name} (${selectedCommand.method})`,
                        result: { error: { message: err.message, code: 'EXECUTION_FAILED' } },
                        timestamp: new Date(),
                    }, ...prev]);
                }
            }

            // 清空输入
            setCommandInput('');
        } catch (err: any) {
            console.error('发送 CDP 命令失败:', err);
        } finally {
            setIsSendingCommand(false);
        }
    }, [selectedCommand, commandInput, cdpState.client, cdpState.isConnected, isSendingCommand, cdpSessionId, initializeCdpSession]);

    // 清空命令结果
    const handleClearResults = useCallback(() => {
        setCommandResults([]);
    }, []);

    return (
        <div className="detail-card vnc-viewer-card">
            <div className="detail-card-header">
                <div className="detail-card-header-title">
                    <h3 className="detail-card-title">
                        浏览器沙盒控制测试
                    </h3>
                </div>
                <div className="detail-card-header-controls">
                    <div className="connection-status">
                        <div className={`status-indicator ${cdpState.isConnected ? 'connected' : 'disconnected'}`}>
                            {cdpState.isConnected ? '已连接' : '未连接'}
                        </div>
                    </div>
                </div>
            </div>
            <div className="detail-card-body">
                {/* CDP 连接控制部分 */}
                <div className="control-section">
                    <div className="connection-controls">
                        <div className="vnc-endpoint-group">
                            <label className="control-label">CDP 端点:</label>
                            <div className="endpoint-input-group">
                                <Input
                                    value={cdpState.cdpUrl || ''}
                                    placeholder="选择会话后自动生成CDP端点"
                                    disabled
                                    className="endpoint-input"
                                />
                                <Button
                                    type={cdpState.isConnected || cdpState.isConnecting ? 'default' : 'primary'}
                                    danger={cdpState.isConnected || cdpState.isConnecting}
                                    onClick={cdpState.isConnected ? cdpState.onDisconnect : cdpState.onConnect}
                                    disabled={!selectedSession || (!cdpState.cdpUrl && !cdpState.isConnecting)}
                                >
                                    {cdpState.isConnecting ? (
                                        <>
                                            取消连接
                                        </>
                                    ) : (cdpState.isConnected ? (
                                        <>
                                            断开连接
                                        </>
                                    ) : (
                                        <>
                                            连接
                                        </>
                                    ))}
                                </Button>
                            </div>
                        </div>
                        {cdpState.error && (
                            <div className="error-message">
                                {cdpState.error}
                            </div>
                        )}
                    </div>
                </div>

                {/* 命令执行部分 */}
                <div className="control-section">
                    <h4 className="control-section-title">
                        命令执行
                    </h4>
                    <div className="command-controls">
                        <div className="command-selector">
                            <label className="control-label">选择命令:</label>
                            <Select
                                value={selectedCommand?.id || undefined}
                                onChange={(value) => {
                                    const command = CDP_COMMANDS.find((cmd) => cmd.id === value);
                                    setSelectedCommand(command || null);
                                    setCommandInput('');
                                }}
                                disabled={!cdpState.isConnected}
                                placeholder="选择要执行的命令"
                                style={{ width: '100%' }}
                                options={[
                                    ...CDP_COMMANDS.map((command) => ({
                                        value: command.id,
                                        label: `${command.name} - ${command.description}`
                                    }))
                                ]}
                            />
                        </div>

                        {selectedCommand && selectedCommand.requiresInput && (
                            <div className="command-input">
                                <label className="control-label">{selectedCommand.inputLabel}:</label>
                                <Input
                                    placeholder={selectedCommand.inputPlaceholder}
                                    value={commandInput}
                                    onChange={(e) => setCommandInput(e.target.value)}
                                    disabled={!cdpState.isConnected}
                                />
                            </div>
                        )}

                        <div className="command-actions">
                            <Button
                                type="primary"
                                onClick={handleSendCommand}
                                disabled={!selectedCommand || !cdpState.isConnected || isSendingCommand || (selectedCommand.requiresInput && !commandInput.trim())}
                            >
                                {isSendingCommand ? (
                                    <>
                                        发送中...
                                    </>
                                ) : (
                                    <>
                                        发送命令
                                    </>
                                )}
                            </Button>
                            <Button
                                onClick={handleClearResults}
                                disabled={commandResults.length === 0}
                            >
                                清空结果
                            </Button>
                        </div>
                    </div>
                </div>

                {/* 命令结果显示 */}
                <div className="control-section">
                    <h4 className="control-section-title">
                        执行结果
                    </h4>
                    <div className="command-results">
                        {commandResults.length === 0 ? (
                            <div className="empty-results">
                                <p>暂无命令执行记录</p>
                                <p>连接CDP后选择命令执行，结果将在此处显示</p>
                            </div>
                        ) : (
                            <div className="results-list">
                                {commandResults.map((result) => (
                                    <div key={result.id} className="result-item">
                                        <div className="result-header">
                                            <div className="result-info">
                                                <span className="result-command">{result.command}</span>
                                                <span className="result-time">
                                                    {result.timestamp.toLocaleTimeString()}
                                                </span>
                                            </div>
                                            <div className="result-status">
                                                {result.result.error ? (
                                                    <span className="status-error">
                                                        错误
                                                    </span>
                                                ) : result.result.success ? (
                                                    <span className="status-success">
                                                        成功
                                                    </span>
                                                ) : result.result.status === '已发送' ? (
                                                    <span className="status-sent">
                                                        已发送
                                                    </span>
                                                ) : (
                                                    <span className="status-success">
                                                        成功
                                                    </span>
                                                )}
                                            </div>
                                        </div>
                                        <div className="result-content">
                                            <pre>{JSON.stringify(result.result, null, 2)}</pre>
                                        </div>
                                    </div>
                                ))}
                            </div>
                        )}
                    </div>
                </div>
            </div>
        </div>
    );
};

export default Cdp;

