# 前端镜像：Vite 构建 → Nginx 静态托管 + /api 反向代理
FROM node:22-alpine AS build
WORKDIR /app

# 国内网络默认走 npmmirror；需要官方源时传 --build-arg NPM_REGISTRY=
ARG NPM_REGISTRY=https://registry.npmmirror.com
COPY package.json package-lock.json ./
RUN npm ci --registry=$NPM_REGISTRY

COPY . .
RUN npm run build

FROM nginx:1.27-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
