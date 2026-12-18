# T02 身份、隐私和缓存验收记录

本页适用于 [T02](https://github.com/vukencc/neu-his/issues/2) 教学环境。仅使用 [T01 种子](../backend/src/main/resources/db/data.sql) 中的虚构身份，测试不接入医院、网络靶场或生产数据库。

## 本机启动与联调

先用 JDK 17 在 `backend/` 运行 `mvn -B verify`。登录默认关闭。开发者为需要的每个账号分别设置 `HIS_PASSWORD_用户名大写`，使用不同的随机长密码。以下命令在同一终端交互读取账号口令并启动服务，避免将密码写入命令历史。适用于 macOS 或 Linux，终止服务后回到原终端。

```sh
python3 - <<'PY'
from getpass import getpass
import os
accounts = 'window doctor1 doctor2 check lab pharmacy disposal admin patient preview'.split()
for name in accounts:
    password = getpass(name + '（留空跳过） ')
    if password:
        os.environ['HIS_PASSWORD_' + name.upper()] = password
os.execvp('java', ['java', '-Dserver.address=127.0.0.1', '-jar', 'target/his-service.jar'])
PY
```

- 账号目录依次为挂号收费员、两位门诊医生、检查、检验、药房、处置、管理员、患者、预览。只要设置任何独立账号密码，其他未配置账号就不能登录，共享演示口令也不再生效。空白口令及 UTF-8 超过 72 字节的口令无效。修改环境后须重启。
- 仅个人离线演示可在没有任何 `HIS_PASSWORD_*` 的干净终端设置 `HIS_DEMO_ENABLED=true` 与 `HIS_DEMO_PASSWORD`。此时所有模拟账号共用演示口令，服务只允许回环请求登录和使用令牌。不要让 Vite、反向代理或端口转发将演示服务暴露给其他设备。演示完关闭进程并清除变量。
- 在前端同源使用 `POST /api/v1/auth/login` 提交 JSON 字段 `username`、`password`。成功响应包含 `token`、`expiresIn`（秒）和 `user`。后续只从内存读取令牌，设置 HTTP 头 `Authorization: Bearer <token>`，用 `GET /api/v1/auth/me` 读取当前身份。切换账号应丢弃令牌、清空业务数据。不要把令牌写进 URL、日志、截图、版本控制或浏览器持久存储。
- API 采用无会话的显式请求头认证。前后端上线联调时应使用同源 HTTPS，禁止用明文 HTTP 传递局域网凭据。当前单机实现不提供证书终止、分布式限流、令牌刷新或主动注销黑名单。演示密码和令牌都不能用于实际诊疗。

## 一、风险清单与控制

| 风险 | 实施的措施 | 判定方式 |
| --- | --- | --- |
| 仓库中留有可用密码或固定签名密钥 | 种子只提供账号目录。进程启动时将环境密码转为 BCrypt 校验值，随机生成 256 位签名密钥 | 清空环境时登录返回 503。重启后旧令牌失效 |
| 反复提交错误密码 | 60 秒固定窗口，单账号 5 次，来源地址 30 次，先占额度再核对，成功释放对应额度 | 超限返回 429，过期恢复。未知用户与错误密码都返回 401 |
| 信任客户端岗位或沿用过期权限 | 校验 JWT 的 HS256 签名、签发方、接收方和 1800 秒有效期。按 subject 查询当前启用账号，并比对科室和岗位 | 篡改、过期、停用或岗位调整后返回 401 |
| 未授权查看患者或修改业务 | Spring Security 对未声明资源默认拒绝。患者按账号绑定，门诊医生按未取消的挂号关系查询 | 无权限岗位返回 403，无对应数据授权和记录不存在统一返回 404 |
| 在响应或缓存中暴露数据 | 患者目录只返回掩码和必要索引字段，Redis 仅存公开科室编号、名称 | 检查响应字段、Redis 内容及日志 |

## 二、用例与预期

| 场景 | 操作 | 预期 |
| --- | --- | --- |
| 正常认证 | `doctor1` 登录并读取身份，然后不带请求头再次访问 | 首次为 DOCTOR，第二次 403，不继承会话 |
| 跨账号登录 | 独立配置两名医生，用第一位的口令登录第二位或未配置的账号 | 401，不回退到演示口令 |
| 完整性 | 使用测试进程签发的过期令牌、签名已变更的令牌，以及科室变更前的令牌 | 均为 401，不读取业务数据 |
| 归属 | 分别以 `patient`、`doctor1`、`doctor2` 查询 `GET /api/v1/patients/2` | 前两者 404，第三位因挂号 3 获得脱敏目录 |
| 预览 | `preview` 访问患者和业务写接口，药房访问 AI 接口 | 均为 403 |
| 脱敏 | 对有权查看的患者 1 读取姓名、证件、电话，核对日志 | 姓名只留首字，证件和电话仅留末四位，不返回病历正文 |
| 缓存 | 在专用空 Redis 上读取启用科室，改变 H2 科室名称并再次读取，删除测试键后再读 | 再次读取命中旧值，清除后返回新值 |

## 三、授权本地验证及整改记录

验证环境为 Java 17、Spring Boot 3.5、H2 MySQL 兼容模式和仅监听回环的 Redis 7.4.8。以下记录均不保存输入口令、原始令牌或完整请求。

1. 安全集成测试首次发现，同一测试事务内用 JDBC 切换医生科室后，MyBatis 会复用先前的身份查询结果。将账号和患者授权查询设为刷新会话缓存并禁用二级缓存，复测科室变更及账号停用均返回 401。
2. 缓存验证中，单一事务会让 MyBatis 本地缓存干扰 Redis 回源观测。改用独立查询和专属 H2 实例，再验证先命中、清除后回源，均符合预期。
3. 实际 JAR 分别以默认禁用、按账号独立配置、本机演示三种方式启动。在后两种模式各建立四个本地会话，校验身份、跨患者限制及预览拒绝，日志中未见测试口令、令牌和患者原始证件号、手机号。该检查仅覆盖本次默认日志级别。

## 四、脱敏与访问控制实现

- [ApiSecurity](../backend/src/main/java/org/openhis/common/security/ApiSecurity.java) 在请求进入业务控制器前核验 Bearer 令牌。预览和管理员均不能直接访问诊疗接口。业务控制器仍须按操作岗位和挂号归属再次校验。
- [AccountMapper](../backend/src/main/java/org/openhis/common/security/AccountMapper.java) 将患者绑定关系、门诊挂号关系及访问岗位带入参数化查询。患者目录不读取病历正文。同一患者多次挂号的病历隔离由 T03 负责。
- [IdentityService](../backend/src/main/java/org/openhis/common/security/IdentityService.java) 只返回掩码后的 DTO。过短的证件号和电话完全遮蔽。[ApiErrors](../backend/src/main/java/org/openhis/common/security/ApiErrors.java) 统一返回 `code` 和 `message`，业务代码应仅传入固定对外提示。
- [Tokens](../backend/src/main/java/org/openhis/common/security/Tokens.java) 使用 Spring Security JOSE 进行签名与验签。JWT 负载可读，故不放病历、密码或联系方式。参考 [Spring Security JWT 文档](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)。

## 五、测试报告与复现

在 `backend/` 运行如下命令。Redis 测试必须使用新建的专用空实例，不使用业务实例。命令中的 16385 需要是空闲的本机端口。

```sh
mvn -B -Dtest=IdentityApiTest test
# 另开终端启动 Redis，测试后用 Ctrl+C 停止
redis-server --bind 127.0.0.1 --port 16385 --protected-mode yes --save '' --appendonly no
# 回到原终端，在 backend 下执行
HIS_TEST_REDIS_PORT=16385 mvn -B -Dtest=RedisDirectoryIT test
```

| 实测项 | 结果 |
| --- | --- |
| [IdentityApiTest](../backend/src/test/java/org/openhis/common/security/IdentityApiTest.java) | 8 项通过。含身份、密钥未配置、访问控制、错误登录、签名与失效、回环限制、独立密码和日志检查 |
| [RedisDirectoryIT](../backend/src/test/java/org/openhis/outpatient/department/RedisDirectoryIT.java) | 专用本机 Redis 验证 1 项通过。键 `his:departments::active`，首次 TTL 300 秒，3 条记录均只有 `id` 和 `name`，命中和失效后回源符合预期 |
| T01 与 T02 合并验证 | `mvn -B verify` 在这两项功能的组合上通过 13 项测试并完成 JAR 打包。独立的 Redis 实测另计 |

本页及相关代码由 Codex 辅助编写和执行验证。人工复核、更改及联调结果由实际操作人据实补入个人记录。未在本项验证真实医疗环境、多节点部署或 T03 之后的完整业务链路。
