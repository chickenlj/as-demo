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

import React, { useRef, useEffect, useCallback } from 'react';
import RFB from '@novnc/novnc/lib/rfb';
import { Button } from 'antd';

// 声明全局 RFB 类型
declare global {
    interface Window {
        RFB: any;
    }
}

interface VncState {
    isConnected: boolean;
    isConnecting: boolean;
    vncUrl: string;
    client: RFB | null;
    error: string | null;
    onConnect: () => void;
    onDisconnect: () => void;
    onClientReady: (client: RFB) => void;
    onConnected: () => void;
    onDisconnected: () => void;
    onError: (error: string) => void;
}

interface MonitoringProps {
    vncState: VncState;
}

const Monitoring: React.FC<MonitoringProps> = ({
    vncState,
}) => {
    const screenRef = useRef<HTMLDivElement>(null);
    const connectionTimeoutRef = useRef<NodeJS.Timeout | null>(null);

    // VNC连接处理函数
    const handleVncConnect = useCallback(async () => {
        if (!vncState.vncUrl || vncState.isConnected || vncState.isConnecting) {
            return;
        }

        try {
            console.log('开始建立VNC连接...', vncState.vncUrl);

            // 设置连接超时
            connectionTimeoutRef.current = setTimeout(() => {
                console.log('VNC连接超时');
                vncState.onError('VNC连接超时，请检查网络连接或重试');
                vncState.onDisconnect();
            }, 30000); // 30秒超时

            // 创建RFB客户端
            const rfb = new RFB(screenRef.current!, vncState.vncUrl, {
                credentials: { password: '', }, // 如果需要密码
                scaleViewport: true,
                resizeSession: true,
                qualityLevel: 6,
                compressionLevel: 2,
                clipViewport: true,
            });

            // 在 WebSocket 连接建立后立即发送唤醒命令
            rfb.addEventListener('open', () => {
                console.log('VNC WebSocket 连接已建立，立即发送唤醒命令...');
                try {
                    // 立即发送唤醒数据
                    rfb.sendPointerEvent(0, 0, 0); // 无按钮点击
                    rfb.sendPointerEvent(1, 1, 0); // 轻微移动
                    rfb.sendPointerEvent(0, 0, 0); // 回到原位置

                    // 发送键盘事件来唤醒屏幕
                    rfb.sendKey(0, 0, 0); // 释放所有按键

                    console.log('VNC WebSocket 连接后唤醒命令发送完成');
                } catch (err) {
                    console.warn('VNC WebSocket 连接后发送唤醒数据失败:', err);
                }
            });

            // 监听 WebSocket 消息事件，确保连接完全建立
            rfb.addEventListener('message', () => {
                console.log('VNC WebSocket 收到消息，连接已完全建立');
            });

            // 监听 WebSocket 错误事件
            rfb.addEventListener('error', (e: any) => {
                console.error('VNC WebSocket 错误:', e);
            });

            // 设置事件处理器
            rfb.addEventListener('connect', () => {
                console.log('VNC连接成功');
                if (connectionTimeoutRef.current) {
                    clearTimeout(connectionTimeoutRef.current);
                    connectionTimeoutRef.current = null;
                }
                vncState.onConnected();

                // 连接成功后再次发送唤醒数据（作为备用）
                setTimeout(() => {
                    try {
                        console.log('发送VNC连接成功后的唤醒数据...');
                        // 发送鼠标移动事件来唤醒屏幕
                        rfb.sendPointerEvent(0, 0, 0); // 无按钮点击
                        rfb.sendPointerEvent(1, 1, 0); // 轻微移动
                        rfb.sendPointerEvent(0, 0, 0); // 回到原位置

                        // 发送键盘事件来唤醒屏幕
                        rfb.sendKey(0, 0, 0); // 释放所有按键

                        // 发送鼠标点击事件
                        rfb.sendPointerEvent(0, 0, 1); // 左键按下
                        rfb.sendPointerEvent(0, 0, 0); // 左键释放

                        console.log('VNC连接成功后的唤醒数据发送完成');
                    } catch (err) {
                        console.warn('发送VNC连接成功后的唤醒数据失败:', err);
                    }
                }, 500); // 延迟0.5秒发送唤醒数据
            });

            rfb.addEventListener('disconnect', (e: any) => {
                if (connectionTimeoutRef.current) {
                    clearTimeout(connectionTimeoutRef.current);
                    connectionTimeoutRef.current = null;
                }
                vncState.onDisconnected();
            });

            rfb.addEventListener('credentialsrequired', () => {
                console.log('VNC需要认证');
                vncState.onError('VNC连接需要认证，请检查配置');
            });

            rfb.addEventListener('securityfailure', (e: any) => {
                console.log('VNC安全认证失败:', e.detail);
                vncState.onError(`VNC安全认证失败: ${e.detail.reason}`);
            });

            // 添加更多事件监听器
            rfb.addEventListener('clipboard', (e: any) => {
                console.log('VNC剪贴板事件:', e.detail);
            });

            rfb.addEventListener('bell', () => {
                console.log('VNC响铃事件');
            });

            rfb.addEventListener('desktopname', (e: any) => {
                console.log('VNC桌面名称:', e.detail);
            });

            rfb.addEventListener('resize', (e: any) => {
                console.log('VNC屏幕尺寸变化:', e.detail);
            });

            // 设置连接选项
            rfb.scaleViewport = true; // 自动缩放视口
            rfb.resizeSession = true; // 允许调整会话大小
            rfb.qualityLevel = 6; // 设置质量级别 (0-9)
            rfb.compressionLevel = 2; // 设置压缩级别 (0-9)

            // 保存客户端引用
            vncState.onClientReady(rfb);
        } catch (err: any) {
            console.error('VNC连接失败:', err);
            if (connectionTimeoutRef.current) {
                clearTimeout(connectionTimeoutRef.current);
                connectionTimeoutRef.current = null;
            }
            vncState.onError(`VNC连接失败: ${err.message || err}`);
        }
    }, [vncState]);

    // 当VNC连接按钮被点击时，触发连接
    const handleConnect = () => {
        vncState.onConnect();
        // 延迟一点执行实际连接，确保状态已更新
        setTimeout(() => {
            handleVncConnect();
        }, 100);
    };

    // VNC唤醒功能
    const handleVncWake = useCallback(() => {
        if (!vncState.client || !vncState.isConnected) {
            console.warn('VNC未连接，无法发送唤醒数据');
            return;
        }

        try {
            console.log('手动发送VNC唤醒数据...');
            const rfb = vncState.client;

            // 策略1: 发送鼠标移动事件来唤醒屏幕
            rfb.sendPointerEvent(0, 0, 0); // 无按钮点击
            rfb.sendPointerEvent(1, 1, 0); // 轻微移动
            rfb.sendPointerEvent(0, 0, 0); // 回到原位置

            // 策略2: 发送键盘事件来唤醒屏幕
            rfb.sendKey(0, 0, 0); // 释放所有按键

            // 策略3: 发送鼠标点击事件
            setTimeout(() => {
                rfb.sendPointerEvent(0, 0, 1); // 左键按下
                rfb.sendPointerEvent(0, 0, 0); // 左键释放
            }, 100);

            // 策略4: 发送键盘按键事件 (Ctrl键)
            setTimeout(() => {
                rfb.sendKey(0x11, 0, 1); // Ctrl键按下
                rfb.sendKey(0x11, 0, 0); // Ctrl键释放
            }, 200);

            // 策略5: 发送Alt+Tab组合键
            setTimeout(() => {
                rfb.sendKey(0x12, 0, 1); // Alt键按下
                rfb.sendKey(0x09, 0, 1); // Tab键按下
                rfb.sendKey(0x09, 0, 0); // Tab键释放
                rfb.sendKey(0x12, 0, 0); // Alt键释放
            }, 300);

            console.log('VNC唤醒数据发送完成');
        } catch (err) {
            console.error('发送VNC唤醒数据失败:', err);
        }
    }, [vncState.client, vncState.isConnected]);

    // 组件卸载时清理VNC连接和超时
    useEffect(() => {
        return () => {
            // 清理超时
            if (connectionTimeoutRef.current) {
                clearTimeout(connectionTimeoutRef.current);
                connectionTimeoutRef.current = null;
            }
            vncState.onDisconnect();
        };
    }, []);

    return (
        <>
            {/* VNC连接控制区域 */}
            <div className="detail-card vnc-viewer-card">
                <div className="detail-card-header">
                    <div className="detail-card-title">
                        实时画面
                    </div>
                    <div className="detail-card-header-controls">
                        <div className="connection-status">
                            <div className={`status-indicator ${vncState.isConnected ? 'connected' : 'disconnected'}`}>
                                <i className={`fa-solid fa-circle ${vncState.isConnected ? 'connected' : 'disconnected'}`} />
                                {vncState.isConnected ? '已连接' : '未连接'}
                            </div>
                        </div>
                    </div>
                </div>
                <div className="detail-card-body">
                    <div className="connection-controls">
                        <div className="vnc-endpoint-group">
                            <label className="control-label">VNC 端点:</label>
                            <div className="endpoint-input-group">
                                <input
                                    type="text"
                                    className="form-control endpoint-input"
                                    value={vncState.vncUrl || ''}
                                    placeholder="选择会话后自动生成VNC端点"
                                    readOnly
                                />
                                <Button
                                    type={vncState.isConnected || vncState.isConnecting ? 'default' : 'primary'}
                                    danger={vncState.isConnected || vncState.isConnecting}
                                    onClick={(vncState.isConnected || vncState.isConnecting) ? vncState.onDisconnect : handleConnect}
                                    disabled={!vncState.vncUrl && !vncState.isConnecting}
                                >
                                    {vncState.isConnecting ? (
                                        <>
                                            取消连接
                                        </>
                                    ) : (vncState.isConnected ? (
                                        <>
                                            断开连接
                                        </>
                                    ) : (
                                        <>
                                            连接
                                        </>
                                    ))}
                                </Button>
                                {vncState.isConnected && (
                                    <Button
                                        type="default"
                                        onClick={handleVncWake}
                                        title="发送唤醒信号激活屏幕"
                                    >
                                        <i className="fa-solid fa-bolt btn-icon" />
                                        唤醒屏幕
                                    </Button>
                                )}
                            </div>
                        </div>
                        {vncState.error && (
                            <div className="error-message">
                                <i className="fa-solid fa-circle-exclamation error-icon" />
                                {vncState.error}
                            </div>
                        )}
                    </div>
                    {/* VNC屏幕显示区域 */}
                    <div className="vnc-viewer-card">
                        <div className="vnc-container">
                            <div className="vnc-screen" ref={screenRef}></div>
                            {!vncState.isConnected && !vncState.isConnecting && (
                                <div className="vnc-placeholder">
                                    <div className="placeholder-content">
                                        <i className="fa-solid fa-desktop" />
                                        <h3>实时画面监控</h3>
                                        <p>选择会话并点击连接按钮开始监控</p>
                                        <p>实时画面将在此处显示</p>
                                    </div>
                                </div>
                            )}
                            {!vncState.isConnected && vncState.isConnecting && (
                                <div className="vnc-placeholder">
                                    <div className="placeholder-content">
                                        <span className="loading-spinner" style={{ display: 'inline-block', marginLeft: '8px', marginRight: '8px', height: '24px', width: '24px' }} />
                                        <h3>正在连接 </h3>
                                        <p>正在连接到浏览器沙盒会话...</p>
                                        <p>请稍候，连接建立后将显示实时画面</p>
                                    </div>
                                </div>
                            )}
                        </div>
                    </div>
                </div>
            </div>
        </>
    );
};

export default Monitoring;

