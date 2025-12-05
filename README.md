# Browser Use Demo 

## Architecture

<img src="./imgs/arc.png" alt="video of browser-use demo" width="800">

## 示例地址

访问示例：http://nlb-2rstl9gfnasairb6bx.cn-hangzhou.nlb.aliyuncsslb.com:8080/

<img src="./imgs/demo.png" alt="video of browser-use demo" width="800">

## 准备实例
1. 购买 Nacos 注册配置中心实例
2. 购买 AI 网关实例
3. 购买 AgentRun 实例
4. 购买 SAE 实例

## 在 SAE 部署示例天气预报服务 Spring Boot 应用
1. 镜像：registry.cn-hangzhou.aliyuncs.com/1195119814114662/agentscope-mcp-provider:latest
2. SAE 中正常部署即可。注意配置中心选择自己自建的 Nacos 实例

> 已经配置好的SAE应用：agentscope-mcp-provider6

## 配置 HTTP 转 MCP（天气预报工具）
1. 在 Nacos 中配置 HTTP 转 MCP 的信息，直接使用 Swagger 文件导入（导出好的文件在 [agentscope-mcp-provider/api-docs.yaml](./agentscope-mcp-provider/api-docs.yaml)）
2. 在 AI 网关侧配置 MCP 代理，使用上一步创建好的 Nacos 服务来源

> 已经配置好的MCP分别在如下实例：
> 1. Nacos实例，mse_prepaid_public_cn-smw4j95by01；对应服务，agentscope-mcp-provider
> 2. AI网关实例，as-runtime；对应MCP服务，agentscope-mcp-provider。可直接使用：WEATHER_MCP_ENDPOINT=http://47.98.196.120/mcp-servers/agentscope-mcp-provider/sse

## 在 AgentRun 准备浏览器沙箱
1. 创建浏览器沙箱，使用 streamable
2. 创建 VNC 调试

> 已经配置好的沙箱在如下实例（VNC可能被回收了）：agentscope-runtime-demo

## 在 AgentRun 部署示例智能体
1. 镜像地址：registry.cn-hangzhou.aliyuncs.com/agentscope/agentscope-sandbox:latest
2. 环境变量
  * AGENTRUN_API_ENDPOINT=agentrun.cn-hangzhou.aliyuncs.com
  * SANDBOX_DATA_ENDPOINT=agentrun-data.cn-hangzhou.aliyuncs.com
  * AGENT_CREDENTIAL=agentscope-demo
  * BROWSER_SANDBOX_NAME=agentscope-runtime-demo
  * ALIYUN_ACCESS_KEY_ID=xxx
  * ALIYUN_ACCOUNT_ID=xxx
  * ALIYUN_SECRET_KEY_ID=xxx
  * WEATHER_MCP_ENDPOINT=上面AI网关配置的MCP地址

> WEATHER_MCP_ENDPOINT 如不配置默认会用配置好的，http://47.98.196.120/mcp-servers/agentscope-mcp-provider/sse
> 已经部署好的agentrun agent实例：agentscope-runtime-demo2

## 在 SAE 部署前端应用
1. 镜像地址：registry.cn-hangzhou.aliyuncs.com/agentscope/agentscope-sandbox-frontend:v2
2. 环境变量
  a. REACT_APP_API_URL={agentrun实例endpoint访问地址}

> 已经部署好sae前端实例：agentscope-sandbox-frontend

