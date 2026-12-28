FROM docker.io/library/node:22-slim AS builder
WORKDIR /app
COPY package*.json tsconfig.json ./
RUN npm ci
COPY src ./src
COPY plugins ./plugins
COPY test ./test
RUN npm run build

FROM docker.io/library/node:22-slim
WORKDIR /app
RUN apt-get update && apt-get install -y --no-install-recommends python3 bash curl ca-certificates && rm -rf /var/lib/apt/lists/*
COPY package*.json ./
RUN npm ci --omit=dev
COPY --from=builder /app/dist ./dist
ENV HOST=0.0.0.0 \
    PORT=8787 \
    DSH_RUNTIME_MODE=embedded \
    SANDBOX_MODE=local
EXPOSE 8787
CMD ["node", "dist/src/main.js"]
