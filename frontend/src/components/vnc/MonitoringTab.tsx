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

import React, { useState, useEffect, useRef, useCallback } from 'react';
import RFB from '@novnc/novnc/lib/rfb';
import { BrowserSession } from '../../_types/browserModel';
import { useBrowserDetailContext } from '../../_contexts/BrowserDetailContext';
import Monitoring from './monitoring';
import Cdp from './cdp';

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

interface CdpState {
  isConnected: boolean;
  isConnecting: boolean;
  cdpUrl: string;
  client: WebSocket | null;
  error: string | null;
  onConnect: () => void;
  onDisconnect: () => void;
}

const MonitoringTab: React.FC = () => {
  const { state } = useBrowserDetailContext();
  const { browserData, sessions, selectedSession } = state;


  // VNC 相关状态
  const [vncConnected, setVncConnected] = useState(false);
  const [vncConnecting, setVncConnecting] = useState(false);
  const [vncUrl, setVncUrl] = useState('');
  const [vncError, setVncError] = useState<string | null>(null);
  const [vncClient, setVncClient] = useState<RFB | null>(null);

  // CDP 相关状态
  const [cdpConnected, setCdpConnected] = useState(false);
  const [cdpConnecting, setCdpConnecting] = useState(false);
  const [cdpUrl, setCdpUrl] = useState('');
  const [cdpError, setCdpError] = useState<string | null>(null);
  const [cdpClient, setCdpClient] = useState<WebSocket | null>(null);
  const [cdpSessionId, setCdpSessionId] = useState<string | null>(null);

  // 会话选择状态
  const [localSelectedSession, setLocalSelectedSession] = useState<BrowserSession | null>(selectedSession);

  // Refs
  const vncClientRef = useRef<RFB | null>(null);
  const cdpClientRef = useRef<WebSocket | null>(null);
  const pendingCommandsRef = useRef<Map<number, { resolve: (value: any) => void; reject: (reason: any) => void }>>(new Map());
  const commandIdRef = useRef(1);

  // 同步外部选中的会话
  useEffect(() => {
    setLocalSelectedSession(selectedSession);
  }, [selectedSession]);

  // 当选中会话变化时，生成VNC和CDP端点
  useEffect(() => {
    if (localSelectedSession) {
      setVncUrl(`${localSelectedSession.streams?.liveViewStream?.streamEndpoint}`);
      setCdpUrl(`${localSelectedSession.streams?.automationStream?.streamEndpoint}`);
    } else {
      setVncUrl('');
      setCdpUrl('');
    }
  }, [localSelectedSession]);



  // VNC 状态管理
  const vncState: VncState = {
    isConnected: vncConnected,
    isConnecting: vncConnecting,
    vncUrl,
    client: vncClient,
    error: vncError,
    onConnect: () => setVncConnecting(true),
    onDisconnect: () => {
      setVncConnecting(false);
      setVncConnected(false);
      setVncError(null);
      if (vncClientRef.current) {
        vncClientRef.current.disconnect();
        vncClientRef.current = null;
      }
      setVncClient(null);
    },
    onClientReady: (client: RFB) => {
      setVncClient(client);
      vncClientRef.current = client;
    },
    onConnected: () => {
      setVncConnecting(false);
      setVncConnected(true);
      setVncError(null);
    },
    onDisconnected: () => {
      setVncConnecting(false);
      setVncConnected(false);
      setVncClient(null);
      vncClientRef.current = null;
    },
    onError: (error: string) => {
      setVncConnecting(false);
      setVncConnected(false);
      setVncError(error);
    },
  };

  // CDP 状态管理
  const cdpState: CdpState = {
    isConnected: cdpConnected,
    isConnecting: cdpConnecting,
    cdpUrl,
    client: cdpClient,
    error: cdpError,
    onConnect: () => {
      setCdpConnecting(true);
      setCdpError(null);

      if (localSelectedSession && cdpUrl) {
        const ws = new WebSocket(cdpUrl);

        ws.onopen = () => {
          console.log('CDP WebSocket 连接已建立');
          setCdpConnecting(false);
          setCdpConnected(true);
          setCdpError(null);
          setCdpClient(ws);
          cdpClientRef.current = ws;
        };

        ws.onclose = () => {
          console.log('CDP WebSocket 连接已关闭');
          setCdpConnecting(false);
          setCdpConnected(false);
          setCdpClient(null);
          cdpClientRef.current = null;
        };

        ws.onerror = (error) => {
          console.error('CDP WebSocket 连接错误:', error);
          setCdpConnecting(false);
          setCdpConnected(false);
          setCdpError('CDP连接失败');
          setCdpClient(null);
          cdpClientRef.current = null;
        };
      }
    },
    onDisconnect: () => {
      setCdpConnecting(false);
      setCdpConnected(false);
      setCdpError(null);
      if (cdpClientRef.current) {
        cdpClientRef.current.close();
        cdpClientRef.current = null;
      }
      setCdpClient(null);
      setCdpSessionId(null);
    },
  };

  // 会话选择处理
  const handleSelectSession = (session: BrowserSession | null) => {
    setLocalSelectedSession(session);
    // 断开现有连接
    vncState.onDisconnect();
    cdpState.onDisconnect();
  };

  // CDP 会话初始化
  const initializeCdpSession = useCallback(async (): Promise<string> => {
    if (!cdpClient || !cdpClientRef.current) {
      throw new Error('CDP客户端未连接');
    }

    try {
      // 发送Target.createTarget命令创建新的页面
      const createTargetCommand = {
        id: commandIdRef.current++,
        method: 'Target.createTarget',
        params: { url: 'about:blank' },
      };

      console.log('发送创建Target命令:', createTargetCommand);
      cdpClient.send(JSON.stringify(createTargetCommand));

      // 等待响应
      const response = await new Promise((resolve, reject) => {
        const timeout = setTimeout(() => {
          pendingCommandsRef.current.delete(createTargetCommand.id);
          reject(new Error('创建Target超时'));
        }, 10000);

        pendingCommandsRef.current.set(createTargetCommand.id, {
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

      console.log('创建Target响应:', response);
      const targetId = (response as any).result?.targetId;
      if (!targetId) {
        throw new Error('创建Target失败，未返回targetId');
      }

      // 发送Target.attachToTarget命令附加到页面
      const attachCommand = {
        id: commandIdRef.current++,
        method: 'Target.attachToTarget',
        params: { targetId, flatten: true },
      };

      console.log('发送附加Target命令:', attachCommand);
      cdpClient.send(JSON.stringify(attachCommand));

      // 等待附加响应
      const attachResponse = await new Promise((resolve, reject) => {
        const timeout = setTimeout(() => {
          pendingCommandsRef.current.delete(attachCommand.id);
          reject(new Error('附加Target超时'));
        }, 10000);

        pendingCommandsRef.current.set(attachCommand.id, {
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

      console.log('附加Target响应:', attachResponse);
      const sessionId = (attachResponse as any).result?.sessionId;
      if (!sessionId) {
        throw new Error('附加Target失败，未返回sessionId');
      }

      console.log('CDP会话初始化成功，sessionId:', sessionId);
      setCdpSessionId(sessionId);
      return sessionId;
    } catch (error) {
      console.error('CDP会话初始化失败:', error);
      throw error;
    }
  }, [cdpClient]);

  // 监听CDP消息
  useEffect(() => {
    if (cdpClient) {
      const handleMessage = (event: MessageEvent) => {
        try {
          const response = JSON.parse(event.data);
          console.log('CDP 响应:', response);

          // 处理命令响应
          if (response.id && response.result !== undefined) {
            console.log('处理CDP命令响应:', response);
            const pendingCommand = pendingCommandsRef.current.get(response.id);
            if (pendingCommand) {
              console.log('找到对应的pending command，解析响应');
              pendingCommand.resolve(response);
              pendingCommandsRef.current.delete(response.id);
            } else {
              console.warn('未找到对应的pending command，ID:', response.id);
            }
          }
          // 处理错误响应
          else if (response.error) {
            console.error('CDP命令执行失败:', response.error);

            // 检查是否是session失效错误 (-32001)
            const isSessionInvalid = response.error.code === -32001 &&
              response.error.message.includes('Session with given id not found');

            if (isSessionInvalid) {
              console.log('检测到session失效，准备重新初始化...');
              // 清除当前sessionId，触发重新初始化
              setCdpSessionId(null);
            }

            // 如果有ID，处理对应的pending command
            if (response.id) {
              const pendingCommand = pendingCommandsRef.current.get(response.id);
              if (pendingCommand) {
                if (isSessionInvalid) {
                  // 对于session失效错误，使用特殊的错误类型
                  pendingCommand.reject(new Error('SESSION_INVALID'));
                } else {
                  pendingCommand.reject(new Error(response.error.message || 'CDP命令执行失败'));
                }
                pendingCommandsRef.current.delete(response.id);
              }
            }
          }
          // 处理事件
          else if (response.method) {
            console.log('CDP事件:', response);
          }
        } catch (err) {
          console.error('解析 CDP 响应失败:', err);
        }
      };

      cdpClient.addEventListener('message', handleMessage);

      // 清理事件监听器
      return () => {
        cdpClient.removeEventListener('message', handleMessage);
      };
    }
  }, [cdpClient]);

  // 组件卸载时清理连接
  useEffect(() => {
    return () => {
      // 清理VNC连接
      if (vncClientRef.current) {
        vncClientRef.current.disconnect();
        vncClientRef.current = null;
      }

      // 清理CDP连接
      if (cdpClientRef.current) {
        cdpClientRef.current.close();
        cdpClientRef.current = null;
      }
    };
  }, []);

  if (!browserData) {
    return (
      <div className="detail-content monitoring-tab">
        <div className="empty-state">
          <i className="fa-solid fa-info-circle" />
          <p>浏览器沙盒数据加载中...</p>
        </div>
      </div>
    );
  }

  return (
    <div className="detail-content monitoring-tab">
      <div className="detail-card">
        <div className="detail-card-header">
          <div className="detail-card-title">
            <i className="fa-solid fa-desktop section-icon" />
            实时监控
          </div>
          {localSelectedSession ? (
            <div className="current-session-info">
              <div className="session-main-info">
                <i className="fa-solid fa-check-circle info-icon" />
                <span>当前会话: <code>{localSelectedSession.sessionId.slice(-8)}</code></span>
                <span className="session-timeout">状态: {localSelectedSession.status}</span>
              </div>
            </div>
          ) : (
            <div className="no-session-info">
              <i className="fa-solid fa-exclamation-triangle warning-icon" />
              <span>请先在会话管理中选择一个会话</span>
            </div>
          )}
        </div>
        <div className="detail-card-body">
          {!localSelectedSession && (
            <div className="session-required-notice">
              <i className="fa-solid fa-info-circle" />
              <p>实时监控需要先选择一个活跃的会话</p>
              <p>请前往"会话管理"标签页选择或启动一个会话</p>
            </div>
          )}

          {localSelectedSession && (
            <>
              <Cdp
                selectedSession={localSelectedSession}
                cdpState={cdpState}
                cdpSessionId={cdpSessionId}
                setCdpSessionId={setCdpSessionId}
                initializeCdpSession={initializeCdpSession}
                commandIdRef={commandIdRef}
                pendingCommandsRef={pendingCommandsRef}
              />
              <Monitoring
                vncState={vncState}
              />
            </>
          )}
        </div>
      </div>
    </div>
  );
};

export default MonitoringTab;

