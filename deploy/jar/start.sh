#!/usr/bin/env bash
# start.sh - 后台启动网关 jar
#
# 用法：
#   ./start.sh                 # 开发：默认加载 target/api-gateway.jar
#   APP_JAR=/opt/api-gateway/api-gateway.jar ./start.sh   # 指定 jar 路径
#
# 行为：加载同目录 gateway.env -> nohup 后台启动 -> 写 gateway.pid -> 轮询健康检查
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

# 定位 jar：优先 APP_JAR 环境变量，其次 target/（开发），最后脚本同目录（部署）
if [ -n "${APP_JAR:-}" ] && [ -f "${APP_JAR:-}" ]; then
  APP_JAR_PATH="$APP_JAR"
elif [ -f "$SCRIPT_DIR/target/api-gateway.jar" ]; then
  APP_JAR_PATH="$SCRIPT_DIR/target/api-gateway.jar"
elif [ -f "$SCRIPT_DIR/api-gateway.jar" ]; then
  APP_JAR_PATH="$SCRIPT_DIR/api-gateway.jar"
else
  echo "[ERROR] 未找到 api-gateway.jar（查找：\$APP_JAR、$SCRIPT_DIR/target/、$SCRIPT_DIR/）" >&2
  exit 1
fi

# 加载环境变量
# shellcheck disable=SC1091
source "$SCRIPT_DIR/gateway.env"

PID_FILE="$SCRIPT_DIR/gateway.pid"
LOG_DIR="$SCRIPT_DIR/logs"
SERVER_PORT="${SERVER_PORT:-8080}"
mkdir -p "$LOG_DIR"

# 防止重复启动
if [ -f "$PID_FILE" ] && kill -0 "$(cat "$PID_FILE")" 2>/dev/null; then
  echo "[WARN] 网关已在运行，PID=$(cat "$PID_FILE")" >&2
  exit 1
fi

echo "[INFO] 启动网关：$APP_JAR_PATH"
# JAVA_OPTS 不加引号以便分词（见 gateway.env）
nohup java $JAVA_OPTS \
  -jar "$APP_JAR_PATH" \
  > "$LOG_DIR/startup.out" 2>&1 &

echo $! > "$PID_FILE"
echo "[INFO] PID=$(cat "$PID_FILE")"
echo "[INFO] 启动日志：$LOG_DIR/startup.out"
echo "[INFO] 运行日志：$LOG_DIR/gateway.log"

# 轮询健康检查（最长 60s）
echo "[INFO] 等待健康检查 http://127.0.0.1:${SERVER_PORT}/actuator/health ..."
for _ in $(seq 1 60); do
  if curl -fsS "http://127.0.0.1:${SERVER_PORT}/actuator/health" >/dev/null 2>&1; then
    echo "[INFO] 网关已就绪"
    exit 0
  fi
  # 进程意外退出
  if ! kill -0 "$(cat "$PID_FILE")" 2>/dev/null; then
    echo "[ERROR] 进程已退出，请查看 $LOG_DIR/startup.out" >&2
    exit 1
  fi
  sleep 1
done

echo "[WARN] 健康检查 60s 未通过，请确认基础设施（Nacos/Redis）已就绪并查看日志" >&2
exit 0
