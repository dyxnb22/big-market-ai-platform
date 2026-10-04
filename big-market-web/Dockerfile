FROM node:24-alpine AS build
WORKDIR /workspace
COPY package.json package-lock.json ./
RUN npm ci --ignore-scripts
COPY vite.config.ts tsconfig.json ./
COPY big-market-web/ ./big-market-web/
ARG APP_VERSION
ENV APP_VERSION=${APP_VERSION}
RUN npm run build:web

FROM nginx:1.27.5-alpine@sha256:65645c7bb6a0661892a8b03b89d0743208a18dd2f3f17a54ef4b76fb8e2f2a10
COPY big-market-web/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /workspace/dist/big-market-web/ /usr/share/nginx/html/
EXPOSE 80
