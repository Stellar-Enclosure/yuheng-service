# Phase 4A 玉衡固定路由与副本观测

| Field | Value |
| --- | --- |
| Document | 2026-12-02-11-25-tenant-ingress-kubernetes.md |
| Template Version | 6 |
| Status | Review |
| Created | 2026-12-02 11:25 America/Puerto_Rico |
| Updated | 2026-12-02 11:25 America/Puerto_Rico |
| Owner | 玉衡租户入口 Kubernetes 适配器 |
| Repository | yuheng-service |
| Scope | 固定模板、受控 HTTPRoute CAS 和 EndpointSlice / Pod 观测，仅本机验证 |
| Source Requirement | 用户批准 Phase 4A，要求固定模板、乱序保护、停用排空、实际副本集合和隔离验证 |
| Baseline Revision | d1df6150e51ba35241eb5cce69cb7cdbc55472c3 |
| Implements Spec | [租户入口契约](../../../../platform-deploy/docs/egon/spec/2026-12-02-tenant-ingress-phase0/contract.md) |
| Spec Status | Approved — Phase 1–3 交付已批准；当前仅授权 Phase 4A 源码、本机依赖与隔离验证，Phase 4B 未授权 |
| Spec Revision | tenant-ingress-phase0-v1，phase2-compat-v1，Phase 3 §5.1 及用户最新的 Phase 4A 批准 |
| Effective Specs | [契约](../../../../platform-deploy/docs/egon/spec/2026-12-02-tenant-ingress-phase0/contract.md)，[Phase 4A 实施附录](../../../../platform-deploy/docs/egon/spec/2026-12-02-tenant-ingress-phase4a/contract.md)，[固定模板](../../../../platform-deploy/docs/egon/spec/2026-12-02-tenant-ingress-phase0/httproute.template.yaml)，[4B 前置](../../../../platform-deploy/evidence/pve-test/2026-12-02-tenant-ingress-phase3/phase4-prerequisites.md) |
| Depends On Plans | None |
| Supersedes | None |
| Superseded By | None |
| Related Plans | None |

## 1. Summary

计划分两步。先将冻结 HTTPRoute 模板制成固定的运行时制品并验证应用子集。再复用现有 HTTPS 传输实现租户入口的独立 CAS 写入和副本集合对账端口。总发布编排、SERVICE 客户端、ACK 的认证传输、业务探测和运行装配由其他工作项承担。

## 2. Target Spec and Effective Design

落实已批准契约 §2、§4.2、§6、§7 及最新用户授权。完整环境的作用域及值见 [前置清单](../../../../platform-deploy/evidence/pve-test/2026-12-02-tenant-ingress-phase3/phase4-prerequisites.md)。本计划只实现 Kubernetes 侧边界，运行装配和环境执行属于独立交付步骤。在根更新主契约阶段授权元数据后同步 Plan 的 Spec Status，无实施范围变化。

## 3. Effective Requirements and Acceptance

| Requirement | 来源 | 验收 | 代码影响 |
| --- | --- | --- | --- |
| PLAN-REQ-001 | §2、§7 | 同名 `entry/portal/jianshen/yuheng/tianshu/auth`。八种启用组合、零路由停用、同时移除两段 popup。输出实际 Java 渲染的官方锁定 CRD 校验通过。 | 固定模板、Renderer 和隔离验证 |
| PLAN-REQ-002 | §2、§4.2 | 指定命名空间与专用所有权，拒绝外来 Route，普通 URL 能力不变。 | 原传输增加独立入口和证书/凭据作用域 |
| PLAN-REQ-003 | §4.2、§7 | 新的当前权威未通过、低 R、低 fence、同 R 不同 digest、丢响应和删除重建均不得误报成功或重新暴露之前的路由。停用的撤销只有 drain 授权后执行。 | 显式权威端口、无父初建、K8s CAS、读回 |
| PLAN-REQ-004 | §4.2、§7 | 读取完整 Service/EndpointSlice/Pod，其中 ready=false 的非终止 Pod 作为预加载目标，复核返回的 Pod UID、地址、运行容器 ID/restartCount。静态路径只要求可用副本。 | 把当前 ready 集合和待预加载集合交给独立 ACK 编排 |
| PLAN-REQ-005 | §4.2、§6/7 | 只有所有应存在对象按完整期望 spec、指定条件和当前 Generation 收敛，且所有应删除对象确实缺失，才能表示路由已收敛。对账给出仍可路由的 R 集合。 | 只读 RouteObservation，无业务状态写入 |

## 4. Implementation Strategy and Dependency Order

`TenantIngressRouteRenderer.ReleaseBO` 保存环境、绑定 code、可选身份租户、revision、fence、digest、启用标志、固定应用集合。停用时允许 identity 和 digest 缺失且应用集合为空。禁用时不生成 Route 或 runtime digest，撤销保留被观察对象既有 runtime digest，其 CAS 更新只写更高 R/fence。Render 产生单一固定父监听器、每个固定后缀的不可变制品及其实际 backend。`TenantIngressKubernetesService` 负责 Route 观测和主动变更，通过调用方提供的 `Supplier<RoutePermitBO>` 在每次写入前取得当前完整 Release 与 attach/withdraw 许可。`TenantIngressEndpointService` 提供可复算副本观测。所有角色由根任务通过明确配置装配，当前已有的普通 URL publisher Bean 继续使用现有接口。

`render` 是 Release owning input 边界，使用 Jakarta 约束和渲染分组。它通过当前工程已有的 `egonColaValidationUtils` 显式执行一次校验，以固定失败码拒绝输入。应用子集、保留 code 和禁用状态只在各自 domain invariant 检查。新组件以 Lombok 构造注入，根装配声明稳定 Bean 名。

### 4.5 Spec Simplicity and Implementation-necessity Audit

| Spec element | Spec necessity verdict/section | Current repository evidence | Reuse | Cost | Decision |
| --- | --- | --- | --- | --- | --- |
| 固定路由结构 | §2 必需 | 模板包含多规则、跨命名空间、注入头、8080/18128 | 复用冻结字节及现有 SnakeYAML 2.6，普通 compiler 无法支持 | 一份运行资源和固定 Renderer | 实施 |
| 命名空间内 CAS | §4.2 必需 | 旧 `GatewayKubernetesClient` 已实现身份固定 TLS、分页和 JSON Patch | 复用其传输通道，旧 `compiled` 不接受任何新能力 | 独立作用域和专用方法 | 实施 |
| 当前权威与迟到请求 | §4.2 必需 | 天枢持有不可逆最高版本，旧客户端以数据和 K8s 两步复核 | 使用天枢持久权威及 K8s 逐对象 UID/RV。删除对象后无需依赖丢失的注解做高水位 | 每个写入前重读真实权威 | 实施 |
| 副本和启动代次 | §4.2 必需 | 旧预检的 EndpointSlice 只读 ready Pod UID，没有 Pod 当前运行事实 | 复用 `getService` / `listEndpointSlices`、添加已登记 Service 下的命名 Pod GET | 每个目标 Pod 读取一次，用内容摘要验证变化 | 实施 |
| 端到端 CRD 验证 | §7 必需 | platform-deploy 固定已有的 Gateway API 1.6.3 Schema | 用离线 Python 读取真实 JVM 导出候选并验锁定 CRD，无 Java 运行时依赖 | 一个持久验证脚本 | 实施 |

### 4.6 Change-unit Dependency Matrix

| Change unit | Requirements | Proof/RED point | Prerequisites | Produces | Consumers | Step |
| --- | --- | --- | --- | --- | --- | --- |
| 固定模板 | PLAN-REQ-001 | Frozen resource 暂未存在，测试预期通过失败 | 当前 Admin SnakeYAML、Jackson/JDK/Surefire | 固定 Route 及后端引用 | Step 2 和总发布器 | Step 1 |
| 受控写入与观测 | PLAN-REQ-002、PLAN-REQ-003、PLAN-REQ-004、PLAN-REQ-005 | 编译入口先就位，业务 RED 为无法附加/删除或无法提取所需 Pod | Step 1、已有 HTTPS 测试夹具 | 只读观测与权限栅栏 | ACK 与探测编排 | Step 2 |

### 4.7 Java, Spring, and Egon-COLA Implementation Standards

| Concern | Current repository evidence | Effective Spec decision | Consequence | Step/check |
| --- | --- | --- | --- | --- |
| 架构 | Admin `exposure/service` 现有传统应用结构 | 保持现有层次 | `tenantingress/service` 适配器接入同一 Admin，不新建应用模块 | 两步，MC-ARCH-001 |
| 复用 | JDK HTTPS、Jackson 2、Spring Boot SnakeYAML、既有 `AccessScope` | 环境凭据继续固定来源 | 独立 tenant client factory 共享已有 HTTPS 实现 | 两步，MC-REUSE-001 |
| Validation 与模型 | 固定 Schema 与既有 `TenantIngressFormats` | 外部 K8s 响应每个 owning adapter 做一次验证 | 内部值用不可变 BO/Result；Jackson 节点在边界复制；没有 PO/转换器映射 | 两步，MC-MODEL-001 / MC-VALID-001 |
| Bean、日志、协议 | `lombok.config` 有 Qualifier 复制、Spring Boot ObjectMapper | 业务日志用 `@Slf4j`，构造注入遵守工程规则 | 仅固定失败码进入日志，未新增秘密、源配置或业务字段 | 两步，MC-BEAN-001 / MC-LOG-001 |
| 变体和策略 | 现 `GatewayKubernetesClient` 固定普通路由操作 | 同一传输内用独立策略入口，对不同契约类型做区分 | 动态 publisher 不受模板 write 权限影响 | 两步，MC-PATTERN-001 |

| Need | Candidates inspected | Exact evidence | Fit/gap | Decision |
| --- | --- | --- | --- | --- |
| JDK HTTPS、受限 JSON、事务 | `GatewayKubernetesClient.exchange`、Boot `jacksonObjectMapper`、Egon MP/Outbox | 已有 bounded HTTP JSON TLS，当前步骤不写数据库也不产生事件 | 精确复用 HTTPS，MP 和 Outbox 无适用写入 | 不引入依赖、任务投递或持久化组件 |
| 模板与状态 | Admin Exec JAR，`TenantIngressFormats.appHost/positiveLong`，Gateway API 锁定 CRD | SnakeYAML 2.6 已在包内，Long 及 Host 格式已有标准 | 直接编译冻资源，仅窄变换 | 不引入 Spring Cloud K8s 或客户端 SDK |

### 4.8 User-mandated Java Rule Implementation Matrix

| Literal rule | Spec source | Repository evidence | Exact files and order | Implementation obligations | Validation gate | Steps | Status/blocker |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Rule 1 | §2/4.2 | Admin Service 命名 | §5、§7 | BO/Result 为语义值，行为以 Renderer/Service 命名 | 模块编译 | 1、2 | PASS |
| Rule 2 | §2/4.2 | 核心 Host/decimal helper 及 client 解析 | §5、§7 | Release 契约在 owning renderer 验证，K8s 响应由 owning client/Endpoint 验证，聚合业务状态由根编排服务验证 | 负向输入、服务作用域、Pod 解析 | 1、2 | PASS |
| Rule 3 | §4.2 | `RouteSnapshot` 已 `deepCopy` | §5、§7 | 新值用不可变 record，JsonNode 不外挂为业务模型。没有通用 Converter 变更 | 深复制和不可变集合测试 | 1、2 | PASS |
| Rule 4 | §4.2 | 既有 HTTPS Bean 外部装配 | §5、§7 | 与根装配约定确定 Bean 名、限定绑定、显式构造注入；适配器日志安全 | 编译和定向 wiring 回归 | 1、2 | PASS |
| Rule 5 | §2 | JDK 与 Admin 已解析 Jackson/SnakeYAML | §5、§7 | 禁止额外库，使用 JDK sha256/InetAddress.ofLiteral | 类路径/POM 比较 | 1、2 | PASS |
| Rule 6 | §2/4.2 | String R/ID 和固定 K8s 字段 | §5、§7 | JSON 由既有 Jackson 2，annotations 和固定头明确编码，不隐式转浮点，任意 enum ordinal 禁止 | 冻结 fixture 和 HTTP body 检查 | 1、2 | PASS |
| Rule 7 | §6 | 旧 profile admin/publisher 隔离 | §5、§7 | 当前步骤不改 profiles，所有运行装配路径在根任务 | 审核精确路径并跑既有 profile 回归 | 1、2 | PASS |
| Rule 9 | §4.2 | 原动态编译器按 scope 分界 | §5、§7 | 两个固定编译/写入策略共享单传输，租户路线独立协调 | 多路线、副本与 stale 测试 | 1、2 | PASS |
| Rule 10 | §4.2 | 既有 JDK HTTP `Duration` 单调期限 | §5、§7 | 继续使用原 monotonic deadline；绝不比较 K8s RV 数字或以 wall-clock 渐进替代 drain 证据 | transport regression | 1、2 | PASS |
| Rule 11 | §4.2 | 同一 Admin 模块和既有 `exposure` | §5、§7 | 保留已有模块，组件不涉 SQL/事件，租户高水位使用已有天枢权威 | 架构、精确路径和隔离证据 | 1、2 | PASS |

### 4.9 Time semantics and conversion contract

Time contract: Not applicable

Reason: 改动未引入业务时间、时间持久化或新时间传输。沿用客户端已有单调请求期限及 `Duration`，排空由天枢当前权威端口许可，K8s `resourceVersion` 只用于不透明等值检查。

## 5. Change File Tree

| Operation | Path | Step | Responsibility |
| --- | --- | --- | --- |
| CREATE | `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressRouteRendererTest.java` | 1 | 固定路线/过滤测试和 CRD fixture |
| CREATE then MODIFY | `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressRouteRenderer.java` | 1 / 1纠正 | 固定输入和不可变路由能力 |
| CREATE | `stellar-enclosure-yuheng-admin/src/main/resources/tenant-ingress/httproute.template.yaml` | 1 | 按字节复制的批准源 |
| CREATE | `stellar-enclosure-yuheng-admin/src/main/resources/tenant-ingress/httproute.template.sha256` | 1纠正 | 仓库版本化的批准模板校验值 |
| CREATE | `scripts/verify-tenant-ingress-route-fixtures.py` | 1 | Java 输出的离线 CRD 验证 |
| CREATE then MODIFY | `docs/egon/plan/2026-12-02-11-25-tenant-ingress-kubernetes.md` | 1 / 2 | 执行界面和路径确证；最后同步实施附录引用及实测证据 |
| MODIFY | `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/exposure/service/GatewayKubernetesClientTest.java` | 2 | 真 TLS 伪 API、窄作用域和 DELETE 前置条件 |
| CREATE | `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressKubernetesServiceTest.java` | 2 | 逐路由重放、交错和真实收敛条件 |
| CREATE | `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressEndpointServiceTest.java` | 2 | 就绪、新末就绪、容器重启、地址覆盖 |
| MODIFY | `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/exposure/service/GatewayKubernetesClient.java` | 2 | 在共享有界 TLS 传输上增加专用入口 |
| CREATE | `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressKubernetesService.java` | 2 | Route 观测、复核，CAS 附加/撤销或读回 |
| CREATE | `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressEndpointService.java` | 2 | 以 Service、EndpointSlice 和 Pod 的现场内容计算成员 |

## 6. Prerequisites, Constraints, and Plan Clarifications

使用 JDK 25、Admin 自带 Maven Wrapper 及现有 `~/.m2/settings.xml` 缓存，从以提交归档并覆盖本步骤精确工作文件的隔离树执行。拷贝冻结模板来源时复核 SHA-256 `aefa460f8ca806bbb1ef307cea9d2563ea1587e9b8d5c055773a604739790cfb`。只用 `127.0.0.1` 假 Kubernetes HTTPS，GATEWAY CRD 也从该工作区已冻结文件读取。禁止使用 kubectl 实际环境配置、pve-test DB、代码推送、镜像、部署或切流。其他并发工作项仅在公共接口上协调，本步骤不包含其他任务的路径。

真实 Java fixture 的 CRD 检查是直接落在玉衡的长期验证命令 `scripts/verify-tenant-ingress-route-fixtures.py`。父审已确定将工具提升为该子系统的专用可重放检查，不创建额外 `scripts/work/` 变体。每个执行回执记录实际 JVM 输出和提升后的 Python 工具结果。

环境只配置专用 Route 命名空间，模板的固定 Gateway、sectionName、后端 Service 名及后端命名空间由批准资源冻结。Kubernetes Response 自动补全允许的 Gateway API 标准默认值，只针对已知的 parent group/kind 及 backend group/kind/weight 比较等价形状。`application` 是五个明确 18128 服务的主容器，现有所有候选线上 Deployment 先前使用相同容器名。动态名单只来自重新读取的服务选择器和由该 Service UID 拥有的 EndpointSlice。`tianquan-shoubing-web` 现有名为 `http` 的 8080 目标端口按固定 Service 合同识别。

跨系统没有原子事务。天枢持久当前权威长期保留其更高 R/fence。CREATE 只有空 `parentRefs`，任何 attach 前须在 CREATE 的即时 GET 观察之后发起真权威读。新撤销读取每个准确稳定名并 CAS 脱离、删除。旧 attach 先赢则撤销检测 RV 变化后复核、撤销先赢则 UID/RV 阻止旧 attach，已经删除重建也没有旧 UID。即使旧 POST 在最新权威断言 Route 缺失后才到达，只能留下无父对象；旧 worker 下一次 attach 必先重新取得当时天枢当前权威。已从官方契约得到的旧租约关断/排空不由 K8s RV 代替。

## 7. Ordered File-by-file Implementation Steps

### Step 1 — 编译固定 HTTPRoute 制品和所有批准应用组合

- Requirements: PLAN-REQ-001
- Dependencies: 已批准冻结模板，既有 Java 25、Admin SnakeYAML 2.6/Jackson。
- Baseline state: 原子路径模板只存在于 platform-deploy，普通 Gateway compiler 不生产租户模板。
- Observable outcome: 任意批准子集只产生指定 Route 及对应 popup，禁用产生空集合，所有实际 Java JSON 输出通过锁定 CRD。
- End state: 明确 Release Render 工件 API、一份批准模板及可离线重放的 Java 产物验证；未装配 Kubernetes writer。
- Test-first gate: Required。先提供最小签名并运行 Renderer 行为选择器，因 classpath 模板或具体渲染尚未实现而有明确失败。再补模板和真实编译，不以编译失败当 RED。
- Manual Checks: MC-ARCH-001, MC-REUSE-001, MC-DEP-001, MC-NAME-001, MC-VALID-001, MC-MODEL-001, MC-LOG-001, MC-UTIL-001, MC-JSON-001, MC-PATTERN-001, MC-SCOPE-001, MC-TEST-001
- Literal Rules: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11
- Ordered files:

#### File 1 — `CREATE stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressRouteRendererTest.java`

- Purpose: 先定义批准模板、应用子集、身份及路由不可变性的失败/通过行为。
- Symbols: 全量、八子集、整停用、占位值越界、深复制、固定正向 CRD 输出。
- Repository evidence: `GatewayKubernetesClientTest` 已在 Admin 验证冻结产物与字符串/数字语义。
- Dependencies and consumers: Renderer 的 Package API、冻结模板及 Step 1 的离线 verifier。
- Why now: 确立关闭条件，之后增加最小编译壳让 RED 可执行。
- Contract/signature changes: 测试类以 JUnit 生成 `target/tenant-ingress-route-fixtures.json`，包含真实渲染的八组和 disabled。
- Input/output and state mapping: 使用 19 位 ID、大于 JS 安全整数的 R、固定新 namespace、三个子应用以及门户。
- Error and edge behavior: 保留从 root 及 Portal 同时过滤的用例，拒绝 invalid code/apps/ID，深复制防止篡改下一次可信模板。
- Standards impact: MC-VALID-001, MC-JSON-001, MC-TEST-001 — 可观察 JSON 与模板边界。
- Literal rule enforcement: Rule 2, Rule 6, Rule 11 — 固定真实值，检查 JSON 协议与原模块。
- Required change: 先加入行为断言，覆盖八组和禁止组，再从靶测试产物导出实际 Route 节点供官方离线校验。
- Verification contribution: T01、T02。
- After this file: 等待同 Step 的最小编译签名，行为断言将保持 RED。

#### File 2 — `CREATE stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressRouteRenderer.java`

- Purpose: 使用唯一冻结来源渲染固定的路由和服务清单。
- Symbols: `TenantIngressRouteRenderer.render`、`ReleaseBO`、`RenderedReleaseBO`、`RouteArtifactBO`、`BackendBO` 和固定后缀表。
- Repository evidence: `GatewayHttpRouteCompiler` 提供同模块固定形状和 `io.cilium/gateway-controller`；守柄 Starter `TenantIngressFormats.appHost/positiveLong` 已校格式。
- Dependencies and consumers: Root 组装服务、K8s transport、Endpoint service 和既有 Jackson/SnakeYAML。
- Why now: 首先建立可编译输入/输出签名执行 RED，之后按批准规则补齐行为。
- Contract/signature changes: `ReleaseBO` 持有 environment/bindingCode/identityTenantId/revision/fence/digest/enabled/applications；`RenderedReleaseBO` 提供 namespace、上述 release、稳定 suffix→制品，以及从实际路由派生的固定 backend 端口和 18128 接收器。
- Input/output and state mapping: 以安全 Loader 和字节 SHA 固定六文档，运行时只填准确 binding、ID/R、部署配置 Route namespace 并加入自有 metadata；多份输出深复制，固定集合按明确顺序生成。auth 与入口只依照启用状态，三个子应用截断相应两组规则。
- Error and edge behavior: 未知模板、剧变的内容或错误输入直接失败；不接受外部原生 JsonNode 路由、任意 Secret/header/backend/name。
- Standards impact: MC-ARCH-001, MC-VALID-001, MC-JSON-001, MC-MODEL-001, MC-REUSE-001 — 只编译可信已知模板。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 9, Rule 11 — 业务值不可变、legacy 编译器不参与。
- Required change: 固定模板加载一次。核验完整来源摘要后，按有效 Release 变换规定位置，补全标准 CRD 默认值用于后续读回等值，输出只读名单和有封装的固定制品。禁用输出空对象集合，保持六个潜在稳定名用于观察和撤销。
- Verification contribution: T01、T02。
- After this file: 需要补完整 classpath 模板，编译签名可以先运行行为 RED。

#### File 3 — `CREATE stellar-enclosure-yuheng-admin/src/main/resources/tenant-ingress/httproute.template.yaml`

- Purpose: 把完整批准模板置于 Admin 类路径。
- Symbols: classpath `tenant-ingress/httproute.template.yaml` 及规范 SHA-256。
- Repository evidence: platform-deploy 的已批准规范源在 §2。
- Dependencies and consumers: Renderer and resource hash test。
- Why now: 固定来源比可变 Kubernetes annotation 或从数据库拼规则更小。
- Contract/signature changes: 与来源逐字节相同，SHA 固定；禁止手工换行重写。
- Input/output and state mapping: 文件内容由冻结来源复制，不携带真实租户身份或真实凭据。
- Error and edge behavior: 字节 drift 阻断运行加载与校验。
- Standards impact: MC-REUSE-001, MC-SCOPE-001, MC-JSON-001 — 可追溯固定来源。
- Literal rule enforcement: Rule 6, Rule 11 — 保持固定路由与分层。
- Required change: 使用复制方法保留逐字节的批准文件，生产构建打包到 Admin 资源。
- Verification contribution: T01、T02。
- After this file: JVM 制品可渲染并执行 GREEN。

#### File 4 — `CREATE scripts/verify-tenant-ingress-route-fixtures.py`

- Purpose: 将 Admin 导出的真实路由 fixture 与现有离线锁定 CRD 比较。
- Symbols: `verify-tenant-ingress-route-fixtures.py`，显式 routes JSON 与 Gateway CRD 路径参数。
- Repository evidence: platform-deploy `verify-routes.py` 的 offline Draft-07 校验方法和固定 Gateway API v1.6.3 源。
- Dependencies and consumers: Saved Surefire fixture、已存在的离线工具缓存和固定 CRD。
- Why now: 必须验证 Java 真输出，单独重渲染模板不能发现 Java 变化。
- Contract/signature changes: 接受两个文件，验证八组加禁用结果，成功输出分组、数量和 CRD shape。
- Input/output and state mapping: 本地 inputs→stdout，不创建环境对象、无远端依赖。
- Error and edge behavior: 缺文件、未知 schema、模板路径或 HTTPRoute shape 不符时非零退出。
- Standards impact: MC-REUSE-001, MC-SCOPE-001, MC-TEST-001 — 依赖既有验证工具链；此脚本为长效 fixture check。
- Literal rule enforcement: Rule 5, Rule 6, Rule 11 — 仅离线、在运行服务之外、既有依赖。
- Required change: 对所有 JVM 保存的 Variant 读取锁定 schema 并执行离线校验，拒绝少任一子集和非空停用集合。
- Verification contribution: T02。
- After this file: 可以在隔离归档中复现 JVM fixture 至 CRD 结果。

#### File 5 — `CREATE docs/egon/plan/2026-12-02-11-25-tenant-ingress-kubernetes.md`

- Purpose: 冻结约定、验证和分步本地提交边界。
- Symbols: 本计划与最终验证回执。
- Repository evidence: 现 Admin 计划沿用 EGON v6。
- Dependencies and consumers: Root 收敛总发布器、最终审查和读者复现。
- Why now: 交付固定资源与方案时保存源约束。
- Contract/signature changes: 无运行接口；确证路径、守护条件和本地验证。
- Input/output and state mapping: 用户授权、源码和隔离现象→本文件。
- Error and edge behavior: 严格 Plan 检查失败修正文档后再试。
- Standards impact: MC-SCOPE-001, MC-TEST-001 — 精确 Gate 可复现。
- Literal rule enforcement: Rule 11 — 留下现有三层范围证明。
- Required change: 作为 Step 1 文件进入本地提交，保留 Review 格式与批准界限。
- Verification contribution: T05。
- After this file: 务实核对 Plan 然后进入 Step 2。

- Validation working directory: 隔离 `yuheng-service` 归档根。
- Verification command: `./mvnw -o -pl stellar-enclosure-yuheng-admin -am -Dtest=TenantIngressRouteRendererTest -Dsurefire.failIfNoSpecifiedTests=false test`；`uv run --cache-dir /private/tmp/stellar-phase0-uv-cache --offline --with pyyaml==6.0.4 --with jsonschema==4.26.0 python scripts/verify-tenant-ingress-route-fixtures.py stellar-enclosure-yuheng-admin/target/tenant-ingress-route-fixtures.json /Users/mario/SelfProject/Stellar-Enclosure/platform-deploy/evidence/pve-test/2026-12-02-tenant-ingress-phase2/schemas/gateway-v1.6.3.yaml`。
- Expected result: 定向 Surefire 无失败、错误或跳过，官方固定 CRD 的全部子集和零路由停用通过。
- Failure returns to: Renderer 结构、批准文件 checksum 或环境中固定已缓存工具，不能修改冻结定义。
- Completion criteria: T01、T02、T05 与逐文件检查完成。
- Rollback: 反向撤销单独 Step 1 提交可恢复未接入状态。
- Commit paths: `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressRouteRendererTest.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressRouteRenderer.java`, `stellar-enclosure-yuheng-admin/src/main/resources/tenant-ingress/httproute.template.yaml`, `scripts/verify-tenant-ingress-route-fixtures.py`, `docs/egon/plan/2026-12-02-11-25-tenant-ingress-kubernetes.md`。
- Commit: `feat(tenant-ingress): compile the frozen tenant route profile`。

### Step 2 — 实现专用 Route CAS 和当前副本发现

- Requirements: PLAN-REQ-002, PLAN-REQ-003, PLAN-REQ-004, PLAN-REQ-005
- Dependencies: Step 1 提交，现有 HTTPS transport，根 publisher 将调用窄端口。
- Baseline state: 普通 exposure 客户端只管自己的单条 Route，不能逐个检查固定租户组与 Pod 当前运行身份。
- Observable outcome: 根据真实当前许可写入固定对象，并仅在完整收敛时给出当前引用/R 报告。副本变更和进程重启体现为 inventory digest 变化。
- End state: 交付可编排的 Route、EndpointSlice/Pod 接口，守护普通 exposure 路径，全部验证用隔离夹具。
- Test-first gate: Required。测试先建立，补齐窄签名但不实现行为，运行预期的缺少认证写入及观测形状 RED；随后最小解锁实现。独立的旧 exposure 回归先后都通过。
- Manual Checks: MC-ARCH-001, MC-REUSE-001, MC-DEP-001, MC-NAME-001, MC-VALID-001, MC-MODEL-001, MC-LOG-001, MC-BEAN-001, MC-UTIL-001, MC-JSON-001, MC-PATTERN-001, MC-SCOPE-001, MC-TEST-001
- Literal Rules: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11
- Ordered files:

#### File 1 — `MODIFY stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/exposure/service/GatewayKubernetesClientTest.java`

- Purpose: 复用实际 loopback TLS，观察专用 Route wire 与作用域。
- Symbols: 现 `Fixture` 和 Request/Reply Script；新增 tenant namespace create/patch/delete、Pod Get 校验。
- Repository evidence: 现有 `HttpsServer`、keytool 隔离证书与请求捕获覆盖普通 scope。
- Dependencies and consumers: 受限 Gateway client、Renderer 固定工件。
- Why now: 建立与普通旧接口并行的 wire/red 契约。
- Contract/signature changes: 专用方法仍走真实 HTTPS，DELETE 请求仅发送标准 UID/RV 前置条件。
- Input/output and state mapping: 模拟 404 Status/201 Route/200 Delete 回应，以及 rotated token 和同 UID/RV 写入证据。
- Error and edge behavior: 无效角色、错误 Pod UID/服务命名空间、foreign/低 fence、冲突与未知调用都 fail closed。
- Standards impact: MC-REUSE-001, MC-VALID-001, MC-TEST-001 — 实测 HTTP/S 对现有安全边界。
- Literal rule enforcement: Rule 2, Rule 5, Rule 6, Rule 11 — 使用已有证书测试与真实 JSON 结构。
- Required change: 扩充拟写入调用的捕获，核对空 parentRef POST、UID/RV/所有权测试、删除条件与 POD 读取间键。旧测试继续运行。
- Verification contribution: T03。
- After this file: 窄入口壳之后取得明确 wire 行为 RED。

#### File 2 — `CREATE stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressKubernetesServiceTest.java`

- Purpose: 证明协调过程不存在旧操作在完成停用后重开路由的窗口。
- Symbols: 正常、部分变化、旧/乱序、未知提交、inert create race、撤销前不允许删、missing/旧 status/foreign Route。
- Repository evidence: 普通 `GatewayUrlExposureReconcilerTest` 已覆盖当前凭据读及分存储 CAS。
- Dependencies and consumers: 托管固定工件、专用调度器及模拟目前权威 callback。
- Why now: 以确定顺序构造并发和实例变更，实测先失败后通过。
- Contract/signature changes: `reconcile` 的当前权威供应只接受匹配完整 Release 的 `RoutePermitBO`，所以无许可不能调用网络变更。
- Input/output and state mapping: 人工重排旧附加、新 drain、删除、追加新 inert POST、当前天枢版本读取和丢响应读回。
- Error and edge behavior: 有任一条错误/旧 generation/无状态/不匹配 spec、未知引用不能返回收敛或清空旧引用。
- Standards impact: MC-VALID-001, MC-PATTERN-001, MC-TEST-001 — 以方法事件顺序检查。
- Literal rule enforcement: Rule 2, Rule 9, Rule 11 — 拒绝未授权回调且保持管理作用域。
- Required change: 演练续租停止之前禁止撤销、延迟 POST 后 attach 阻断、UID 重建冲突、部分更新与真实条件验证。
- Verification contribution: T04。
- After this file: 编译壳完成后可得到明确目标失败。

#### File 3 — `CREATE stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressEndpointServiceTest.java`

- Purpose: 证明端点集合有限、足够、包含新副本，并且同 UID 重启可被识别。
- Symbols: `inventory` 的覆盖用例，含 stale UID、bind mismatch、terminating、named static port、address spoof、empty set。
- Repository evidence: 旧 `GatewayUrlExposureObservationServiceTest` 已含 EndpointSlice owner/Service/port 和观察边界数据。
- Dependencies and consumers: Endpoint service，从固定 Renderer 导出的 Service 名单。
- Why now: 明确 EndpointSlice 和当前 Pod 事实为一个发布闸门输入。
- Contract/signature changes: 读取实际 ready 和非终止地址，返回 per service EndpointInstance 和摘要。
- Input/output and state mapping: 以两次 inventory 模拟相同 Pod UID 下容器 ID 或 restartCount、地址、集合发生变化。
- Error and edge behavior: 缺所需静态/动态 ready 不能通过；新未就绪进程用于主动预加载；拒绝伪造 Pod UID 或地址。
- Standards impact: MC-VALID-001, MC-JSON-001, MC-TEST-001 — HTTP 数据组合与内容摘要。
- Literal rule enforcement: Rule 2, Rule 6, Rule 11 — 固定支持的 K8s 来源。
- Required change: 加入动态与静态 ready 的不同验收、跨两个 inventory 的发车重验所需事实。
- Verification contribution: T04。
- After this file: 生产方法需要实现有效副本观测才能通过。

#### File 4 — `MODIFY stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/exposure/service/GatewayKubernetesClient.java`

- Purpose: 共享确证的传输并将租户和普通 URL 两个权限范围隔开。
- Symbols: Existing `exchange`, `verifyObject`, `listEndpointSlices`, `getService`, `requireRoute`；新增固定 `forTenantIngress`, `getTenantIngressRoute`, `createInertTenantIngressRoute`, `patchTenantIngressRoute`, `deleteTenantIngressRoute`, `getTenantIngressPod`。
- Repository evidence: 原 scope 验证、TLS、独立 Service account token 读取、已有 strict JSON 及 response 限制均实际存在。
- Dependencies and consumers: Root 独立 Bean 工厂和窄 service；普通入口现有 Bean 继续使用旧构造方法。
- Why now: 提供编译壳和行为 RED 后实现最小共享能力；Coordinator 不直接拼原生 HTTP。
- Contract/signature changes: tenant factory 带已验证环境和 route namespace；仅允许 Renderer 的固定 route artifact 和已观察 Route 元信息。Pod GET 只能在作用域内的固定 Service 所在 namespace 和已验证 target 读入，校验证明的 Pod UID。
- Input/output and state mapping: POST始终清空 parent，GET为最新普通读取，PATCH测试 UID/RV、专用 labels 与旧注解并替换可控 spec/annotation。DELETE 附标准 `DeleteOptions` `preconditions.uid/resourceVersion`。所有返回重新验证 kind、target、UID 与 scope。
- Error and edge behavior: 独立角色禁跨调用，低 revision/低 fence、同 R 不同 digest、同名外来对象均拒绝。未知 mutation 仅由上层重新读取。同一个方法不做网络重试或放宽普通入口。
- Standards impact: MC-ARCH-001, MC-REUSE-001, MC-LOG-001, MC-VALID-001, MC-JSON-001 — 原有有界 TLS 边界。
- Literal rule enforcement: Rule 2, Rule 4, Rule 5, Rule 6, Rule 9, Rule 10, Rule 11 — 原 method validator 保持，从 type-safe 固定工件取得写内容。
- Required change: 将共用底层 `exchange` 的 body-null 默认仅用于经允许 GET，增加专用 DELETE 的合法 JSON 及 Status 校验，给租户 scope 独立受控方法。锁定 `app.kubernetes.io/managed-by=yuheng-tenant-ingress`、专用环境/绑定 labels 和 revision/fence/digest annotations。拒绝未授权对象而不取其 spec 当控制输入。
- Verification contribution: T03。
- After this file: 可用 loopback TLS 完整运行窄方法；旧普通测试持续通过。

#### File 5 — `CREATE stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressKubernetesService.java`

- Purpose: 负责按 code 读/写固定槽位的收敛策略。
- Symbols: `observe`, `reconcile`, `RouteObservationBO`, `RouteEvidenceBO`, `RoutePermitBO`。
- Repository evidence: 普通 `GatewayUrlExposureReconciler` 的外部读→权威重读→CAS 策略安全且受限，租户组需要逐条对账。
- Dependencies and consumers: Root 发布器提供经批准 TLS/SERVICE 认证的实际权威回调；调用专用 Gateway client。
- Why now: Transport 提供严格单资源能力，聚合应用拥有步骤策略。
- Contract/signature changes: `observe(RenderedReleaseBO)` 返回收敛、固定错误码、实际 parent 下观察到的引用 R 集合及六个稳定名的独立 `RouteEvidenceBO`。`reconcile(RenderedReleaseBO, Supplier<RoutePermitBO>)` 使用对应当前 Release 和 attach/撤销布尔许可，许可不可跨 revision/fence/digest。
- Input/output and state mapping: 六个潜在稳定名。证据含 name/present/UID/RV/K8s generation/Accepted 与 ResolvedRefs 各 observedGeneration、annotation R/fence/digest、是否完整 spec 相等及两个条件的状态。应撤者须缺失才认为收敛。网关正在引用的 R 从实际规则的固定三个头提取。
- Error and edge behavior: 路由部分写入、不一致或 unknown/foreign 结果不能报告成功。被撤期望的对象在排空后先 CAS 脱父，再有条件删除。对丢响应先读回，再由下次调度决定是否重试。
- Standards impact: MC-ARCH-001, MC-VALID-001, MC-LOG-001, MC-PATTERN-001, MC-TEST-001 — 两个系统之间保持真实窗口和错误状态。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 6, Rule 9, Rule 11 — 执行步骤仅由真实许可触发，迭代结束检查全部资源。
- Required change: 实现 §6 的无父 CREATE→即时 GET→重新读权威→CAS attach。修改/撤销前都新读当前 authority，每个请求后不信任过期条件，统一返回观察报告。外来同名对象或同一受控 listener 上匹配同 Host 的外来对象不得更改，并阻断收敛。
- Verification contribution: T04。
- After this file: Root 可以将观察与 ACK 和真实探测绑定，无业务状态副作用。

#### File 6 — `CREATE stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressEndpointService.java`

- Purpose: 提供固定后端真实成员和每个 18128 进程的当前 Kubernetes 身份。
- Symbols: `inventory`、`EndpointInventoryBO`、`EndpointServiceBO`、`EndpointInstanceBO`。
- Repository evidence: `GatewayUrlExposureObservationService.readyPods` 已用 Service UID、EndpointSlice、port 和 targetRef 验证普通流量。
- Dependencies and consumers: Root ACK 协调两次 inventory，使用返回 ready/unready inventory 进行进一步认证探测。
- Why now: 依赖 Step 1 backend，Step 2 窄 Pod 读取；无需修改已有 readiness。
- Contract/signature changes: `EndpointInventoryBO` 含稳定 digest、所有固定服务有合格 ready 副本的结论、per-service receivers、每 Service 的 UID/RV、不可变 selector 和实际成员摘要。批次 `inventory(Collection<RenderedReleaseBO>)` 每个唯一固定后端只读一次，单条 `inventory(RenderedReleaseBO)` 保留。`EndpointInstanceBO` 含 namespace/podName/podUid/containerId/restartCount/address/ready，未有启动容器可以空 ID 表示暂不能进行进程预加载。
- Input/output and state mapping: 固定 Service→精确端口和选择器→该 Service UID 的 EndpointSlices→匹配的 Pod 和 Pod IP→固定 `application` 的 running container 当前 ID/restartCount。静态只读 readiness；使用真实 Target CIDR 内的 Pod 地址由部署进一步控制。
- Error and edge behavior: `publishNotReadyAddresses`、owner 不匹配、Pod UID/selector/address 变动、不可信 slice、集群上未观察到必要 ready 时 fail closed；保留非 terminating unready 容器进入预热观察；地址必须为已核对的 IP literal。
- Standards impact: MC-REUSE-001, MC-MODEL-001, MC-VALID-001, MC-JSON-001, MC-LOG-001 — 最小 Pod 数据逐项验证与排序摘要。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 9, Rule 11 — 值类型、禁止 arbitrary target，复用已有 K8s 读取。
- Required change: 按批准 profile 逐个关联实际 Service、EndpointSlice、Pod 并排序内容，计算含 UID、地址、ready、containerId/restartCount 的稳定 SHA-256。允许根发布流程用同一快照中未就绪但容器已启动的 Pod 做预加载，最终 ACK 栅栏只接纳同次真实 Ready 副本。Service UID、RV 和 selector 独立出证，容器状态、地址和 ready 都进入比对摘要。
- Verification contribution: T04。
- After this file: 适配器套件可用于 Root 的 SERVICE/ACK 和业务流程集成。

#### File 7 — `MODIFY docs/egon/plan/2026-12-02-11-25-tenant-ingress-kubernetes.md`

- Purpose: 列出父任务同步的实施附录，附最后的执行前后证据和边界。
- Symbols: 本计划 `Effective Specs` 和实际实施记录。
- Repository evidence: Step 1 中创建的严格 v6 计划已获父审，根已补齐用于编排集成的实施附录。
- Dependencies and consumers: Step 2 RED/GREEN、父任务执行审查和接手使用以上接口的总发布器。
- Why now: 归档该步骤的真实工程证据，同时同步父任务补齐的 phase4a 规则链接。
- Contract/signature changes: 无运行接口，仅同步 Plan 说明。
- Input/output and state mapping: 父任务审批、执行范围及隔离验证转为执行证据。
- Error and edge behavior: 文档结构、录入和引用有误则修正后重新验证。
- Standards impact: MC-SCOPE-001, MC-TEST-001 — 完整记录最终核对。
- Literal rule enforcement: Rule 11 — 保持步骤作用域可核验。
- Required change: 补充实际测试结果、执行证据和当前 Phase 4A 实施附录引用，无新增需求。
- Verification contribution: T05。
- After this file: 本计划已记录每个步骤的有效作用域和执行结果。

- Validation working directory: 已覆盖精确 Step 2 文件的隔离 `yuheng-service` 归档根。
- Verification command: `./mvnw -o -Dmaven.repo.local=/private/tmp/stellar-tenant-phase4a/maven-phase4a -pl stellar-enclosure-yuheng-admin -am -Dtest=TenantIngressRouteRendererTest,TenantIngressKubernetesServiceTest,TenantIngressEndpointServiceTest,GatewayKubernetesClientTest,GatewayUrlExposureObservationServiceTest,GatewayUrlExposureReconcilerTest,GatewayUrlExposurePublisherConfigurationTest,GatewayProfileParityTest,GatewayAdminPackageArchitectureTest -Dsurefire.failIfNoSpecifiedTests=false test`。
- Expected result: 全部目标 Surefire 选择器运行完成，无失败、错误或跳过。真实 fixture HTTPS 仅 loopback。
- Failure returns to: 窄作用域、CAS、假 API 的实际协议或 owning Step，切勿使普通路径改义。
- Completion criteria: T03、T04、T05 通过，三个输入输出端口可由 Root 装配并保持旧 Gateway 基线。
- Rollback: 单独回退 Step 2 提交恢复旧 transport 能力，Phase 4B 环境仍保持不执行。
- Commit paths: `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/exposure/service/GatewayKubernetesClientTest.java`, `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressKubernetesServiceTest.java`, `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressEndpointServiceTest.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/exposure/service/GatewayKubernetesClient.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressKubernetesService.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressEndpointService.java`, `docs/egon/plan/2026-12-02-11-25-tenant-ingress-kubernetes.md`。
- Commit: `feat(tenant-ingress): fence route writes and observe current endpoints`。

## 8. Test, Validation, and Quality Gates

| Test | Proof | Success |
| --- | --- | --- |
| T01 | Step 1 Maven Renderer RED/GREEN，真实 YAML、字符串 ID/R、App 子集和 frozen sha | 每个已批准访问面准确 |
| T02 | `uv --offline` 解析固定 CRD 对实际 Maven JSON 校验 | 八组和禁用，退出码 0 |
| T03 | Step 2 Maven `GatewayKubernetesClientTest` 真 TLS 和普通 exposure fixture | 固定 scope、官方前置条件、并发 HTTP 关系正确 |
| T04 | Step 2 Maven coordinator 和 endpoint suite，旧 exposure/arch/profile 回归 | 旧请求、缺 ACK 所需观测、状态和成员变化明确阻断；新正确目标收敛 |
| T05 | 以仓库文档 Plan validator `--strict`，`git diff --check` 和提交精确路径核对 | 两个步骤通过并只含声明文件 |

## 9. Migration, Compatibility, Rollout, and Rollback

无 schema 或数据变更，也无新增 Outbox 工作。运行生效和实际角色/RBAC 由独立 4B 步骤安排。既有 EndpointSlice 采样与普通 exposure logger/DTO/Route 命名保持原语义。回退本步骤代码可以停止该适配器，部署时对已管理路由的撤销仍须当前权威/排空与恢复顺序。

## 10. Requirement-to-Step Traceability Matrix

| Requirement | Step | Gate |
| --- | --- | --- |
| PLAN-REQ-001 | 1 | T01、T02、T05 |
| PLAN-REQ-002 | 2 | T03、T04、T05 |
| PLAN-REQ-003 | 2 | T03、T04、T05 |
| PLAN-REQ-004 | 2 | T03、T04、T05 |
| PLAN-REQ-005 | 2 | T04、T05 |

## 11. Risks, Blockers, and User Decisions

实际 Cilium/准入和 EndpointSlice 时序仅在 4B 验证。发布器只消费部署特定作用域，运行需要 CA/token、Gateway、目标 Service 和受控端口。若 root 的 ACK 或权威阶段尚未装配，本适配器依然可以用真实 HTTPS 传输 fixture 独立验证，且不能虚构已完成运行闭环。审批本文件时优先审阅当前权威回调、跨系统 CAS 安全性、EndpointIndex 启动与恢复覆盖。

## 12. Review and Acceptance

### 12.5 Blocking Manual Check

| Check ID | Applicability | Status | Evidence | Finding | Required action/exception |
| --- | --- | --- | --- | --- | --- |
| MC-ARCH-001 | Applicable | PASS | Admin `exposure/service` 与 `tenantingress/service`，无 Maven modules | 依现有三层无额外 mediator tier | 运行架构回归 |
| MC-REUSE-001 | Applicable | PASS | `GatewayKubernetesClient`，Admin exec 包中的 SnakeYAML，Starter formats | 复用运行时和原 transport | 精确类路径核对 |
| MC-DEP-001 | Applicable | PASS | 无任何 POM/dependency 模式改变，离线现有 Python 工具 | 没有进入 runtime 的依赖 | 审核提交路径 |
| MC-NAME-001 | Applicable | PASS | Renderer/KubernetesService/EndpointService 与 BO 类型 | 语义名称明确 | 编译 |
| MC-VALID-001 | Applicable | PASS | 固定一个 Release owning validation，K8s 数据按服务 ownership 验证 | 每类输入有负向门槛 | T01、T03、T04 |
| MC-MODEL-001 | Applicable | PASS | 不可变 BO/Result，JsonNode 保持封装和复制 | 不加 mutable PO | 测深复制 |
| MC-CONVERT-001 | Not applicable | N/A | 无 JPA、MP PO 或服务 Model-to-Model 变化 | 已固定 Kubernetes 结构投影 | None |
| MC-LOG-001 | Applicable | PASS | 独立稳定码与声明 `@Slf4j`，旧 transport 不记录 tokens | 受保护值不写日志 | T03、差异审核 |
| MC-BEAN-001 | Applicable | PASS | Root 单独 Bean assembly，明确 qualifier 和 scoped factory | 分开普通和 tenant scope | 构造及普通 wiring 回归 |
| MC-UTIL-001 | Applicable | PASS | JDK HTTP/TLS/SHA/IP，既有 Jackson 和 SnakeYAML | 无替代 utils 或扩域 | 审查 imports |
| MC-JSON-001 | Applicable | PASS | 明确 Route spec/annotations/CAS shape、固定 CRD | 无 enum ordinal 或 JS 精度损失 | T01、T02、T03 |
| MC-TIME-001 | Not applicable | N/A | §4.9 无时间合同新增，沿用已有单调期限 | 不改变安全租约时间 | None |
| MC-CONFIG-001 | Not applicable | N/A | 精确路径无 application*.yml，装配归 Root | 既有 profiles 行为保持 | None |
| MC-PATTERN-001 | Applicable | PASS | 两种独立 access scope、固定 renderer、受控协调 | 旧编译器仍只管普通对象 | T03、T04 |
| MC-SCOPE-001 | Applicable | PASS | §5、§7 与隔离工作树约束 | 旧 Route、前端、目标环境不动 | 精确文件和 SHA 核对 |
| MC-TEST-001 | Applicable | PASS | 两步均规定运行期 RED/GREEN、真实 loopback TLS 和锁定 schema 验证 | 具备复现路径 | 按步骤实际执行 |
| MC-BLOCKER-001 | Applicable | PASS | 根装配与其他 Phase4A 项明确边界，无本适配器授权缺口 | 计划完成审阅方可执行 | Root 确认 |

### 12.6 Final verdict

PASS — Ready for user review

## Step 1 executed evidence

父任务已审阅并批准按本计划执行。原始提交 `d1df615` 的六组隔离回归共 67 项，全部通过且无跳过。Renderer 按 test-first 在同一干净归档重放。可编译签名下 3 项行为断言全部按期望失败，分别验证未渲染全量、未渲染子集和未拒绝无效 release。实现后同一选择器 3 项通过且无跳过。官方固定 CRD 校验检查 JVM 实际输出的 36 条对象、8 个有效应用组合，停用输出零条。资源 SHA 与约定源相等。独立工作树未创建 `scripts/work/` 文件，JVM 产物经提升到永久 `scripts/verify-tenant-ingress-route-fixtures.py` 的校验读取；该校验是此子系统的固定验收入口。

`MC-ARCH/REUSE/DEP` 用原 Admin 模块、现有 classpath SnakeYAML/Jackson 和无 POM diff 复核。`MC-VALID/MODEL/JSON` 以实际分组验证、模板深复制、超过 JS 安全整数的 String 线载体和符号测试复核。`MC-LOG/UTIL/PATTERN` 以安全失败码、JDK SHA/Boot 类路径和固定编译策略复核。`MC-SCOPE/TEST` 由精确 Step 1 文件、strict v6 和两次运行闭合。没有新业务日期、数据库、Maven 依赖或 profile；规则 1、2、3、4、5、6、7、9、10、11 分别按语义类型、带分组的 owning input、不可变制品、Lombok 注入、工具依赖、固定 JSON、无 profile 改动、固定策略、无时间变化、三层模块对照通过。


## Step 1 correction and metadata evidence

父任务在总审中发现 `GatewayProfileParityTest.theManagedSchemaExpectationHasOneSourceOfTruth` 会扫描 Admin 全部 Java 源并禁止内嵌 64 位 SHA 字面量。按父审批准的路径限定在 Renderer 与同类路径的 `httproute.template.sha256`，将批准摘要作为独立版本化资源读取并严格检查。运行仍要求冻结文件和版本化摘要相等；已再次在隔离树与 platform-deploy 的批准来源逐字节复核。既有测试逻辑保留。另将固定产物能力模型改为 `RouteArtifactBO` sealed 接口和私有 `FixedRouteArtifactBO` record，深复制不变且外部不能自行实例化。旧 Rule 3 普通 POJO 校验由真实不可变值建模闭合。`86a45c6` 只含上述两个文件，隔离渲染和 profile 10 项全部通过、无跳过。

阶段授权元数据由根重新发布时，最初的 Plan strict 重检报了 Spec Status mismatch，已通过纯文档 `94869c5` 同步并重跑成功。保留原 `1d2bc6a` 和历史有效证据。

## Step 2 executed evidence

用可编译窄签名在隔离树运行 9 项，预期缺少 receiver 身份、收敛、未知写读回和 Route write 保护的 8 项失败；无运行错误或跳过。禁止外来对象写入在空实现本来成立，未把该项算作 RED。通过轮对冲突、丢响应、EndpointSlice readiness 歧义、实际 Pod 重启和前后集合改动复核。最后使用 Phase 4A 私有 Maven 的守柄 Starter 及当前候选源码运行完整定向组合，82 项通过，0 失败，0 错误，0 跳过。

真实 loopback TLS 检查 POST 的 `parentRefs` 为空，PATCH 带 UID/RV 和受控标签及旧注解的 test，低 R/错工件拒绝，DELETE 只走精确 `DeleteOptions.preconditions`。同路径验证旧 RV 被拒、泄漏前的重读、Pod 按实际 UID 校验、每页 32 的完整分页及 Spring 事务内的调用拒绝。应用测试决定性重排已创建对象、权威切换与续租 drain 许可，验证迟到 CREATE 只能留下无父对象并被清除。只在六个槽位满足指定的当前 controller conditions 和完整模板时报告收敛。Endpoint 目录在 readiness 缺失或 Slice 与当前 Pod 冲突时封闭。新副本未就绪且应用进程已运行时可纳入预加载，最后的 ACK 闸口只使用真实 Ready。跨租户批次共享后端通过 union 只读取一次，旧 Deployment、Pod 和服务 readiness 行为不改。

`MC-ARCH/REUSE/DEP` 复核当前 Admin 内的两个策略边界、现有有界 TLS、实际 Boot 依赖及无 POM/运行 profile/SQL 变更。`MC-VALID/MODEL/JSON` 复核已验证 release、sealed artifact、不可变快照、标准 JSON Patch/DeleteOptions、静态及动态端点合约。`MC-BEAN/LOG/UTIL` 复核专用命名 qualifier、Lombok 显式构造注入、只含稳定原因的日志及 JDK IP literal。`MC-PATTERN/SCOPE/TEST` 由同 transport 的两套受限能力、没有远程事务内调用、路径级提交与最终验证闭合。规则 1、2、3、4、5、6、7、9、10、11 分别以最终类型、owning 校验、深复制模型、构造注入、库、wire、配置、守护策略、原 Monotonic Deadline 与 Admin 分层核对。`MC-CONVERT-001` 无常规 PO/领域转换，`MC-TIME-001` 无业务时间变化，`MC-CONFIG-001` 无本步骤配置变更。实际 Gateway/Cilium/Admission 属 4B，当前为源码/CRD/本机 HTTPS 证据。
