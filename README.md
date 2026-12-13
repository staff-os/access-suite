# 统一接入平台 · Access Suite

这是一个面向私有部署的独立网关、身份接入服务和工作台。一个站点管理多套 Docker Compose，按产品实例分配权限。核心组件使用 Java 21 和 Spring，产品可以使用其他语言。

## 从这里开始

- 门户操作、个性化设置和本地浏览器验收见 [门户界面](docs/门户界面.md)。
- 了解方案请读 [开发设计](docs/开发设计.md) 和 [实施细节](docs/实施细节.md)。
- 部署和恢复请读 [部署运维](docs/部署准备.md)。站点发行目录在服务器上，源码压缩包不含 Docker 镜像和站点凭据。
- 公开仓库提供可构建的工作台、网关、身份服务和报表示例。完整离线安装还需自行准备产品适配层、受权镜像和站点配置，详见 [部署准备](docs/部署准备.md)。
- 接入新系统请看 [产品接入](docs/产品接入.md)、[接口协议](docs/openapi.yaml)、[产品定义](docs/product.schema.json) 以及 contracts 下的报表示例和可选的 Studio 声明模板。

## 源码构建

使用 JDK 21、Maven 3.9、Node.js 24、pnpm 10。用发行版的预编译文件安装时无需安装开发工具。以下命令从仓库根目录运行。

```sh
mvn -B -ntp clean package
pnpm --dir access-portal install --frozen-lockfile
pnpm --dir access-portal test
pnpm --dir access-portal build
python docs/spec.py
```

生成协议的脚本需要 PyYAML 和 jsonschema。需要单独执行 Java 格式化时，请将 JAVA_FORMATTER_CONFIG 设置为本地 Eclipse 格式化配置文件路径。门户使用已锁定的依赖，前端依赖包体积仍有优化余地。

## 目录

|路径|实现|
|---|---|
|access-gateway|OIDC、PKCE、BFF 会话、令牌交换、统一策略过滤、SSE 与 WebSocket|
|access-iam|人员、组织、群组、权限、产品目录、菜单、发布、会话与审计|
|access-portal|用户首页、多页签、侧栏、个人偏好和管理页面|
|access-sdk-java、access-sdk-web|无状态资源服务器和浏览器接入工具|
|access-example|独立 Spring Boot 报表产品，读、写、导出分权|
|contracts|站点发布的声明文件。每个版本以文件字节摘要标识|
|deploy、infrastructure|安装与运维脚本、Compose、代理、认证主题、数据库脚本和离线模型插件依赖清单|
|tests|隔离站点专用功能、回退与故障演练测试。不会随新站点安装自动执行|

## 交付范围

本仓库独立维护。现有产品的会话库、用户库和注册中心均不作为站点依赖。没有在客户环境共用测试账号或管理员密码。此版本定位是单机验收基线，请按部署环境重新验证后再上线。
