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

import React, { useState, useRef, useEffect } from "react";
import { Layout, Input, Avatar, Spin, Typography, Card, Badge } from "antd";
import type { InputRef } from "antd";
import { SendOutlined, RobotOutlined, UserOutlined, LoadingOutlined, ToolOutlined, CheckCircleOutlined, BulbOutlined } from "@ant-design/icons";
import ReactMarkdown from "react-markdown";
import "./App.css";

const { Content } = Layout;
const { Text } = Typography;

// 使用占位符，在容器启动时会被替换为实际的环境变量值
const REACT_APP_API_URL =
  (window as any).__REACT_APP_API_URL__ || process.env.REACT_APP_API_URL || "http://localhost:8080";
const BACKEND_URL = REACT_APP_API_URL + "/v1/chat/completions";
const BACKEND_WS_URL = REACT_APP_API_URL + "/env_info";
const SANDBOX_STATUS_URL = REACT_APP_API_URL + "/sandbox/status";
const SANDBOX_RECREATE_URL = REACT_APP_API_URL + "/sandbox/recreate";
const SANDBOX_REPLACE_URL = REACT_APP_API_URL + "/sandbox/replace";
const DEFAULT_MODEL = "qwen-max";

// Sandbox 状态类型
type SandboxStatus = {
  ready: boolean;
  valid: boolean;
  status: string;
  message: string;
  sandboxId?: string;
  instanceId?: string;
  vncUrl?: string;
  error?: string;
};
const systemMessage = {
  role: "system",
  content: "You are a helpful assistant.",
};

// 用户标识管理
// 使用标签页唯一标识来确保多标签页隔离
const TAB_ID_STORAGE_KEY = "agentscope_tab_id"; // sessionStorage key，存储当前标签页的唯一ID
const USER_ID_MAP_KEY = "agentscope_user_id_map"; // localStorage key，存储标签页ID到用户ID的映射

/**
 * 生成 UUID v4
 */
function generateUUID(): string {
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, function(c) {
    const r = Math.random() * 16 | 0;
    const v = c === 'x' ? r : (r & 0x3 | 0x8);
    return v.toString(16);
  });
}

/**
 * 获取或生成标签页唯一ID
 * 使用 sessionStorage，标签页关闭后自动清除
 */
function getTabId(): string {
  let tabId = sessionStorage.getItem(TAB_ID_STORAGE_KEY);
  if (!tabId) {
    tabId = generateUUID();
    sessionStorage.setItem(TAB_ID_STORAGE_KEY, tabId);
    console.log("Generated new tab ID:", tabId);
  }
  return tabId;
}

/**
 * 获取标签页ID到用户ID的映射
 */
function getUserIdMap(): Map<string, string> {
  try {
    const mapStr = localStorage.getItem(USER_ID_MAP_KEY);
    if (!mapStr) {
      return new Map();
    }
    const mapObj = JSON.parse(mapStr);
    return new Map(Object.entries(mapObj));
  } catch (e) {
    console.warn("Failed to parse user ID map:", e);
    return new Map();
  }
}

/**
 * 保存标签页ID到用户ID的映射
 */
function saveUserIdMap(map: Map<string, string>): void {
  try {
    const mapObj = Object.fromEntries(map);
    localStorage.setItem(USER_ID_MAP_KEY, JSON.stringify(mapObj));
  } catch (e) {
    console.warn("Failed to save user ID map:", e);
  }
}

/**
 * 获取或生成用户 ID
 * 
 * 策略：
 * 1. 每个标签页有唯一的标签页ID（存储在 sessionStorage，标签页关闭后清除）
 * 2. 根据标签页ID从 localStorage 获取对应的用户ID
 * 3. 如果不存在，生成新的用户ID并保存映射
 * 
 * 这样确保：
 * - 每个标签页都有独立的用户ID（多租隔离）
 * - 刷新页面时用户ID保持不变
 * - 关闭标签页后重新打开会生成新的用户ID
 */
function getUserId(): string {
  // 1. 获取或生成标签页唯一ID
  const tabId = getTabId();
  
  // 2. 获取用户ID映射
  const userIdMap = getUserIdMap();
  
  // 3. 查找该标签页对应的用户ID
  let userId = userIdMap.get(tabId);
  
  if (!userId) {
    // 4. 如果不存在，生成新的用户ID
    userId = generateUUID();
    userIdMap.set(tabId, userId);
    saveUserIdMap(userIdMap);
    console.log("Generated new user ID for tab:", { tabId, userId });
  } else {
    console.log("Reusing existing user ID for tab:", { tabId, userId });
  }
  
  return userId;
}

// 获取当前用户 ID（每个标签页独立）
const currentUserId = getUserId();

type SiteItem = {
  title: string;
  url: string;
  favicon: string;
  description: string;
};
type ChatMessage = {
  message: string;
  think: string;
  sender: string;
  site: SiteItem[];
  status?: string;
  toolName?: string;
  toolId?: string;
  toolInput?: string;
  toolResult?: string;
}[];

const App: React.FC = () => {
  const inputRef = useRef<InputRef>(null);
  const listRef = useRef<HTMLDivElement>(null);
  const vncIframeRef = useRef<HTMLIFrameElement>(null);
  const thinkingContentRefs = useRef<Map<number, HTMLDivElement>>(new Map()); // 存储每个消息的 thinking-content ref
  const userScrolledRef = useRef<boolean>(false); // 跟踪用户是否手动滚动过外围消息容器
  const lastScrollTopRef = useRef<number>(0); // 记录上次滚动位置
  const [vncUrl, setVncUrl] = useState("");
  const [vncKey, setVncKey] = useState(0);  // 用于强制重新加载 iframe
  const [vncConnected, setVncConnected] = useState(false);
  const [vncConnectionFailures, setVncConnectionFailures] = useState(0); // VNC 连接失败计数
  const [lastRecreateTime, setLastRecreateTime] = useState(0); // 上次重建时间，避免频繁重建
  const vncReconnectAttempts = useRef<number>(0); // VNC 重连次数（使用 ref 避免状态更新导致重置）
  const lastVncConnectTime = useRef<number>(0); // 上次连接成功的时间
  
  // 使用 ref 存储函数引用，避免在 useEffect 依赖中引起问题
  const recreateSandboxRef = useRef<(() => Promise<boolean>) | undefined>(undefined);
  const getVncInfoRef = useRef<((forceReconnect?: boolean) => Promise<boolean>) | undefined>(undefined);
  const [inputValue, setInputValue] = useState(""); // 受控输入框
  
  // Sandbox 状态管理
  const [sandboxStatus, setSandboxStatus] = useState<SandboxStatus>({
    ready: false,
    valid: false,
    status: "Unknown",
    message: "Checking sandbox status..."
  });
  const [isCheckingSandbox, setIsCheckingSandbox] = useState(false);
  const [isRecreatingSandbox, setIsRecreatingSandbox] = useState(false);
  const [isReplacingSandbox, setIsReplacingSandbox] = useState(false);
  
  // Agent 报告的 Sandbox 信息（用于调试对比）
  const [agentSandboxInfo, setAgentSandboxInfo] = useState<{
    sandboxId?: string;
    instanceId?: string;
    vncUrl?: string;
    timestamp?: string;
  }>({});
  const [showDebugPanel, setShowDebugPanel] = useState(false);
  
  const handleFocus = () => {
    if (inputRef.current) {
      inputRef.current.select();
    }
  };
  const [messages, setMessages] = useState<ChatMessage>([
    {
      message: "你好，我是网页搜索助手，你可以让我帮你搜索一些关键词",
      sender: "assistant",
      think: "",
      site: [],
      status: undefined,
      toolName: undefined,
      toolId: undefined,
      toolInput: undefined,
      toolResult: undefined,
    },
  ]);
  const [isTyping, setIsTyping] = useState(false);

  /**
   * 检查 Sandbox 状态
   * 页面加载时和定期检查时调用，验证 sandbox 是否真正可用
   */
  async function checkSandboxStatus(forceRecreate: boolean = false): Promise<SandboxStatus> {
    console.log("Checking sandbox status...", { forceRecreate });
    setIsCheckingSandbox(true);
    
    try {
      const url = forceRecreate ? `${SANDBOX_STATUS_URL}?forceRecreate=true` : SANDBOX_STATUS_URL;
      const response = await fetch(url, {
        method: "GET",
        headers: {
          "Content-Type": "application/json",
          "X-User-Id": currentUserId,
        },
      });

      const data = await response.json();
      console.log("Sandbox status response:", data);

      const status: SandboxStatus = {
        ready: data.ready === true,
        valid: data.valid === true,
        status: data.status || "Unknown",
        message: data.message || "",
        sandboxId: data.sandboxId,
        instanceId: data.instanceId,
        vncUrl: data.vncUrl,
        error: data.error,
      };

      setSandboxStatus(status);

      // 如果 sandbox 准备好了，更新 VNC URL
      if (status.ready && status.vncUrl) {
        const baseVncPath = '/vnc/vnc_lite.html';
        const encodedBaseUrl = encodeURIComponent(status.vncUrl);
        const newVncUrl = `${baseVncPath}?baseUrl=${encodedBaseUrl}`;
        console.log("Sandbox ready, updating VNC URL:", newVncUrl);
        setVncUrl(newVncUrl);
        setVncKey(prev => prev + 1);
      }

      return status;
    } catch (error) {
      console.error("Error checking sandbox status:", error);
      const errorStatus: SandboxStatus = {
        ready: false,
        valid: false,
        status: "Error",
        message: `Failed to check sandbox status: ${error}`,
        error: String(error),
      };
      setSandboxStatus(errorStatus);
      return errorStatus;
    } finally {
      setIsCheckingSandbox(false);
    }
  }

  /**
   * 强制重建 Sandbox
   * 当用户确认需要重建时调用
   */
  async function recreateSandbox(): Promise<boolean> {
    console.log("Recreating sandbox...");
    setIsRecreatingSandbox(true);
    
    try {
      const response = await fetch(SANDBOX_RECREATE_URL, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "X-User-Id": currentUserId,
        },
      });

      const data = await response.json();
      console.log("Sandbox recreate response:", data);

      if (data.success) {
        // 更新状态
        setSandboxStatus({
          ready: true,
          valid: true,
          status: data.status || "Running",
          message: data.message || "Sandbox recreated successfully",
          sandboxId: data.sandboxId,
          instanceId: data.instanceId,
          vncUrl: data.vncUrl,
        });

        // 更新 VNC URL
        if (data.vncUrl) {
          const baseVncPath = '/vnc/vnc_lite.html';
          const encodedBaseUrl = encodeURIComponent(data.vncUrl);
          const newVncUrl = `${baseVncPath}?baseUrl=${encodedBaseUrl}`;
          console.log("Sandbox recreated, updating VNC URL:", newVncUrl);
          setVncUrl(newVncUrl);
          setVncKey(prev => prev + 1);
        }

        return true;
      } else {
        setSandboxStatus({
          ready: false,
          valid: false,
          status: "Error",
          message: data.message || "Failed to recreate sandbox",
          error: data.error,
        });
        return false;
      }
    } catch (error) {
      console.error("Error recreating sandbox:", error);
      setSandboxStatus({
        ready: false,
        valid: false,
        status: "Error",
        message: `Failed to recreate sandbox: ${error}`,
        error: String(error),
      });
      return false;
    } finally {
      setIsRecreatingSandbox(false);
    }
  }
  
  // 更新 ref
  recreateSandboxRef.current = recreateSandbox;

  /**
   * 替换 Sandbox 实例
   * 删除旧的 Sandbox 并创建新的
   */
  async function replaceSandbox(): Promise<boolean> {
    console.log("Replacing sandbox...");
    setIsReplacingSandbox(true);
    
    try {
      const response = await fetch(SANDBOX_REPLACE_URL, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "X-User-Id": currentUserId,
        },
      });

      const data = await response.json();
      console.log("Sandbox replace response:", data);

      if (data.success) {
        // 更新状态
        setSandboxStatus({
          ready: true,
          valid: true,
          status: data.status || "Running",
          message: data.message || "Sandbox replaced successfully",
          sandboxId: data.sandboxId,
          instanceId: data.instanceId,
          vncUrl: data.vncUrl,
        });

        // 更新 VNC URL
        if (data.vncUrl) {
          const baseVncPath = '/vnc/vnc_lite.html';
          const encodedBaseUrl = encodeURIComponent(data.vncUrl);
          const newVncUrl = `${baseVncPath}?baseUrl=${encodedBaseUrl}`;
          console.log("Sandbox replaced, updating VNC URL:", newVncUrl);
          setVncUrl(newVncUrl);
          setVncKey(prev => prev + 1);
        }

        // 重置重连计数
        vncReconnectAttempts.current = 0;
        setVncConnectionFailures(0);

        return true;
      } else {
        setSandboxStatus({
          ready: false,
          valid: false,
          status: "Error",
          message: data.message || "Failed to replace sandbox",
          error: data.error,
        });
        return false;
      }
    } catch (error) {
      console.error("Error replacing sandbox:", error);
      setSandboxStatus({
        ready: false,
        valid: false,
        status: "Error",
        message: `Failed to replace sandbox: ${error}`,
        error: String(error),
      });
      return false;
    } finally {
      setIsReplacingSandbox(false);
    }
  }

  async function getVncInfo(forceReconnect: boolean = false) {
    try {
      const response = await fetch(BACKEND_WS_URL, {
        method: "GET",
        headers: {
          "Content-Type": "application/json",
          "X-User-Id": currentUserId,
        },
      });

      if (!response.ok) {
        console.error(`VNC Info request failed: ${response.status}`);
        setVncConnected(false);
        
        // 如果返回 503 或其他错误，更新 sandbox 状态
        if (response.status === 503 || response.status === 500) {
          const data = await response.json().catch(() => ({}));
          setSandboxStatus({
            ready: false,
            valid: false,
            status: data.status || "Unavailable",
            message: data.error || `Sandbox unavailable (HTTP ${response.status})`,
          });
        }
        return false;
      }

      const data = await response.json();
      console.log("VNC Info for user", currentUserId, ":", data);
      
      // 更新 sandbox 状态
      if (data.ready === "true" || data.ready === true) {
        setSandboxStatus({
          ready: true,
          valid: true,
          status: data.status || "Running",
          message: "Sandbox is ready",
          sandboxId: data.sandboxId,
          instanceId: data.instanceId,
          vncUrl: data.baseUrl,
        });
      } else if (data.ready === "false" || data.ready === false) {
        setSandboxStatus({
          ready: false,
          valid: data.status !== "Error",
          status: data.status || "Initializing",
          message: data.message || "Sandbox is initializing...",
          sandboxId: data.sandboxId,
          instanceId: data.instanceId,
        });
      }
      
      if (data.baseUrl && data.runtimeToken) {
        const baseVncPath = '/vnc/vnc_lite.html';
        const encodedBaseUrl = encodeURIComponent(data.baseUrl);
        const newVncUrl = `${baseVncPath}?baseUrl=${encodedBaseUrl}`;
        console.log("VNC URL constructed:", newVncUrl);
        
        if (newVncUrl !== vncUrl || forceReconnect) {
          console.log("VNC URL changed or force reconnect, updating...");
          setVncUrl(newVncUrl);
          setVncKey(prev => prev + 1);
        }
        return true;
      }
      return false;
    } catch (error) {
      console.error("Error fetching VNC info:", error);
      setVncConnected(false);
      setSandboxStatus({
        ready: false,
        valid: false,
        status: "Error",
        message: `Network error: ${error}`,
      });
      return false;
    }
  }
  
  // 更新 ref
  getVncInfoRef.current = getVncInfo;
  
  // 触发 VNC 重连
  const triggerVncReconnect = () => {
    console.log("Triggering VNC reconnect...");
    if (vncIframeRef.current && vncIframeRef.current.contentWindow) {
      vncIframeRef.current.contentWindow.postMessage({ type: 'VNC_RECONNECT' }, '*');
    }
  };
  
  // 强制重新获取 VNC 信息并重连
  const forceVncReconnect = async () => {
    console.log("Force VNC reconnect - checking sandbox status first...");
    // 先检查 sandbox 状态
    const status = await checkSandboxStatus();
    if (!status.ready) {
      console.log("Sandbox not ready, will retry...");
      // 如果不可用，延迟后重试
      setTimeout(() => checkSandboxStatus(), 3000);
    }
  };

  const handleSend = async (message: string) => {
    if (message.trim() === "") {
      return;
    }

    // 立即清空输入框
    setInputValue("");

    // 注意：VNC URL 现在通过 SSE 流的 SANDBOX_INFO 消息来更新
    // 不再在发送消息前调用 getVncInfo()，避免时序问题

    const newMessage = {
      message,
      sender: "user",
      think: "",
      site: [],
      status: undefined,
      toolName: undefined,
      toolId: undefined,
      toolInput: undefined,
      toolResult: undefined,
    };

    const newMessages = [...messages, newMessage];

    setMessages(newMessages);

    setIsTyping(true);
    await processMessageToChatGPT(newMessages);
  };

  async function processMessageToChatGPT(chatMessages: ChatMessage) {
    let apiMessages = chatMessages
      .map((messageObject) => {
        if (messageObject.message.trim() === "") {
          return null;
        }
        let role = messageObject.sender === "assistant" ? "assistant" : "user";
        return { role, content: messageObject.message };
      })
      .filter(Boolean);

    const apiRequestBody = {
      model: DEFAULT_MODEL,
      messages: [systemMessage, ...apiMessages],
      stream: true,
    };

    const response = await fetch(BACKEND_URL, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "X-User-Id": currentUserId,
      },
      body: JSON.stringify(apiRequestBody),
    });

    if (!response.ok) {
      throw new Error(`HTTP error! status: ${response.status}`);
    }
    if (!response.body) {
      throw new Error("ReadableStream not found in response.");
    }

    const reader = response.body.getReader();
    const decoder = new TextDecoder();
    let accumulatedMessage = "";
    setMessages([
      ...chatMessages,
      {
        message: "",
        sender: "assistant",
        think: "",
        site: [],
        status: undefined,
        toolName: undefined,
        toolId: undefined,
        toolInput: undefined,
        toolResult: undefined,
      },
    ]);
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;

      const chunk = decoder.decode(value);
      accumulatedMessage += chunk;

      const lines = accumulatedMessage.split("\n");
      accumulatedMessage = lines.pop() || "";

      for (const line of lines) {
        const trimmedLine = line.trim();
        if (trimmedLine === "") continue;

        try {
          // 解析 SSE 数据行
          // 标准 SSE 格式: "data: {json}" 或 "data:{json}"
          let jsonStr = trimmedLine;
          if (trimmedLine.startsWith("data:")) {
            // 移除 "data:" 前缀（可能有或没有空格）
            jsonStr = trimmedLine.substring(5).trim();
          }

          // 跳过空数据或 SSE 控制消息
          if (jsonStr === "" || jsonStr === "[DONE]") continue;

          const parsed = JSON.parse(jsonStr);
          const delta = parsed.choices[0]?.delta || {};
          const content = delta.content || "";
          const messageType = delta.messageType;

          // 处理 SANDBOX_INFO 消息，更新 VNC URL 和 Agent Sandbox 信息
          if (messageType === "SANDBOX_INFO") {
            const newVncUrl = delta.vncUrl;
            // 保存 Agent 报告的 Sandbox 信息（用于调试对比）
            setAgentSandboxInfo({
              sandboxId: delta.sandboxId,
              instanceId: delta.instanceId,
              vncUrl: newVncUrl,
              timestamp: new Date().toISOString(),
            });
            console.log("Received SANDBOX_INFO from Agent:");
            console.log("  Agent Sandbox ID:", delta.sandboxId);
            console.log("  Agent Instance ID:", delta.instanceId);
            console.log("  Agent VNC URL:", newVncUrl);
            
            if (newVncUrl) {
              const baseVncPath = '/vnc/vnc_lite.html';
              const encodedBaseUrl = encodeURIComponent(newVncUrl);
              const constructedVncUrl = `${baseVncPath}?baseUrl=${encodedBaseUrl}`;
              setVncUrl(constructedVncUrl);
            }
            continue; // 不需要更新消息
          }

          if (messageType === "TOOL_CALL" || messageType === "TOOL_RESPONSE") {
            setMessages((prevMessages) => [
              ...prevMessages.slice(0, -1),
              {
                ...prevMessages[prevMessages.length - 1],
                message: prevMessages[prevMessages.length - 1].message,
                sender: "assistant",
                site: [],
                status: messageType,
                toolName: delta.toolName,
                toolId: delta.toolId,
                toolInput: delta.toolInput,
                toolResult: delta.toolResult,
              },
            ]);
          } else if (messageType === "THINKING" && content) {
            // 思考内容追加到 think 字段，只保留最新的 1000 个字符
            setMessages((prevMessages) => {
              const lastMessage = prevMessages[prevMessages.length - 1];
              const newThink = (lastMessage.think || "") + content;
              // 只保留最新的 1000 个字符
              const truncatedThink = newThink.length > 1000 
                ? newThink.substring(newThink.length - 1000)
                : newThink;
              return [
                ...prevMessages.slice(0, -1),
                {
                  ...lastMessage,
                  think: truncatedThink,
                  sender: "assistant",
                  site: [],
                  status: "THINKING",
                },
              ];
            });
          } else if (content) {
            // 正式回复内容追加到 message 字段
            setMessages((prevMessages) => [
              ...prevMessages.slice(0, -1),
              {
                ...prevMessages[prevMessages.length - 1],
                message:
                  prevMessages[prevMessages.length - 1].message + content,
                sender: "assistant",
                site: [],
                status: undefined,
              },
            ]);
          }
        } catch (error) {
          console.error("Error parsing JSON:", error);
        }
      }
    }

    setIsTyping(false);
  }

  // 只在 assistant 正在输出时才自动滚动到底部
  // 但如果用户手动滚动过，则不再自动滚动（避免干扰用户查看历史消息）
  useEffect(() => {
    if (!isTyping) {
      // 停止输出时，重置用户滚动标记
      userScrolledRef.current = false;
      return;
    }
    
    const scrollInterval = setInterval(() => {
      if (listRef.current && !userScrolledRef.current) {
        // 只有在用户没有手动滚动时才自动滚动
        const currentScrollTop = listRef.current.scrollTop;
        const scrollHeight = listRef.current.scrollHeight;
        const clientHeight = listRef.current.clientHeight;
        
        // 如果已经在底部附近（距离底部小于 50px），则自动滚动到底部
        const distanceFromBottom = scrollHeight - currentScrollTop - clientHeight;
        if (distanceFromBottom < 50) {
          listRef.current.scrollTop = scrollHeight;
        }
      }
    }, 100); // 输出时滚动更频繁，提供更好的跟随体验

    return () => clearInterval(scrollInterval);
  }, [isTyping]);

  // 监听外围消息容器的滚动事件，检测用户是否手动滚动
  useEffect(() => {
    const handleScroll = () => {
      if (listRef.current) {
        const currentScrollTop = listRef.current.scrollTop;
        const scrollHeight = listRef.current.scrollHeight;
        const clientHeight = listRef.current.clientHeight;
        
        // 如果用户向上滚动（不是自动滚动到底部），标记为用户手动滚动
        if (currentScrollTop < lastScrollTopRef.current) {
          const distanceFromBottom = scrollHeight - currentScrollTop - clientHeight;
          // 如果距离底部超过 100px，认为是用户手动滚动
          if (distanceFromBottom > 100) {
            userScrolledRef.current = true;
          }
        } else {
          // 向下滚动时，如果到达底部，重置用户滚动标记
          const distanceFromBottom = scrollHeight - currentScrollTop - clientHeight;
          if (distanceFromBottom < 10) {
            userScrolledRef.current = false;
          }
        }
        
        lastScrollTopRef.current = currentScrollTop;
      }
    };

    const listElement = listRef.current;
    if (listElement) {
      listElement.addEventListener('scroll', handleScroll, { passive: true });
      return () => {
        listElement.removeEventListener('scroll', handleScroll);
      };
    }
  }, []);

  // 当 THINKING 消息更新时，自动滚动 thinking-content 到底部（只影响 THINKING 框内部）
  // 使用 useRef 存储上次的 think 内容长度，只在内容增加时滚动
  const lastThinkLengthRef = useRef<number>(0);
  useEffect(() => {
    if (!isTyping) {
      lastThinkLengthRef.current = 0;
      return;
    }
    
    // 找到最后一个正在思考的消息
    const lastMessageIndex = messages.length - 1;
    if (lastMessageIndex >= 0) {
      const lastMessage = messages[lastMessageIndex];
      if (lastMessage.status === "THINKING" && lastMessage.think) {
        const currentThinkLength = lastMessage.think.length;
        // 只在内容增加时才滚动（避免重复滚动）
        if (currentThinkLength > lastThinkLengthRef.current) {
          lastThinkLengthRef.current = currentThinkLength;
          const thinkingContentRef = thinkingContentRefs.current.get(lastMessageIndex);
          if (thinkingContentRef) {
            // 使用 requestAnimationFrame 确保 DOM 已更新，然后滚动 THINKING 框内部
            requestAnimationFrame(() => {
              thinkingContentRef.scrollTop = thinkingContentRef.scrollHeight;
            });
          }
        }
      }
    }
  }, [messages, isTyping]);

  // 监听来自 VNC iframe 的消息
  useEffect(() => {
    // 处理 VNC 连接失败，自动重建 Sandbox
    const handleVncConnectionFailure = async (isExclusiveConnectionError: boolean) => {
      const now = Date.now();
      const timeSinceLastRecreate = now - lastRecreateTime;
      
      // 如果距离上次重建不到 10 秒，不重复重建（避免频繁重建）
      if (timeSinceLastRecreate < 10000) {
        console.log(`VNC connection failure detected, but last recreate was ${timeSinceLastRecreate}ms ago, skipping...`);
        return;
      }
      
      // 如果是独占连接错误，或者连续失败 3 次，则重建 Sandbox
      if (isExclusiveConnectionError || vncConnectionFailures >= 2) {
        console.log("VNC connection failure detected, recreating sandbox...", {
          isExclusiveConnectionError,
          failures: vncConnectionFailures
        });
        
        setLastRecreateTime(now);
        setVncConnectionFailures(0); // 重置失败计数
        
        // 调用重建 API
        const success = recreateSandboxRef.current ? await recreateSandboxRef.current() : false;
        if (success) {
          // 重建成功后，重新获取 VNC 信息
          setTimeout(() => {
            if (getVncInfoRef.current) {
              getVncInfoRef.current(true);
            }
          }, 2000);
        }
      } else {
        // 增加失败计数
        setVncConnectionFailures(prev => prev + 1);
        console.log(`VNC connection failure count: ${vncConnectionFailures + 1}`);
      }
    };

    const handleVncMessage = (event: MessageEvent) => {
      if (event.data && event.data.type) {
        switch (event.data.type) {
          case 'VNC_CONNECTED':
            console.log("VNC connected (received from iframe)");
            setVncConnected(true);
            setVncConnectionFailures(0); // 连接成功，重置失败计数
            vncReconnectAttempts.current = 0; // 重置重连次数
            lastVncConnectTime.current = Date.now(); // 记录连接成功时间
            break;
          case 'VNC_DISCONNECTED':
            console.log("VNC disconnected (received from iframe), clean:", event.data.clean);
            setVncConnected(false);
            
            const isClean = event.data.clean || false;
            const connectDuration = lastVncConnectTime.current > 0 
              ? Date.now() - lastVncConnectTime.current 
              : 0;
            
            // 如果连接后很快断开（小于 2 秒），可能是连接问题，增加重连计数
            if (!isClean || (connectDuration > 0 && connectDuration < 2000)) {
              vncReconnectAttempts.current += 1;
              const newAttempts = vncReconnectAttempts.current;
              console.log(`VNC reconnect attempts: ${newAttempts}`);
              
              // 如果重连超过 5 次，重建 Sandbox
              if (newAttempts > 5) {
                console.log("VNC reconnect attempts exceeded 5, recreating sandbox...");
                vncReconnectAttempts.current = 0; // 重置计数
                handleVncConnectionFailure(true); // 强制重建
              }
              
              // 如果是非正常断开，检查是否需要重建
              if (!isClean) {
                const isExclusiveError = event.data.isExclusiveConnectionError || false;
                handleVncConnectionFailure(isExclusiveError);
                
                // 如果不是独占连接错误，尝试重新获取 VNC 信息
                if (!isExclusiveError) {
                  setTimeout(() => {
                    if (getVncInfoRef.current) {
                      getVncInfoRef.current(false);
                    }
                  }, 2000);
                }
              } else {
                // clean 断开但连接时间很短，可能是连接问题，尝试重新获取 VNC 信息
                setTimeout(() => {
                  if (getVncInfoRef.current) {
                    getVncInfoRef.current(false);
                  }
                }, 3000);
              }
            } else {
              // clean 断开且连接时间正常，重置重连计数
              vncReconnectAttempts.current = 0;
            }
            break;
          case 'VNC_CONNECTION_FAILED':
            console.log("VNC connection failed (received from iframe):", event.data.error);
            setVncConnected(false);
            const isExclusiveError = event.data.isExclusiveConnectionError || false;
            handleVncConnectionFailure(isExclusiveError);
            break;
          case 'VNC_SECURITY_FAILURE':
            console.log("VNC security failure (received from iframe):", event.data.reason);
            setVncConnected(false);
            // 安全验证失败也可能是独占连接导致的，尝试重建
            handleVncConnectionFailure(true);
            break;
        }
      }
    };
    
    window.addEventListener('message', handleVncMessage);
    return () => window.removeEventListener('message', handleVncMessage);
  }, [vncUrl, vncConnectionFailures, lastRecreateTime]);

  // 初始化：检查 sandbox 状态
  useEffect(() => {
    console.log("App mounted, checking sandbox status...");
    // 页面加载时立即检查 sandbox 状态
    checkSandboxStatus().then(status => {
      if (!status.ready) {
        // 如果第一次检查没准备好，3秒后重试
        setTimeout(() => checkSandboxStatus(), 3000);
      }
    });
  }, []);
  
  // 定期检查 sandbox 状态
  useEffect(() => {
    const checkInterval = setInterval(async () => {
      // 如果 sandbox 不可用或 VNC 未连接，检查状态
      if (!sandboxStatus.ready || !vncConnected) {
        console.log("Periodic check: sandbox not ready or VNC disconnected");
        await checkSandboxStatus();
      }
    }, 30000);  // 每30秒检查一次
    
    return () => clearInterval(checkInterval);
  }, [sandboxStatus.ready, vncConnected]);
  
  // 当 VNC 断开时，检查 sandbox 状态（仅在重连次数较少时检查，避免频繁检查）
  useEffect(() => {
    if (!vncConnected && vncUrl && sandboxStatus.ready && vncReconnectAttempts.current <= 3) {
      console.log("VNC disconnected but sandbox was ready, checking status...");
      const timer = setTimeout(() => checkSandboxStatus(), 5000);
      return () => clearTimeout(timer);
    }
  }, [vncConnected, vncUrl, sandboxStatus.ready]);

  return (
    <Layout className="app-layout">
      <Content className="app-content">
        <div className="app-container">
          <div className="chat-section">
            <div className="chat-header">
              <div className="logo-section">
                <img
                  src="logo512.png"
                  alt="Logo"
                  className="app-logo"
                  onClick={() => window.location.reload()}
                />
                <Text className="app-title">AgentScope Browser Assistant</Text>
              </div>
            </div>

            <div className="messages-container" ref={listRef}>
              {messages.map((item, index) => (
                <div
                  key={index}
                  className={`message-wrapper ${
                    item.sender === "user" ? "user-message" : "assistant-message"
                  }`}
                >
                  <div className="message-content">
                    <Avatar
                      className="message-avatar"
                      size={40}
                      icon={
                        item.sender === "user" ? (
                          <UserOutlined />
                        ) : (
                          <RobotOutlined />
                        )
                      }
                      src={
                        item.sender === "user"
                          ? "user_avatar.svg"
                          : "logo512.png"
                      }
                    />
                    <Card className="message-card" variant="outlined">
                      <div className="message-text">
                        {/* 工具调用状态提示 - 放在最前面 */}
                        {item.status === "TOOL_CALL" && (
                          <div className="tool-call-container tool-call-running">
                            <div className="tool-call-header">
                              <Badge status="processing" />
                              <ToolOutlined className="tool-icon" spin />
                              <span className="tool-call-title">
                                正在调用工具: {item.toolName || "处理中..."}
                              </span>
                            </div>
                            {item.toolId && (
                              <div className="tool-call-meta">
                                <span className="tool-meta-label">工具 ID:</span> {item.toolId}
                              </div>
                            )}
                            {item.toolInput && (
                              <div className="tool-call-details">
                                <div className="tool-detail-label">
                                  <LoadingOutlined spin style={{ marginRight: 6 }} />
                                  输入参数:
                                </div>
                                <pre className="tool-detail-content">
                                  {item.toolInput}
                                </pre>
                              </div>
                            )}
                          </div>
                        )}
                        {item.status === "TOOL_RESPONSE" && (
                          <div className="tool-call-container tool-call-success">
                            <div className="tool-call-header">
                              <Badge status="success" />
                              <CheckCircleOutlined className="tool-icon" />
                              <span className="tool-call-title">
                                工具调用完成: {item.toolName || "已完成"}
                              </span>
                            </div>
                            {item.toolId && (
                              <div className="tool-call-meta">
                                <span className="tool-meta-label">工具 ID:</span> {item.toolId}
                              </div>
                            )}
                            {item.toolResult && (
                              <div className="tool-call-details">
                                <div className="tool-detail-label">返回结果:</div>
                                <pre className="tool-detail-content">
                                  {item.toolResult}
                                </pre>
                              </div>
                            )}
                          </div>
                        )}
                        {/* 思考过程展示 - 固定大小，只显示最新内容 */}
                        {item.sender === "assistant" && item.think && (
                          <div className="thinking-container">
                            <div className="thinking-header">
                              <BulbOutlined className="thinking-icon" />
                              <span className="thinking-title">思考过程</span>
                              {item.status === "THINKING" && (
                                <LoadingOutlined spin style={{ marginLeft: 8, fontSize: 12 }} />
                              )}
                            </div>
                            <div 
                              className="thinking-content"
                              ref={(el) => {
                                if (el) {
                                  thinkingContentRefs.current.set(index, el);
                                } else {
                                  thinkingContentRefs.current.delete(index);
                                }
                              }}
                            >
                              <ReactMarkdown>{item.think}</ReactMarkdown>
                            </div>
                          </div>
                        )}
                        {/* 正式回复内容 */}
                        {item.sender === "assistant" ? (
                          item.message && <ReactMarkdown>{item.message}</ReactMarkdown>
                        ) : (
                          <Text>{item.message}</Text>
                        )}
                        {/* 正在输入动画 */}
                        {isTyping &&
                          item === messages[messages.length - 1] &&
                          item.sender === "assistant" &&
                          !item.status && (
                            <Spin
                              size="small"
                              style={{ marginLeft: 8 }}
                              indicator={
                                <span className="typing-indicator">
                                  <span></span>
                                  <span></span>
                                  <span></span>
                                </span>
                              }
                            />
                          )}
                      </div>
                    </Card>
                  </div>
                </div>
              ))}
            </div>

            <div className="input-section">
              <Input
                ref={inputRef}
                className="chat-input"
                placeholder={isTyping ? "AI 正在回复中，请稍候..." : "请输入您的消息..."}
                size="large"
                disabled={isTyping}
                value={inputValue}
                onChange={(e) => setInputValue(e.target.value)}
                onPressEnter={(e) => {
                  if (isTyping) return;
                  e.preventDefault();
                  handleSend(inputValue);
                }}
                onFocus={handleFocus}
                suffix={
                  <SendOutlined
                    className={`send-icon ${isTyping ? "send-icon-disabled" : ""}`}
                    onClick={() => {
                      if (isTyping) return;
                      if (inputValue.trim()) {
                        handleSend(inputValue);
                      }
                    }}
                    style={{
                      cursor: isTyping ? "not-allowed" : "pointer",
                      opacity: isTyping ? 0.5 : 1
                    }}
                  />
                }
              />
            </div>
          </div>

          <div className="browser-section">
            {/* 调试面板 */}
            {showDebugPanel && (
              <div className="debug-panel">
                <div className="debug-panel-header">
                  <span className="debug-panel-title">🔍 Sandbox Debug Info</span>
                  <button 
                    className="debug-panel-close"
                    onClick={() => setShowDebugPanel(false)}
                  >
                    ×
                  </button>
                </div>
                <div className="debug-panel-content">
                  <div className="debug-section">
                    <div className="debug-section-title">
                      <span className={`debug-indicator ${sandboxStatus.ready ? 'indicator-success' : 'indicator-warning'}`}></span>
                      VNC Panel Sandbox (from /sandbox/status)
                    </div>
                    <div className="debug-item">
                      <span className="debug-label">Sandbox ID:</span>
                      <span className="debug-value debug-id">{sandboxStatus.sandboxId || 'N/A'}</span>
                    </div>
                    <div className="debug-item">
                      <span className="debug-label">Instance ID:</span>
                      <span className="debug-value debug-id">{sandboxStatus.instanceId || 'N/A'}</span>
                    </div>
                    <div className="debug-item">
                      <span className="debug-label">Status:</span>
                      <span className="debug-value">{sandboxStatus.status}</span>
                    </div>
                    <div className="debug-item">
                      <span className="debug-label">VNC URL:</span>
                      <span className="debug-value debug-url">{sandboxStatus.vncUrl || 'N/A'}</span>
                    </div>
                  </div>
                  
                  <div className="debug-section">
                    <div className="debug-section-title">
                      <span className={`debug-indicator ${agentSandboxInfo.sandboxId ? 'indicator-success' : 'indicator-warning'}`}></span>
                      Agent Sandbox (from SSE SANDBOX_INFO)
                    </div>
                    <div className="debug-item">
                      <span className="debug-label">Sandbox ID:</span>
                      <span className="debug-value debug-id">{agentSandboxInfo.sandboxId || 'N/A'}</span>
                    </div>
                    <div className="debug-item">
                      <span className="debug-label">Instance ID:</span>
                      <span className="debug-value debug-id">{agentSandboxInfo.instanceId || 'N/A'}</span>
                    </div>
                    <div className="debug-item">
                      <span className="debug-label">VNC URL:</span>
                      <span className="debug-value debug-url">{agentSandboxInfo.vncUrl || 'N/A'}</span>
                    </div>
                    <div className="debug-item">
                      <span className="debug-label">Last Update:</span>
                      <span className="debug-value">{agentSandboxInfo.timestamp || 'Never'}</span>
                    </div>
                  </div>
                  
                  {/* 一致性检查 */}
                  <div className="debug-section debug-comparison">
                    <div className="debug-section-title">
                      Consistency Check
                    </div>
                    {sandboxStatus.sandboxId && agentSandboxInfo.sandboxId ? (
                      sandboxStatus.sandboxId === agentSandboxInfo.sandboxId ? (
                        <div className="debug-match debug-match-success">
                          ✅ Sandbox IDs Match
                        </div>
                      ) : (
                        <div className="debug-match debug-match-error">
                          ❌ Sandbox ID Mismatch!
                          <div className="debug-mismatch-detail">
                            VNC: {sandboxStatus.sandboxId?.substring(0, 12)}...
                            <br />
                            Agent: {agentSandboxInfo.sandboxId?.substring(0, 12)}...
                          </div>
                        </div>
                      )
                    ) : (
                      <div className="debug-match debug-match-pending">
                        ⏳ Waiting for both sandbox info...
                      </div>
                    )}
                  </div>
                </div>
              </div>
            )}
            
            {/* 统一工具栏 */}
            <div className={`browser-toolbar ${sandboxStatus.ready && vncConnected ? 'toolbar-connected' : (sandboxStatus.valid ? 'toolbar-connecting' : 'toolbar-error')}`}>
              <div className="toolbar-left">
                {/* Sandbox 状态 */}
                <div className="toolbar-status-item">
                  <span className={`status-dot ${sandboxStatus.ready ? 'dot-success' : (sandboxStatus.valid ? 'dot-warning' : 'dot-error')}`}></span>
                  <span className="status-label">
                    {sandboxStatus.sandboxId 
                      ? sandboxStatus.sandboxId.substring(0, 8) + '...'
                      : 'Sandbox'}
                  </span>
                </div>
                
                {/* 分隔符 */}
                <span className="toolbar-separator">|</span>
                
                {/* VNC 状态 */}
                <div className="toolbar-status-item">
                  <span className={`status-dot ${vncConnected ? 'dot-success' : 'dot-warning'}`}></span>
                  <span className="status-label">
                    {vncConnected ? 'Connected' : 'Connecting'}
                  </span>
                </div>
                
                {/* 错误信息 */}
                {!sandboxStatus.valid && sandboxStatus.message && (
                  <>
                    <span className="toolbar-separator">|</span>
                    <span className="toolbar-error-msg" title={sandboxStatus.message}>
                      ⚠️ {sandboxStatus.message.length > 30 ? sandboxStatus.message.substring(0, 30) + '...' : sandboxStatus.message}
                    </span>
                  </>
                )}
              </div>
              
              <div className="toolbar-right">
                {isCheckingSandbox && <LoadingOutlined spin style={{ marginRight: 8, fontSize: 12 }} />}
                
                {/* VNC 重连按钮 */}
                {sandboxStatus.ready && !vncConnected && (
                  <button 
                    className="toolbar-btn"
                    onClick={forceVncReconnect}
                    title="Reconnect VNC"
                  >
                    Reconnect
                  </button>
                )}
                
                {/* Sandbox 替换按钮 */}
                <button 
                  className="toolbar-btn toolbar-btn-warning"
                  onClick={() => replaceSandbox()}
                  disabled={isReplacingSandbox || isRecreatingSandbox || isCheckingSandbox}
                  title="Replace sandbox (delete old and create new)"
                >
                  {isReplacingSandbox ? 'Replacing...' : 'Replace'}
                </button>
                
                {/* Sandbox 重建按钮 */}
                {!sandboxStatus.ready && (
                  <button 
                    className="toolbar-btn toolbar-btn-danger"
                    onClick={() => recreateSandbox()}
                    disabled={isRecreatingSandbox || isReplacingSandbox || isCheckingSandbox}
                    title="Recreate sandbox"
                  >
                    {isRecreatingSandbox ? 'Recreating...' : 'Recreate'}
                  </button>
                )}
                
                {/* 刷新按钮 */}
                <button 
                  className="toolbar-btn toolbar-btn-secondary"
                  onClick={() => checkSandboxStatus()}
                  disabled={isCheckingSandbox}
                  title="Refresh status"
                >
                  ↻
                </button>
                
                {/* 调试按钮 */}
                <button 
                  className={`toolbar-btn ${showDebugPanel ? 'toolbar-btn-active' : 'toolbar-btn-secondary'}`}
                  onClick={() => setShowDebugPanel(!showDebugPanel)}
                  title="Toggle debug panel"
                >
                  🔍
                </button>
              </div>
            </div>
            
            {vncUrl && sandboxStatus.ready ? (
              <div className="vnc-container">
                <div className="vnc-iframe-wrapper">
                  <iframe
                    ref={vncIframeRef}
                    key={vncKey}
                    src={vncUrl}
                    className="vnc-iframe"
                    title="VNC Browser"
                    allow="clipboard-read; clipboard-write"
                    scrolling="no"
                  />
                </div>
              </div>
            ) : (
              <div className="vnc-placeholder">
                {isCheckingSandbox || isRecreatingSandbox ? (
                  <>
                    <LoadingOutlined spin style={{ fontSize: 32, color: '#667eea', marginBottom: 16 }} />
                    <Text type="secondary">
                      {isRecreatingSandbox ? 'Recreating browser sandbox...' : 'Checking sandbox status...'}
                    </Text>
                  </>
                ) : (
                  <>
                    <Text type="secondary" style={{ marginBottom: 8 }}>
                      {sandboxStatus.valid 
                        ? 'Waiting for browser sandbox to be ready...' 
                        : 'Browser sandbox is not available'}
                    </Text>
                    <Text type="secondary" style={{ fontSize: 12, marginBottom: 16 }}>
                      {sandboxStatus.message}
                    </Text>
                    <div className="vnc-placeholder-actions">
                      <button 
                        className="vnc-reconnect-btn vnc-placeholder-btn"
                        onClick={() => checkSandboxStatus()}
                        disabled={isCheckingSandbox}
                      >
                        Check Status
                      </button>
                      <button 
                        className="vnc-reconnect-btn vnc-placeholder-btn vnc-replace-btn"
                        onClick={() => replaceSandbox()}
                        disabled={isReplacingSandbox || isRecreatingSandbox}
                      >
                        {isReplacingSandbox ? 'Replacing...' : 'Replace Sandbox'}
                      </button>
                      <button 
                        className="vnc-reconnect-btn vnc-placeholder-btn vnc-recreate-btn"
                        onClick={() => recreateSandbox()}
                        disabled={isRecreatingSandbox || isReplacingSandbox}
                      >
                        {isRecreatingSandbox ? 'Recreating...' : 'Recreate Sandbox'}
                      </button>
                    </div>
                  </>
                )}
              </div>
            )}
          </div>
        </div>
      </Content>
    </Layout>
  );
};

export default App;
