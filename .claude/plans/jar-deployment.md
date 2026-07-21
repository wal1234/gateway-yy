# Plan：jar 包部署方案（Java17 + Nacos + MySQL + Redis + Sentinel + Nginx）

## 背景

当前部署形态为 Docker（`deploy/docker-compose.yml` 起基础设施 + `Dockerfile` 起网关）+ K8s（`deploy/k8s.yaml`
生产）。需新增 **jar 包部署方案**，配套 java17 + nacos + mysql + nginx，暂不使用 Docker。

**网关代码零改动**——这是纯部署方式调整，所有配置已通过环境变量外置。

## 决策依据（已与用户确认）

| 项 | 决策 |
| --- | --- |
| MySQL 用途 | 仅作 Nacos 持久化后端，网关不直连 MySQL |
| Redis | 保留（限流 `RedisRateLimiter` Lua + Token/IP 黑名单硬依赖） |
| Sentinel | 保留（熔断降级） |
| 旧 Docker/K8s 文件 | 保留，jar 方案与之并存 |

## 目录结构（新增）

```
deploy/
├── jar/
│   ├── gateway.env                       # 环境变量模板
│   ├── start.sh                          # 启动（后台 + PID + 健康检查）
│   ├── stop.sh                           # 优雅停止（SIGTERM→SIGKILL）
│   ├── restart.sh                        # 重启
│   └── gateway.service                   # systemd unit（生产推荐）
├── nginx/
│   └── nginx-gateway.conf                # TLS 终止 + 反向代理到 8080
├── nacos/
│   ├── nacos-mysql-init.sql              # Nacos 2.3.2 建库 + 官方 schema
│   └── nacos-application.properties.example   # Nacos server 指向 MySQL 的配置片段
├── docker-compose.yml                    # (保留不动)
├── k8s.yaml                              # (保留不动)
└── prometheus-alerts.yml                 # (保留不动)
```

## 产出物清单与要点

### A. `deploy/jar/`（网关部署脚本）

1. **`gateway.env`** —— 环境变量模板，键与 `application.yml` 占位符一一对应：
   - `NACOS_ADDR`（默认 `127.0.0.1:8848`）
   - `NACOS_NAMESPACE`（默认 `public`）
   - `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD`（默认 `127.0.0.1`/`6379`/空）
   - `JWT_SECRET`（占位，注明**生产必须替换**为 base64 解码 ≥64 字节）
   - `SENTINEL_DASHBOARD`（默认 `127.0.0.1:8080`）
   - `SPRING_PROFILES_ACTIVE`（默认 `prod`）
   - `GATEWAY_LOG_LEVEL`（默认 `INFO`）
   - `JAVA_OPTS`（默认沿用 Dockerfile：`-Xms512m -Xmx1024m -XX:+UseG1GC -XX:MaxGCPauseMillis=200 -Djava.security.egd=file:/dev/./urandom -Dfile.encoding=UTF-8`）

2. **`start.sh`** ——
   - `source` 同目录 `gateway.env`
   - 校验 `APP_JAR`（默认 `target/api-gateway.jar`）存在，否则报错退出
   - 确保 `logs/` 目录存在
   - `nohup java $JAVA_OPTS -jar $APP_JAR > logs/startup.out 2>&1 &`，`echo $! > gateway.pid`
   - 轮询 `http://127.0.0.1:8080/actuator/health` 最长 60s，打印启动结果
   - 可被 systemd 与手工两种方式调用

3. **`stop.sh`** —— 读 `gateway.pid`，`kill -15`，最多等 30s，超时 `kill -9`，清理 pid 文件。

4. **`restart.sh`** —— 调 `stop.sh` 后 `start.sh`。

5. **`gateway.service`** —— systemd unit：
   - `Type=simple`、`WorkingDirectory=/opt/api-gateway`、`EnvironmentFile=gateway.env`
   - `ExecStart=/usr/bin/java $JAVA_OPTS -jar /opt/api-gateway/api-gateway.jar`
   - `SuccessExitStatus=143`、`Restart=on-failure`、`RestartSec=10`
   - 文档说明 `systemctl enable --now gateway`

### B. `deploy/nginx/nginx-gateway.conf`

- 监听 80 → 301 重定向到 443
- 监听 443 ssl，`ssl_certificate`/`ssl_certificate_key` 用占位路径 `/etc/nginx/ssl/`
- `upstream gateway_backend { server 127.0.0.1:8080; }`（注释说明加实例即负载均衡）
- `location /` → `proxy_pass http://gateway_backend;`
- `proxy_set_header Host / X-Real-IP / X-Forwarded-For / X-Forwarded-Proto`
- `proxy_read_timeout 60s`（与下游一致）
- `location /actuator/` 限内网（注释示例，按需放开）

### C. `deploy/nacos/`

6. **`nacos-mysql-init.sql`** —— `CREATE DATABASE nacos CHARACTER SET utf8mb4 ...` +
   Nacos 2.3.2 官方 `mysql-schema.sql` 表结构（config_info / his_config_info / users / roles /
   permissions / tenant_info / tenant_capacity / group_capacity 等）。文件头注明来源版本，并提示
   Nacos 版本不同时以安装包自带 `conf/mysql-schema.sql` 为准。

7. **`nacos-application.properties.example`** —— Nacos server 指向 MySQL 的关键片段：
   ```properties
   spring.datasource.platform=mysql
   db.num=1
   db.url.0=jdbc:mysql://127.0.0.1:3306/nacos?characterEncoding=utf8&connectTimeout=1000&socketTimeout=3000&autoReconnect=true&useUnicode=true&useSSL=false&serverTimezone=Asia/Shanghai
   db.user.0=nacos
   db.password.0=<password>
   ```
   仅供 Nacos server `conf/application.properties` 参考，非网关配置。

### D. 文档

8. **`docs/DEPLOY.md`** —— jar 部署完整指南，章节：
   - 组件拓扑图（Nginx → 网关 jar → Nacos/Redis/Sentinel；MySQL ← Nacos）
   - 前置环境（JDK17、MySQL 8.x、Redis 7.x、Nacos 2.3.2、Sentinel Dashboard 1.8.x、Nginx）
   - 基础设施准备：MySQL 建库（`nacos-mysql-init.sql`）、Nacos 配 MySQL + 启动、Redis 启动、Sentinel Dashboard 启动
   - 网关部署：`mvn clean package -DskipTests` → 复制 `api-gateway.jar` + `deploy/jar/*` 到 `/opt/api-gateway` → 填 `gateway.env` → `start.sh` 或 `systemctl`
   - Nginx 部署：复制 `nginx-gateway.conf` → 放证书 → reload
   - Nacos 下发动态路由（引用 `gateway-routes.json`）
   - 验证：`/actuator/health`、`/actuator/gateway/routes`、`/actuator/prometheus`
   - 运维：start/stop/restart、日志查看 `logs/gateway.log`、systemctl 状态
   - 启动顺序依赖图

### E. 修改

9. **`README.md`** ——
   - "快速开始"改为 jar 方式（构建 → 配 env → start.sh）
   - Docker（compose + Dockerfile run）与 K8s 移到"备选部署方案"小节，保留链接
   - 头部栈描述补充 MySQL + Nginx

10. **`docs/ARCHITECTURE.md`** —— §8 高可用 / §12 部署补充 jar + systemd + Nginx 形态，与 Docker/K8s 并列。

11. **`.gitignore`** —— 增加 `logs/`（避免提交运行日志）。

## 实施顺序

1. `.gitignore` 加 `logs/`
2. `deploy/jar/`（env、start.sh、stop.sh、restart.sh、gateway.service）
3. `deploy/nginx/nginx-gateway.conf`
4. `deploy/nacos/`（init.sql、application.properties.example）
5. `docs/DEPLOY.md`
6. `README.md` 更新
7. `docs/ARCHITECTURE.md` 补充

## 关键约束（一致性校验点）

- 脚本中的环境变量名必须与 `application.yml`/`bootstrap.yml` 占位符**完全一致**
  （`NACOS_ADDR`/`REDIS_HOST`/`REDIS_PORT`/`REDIS_PASSWORD`/`JWT_SECRET`/`SENTINEL_DASHBOARD`/`SPRING_PROFILES_ACTIVE`/`GATEWAY_LOG_LEVEL`）
- `JAVA_OPTS` 默认值与 `Dockerfile` 一致
- 网关端口 8080、Nacos 8848/9848(gRPC)、Redis 6379、Sentinel Dashboard 8080（文档提示与网关端口冲突时改 Sentinel 端口）
- 构建产物名 `api-gateway.jar`（pom `<finalName>`）与脚本默认 `APP_JAR` 一致

## 验证方式

- `mvn clean package -DskipTests` 仍产出 `target/api-gateway.jar`（构建无回归）
- `bash -n start.sh` / `stop.sh` / `restart.sh` 语法检查通过
- `chmod +x *.sh` 可执行
- 配置占位符与代码逐项核对
- `docs/DEPLOY.md` 步骤可跟随

## 不在范围

- 网关 Java 代码改动（零改动）
- Redis / Sentinel Dashboard / Nacos server 二进制部署（文档说明安装方式，不内联二进制）
- 测试改动（部署方式不影响单测/集成测试）
- 删除 Docker/K8s 既有产物（按决策保留）
