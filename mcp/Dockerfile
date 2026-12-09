# The MCP server's HTTP mode. Built in CI, never on the small deploy host.
FROM node:24-alpine AS build
WORKDIR /app
COPY mcp/package.json mcp/package-lock.json ./
RUN npm ci
COPY mcp/ ./
RUN npm run build && npm prune --omit=dev

FROM node:24-alpine AS runtime
# Takes Alpine's security fixes without waiting for a new base tag (same reason as api/Dockerfile).
# The runtime runs `node` directly; the bundled npm carries HIGH CVEs that Trivy fails the build on.
RUN apk upgrade --no-cache \
 && rm -rf /usr/local/lib/node_modules/npm /usr/local/lib/node_modules/corepack \
           /usr/local/bin/npm /usr/local/bin/npx /usr/local/bin/corepack \
           /usr/local/bin/yarn /usr/local/bin/yarnpkg /opt/yarn-*
WORKDIR /app
ENV NODE_ENV=production
COPY --from=build /app/package.json ./
COPY --from=build /app/node_modules ./node_modules
COPY --from=build /app/dist ./dist
USER node
EXPOSE 8090
CMD ["node", "dist/http.js"]
