FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
RUN npm run build

FROM nginx:1.27-alpine
# nginx's entrypoint renders templates with envsubst (only the variables listed below)
COPY nginx/default.conf.template /etc/nginx/templates/default.conf.template
ENV API_UPSTREAM=http://backend:8080 NGINX_RESOLVER=127.0.0.11 NGINX_ENVSUBST_FILTER="API_UPSTREAM|NGINX_RESOLVER"
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
