# 门诊服务

使用 Java 17、Maven 3.6.3+ 和 Spring Boot 3.5。以下命令从 `backend/` 执行。演示只使用模拟数据。服务默认监听 8080，前端开发服务器代理 `/api`。

## 先运行内存版

```sh
mvn -B verify
java -jar target/his-service.jar
```

无需先启动 MySQL 或 Redis。H2 使用 MySQL 兼容模式，重启后恢复为虚构的教学样例。另开终端运行 `python3 scripts/smoke.py`，脚本会等服务就绪、查询两次科室并检查禁止访问的路径。若调整了 `SERVER_PORT`，请在两个终端使用相同的值。

| 请求 | 结果 |
| --- | --- |
| `GET /actuator/health` | 正常时仅返回 `{"status":"UP"}` |
| `GET /api/v1/departments` | 按 ID 升序列出启用科室，只包含 `id` 与 `name` |
| `POST /api/v1/auth/login` | 按环境中配置的账号密码换取时效令牌 |
| `GET /api/v1/auth/me` | 验证令牌，返回当前账号和岗位 |
| `GET /api/v1/patients/{id}` | 窗口、关联医生或患者本人可访问脱敏摘要 |
| 其他请求 | 按服务端业务规则授权，未匹配路径默认拒绝 |

`org.openhis.common.security` 负责访问策略，`outpatient.department` 展示 Controller、Service、MyBatis Mapper 到数据库的调用链，`drugstore` 有处方状态迁移示例和单元测试。默认未设置登录密码。见[安全与缓存验证](../docs/t02-security.md)和[接口契约](../docs/api.md)。

## 联调 MySQL 和 Redis

先准备独立的空 MySQL 8 数据库 `his`，字符集选 `utf8mb4`。使用有建表权限的本地账号分别执行两条命令，每次在终端输入密码。已有数据库请勿重复导入。

```sh
mysql --default-character-set=utf8mb4 -u "$DB_USERNAME" -p his < src/main/resources/db/schema.sql
mysql --default-character-set=utf8mb4 -u "$DB_USERNAME" -p his < src/main/resources/db/data.sql
```

在本机进程环境中设置 `DB_USERNAME` 和 `DB_PASSWORD`，运行只读示例时只需科室表查询权限。启用 `mysql` 配置后服务不会自动建表或插入数据。

```sh
export DB_URL='jdbc:mysql://127.0.0.1:3306/his'
export SPRING_PROFILES_ACTIVE=mysql,redis
java -jar target/his-service.jar
```

两个配置可以独立启用。只设 `mysql` 会一直查库。只设 `redis` 会在 H2 上演示缓存。Redis 默认连接本机 6379，可用 `SPRING_DATA_REDIS_HOST`、`SPRING_DATA_REDIS_PORT` 和 `SPRING_DATA_REDIS_PASSWORD` 调整。不同数据库环境请使用各自独立的演示 Redis 库，避免复用上次联调的缓存。

在空缓存上执行 `python3 scripts/smoke.py` 后，可用 `redis-cli TTL his:departments::active` 检查有效期，首次写入为 300 秒。只缓存公开科室的 JSON。开启 Redis 时健康检查会同时检查 Redis 的可用性。请勿将本机数据库或 Redis 的凭据提交到 Git。
