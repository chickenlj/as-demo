# 第一阶段：构建应用
FROM node:18-alpine AS builder

WORKDIR /app

# 复制 package 文件
COPY package*.json ./

# 安装依赖（使用 npm install 以自动解决版本冲突）
RUN npm install

# 复制源代码
COPY . .

# 构建应用（环境变量在运行时通过 entrypoint 脚本注入）
RUN npm run build

# 第二阶段：使用 nginx 服务静态文件
FROM nginx:alpine

# 复制构建产物到 nginx 目录
COPY --from=builder /app/build /usr/share/nginx/html

# 复制启动脚本
COPY docker-entrypoint.sh /docker-entrypoint.sh
RUN chmod +x /docker-entrypoint.sh

# 复制 nginx 配置文件（如果需要自定义配置）
# COPY nginx.conf /etc/nginx/conf.d/default.conf

# 暴露端口
EXPOSE 80

# 设置环境变量（可以在运行时通过 -e 覆盖）
ENV REACT_APP_API_URL=""

# 使用启动脚本作为入口点
ENTRYPOINT ["/docker-entrypoint.sh"]

