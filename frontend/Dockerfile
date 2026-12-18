FROM node:22-bookworm-slim AS base
WORKDIR /web
ENV NEXT_TELEMETRY_DISABLED=1
COPY package*.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY . .
FROM base AS checks
CMD ["npm","run","check"]
FROM base AS build
ARG API_INTERNAL_ORIGIN=http://api:8080
RUN npm run build
FROM node:22-bookworm-slim
ENV NODE_ENV=production NEXT_TELEMETRY_DISABLED=1 HOSTNAME=0.0.0.0
WORKDIR /web
COPY --chown=node:node --from=build /web/.next/standalone ./
COPY --chown=node:node --from=build /web/.next/static ./.next/static
USER node
CMD ["node","server.js"]
