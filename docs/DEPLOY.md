# jar 包部署指南（Java17 + Nacos + MySQL + Redis + Sentinel + Nginx）

本方案以 **jar 包**方式部署 API 网关（不使用 Docker），配套 Nacos（配置/服务发现，MySQL 持久化）、
Redis（限流/黑名单）、Sentinel（熔断）、Nginx（TLS 终止 + 反向代理）。

> 网关代码零改动--所有连接信息通过环境变量注入（`gateway.env`）。
> 容器化 / K8s 部署方案见 `deploy/docker-compose.yml`、`deploy/k8s.yaml` 及 README「备选部署」。

## 1. 部署拓扑

```
                 ┌───────────┐
   客户端 ───────▶│  Nginx    │  :443 TLS / :80 -> 301
   (HTTPS)       │ (反代+TLS) │
                 └─────┬─────┘
                       │ proxy_pass http://127.0.0.1:8080
                       ▼
                 ┌────────────────────┐
                 │  api-gateway.jar   │  :8080
                 │ (Spring Cloud GW)  │
                 └──┬──────┬────┬─────┘
                    │      │    │
          ┌─────────┘      │    └────────────┐
          ▼                ▼                  ▼
    ┌──────────┐    ┌──────────┐      ┌──────────────┐
    │  Nacos   │◀─MySQL       │  Redis │  Sentinel    │
    │:8848/9848│  :3306       │ :6379  │  Dashboard   │
    └──────────┘              └──────────┘    :9090     └──────────────┘
    配置/路由/服务发现          限流/黑名单      熔断规则控制台
```

网关无状态，路由表 / 限流计数 / Token 黑名单全外置到 Nacos / Redis，可水平扩缩。

## 2. 前置环境

| 组件 | 版本 | 端口 | 说明 |
| --- | --- | --- | --- |
| JDK | 17 | - | 编译与运行，`java -version` 验证 |
| Maven | 3.6+ | - | 仅构建期 |
| MySQL | 8.0+（≥5.7） | 3306 | Nacos 持久化后端 |
| Redis | 7.x | 6379 | 限流令牌桶 + Token/IP 黑名单 |
| Nacos | 2.3.2 | 8848(HTTP)/9848(gRPC) | 配置中心 + 服务发现 |
| Sentinel Dashboard | 1.8.x | 9090 | 熔断规则控制台（改端口避让网关） |
| Nginx | 1.25+ | 80/443 | TLS 终止 + 反向代理 |

> **端口冲突提醒**：网关固定 8080；Sentinel Dashboard 默认 8080，**必须改为 9090**（见 §4.4）。
> Nacos 2.x 客户端按 `serverAddr 主端口 + 1000` 推导 gRPC（8848->9848），两者均需可达。

## 3. 构建网关 jar

```bash
mvn clean package -DskipTests
# 产物：target/api-gateway.jar（pom finalName 固定）
```

## 4. 基础设施准备

### 4.1 MySQL

安装 MySQL 后初始化 Nacos 库（建库 + 2.3.2 表结构 + 初始管理员 nacos/nacos）：

```bash
mysql -u root -p < deploy/nacos/nacos-mysql-init.sql
```

如需 Nacos 专用账号：

```sql
CREATE USER 'nacos'@'%' IDENTIFIED BY '<password>';
GRANT ALL PRIVILEGES ON nacos.* TO 'nacos'@'%';
FLUSH PRIVILEGES;
```

### 4.2 Nacos（配置 MySQL 持久化）

1. 下载 Nacos 2.3.2：https://github.com/alibaba/nacos/releases
2. 将 `deploy/nacos/nacos-application.properties.example` 中的片段合并到
   `<nacos>/conf/application.properties`，按实际 MySQL 地址 / 账号修改
   `db.url.0` / `db.user.0` / `db.password.0`。
3. 启动：
   ```bash
   sh bin/startup.sh -m standalone     # 单机
   # 集群：conf/cluster.conf 列出各节点 IP:port 后 sh bin/startup.sh
   ```
4. 验证：http://localhost:8848/nacos （初始账号 nacos/nacos，**生产请立即改密**）

### 4.3 Redis

```bash
# 包管理或源码安装 redis 7.x，启动并设开机自启
sudo systemctl enable --now redis
redis-cli ping                        # 期望 PONG
```

### 4.4 Sentinel Dashboard

默认监听 8080，与网关冲突，改 9090 启动：

```bash
java -Dserver.port=9090 \
     -Dcsp.sentinel.dashboard.server=localhost:9090 \
     -jar sentinel-dashboard-1.8.8.jar
# 验证：http://localhost:9090
```

> 网关侧 `gateway.env` 的 `SENTINEL_DASHBOARD` 须与此一致（默认 `127.0.0.1:9090`）。

## 5. 部署网关

### 5.1 部署目录

约定部署到 `/opt/api-gateway`：

```bash
sudo mkdir -p /opt/api-gateway/logs
sudo cp target/api-gateway.jar     /opt/api-gateway/
sudo cp deploy/jar/gateway.env     /opt/api-gateway/
sudo cp deploy/jar/start.sh        /opt/api-gateway/
sudo cp deploy/jar/stop.sh         /opt/api-gateway/
sudo cp deploy/jar/restart.sh      /opt/api-gateway/
sudo cp deploy/jar/gateway.service /opt/api-gateway/   # 供 systemd 安装参考
sudo chmod +x /opt/api-gateway/*.sh
```

### 5.2 修改 gateway.env

编辑 `/opt/api-gateway/gateway.env`，至少修改：

| 变量 | 说明 |
| --- | --- |
| `NACOS_ADDR` | Nacos 地址（默认 `127.0.0.1:8848`） |
| `REDIS_HOST` / `REDIS_PASSWORD` | Redis 地址与密码 |
| `JWT_SECRET` | **生产必须替换**：`openssl rand -base64 64`（HS512 要求 ≥64 字节） |
| `SPRING_PROFILES_ACTIVE` | 生产 `prod` |

`SENTINEL_DASHBOARD` 默认 `127.0.0.1:9090`，与 §4.4 一致。

### 5.3 启动（二选一）

**A. 脚本方式（快速验证）**

```bash
cd /opt/api-gateway
./start.sh     # 后台启动 + 健康检查，PID 写入 gateway.pid
./stop.sh      # 优雅停止（SIGTERM，30s 超时 SIGKILL）
./restart.sh
```

**B. systemd（生产推荐）**

```bash
sudo useradd -r -s /sbin/nologin gateway
sudo chown -R gateway:gateway /opt/api-gateway
sudo cp /opt/api-gateway/gateway.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now gateway
sudo systemctl status gateway
journalctl -u gateway -f              # 实时日志
```

## 6. Nginx 部署

```bash
sudo cp deploy/nginx/nginx-gateway.conf /etc/nginx/conf.d/gateway.conf
sudo mkdir -p /etc/nginx/ssl
sudo cp gateway.crt gateway.key /etc/nginx/ssl/        # 放置证书
# 编辑 gateway.conf：server_name、证书路径
sudo nginx -t && sudo systemctl reload nginx
```

Nginx 将 80 重定向到 443，443 终止 TLS 后反向代理到 `127.0.0.1:8080`，
透传 `X-Forwarded-For` / `X-Real-IP`（网关 `ClientIpResolver` 解析顺序：XFF 首段 > X-Real-IP）。
安全响应头由网关 `SecurityHeaderFilter` 注入，Nginx 仅透传。

## 7. 下发动态路由（Nacos）

在 Nacos 控制台创建配置：

- **Data ID**：`gateway-routes.json`
- **Group**：`GATEWAY_GROUP`
- **内容**：参照 `src/main/resources/gateway-routes.json`

下发后网关热更新路由表，无需重启（`DynamicRouteListener`，见 ARCHITECTURE.md 修正 #13）。

## 8. 验证

```bash
# 直连网关
curl http://127.0.0.1:8080/actuator/health
curl http://127.0.0.1:8080/actuator/gateway/routes
curl http://127.0.0.1:8080/actuator/prometheus
# 经 Nginx（HTTPS）
curl -k https://gateway.example.com/actuator/health
```

## 9. 运维命令

| 操作 | 命令 |
| --- | --- |
| 启动 | `./start.sh` 或 `systemctl start gateway` |
| 停止 | `./stop.sh` 或 `systemctl stop gateway` |
| 重启 | `./restart.sh` 或 `systemctl restart gateway` |
| 状态 | `systemctl status gateway` |
| 实时日志 | `journalctl -u gateway -f` 或 `tail -f logs/gateway.log` |
| 启动输出 | `tail -f logs/startup.out` |
| 升级 | 替换 `api-gateway.jar` 后 `systemctl restart gateway`（或 `./restart.sh`） |

日志：`logs/gateway.log`（滚动：100MB/文件、30 天、5GB 上限，见 `logback-spring.xml`）。

## 10. 启动顺序

```
MySQL -> Nacos -> Redis -> Sentinel Dashboard -> 网关 jar -> Nginx
```

网关启动依赖 Nacos（配置 / 服务发现）与 Redis（限流 / 黑名单），须先就绪。
`gateway.service` 仅声明 `network-online.target` 依赖；若 Nacos / Redis 同机部署，可在 unit 中追加
`After=redis.service` / `Requires=redis.service` 等以表达启动次序。

## 11. 故障排查

| 现象 | 排查 |
| --- | --- |
| 网关启动后立即退出 | `logs/startup.out`；常见为 Nacos/Redis 不可达，检查 `gateway.env` 地址与防火墙 |
| `No spring.config.import set` | 确认 `application.yml` 含 `spring.cloud.bootstrap.enabled: true`（见 ARCHITECTURE.md 修正 #8） |
| 健康检查 60s 超时 | 确认 Nacos 8848/9848、Redis 6379 可达：`telnet <host> <port>` |
| 401 MISSING_TOKEN | 正常，未带 JWT 访问受保护路由；白名单见 `JwtAuthGlobalFilter` |
| Nacos 控制台看不到网关实例 | 确认 `NACOS_ADDR`、`NACOS_NAMESPACE` 一致 |
| Sentinel 规则不生效 | 确认 `SENTINEL_DASHBOARD` 与 Dashboard 启动端口一致（9090） |
| Nginx 502 | 网关未启动或 8080 未监听：`systemctl status gateway` |
| Nacos 启动报表不存在 | 未导入 `nacos-mysql-init.sql` 或版本不符，以安装包自带 `conf/mysql-schema.sql` 为准 |
