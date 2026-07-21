#!/usr/bin/env bash
# stop.sh - 优雅停止网关（SIGTERM -> 30s 超时 SIGKILL）
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PID_FILE="$SCRIPT_DIR/gateway.pid"

if [ ! -f "$PID_FILE" ]; then
  echo "[WARN] PID 文件不存在（$PID_FILE），网关可能未运行"
  exit 0
fi

PID="$(cat "$PID_FILE")"
if ! kill -0 "$PID" 2>/dev/null; then
  echo "[WARN] 进程 $PID 不存在，清理 PID 文件"
  rm -f "$PID_FILE"
  exit 0
fi

echo "[INFO] 发送 SIGTERM 至 PID=$PID"
kill -15 "$PID"

for _ in $(seq 1 30); do
  if ! kill -0 "$PID" 2>/dev/null; then
    echo "[INFO] 进程已退出"
    rm -f "$PID_FILE"
    exit 0
  fi
  sleep 1
done

echo "[WARN] 30s 未退出，发送 SIGKILL"
kill -9 "$PID" 2>/dev/null || true
rm -f "$PID_FILE"
exit 0
