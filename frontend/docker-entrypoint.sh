#!/bin/sh

# 读取环境变量，如果没有设置则使用默认值
API_URL="${REACT_APP_API_URL:-http://localhost:8080}"

# 转义 JavaScript 字符串中的特殊字符（单引号、反斜杠等）
# 将单引号替换为 \'，反斜杠替换为 \\
ESCAPED_API_URL=$(echo "$API_URL" | sed "s/'/\\\\'/g" | sed 's/\\/\\\\/g')

# 在 index.html 中注入配置
# 在 </head> 之前插入 script 标签来设置 window.__REACT_APP_API_URL__
sed -i "s|</head>|<script>window.__REACT_APP_API_URL__='${ESCAPED_API_URL}';</script></head>|g" /usr/share/nginx/html/index.html

echo "Configuration injected: REACT_APP_API_URL=${API_URL}"

# 启动 nginx
exec nginx -g "daemon off;"

