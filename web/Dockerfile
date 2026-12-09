# Build the PWA bundle. This never runs on the deploy host: a Vite production build's peak
# memory is comparable to the host's entire free budget, so building in place would OOM the
# deploy it is part of, while Postgres and a JVM were already resident.
FROM node:24-alpine AS build
WORKDIR /app
COPY web/package.json web/package-lock.json ./
RUN npm ci
COPY web/ ./
# VITE_API_BASE_URL is deliberately NOT set. web/src/api/instance.ts falls back to the
# relative '/api/v1', which is correct here because Caddy serves the bundle and proxies the
# API on one origin. Setting it would bake an absolute URL into the bundle for no gain.
RUN npm run build

FROM caddy:2-alpine AS runtime
COPY --from=build /app/dist /srv
COPY web/Caddyfile /etc/caddy/Caddyfile
EXPOSE 80 443
