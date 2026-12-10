FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
ARG ARCHIVELL_SITE_URL
ENV ARCHIVELL_SITE_URL=$ARCHIVELL_SITE_URL
RUN npm run build && node build-nginx.mjs

FROM nginx:stable-alpine
COPY --from=build /app/nginx-built.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
