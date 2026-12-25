# snowdrift-security

安全认证模块，双安全框架实现共用 `ISecurityService` 抽象，`@Anonymous` 标记公开接口。

## 模块结构

```
snowdrift-security
├── snowdrift-security-base        ← 通用层：ISecurityService、TokenInfo、SecurityException
├── snowdrift-security-satoken     ← Sa-Token 实现（轻量级）
└── snowdrift-security-spring      ← Spring Security 实现（企业级）
```

## 快速开始

> **Spring Security 启用条件**　引入 `snowdrift-security-spring` 后，若未配置
> `snowdrift.security.spring.enabled=true`（缺省或显式为 `false`），且应用没有自定义
> `SecurityFilterChain`，框架会注册放行所有请求的过滤器链，Spring Boot 默认安全链会退避。
> 使用该后端时请显式启用，并在部署前验证匿名访问受保护接口会被拒绝。

按需引入一个安全实现即可，核心 API（`snowdrift-security-base`）会作为传递依赖自动引入。

```xml
<dependency>
    <groupId>com.snowdrift</groupId>
    <artifactId>snowdrift-security-satoken</artifactId>
</dependency>
<!-- 或 security-spring -->
```

## 配置

公共属性通过 `snowdrift.security.sa-token` 或 `snowdrift.security.spring` 前缀均可使用：

```yaml
snowdrift:
  security:
    sa-token:
      header-name: Authorization         # Token 所在的请求头名称
      timeout: 86400                     # 绝对超时（秒），默认 24h
      active-timeout: 1800               # 闲置超时（秒），默认 30min
      prefix: Bearer                     # Token 前缀
```

### Sa-Token 实现

```yaml
snowdrift:
  security:
    sa-token:
      enabled: false                 # 设为 true 启用
      concurrent: false               # 是否允许多端同时登录，默认 false
      is-share: false                 # 多人登录同账号时是否共用 Token
      max-login-count: 12             # 最大登录数（is-share=false 时生效）
      token-style: uuid               # Token 风格：uuid / simple-uuid / random-32/64/128 / tik
      is-log: false                   # 是否输出 Sa-Token 框架日志
```

### Spring Security 实现

```yaml
snowdrift:
  security:
    spring:
      enabled: false                 # 设为 true 启用
      csrf-enabled: false             # REST API 默认关闭 CSRF
      cors-enabled: false             # 默认关闭 CORS
      token-store-mode: redis          # 默认 Redis；memory 必须显式配置且只适用于开发/单实例
```

> Spring Security 的 TokenStore 默认使用 Redis：启用模块时必须存在 `RedisConnectionFactory`，否则启动失败。开发或单实例部署可显式设置 `snowdrift.security.spring.token-store-mode=memory`；该模式不会在多实例间共享登录态。提供自定义 `TokenStore` Bean 时会覆盖内置选择。

## 代码示例

### 登录

```java
@Autowired
private ISecurityService securityService;

// 构造 SecurityContext 后传入
SecurityContext ctx = SecurityContext.builder()
        .userId(userId)
        .username(username)
        .nickname(nickname)
        .tenantId(tenantId)
        .build();
TokenInfo token = securityService.login(ctx);
// TokenInfo { tokenValue, tokenName, prefix, expiresIn }
```

### 公开接口

```java
@Anonymous
@PostMapping("/login")
public Result<TokenInfo> login(@RequestBody LoginDTO dto) { ... }
```

> **认证覆盖所有处理器类型**：登录校验对 DispatcherServlet 分发的**全部**处理器生效，包括非
> `HandlerMethod` 的处理器——静态资源（`ResourceHttpRequestHandler`，即 `snowdrift.resource.mappings`
> 暴露的路径）、函数式端点（`RouterFunction`）。只有标注 `@Anonymous` 的**方法**才会放行。
>
> 因此如果你的应用需要匿名访问静态资源（`/static/**`、`/css/**`、`/js/**`、`/webjars/**` 等），
> 必须把它们显式加进 `exclude-path-patterns`，否则会返回未登录。这是有意的 fail-closed 默认值：
> 此前的实现会把这类处理器整体跳过认证，导致映射出来的文件在未登录时可直接下载。

### 权限校验

```java
// 角色检查
securityService.hasRole("ADMIN");

// 权限检查（通配符依赖底层实现：Sa-Token 支持 "order:*"，Spring Security 为精确匹配）
securityService.hasPermission("order:create");
securityService.hasPermission("order:*");
```

### 获取当前用户

```java
Long userId = SecurityContextHolder.getUserId();
String username = SecurityContextHolder.getUsername();
Long tenantId = SecurityContextHolder.getTenantId();
```

### Token 存储模式与自定义实现（Spring Security）

Redis 是默认模式，可在配置文件中明确指定；内存模式需显式启用：

```yaml
snowdrift:
  security:
    spring:
      token-store-mode: memory # 仅建议开发或单实例部署
```

也可以提供自定义 `TokenStore` Bean（例如数据库实现），它优先于内置模式：

```java
@Component
public class CustomTokenStore extends AbstractTokenStore {
    // 自定义 Token 存储（如数据库）
}
```

## 实现对比

| 特性 | Sa-Token | Spring Security |
|------|----------|-----------------|
| 框架体积 | 轻量 | 重量 |
| 注解鉴权 | `@SaCheckLogin` / `@SaCheckRole` / `@SaCheckPermission` | `@PreAuthorize` |
| Token 存储 | Sa-Token 内置 DAO | 可插拔 TokenStore（默认 Redis；内存模式需显式启用） |
| 学习曲线 | 低 | 高 |
| 企业集成 | — | ✅ 标准安全体系 |

## 注意事项

- **统一业务码**：未登录 = `1001`、无权限/无角色/账号封禁 = `1002`，body 文案来自 `ResultCode`（中文直文、不依赖 i18n 开关）。Spring Security filter 级认证/鉴权失败当前也返回 HTTP 200，错误类型通过 body 业务码表达；前端应**以 body.code 为准**。
- **两套实现语义差异**：
  - `isAuthenticated()`：Sa-Token 对无效 token 返回 false；Spring Security 自动配置禁用了匿名认证，未认证请求不会被包装为已认证的匿名身份。
  - 权限/角色通配：Sa-Token 支持通配，Spring Security 实现为精确匹配。
- **登录状态判断**：业务请通过 `SecurityContextHolder.peekContext()`（可空）或 `getContext()`（无上下文抛 `BizException`）读取；框架拦截器负责在请求结束清理上下文。
- 两个后端各由自身 `enabled` 属性驱动；若同时启用 sa-token 与 spring，Spring Security 模块会在启动期直接失败并说明冲突。一个应用只应启用其中一个后端。

## 配置属性参考

### 公共属性（适用于 sa-token 和 spring 前缀）

| 属性 | 类型 | 默认值 | 说明 |
|------|------|--------|------|
| `header-name` | String | Authorization | Token 请求头名称 |
| `timeout` | long | 86400 | 绝对超时（秒） |
| `active-timeout` | long | 1800 | 闲置超时（秒） |
| `prefix` | String | Bearer | Token 前缀 |
| `exclude-path-patterns` | List\<String\> | /favicon.ico, /error | 放行路径。**需要匿名访问的静态资源路径（`/static/**` 等）必须自行添加**——登录校验对静态资源同样生效 |

> **接口文档路径默认不放行**（`/v3/api-docs/**`、`/v2/api-docs/**`、`/doc.html`、`/swagger-ui.html`、
> `/swagger-resources/**`）：这些路径会把全部接口定义与参数结构暴露出去，是否对外可见应由使用方按环境决定。
> 开发/联调环境需要时显式加回。该属性是**整份替换**语义，配置时记得把 `/error` 一并写回：
>
> ```yaml
> snowdrift:
>   security:
>     exclude-path-patterns:
>       - /favicon.ico
>       - /error
>       - /v3/api-docs/**
>       - /doc.html
> ```

### snowdrift.security.sa-token

| 属性 | 类型 | 默认值 | 说明 |
|------|------|--------|------|
| `enabled` | Boolean | false | 启用开关 |
| `concurrent` | boolean | false | 多端同时登录 |
| `is-share` | boolean | false | 多人同账号共用 Token |
| `max-login-count` | int | 12 | 最大登录数 |
| `token-style` | String | uuid | Token 风格 |
| `is-log` | boolean | false | 是否输出 Sa-Token 框架日志 |

### snowdrift.security.spring

| 属性 | 类型 | 默认值 | 说明 |
|------|------|--------|------|
| `enabled` | Boolean | false | 启用开关 |
| `csrf-enabled` | boolean | false | CSRF 开关 |
| `cors-enabled` | boolean | false | CORS 开关 |
| `token-store-mode` | `REDIS` / `MEMORY` | `REDIS` | Token 存储模式。Redis 模式缺少 `RedisConnectionFactory` 时启动失败；MEMORY 需显式启用，仅适用于开发/单实例。自定义 `TokenStore` Bean 优先 |
