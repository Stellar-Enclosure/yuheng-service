# Phase 4A 玉衡逐副本 ACK 与真实候选探测

| Field | Value |
| --- | --- |
| Document | 2026-12-02-11-49-tenant-ingress-publisher-evidence.md |
| Template Version | 6 |
| Status | Review |
| Created | 2026-12-02 11:49 AST |
| Updated | 2026-12-02 11:49 AST |
| Owner | Yuheng publisher remote evidence |
| Repository | yuheng-service |
| Scope | 出站 TLS 与固定 Publisher 配置和 wire，共享按 Pod ACK 和真实候选 DNS/TLS/HTTP 探测 |
| Source Requirement | 用户授权 Phase 4A 本机源码与隔离验证，§4.2 和 Phase 4A P4A-03/P4A-04 |
| Baseline Revision | 86a45c6338d0a12ec11e044de24e8f65788172de |
| Implements Spec | [租户入口契约](../../../../platform-deploy/docs/egon/spec/2026-12-02-tenant-ingress-phase0/contract.md) |
| Spec Status | Approved — Phase 1–3 交付已批准；当前仅授权 Phase 4A 源码、本机依赖与隔离验证，Phase 4B 未授权 |
| Spec Revision | Phase 0 v1，Phase 4A 实施附录 2026-12-02 |
| Effective Specs | [租户入口契约](../../../../platform-deploy/docs/egon/spec/2026-12-02-tenant-ingress-phase0/contract.md), [Phase 4A 实施附录](../../../../platform-deploy/docs/egon/spec/2026-12-02-tenant-ingress-phase4a/contract.md), [Phase 4B 验收前置](../../../../platform-deploy/evidence/pve-test/2026-12-02-tenant-ingress-phase3/phase4-prerequisites.md) |
| Depends On Plans | [玉衡固定路由与端点库存](2026-12-02-11-25-tenant-ingress-kubernetes.md) |
| Supersedes | None |
| Superseded By | None |
| Related Plans | [共享接收端](../../../../tianquan-shoubing-service/docs/egon/plans/2026-12-02-11-27-tenant-ingress-phase4a-receiver.md) |

## 1. Summary

为玉衡发布器提供可复用、超时和尺寸有界的严格 HTTPS transport，以及实际 Pod ACK、真实公开域名探测。目标、期望材料、阶段和副作用仍由上级独立对账协调，天枢仍负责原子接受证据和终态。

## 2. Target Spec and Effective Design

| Role | Spec/link | Status/revision | Effective sections | Why included |
| --- | --- | --- | --- | --- |
| Primary | [租户入口契约](../../../../platform-deploy/docs/egon/spec/2026-12-02-tenant-ingress-phase0/contract.md) | Approved | §4.2、§7 | 路由拨测必须独立观察。 |
| Amendment | [Phase 4A 实施附录](../../../../platform-deploy/docs/egon/spec/2026-12-02-tenant-ingress-phase4a/contract.md) | Authorized | §2–4，P4A-03/P4A-04 | 当前 wire、克制信任、阶段验证。 |

传输供天枢 authority client 和以下证据客户端复用。`exchange` 的 URI 固定语义用于 HTTPS host/SNI/证书校验，已许可的实际 peer 按 EndpointSlice 或严格公开 DNS 结果显式绑定。authority 使用固定 HTTPS DNS 配置。连接无代理、重定向、自动重试或降级，逐响应限制字节与累计时间；返回状态、完整响应头与 body 和真实 leaf 证书 SHA-256。SERVICE bearer 从固定 `ServiceEndpointBO`、scope、剩余时限端口取得。401 使用同 endpoint/scope 和剩余时间失效已拒 token，当前调用不重试，当前 Plan 无发行者或秘密配置变更。

ACK 按同服务加实际 Pod UID 与容器 incarnation 合并冻结批次，每个固定 18128 服务内的每个 ready 实际 Pod 只访问 18129 一次，每次至多 1000 个精确元组。核对返回 nonce、receiver、Pod UID、进程 UUID，和目标的精确 host/R/digest/fence、fresh PREPARED/SERVING。真实网络时间从 remainingMillis 中保守扣减，整个结果拥有最小 monotonic 截止。始终保留 ready 实例完整覆盖证明和独立 Pod/进程映射，供上级对账比较库存前后变化。

Probe 依据固定应用四套路径和 auth 根域，只有合法已解码材料、精确实际 Gateway DNS 集合和明确信任 TLS 可继续。每个实际地址获得独立 nonce，请求严格 5 秒 UTC，配置字节和安全头必须等同现 handler；Discovery 的 issuer、authorize/token/JWKS 精确匹配，JWKS 使用合法非空 public-only keyset。停用和缺省应用用实际 404，未知租约的负向响应无需 revision echo。返回天枢 DTO 规定的 ProbeKind 与 proofDigest，所有网络失败均无法组成 PASSED。

## 3. Effective Requirements and Acceptance

| Requirement | Effective Spec source | Expected behavior | Observable acceptance |
| --- | --- | --- | --- |
| PLAN-REQ-001 | Phase 4A §2–4 | 单一固定有界出站 HTTPS transport 与 wire。 | 错 SAN/CA、redirect、时间和 body 上限不能获得成功，URL 仍可由认证方验证。 |
| PLAN-REQ-002 | P4A-03 | 独立 ACK 每 ready 副本，保留进程证据和剩余租约。 | 多实例、错 nonce/UID/epoch/tuple/state、过期、缺项/真实 readiness。 |
| PLAN-REQ-003 | P4A-04 | DNS、TLS、配置、OIDC、停用入口均获得真实证据。 | 完整真实 HTTPS 探测，通过准确响应与实际摘要，任一地址失败则拒绝。 |

## 4. Implementation Strategy and Dependency Order

共享传输、配置、wire 与端口先单独验证。第二 Step 在固定 Kube inventory 可依赖时补两个证据 adapter。总编排由 Root 独立消费，不交叉改写；任何副作用验权、最终报告和数据库正确性由 owner 验证。

### 4.5 Spec Simplicity and Implementation-necessity Audit

| Spec element | Spec necessity verdict/section | Current repository evidence | Direct/reuse alternative | Interaction/implementation cost | Plan decision |
| --- | --- | --- | --- | --- | --- |
| TLS PIN | Required §3、§4 | Admin compile 已解析 Netty 1.3.8，现 Kubernetes client 围绕 kube trust 与 token。 | 复用 Boot TLS 与 Netty，原 Kubernetes transport 的 authority 构造不适用于每次 origin/peer 独立身份。 | 无 POM 改动，单出站 client。 | Implement |
| ACK | Required §3 | 接收端已有严格 DTO 和 listener，endpoint service 已验证 Pod 身份。 | 复用现 DTO、库存与 codec；不可经随机 Service 负载均衡。 | 只读且预算有界。 | Implement |
| Gateway | Required §4 | 天枢原 handler 产生安全 JS，守柄发布已有 OIDC endpoints。 | 复用真实路径与 decoder，DNS、证书和响应必须实际观察。 | 每个地址若干有界读取。 | Implement |

### 4.6 Change-unit Dependency Matrix

| Change unit | Requirements | Proof/RED point | Compile/runtime prerequisites | Produces | Consumers | Owning Step |
| --- | --- | --- | --- | --- | --- | --- |
| 共享 TLS 与 wire | PLAN-REQ-001 | 配置域名与 pin 地址不同，普通连接失败。 | Boot SSL、Netty 已存在 | transport/ServiceEndpointBO/DTO | Root、ACK、Probe | Step 1 |
| 双证据 adapter | PLAN-REQ-002, PLAN-REQ-003 | 当前无从真实副本或候选域名获取可核对证据。 | Step 1、固定 Render/inventory | 带真实副本、地址、nonce 和 payload digest 的新观察 | Root | Step 2 |

### 4.7 Java, Spring, and Egon-COLA Implementation Standards

| Concern | Current repository evidence | Effective Spec decision | Planned implementation consequence | Owning Steps/checks |
| --- | --- | --- | --- | --- |
| Architecture | Yuheng Admin 具有传统域、service 和 transport。 | 仅共享边界和证据 adapter。 | 不追加 DB、CQE、Controller。 | Step 1、2 MC-ARCH-001 |
| Dependency | offline Maven 树存在 Netty 1.3.8。 | reuse Spring/JDK/Egon。 | 现 BOM，无变更。 | Step 1 MC-DEP-001 |
| Cross-app wire | Tian owner DTO 使用 Jackson 固定 shape。 | reusable mirror in Yuheng。 | Immutable DTO 与精确解析，避免重复定义。 | Step 1、2 MC-JSON-001 |
| Runtime bounds | Existing endpoint inventory and SSL bundle. | Complete proof within budget. | Limits, monotonic and no implicit retries. | Step 2 MC-TIME-001 |

| Need | Candidates inspected | Exact evidence | Fit/gap | Decision | Added dependency/custom code | Owning Step/check |
| --- | --- | --- | --- | --- | --- | --- |
| TLS | Netty, Boot SslBundles, GatewayKubernetesClient | Yuheng Admin dependency tree proves Netty 1.3.8, existing client separate kube scope | fit Netty/Boot | Reuse | No dependency, thin client | Step 1 MC-REUSE-001 |
| Lease proof | Starter ACK DTO/codec, EndpointService | cde90a7 and fixed `EndpointInstanceBO` | fit | Reuse | binding/validation only | Step 2 MC-REUSE-001 |

### 4.8 User-mandated Java Rule Implementation Matrix

| Literal rule | Spec source | Repository evidence | Exact files and order | Implementation obligations | Validation gate | Steps | Status/blocker |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Rule 1 | §2–4 | 现 Admin、共享 Starter 与 Tian wire | §5、§7 | DTO、BO 与业务读 Service 命名。 | §8 | Step 1、Step 2 | PASS |
| Rule 2 | §2–4 | 现 Admin、共享 Starter 与 Tian wire | §5、§7 | 启用配置和 HTTP owning boundary 用 Jakarta 或等价唯一形状校验。 | §8 | Step 1、Step 2 | PASS |
| Rule 3 | §2–4 | 现 Admin、共享 Starter 与 Tian wire | §5、§7 | Lombok mutable config；具 defensive copy 的不可变证据 record；无持久化 converter。 | §8 | Step 1、Step 2 | PASS |
| Rule 4 | §2–4 | 现 Admin、共享 Starter 与 Tian wire | §5、§7 | 具名组装由 Root 负责，注入构造器与安全 SLF4J。 | §8 | Step 1、Step 2 | PASS |
| Rule 5 | §2–4 | 现 Admin、共享 Starter 与 Tian wire | §5、§7 | 使用 JDK、现 Netty 和 Spring。 | §8 | Step 1、Step 2 | PASS |
| Rule 6 | §2–4 | 现 Admin、共享 Starter 与 Tian wire | §5、§7 | 与 Tian 实际 Jackson DTO 及稳定枚举兼容。 | §8 | Step 1、Step 2 | PASS |
| Rule 7 | §2–4 | 现 Admin、共享 Starter 与 Tian wire | §5、§7 | 可选 capability 默认为关闭，单一外部配置结构。 | §8 | Step 1、Step 2 | PASS |
| Rule 9 | §2–4 | 现 Admin、共享 Starter 与 Tian wire | §5、§7 | 传输共享，ACK 与 probes 各自拥有证据校验。 | §8 | Step 1、Step 2 | PASS |
| Rule 10 | §2–4 | 现 Admin、共享 Starter 与 Tian wire | §5、§7 | UTC Instant 和单调 Duration，测试 expiry。 | §8 | Step 1、Step 2 | PASS |
| Rule 11 | §2–4 | 现 Admin、共享 Starter 与 Tian wire | §5、§7 | 传统只读 service，无 schema、业务事件或数据库写入， authority CQE 提交通道不在当前 Step。 | §8 | Step 1、Step 2 | PASS |

### 4.9 Time semantics and conversion contract

Time contract: Required

| Time ID | Fields/symbols | Semantics | Java/runtime type | Storage policy | Wire policy | Business zone source | Display zone source | Boundary / DST rules | Precision / Clock | Compatibility | Verification |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| TIME-001 | observedAt, challenge expiresAt | Occurred instant | Instant | Not persisted | UTC Z | UTC | No UI | 5s strictly future, no local zone | wall Clock plus independent elapsed budget | matches Starter/Tian | Step 2 TEST-002 TLS challenge test |
| TIME-002 | AckObservationBO expires, remainingMillis, budgets | Duration | monotonic nanoTime and Duration | Not persisted | Duration | monotonic no zone | no UI | elapsed checked across complete remote call | floor remaining, reject expired | authority uses UTC observedAt with deducted remaining | Step 2 TEST-002 ACK rejects stale and over-budget |

## 5. Change File Tree

| Operation | Path | Current evidence/symbol | Final symbols/state | Responsibility | Step | Requirements | Validation owner |
| --- | --- | --- | --- | --- | --- | --- | --- |
| CREATE | `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressHttpsClientTest.java` | 现 GatewayKubernetesClientTest 使用 JDK HttpsServer 与 keytool。 | TenantIngressHttpsClientTest | 先锁正常 TLS、真实地址和错 SAN/CA、30x、被截断及同总时限 body。 | Step 1 | PLAN-REQ-001 | §8 |
| CREATE | `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/config/TenantIngressPublisherProperties.java` | 现 `GatewayTenantIngressConfiguration` 在 `admin.config` 管理固定入口。 | TenantIngressPublisherProperties, ServiceEndpointBO | 新增默认关闭的 publisher 绑定；组装环境、固定控制面、五 receiver、Gateway literal allowlist/预算。 | Step 1 | PLAN-REQ-001 | §8 |
| CREATE | `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/domain/dto/TenantIngressPublicationDTO.java` | 天枢 `DdcTenantIngressRoutePublicationDTO` 是既有 owner wire。 | TenantIngressPublicationDTO | consumer 仅定义一次 ResolveResult 与 ReportCommand 及其嵌套证据值类型，以相同字段、枚举和 UTC Instant 匹配 owner。 | Step 1 | PLAN-REQ-001 | §8 |
| CREATE | `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressPublisherTokenProvider.java` | Shoubing Starter 已导出 IdpServiceOAuth2Client.authorizeBounded。 | TenantIngressPublisherTokenProvider.bearer / invalidate | 声明固定 ServiceEndpointBO、精确 scope 和剩余 Duration 的 token 端口给 Root 真实 OAuth 实现。 | Step 1 | PLAN-REQ-001 | §8 |
| CREATE | `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressHttpsClient.java` | 新 Starter 经 Boot WebFlux 已将 Netty 1.3.8 引入 Admin compile；现工程 MCP HTTP client 演示 response 流上限。 | TenantIngressHttpsClient.exchange, ResponseBO | 保留 URI 作为 TLS SAN/SNI，只对控制观测固定经过验证的 peer；命名 Boot TLS bundle、固定 https/有限 HTTP 方法、有界 body+总时限、关闭代理/重定向/自动重试、证书指纹。 | Step 1 | PLAN-REQ-001 | §8 |
| CREATE | `docs/egon/plan/2026-12-02-11-49-tenant-ingress-publisher-evidence.md` | 本文件记录当前源码、dev HEAD 和精确 diff。 | Step 1 evidence | 归档 Step 1 的计划锁与本地验证，不引用外部凭据。 | Step 1 | PLAN-REQ-001 | §8 |
| CREATE | `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressReplicaAckServiceTest.java` | 现 route/endpoint 测试能构建固定 backend 与 Pod inventory，Starter 在 loopback 覆盖同 wire。 | TenantIngressReplicaAckServiceTest | 用真实 TLS 验证 exact nonce/Pod UID/epoch/tuple、超时、处理时限扣减、ready 缺失和防证据借用。 | Step 2 | PLAN-REQ-002, PLAN-REQ-003 | §8 |
| CREATE | `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressProbeServiceTest.java` | 天枢 config 控制器、守柄 OIDC 和天枢 validator 规定路径、头、body。 | TenantIngressProbeServiceTest | 模拟可控 DNS 结果与真实 HTTPS 端点，验证受控目标地址不被越过、精确配置字节/nonce、OIDC endpoints 和 JWKS。 | Step 2 | PLAN-REQ-002, PLAN-REQ-003 | §8 |
| CREATE | `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressReplicaAckService.java` | Render 提供 lease Services；库存记录 Pod UID、运行容器、地址、ready、Service UID/RV 与摘要。 | TenantIngressReplicaAckService.acknowledgeAll, acknowledge, AckObservationBO | 每个 18128 真实接收方、各 ready Pod 走 18129 命名 TLS；进程 identity 和发起独立挑战建立 ACK；精确 tuple 和有效状态；扣减本机往返并形成最小 monotonic 截止。 | Step 2 | PLAN-REQ-002, PLAN-REQ-003 | §8 |
| CREATE | `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressProbeService.java` | 天枢 GateEvidenceValidator 需要实际地址、证书、每应用JS/404、Discovery 和 JWKS；共享 codec 对材料产生 canonical bytes。 | TenantIngressProbeService.probe | 按 fixed routes 校验查询目标，DNS 结果精确匹配批准集合且逐地址真实 HTTPS；严格只读 Scope/nonce/短时；字节及安全响应头、issuer/native endpoints 和合法公钥验证；报告真实证据摘要。 | Step 2 | PLAN-REQ-002, PLAN-REQ-003 | §8 |

## 6. Prerequisites, Constraints, and Plan Clarifications

本地只访问隔离 HTTPS fixture 与已准备的 Maven COW 缓存。总编排负责身份 OAuth、before/after observation、重查当前状态及最终回执；本计划仅提供可复用逻辑。真实 config、secret、CA、DNS、RBAC 和 rollout 留给 Phase 4B。

| ID | Small implementation inference | Repository evidence | Why semantics are unchanged | Impact if wrong |
| --- | --- | --- | --- | --- |
| PLAN-CLAR-001 | Config 头采用实际控制器的 no-store、nosniff、no-referrer、Vary Host。 | 原 Tian controller | 直接验证原 handler 响应。 | 实际网关改头将告警并无法接受发布。 |
| PLAN-CLAR-002 | 批次 ACK 合并多个目标一次按各副本询问，单目标入口委托同一批处理。 | Starter wire 原有 known[] | 保持每目标证据粒度，预算超时按失败。 | 不能完成全冻结批次即失败。 |
| PLAN-CLAR-003 | 真实解析集合必须与批准地址集合相等，访问每个地址并用实际材料合并证据摘要。 | Phase 4A §4 固定 Gateway | 避免健康单地址遮住失败地址。 | 4B 需准确配置双栈/多地址。 |

## 7. Ordered File-by-file Implementation Steps

### Step 1 — 建立共享发布器 wire 与有界 HTTPS 客户端

- Requirements: PLAN-REQ-001
- Dependencies: Phase 3 契约、已提交的共享 Starter cde90a7、Admin 可解析的 Reactor Netty 1.3.8。
- Baseline state: 旧发布和固定路由链路已存在，新增能力还未接到权限受控发布器。
- Observable outcome: 真实可验证的 TLS；caller 保有原 URI 与 HEAD/GET/POST 请求意图，静态类型可由总编排复用。
- End state: 本地 fixture 证据可由 Root 装配复用。
- Test-first gate: Required — 使用 baseline JDK 普通 DNS 路径访问候选 DNS 名无法通过本机隔离字面地址，证明未执行固定 IP；补新客户端后同名 SAN 成功。
- Manual Checks: `MC-ARCH-001, MC-REUSE-001, MC-DEP-001, MC-NAME-001, MC-VALID-001, MC-MODEL-001, MC-CONVERT-001, MC-LOG-001, MC-BEAN-001, MC-UTIL-001, MC-JSON-001, MC-TIME-001, MC-CONFIG-001, MC-PATTERN-001, MC-SCOPE-001, MC-TEST-001, MC-BLOCKER-001`
- Literal Rules: `Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11`
- Ordered files:

#### File 1 — `CREATE stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressHttpsClientTest.java`

- Purpose: 先锁正常 TLS、真实地址和错 SAN/CA、30x、被截断及同总时限 body。
- Why now: Earlier entries establish the contract before the dependent code is written and verified.
- Symbols: TenantIngressHttpsClientTest。
- Repository evidence: 现 GatewayKubernetesClientTest 使用 JDK HttpsServer 与 keytool。
- Dependencies and consumers: Phase 3 契约、已提交的共享 Starter cde90a7、Admin 可解析的 Reactor Netty 1.3.8；Root 总编排和本 Step 测试。
- Contract/signature changes: TenantIngressHttpsClientTest 对应上述 §2 owning contract。
- Input/output and state mapping: loopback CA、SAN 与 multiple IP fixture；读取到完整响应与证书摘要；过大或 timeout 不给结果。
- Error and edge behavior: loopback CA、SAN 与 multiple IP fixture；读取到完整响应与证书摘要；过大或 timeout 不给结果。
- Standards impact: 使用具名注入、一次约束验证、observedAt 与 Duration；MC-MODEL-001、MC-VALID-001、MC-TIME-001 与 MC-SCOPE-001 按实际职责适用。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11，按本路径实际职责执行 §4.8 源码约束及最后检查。
- Required change: 先锁正常 TLS、真实地址和错 SAN/CA、30x、被截断及同总时限 body。
- Verification contribution: §8 TEST-001 与独立 staging 范围核对。
- After this file: TenantIngressHttpsClientTest 能作为 Step 的可复查输入。

#### File 2 — `CREATE stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/config/TenantIngressPublisherProperties.java`

- Purpose: 新增默认关闭的 publisher 绑定；组装环境、固定控制面、五 receiver、Gateway literal allowlist/预算。
- Why now: Earlier entries establish the contract before the dependent code is written and verified.
- Symbols: TenantIngressPublisherProperties, ServiceEndpointBO。
- Repository evidence: 现 `GatewayTenantIngressConfiguration` 在 `admin.config` 管理固定入口。
- Dependencies and consumers: Phase 3 契约、已提交的共享 Starter cde90a7、Admin 可解析的 Reactor Netty 1.3.8；Root 总编排和本 Step 测试。
- Contract/signature changes: TenantIngressPublisherProperties, ServiceEndpointBO 对应上述 §2 owning contract。
- Input/output and state mapping: 由受保护 Spring 4B 外部属性注入；enabled 以下必需数据由装配或 owning transport 校验，凭据不进入值对象日志。
- Error and edge behavior: 由受保护 Spring 4B 外部属性注入；enabled 以下必需数据由装配或 owning transport 校验，凭据不进入值对象日志。
- Standards impact: 使用具名注入、一次约束验证、observedAt 与 Duration；MC-MODEL-001、MC-VALID-001、MC-TIME-001 与 MC-SCOPE-001 按实际职责适用。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11，按本路径实际职责执行 §4.8 源码约束及最后检查。
- Required change: 新增默认关闭的 publisher 绑定；组装环境、固定控制面、五 receiver、Gateway literal allowlist/预算。
- Verification contribution: §8 TEST-001 与独立 staging 范围核对。
- After this file: TenantIngressPublisherProperties, ServiceEndpointBO 能作为 Step 的可复查输入。

#### File 3 — `CREATE stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/domain/dto/TenantIngressPublicationDTO.java`

- Purpose: consumer 仅定义一次 ResolveResult 与 ReportCommand 及其嵌套证据值类型，以相同字段、枚举和 UTC Instant 匹配 owner。
- Why now: Earlier entries establish the contract before the dependent code is written and verified.
- Symbols: TenantIngressPublicationDTO。
- Repository evidence: 天枢 `DdcTenantIngressRoutePublicationDTO` 是既有 owner wire。
- Dependencies and consumers: Phase 3 契约、已提交的共享 Starter cde90a7、Admin 可解析的 Reactor Netty 1.3.8；Root 总编排和本 Step 测试。
- Contract/signature changes: TenantIngressPublicationDTO 对应上述 §2 owning contract。
- Input/output and state mapping: 严格 JSON reader 由 owning client 检验，无 wire DTO 转持久化，JsonNode 防御性复制。
- Error and edge behavior: 严格 JSON reader 由 owning client 检验，无 wire DTO 转持久化，JsonNode 防御性复制。
- Standards impact: 使用具名注入、一次约束验证、observedAt 与 Duration；MC-MODEL-001、MC-VALID-001、MC-TIME-001 与 MC-SCOPE-001 按实际职责适用。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11，按本路径实际职责执行 §4.8 源码约束及最后检查。
- Required change: consumer 仅定义一次 ResolveResult 与 ReportCommand 及其嵌套证据值类型，以相同字段、枚举和 UTC Instant 匹配 owner。
- Verification contribution: §8 TEST-001 与独立 staging 范围核对。
- After this file: TenantIngressPublicationDTO 能作为 Step 的可复查输入。

#### File 4 — `CREATE stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressPublisherTokenProvider.java`

- Purpose: 声明固定 ServiceEndpointBO、精确 scope 和剩余 Duration 的 token 端口给 Root 真实 OAuth 实现。
- Why now: Earlier entries establish the contract before the dependent code is written and verified.
- Symbols: TenantIngressPublisherTokenProvider.bearer / invalidate。
- Repository evidence: Shoubing Starter 已导出 IdpServiceOAuth2Client.authorizeBounded。
- Dependencies and consumers: Phase 3 契约、已提交的共享 Starter cde90a7、Admin 可解析的 Reactor Netty 1.3.8；Root 总编排和本 Step 测试。
- Contract/signature changes: TenantIngressPublisherTokenProvider.bearer / invalidate 对应上述 §2 owning contract。
- Input/output and state mapping: 返回 raw access token；不记录 token；OAuth 失败中止本次读，不换资源或降级。
- Error and edge behavior: 返回 raw access token；不记录 token；OAuth 失败中止本次读，不换资源或降级。
- Standards impact: 使用具名注入、一次约束验证、observedAt 与 Duration；MC-MODEL-001、MC-VALID-001、MC-TIME-001 与 MC-SCOPE-001 按实际职责适用。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11，按本路径实际职责执行 §4.8 源码约束及最后检查。
- Required change: 声明固定 ServiceEndpointBO、精确 scope 和剩余 Duration 的 token 端口给 Root 真实 OAuth 实现。
- Verification contribution: §8 TEST-001 与独立 staging 范围核对。
- After this file: TenantIngressPublisherTokenProvider.bearer / invalidate 能作为 Step 的可复查输入。

#### File 5 — `CREATE stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressHttpsClient.java`

- Purpose: 保留 URI 作为 TLS SAN/SNI，只对控制观测固定经过验证的 peer；命名 Boot TLS bundle、固定 https/有限 HTTP 方法、有界 body+总时限、关闭代理/重定向/自动重试、证书指纹。
- Why now: Earlier entries establish the contract before the dependent code is written and verified.
- Symbols: TenantIngressHttpsClient.exchange, ResponseBO。
- Repository evidence: 新 Starter 经 Boot WebFlux 已将 Netty 1.3.8 引入 Admin compile；现工程 MCP HTTP client 演示 response 流上限。
- Dependencies and consumers: Phase 3 契约、已提交的共享 Starter cde90a7、Admin 可解析的 Reactor Netty 1.3.8；Root 总编排和本 Step 测试。
- Contract/signature changes: TenantIngressHttpsClient.exchange, ResponseBO 对应上述 §2 owning contract。
- Input/output and state mapping: 请求失败输出无敏感数据的稳定原因，状态码由上层解释；响应 HttpHeaders 和 bytes 防御性复制。
- Error and edge behavior: 请求失败输出无敏感数据的稳定原因，状态码由上层解释；响应 HttpHeaders 和 bytes 防御性复制。
- Standards impact: 使用具名注入、一次约束验证、observedAt 与 Duration；MC-MODEL-001、MC-VALID-001、MC-TIME-001 与 MC-SCOPE-001 按实际职责适用。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11，按本路径实际职责执行 §4.8 源码约束及最后检查。
- Required change: 保留 URI 作为 TLS SAN/SNI，只对控制观测固定经过验证的 peer；命名 Boot TLS bundle、固定 https/有限 HTTP 方法、有界 body+总时限、关闭代理/重定向/自动重试、证书指纹。
- Verification contribution: §8 TEST-001 与独立 staging 范围核对。
- After this file: TenantIngressHttpsClient.exchange, ResponseBO 能作为 Step 的可复查输入。

#### File 6 — `CREATE docs/egon/plan/2026-12-02-11-49-tenant-ingress-publisher-evidence.md`

- Purpose: 归档 Step 1 的计划锁与本地验证，不引用外部凭据。
- Why now: Earlier entries establish the contract before the dependent code is written and verified.
- Symbols: Step 1 evidence。
- Repository evidence: 本文件记录当前源码、dev HEAD 和精确 diff。
- Dependencies and consumers: Phase 3 契约、已提交的共享 Starter cde90a7、Admin 可解析的 Reactor Netty 1.3.8；Root 总编排和本 Step 测试。
- Contract/signature changes: Step 1 evidence 对应上述 §2 owning contract。
- Input/output and state mapping: 同一文件覆盖 Step 2 业务验证结束更新，记录两个独立 commit。
- Error and edge behavior: 同一文件覆盖 Step 2 业务验证结束更新，记录两个独立 commit。
- Standards impact: 使用具名注入、一次约束验证、observedAt 与 Duration；MC-MODEL-001、MC-VALID-001、MC-TIME-001 与 MC-SCOPE-001 按实际职责适用。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11，按本路径实际职责执行 §4.8 源码约束及最后检查。
- Required change: 归档 Step 1 的计划锁与本地验证，不引用外部凭据。
- Verification contribution: §8 TEST-001 与独立 staging 范围核对。
- After this file: Step 1 evidence 能作为 Step 的可复查输入。

- Validation working directory: 基于 Yuheng dev HEAD 的独立本地源码归档，JDK 25，独立 Maven 缓存。
- Verification command: `mvn -B -o -Daether.enhancedLocalRepository.trackingFilename=.codex-ingress-offline -Dmaven.repo.local=/private/tmp/stellar-tenant-phase4a/maven-phase4a -pl stellar-enclosure-yuheng-admin -am -Dtest=TenantIngressHttpsClientTest -Dsurefire.failIfNoSpecifiedTests=false test`。
- Expected result: 真实 loopback 受控 HTTPS 条件下正反用例全绿，各项绑定与边界通过。
- Failure returns to: 拥有单一依赖的接口或对应 step source，保留失败证据。
- Completion criteria: RED/GREEN、scope、17 Manual Checks、10 Java Rules、strict Plan 与行为已复核。
- Rollback: 只撤对应 semantic commit。配置回滚可关闭独立 publisher，未写数据。
- Commit paths: `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressHttpsClientTest.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/config/TenantIngressPublisherProperties.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/domain/dto/TenantIngressPublicationDTO.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressPublisherTokenProvider.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressHttpsClient.java`, `docs/egon/plan/2026-12-02-11-49-tenant-ingress-publisher-evidence.md`。
- Commit: `feat(ingress): add fixed publisher HTTPS transport`。

### Step 2 — 提交逐副本 ACK 和多地址真实入口证据

- Requirements: PLAN-REQ-002, PLAN-REQ-003
- Dependencies: 本计划 Step 1 与玉衡 Kubernetes Plan 已提交的固定 RenderedReleaseBO 和 EndpointInventoryBO。
- Baseline state: 旧发布和固定路由链路已存在，新增能力还未接到权限受控发布器。
- Observable outcome: 独立确认真实接收进程和精确 R/fence/digest；多个候选 Gateway 地址的实际成功和停用的实际 404 才输出天枢可接受证据。
- End state: 本地 fixture 证据可由 Root 装配复用。
- Test-first gate: Required — 未建立候选远端证据路径时旧实现无法根据实际 TLS 响应确认 READY；独立 fixture 支持错 nonce/epoch、错 issuer/JWKS/body，证明不能接受；正式实现后成功路径转绿。
- Manual Checks: `MC-ARCH-001, MC-REUSE-001, MC-DEP-001, MC-NAME-001, MC-VALID-001, MC-MODEL-001, MC-CONVERT-001, MC-LOG-001, MC-BEAN-001, MC-UTIL-001, MC-JSON-001, MC-TIME-001, MC-CONFIG-001, MC-PATTERN-001, MC-SCOPE-001, MC-TEST-001, MC-BLOCKER-001`
- Literal Rules: `Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11`
- Ordered files:

#### File 1 — `CREATE stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressReplicaAckServiceTest.java`

- Purpose: 用真实 TLS 验证 exact nonce/Pod UID/epoch/tuple、超时、处理时限扣减、ready 缺失和防证据借用。
- Why now: Earlier entries establish the contract before the dependent code is written and verified.
- Symbols: TenantIngressReplicaAckServiceTest。
- Repository evidence: 现 route/endpoint 测试能构建固定 backend 与 Pod inventory，Starter 在 loopback 覆盖同 wire。
- Dependencies and consumers: 本计划 Step 1 与玉衡 Kubernetes Plan 已提交的固定 RenderedReleaseBO 和 EndpointInventoryBO；Root 总编排和本 Step 测试。
- Contract/signature changes: TenantIngressReplicaAckServiceTest 对应上述 §2 owning contract。
- Input/output and state mapping: 通过同一服务的两个 Pod 以及错 receiver/nonce/state/revision。
- Error and edge behavior: 通过同一服务的两个 Pod 以及错 receiver/nonce/state/revision。
- Standards impact: 使用具名注入、一次约束验证、observedAt 与 Duration；MC-MODEL-001、MC-VALID-001、MC-TIME-001 与 MC-SCOPE-001 按实际职责适用。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11，按本路径实际职责执行 §4.8 源码约束及最后检查。
- Required change: 用真实 TLS 验证 exact nonce/Pod UID/epoch/tuple、超时、处理时限扣减、ready 缺失和防证据借用。
- Verification contribution: §8 TEST-002 与独立 staging 范围核对。
- After this file: TenantIngressReplicaAckServiceTest 能作为 Step 的可复查输入。

#### File 2 — `CREATE stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressProbeServiceTest.java`

- Purpose: 模拟可控 DNS 结果与真实 HTTPS 端点，验证受控目标地址不被越过、精确配置字节/nonce、OIDC endpoints 和 JWKS。
- Why now: Earlier entries establish the contract before the dependent code is written and verified.
- Symbols: TenantIngressProbeServiceTest。
- Repository evidence: 天枢 config 控制器、守柄 OIDC 和天枢 validator 规定路径、头、body。
- Dependencies and consumers: 本计划 Step 1 与玉衡 Kubernetes Plan 已提交的固定 RenderedReleaseBO 和 EndpointInventoryBO；Root 总编排和本 Step 测试。
- Contract/signature changes: TenantIngressProbeServiceTest 对应上述 §2 owning contract。
- Input/output and state mapping: 覆盖停用 true 404、不可接受 503/30x、跨地址失败、错 nonce/config/issuer/JWKS/证书。
- Error and edge behavior: 覆盖停用 true 404、不可接受 503/30x、跨地址失败、错 nonce/config/issuer/JWKS/证书。
- Standards impact: 使用具名注入、一次约束验证、observedAt 与 Duration；MC-MODEL-001、MC-VALID-001、MC-TIME-001 与 MC-SCOPE-001 按实际职责适用。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11，按本路径实际职责执行 §4.8 源码约束及最后检查。
- Required change: 模拟可控 DNS 结果与真实 HTTPS 端点，验证受控目标地址不被越过、精确配置字节/nonce、OIDC endpoints 和 JWKS。
- Verification contribution: §8 TEST-002 与独立 staging 范围核对。
- After this file: TenantIngressProbeServiceTest 能作为 Step 的可复查输入。

#### File 3 — `CREATE stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressReplicaAckService.java`

- Purpose: 每个 18128 真实接收方、各 ready Pod 走 18129 命名 TLS；进程 identity 和发起独立挑战建立 ACK；精确 tuple 和有效状态；扣减本机往返并形成最小 monotonic 截止。
- Why now: Earlier entries establish the contract before the dependent code is written and verified.
- Symbols: TenantIngressReplicaAckService.acknowledgeAll, acknowledge, AckObservationBO。
- Repository evidence: Render 提供 lease Services；库存记录 Pod UID、运行容器、地址、ready、Service UID/RV 与摘要。
- Dependencies and consumers: 本计划 Step 1 与玉衡 Kubernetes Plan 已提交的固定 RenderedReleaseBO 和 EndpointInventoryBO；Root 总编排和本 Step 测试。
- Contract/signature changes: TenantIngressReplicaAckService.acknowledgeAll, acknowledge, AckObservationBO 对应上述 §2 owning contract。
- Input/output and state mapping: 不向静态 8080 请求 ACK；ready 无覆盖、错 Host/Pod/nonce、完成时已过期即拒绝。本次 before/after identity 值供 Root 比较。
- Error and edge behavior: 不向静态 8080 请求 ACK；ready 无覆盖、错 Host/Pod/nonce、完成时已过期即拒绝。本次 before/after identity 值供 Root 比较。
- Standards impact: 使用具名注入、一次约束验证、observedAt 与 Duration；MC-MODEL-001、MC-VALID-001、MC-TIME-001 与 MC-SCOPE-001 按实际职责适用。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11，按本路径实际职责执行 §4.8 源码约束及最后检查。
- Required change: 每个 18128 真实接收方、各 ready Pod 走 18129 命名 TLS；进程 identity 和发起独立挑战建立 ACK；精确 tuple 和有效状态；扣减本机往返并形成最小 monotonic 截止。
- Verification contribution: §8 TEST-002 与独立 staging 范围核对。
- After this file: TenantIngressReplicaAckService.acknowledgeAll, acknowledge, AckObservationBO 能作为 Step 的可复查输入。

#### File 4 — `CREATE stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressProbeService.java`

- Purpose: 按 fixed routes 校验查询目标，DNS 结果精确匹配批准集合且逐地址真实 HTTPS；严格只读 Scope/nonce/短时；字节及安全响应头、issuer/native endpoints 和合法公钥验证；报告真实证据摘要。
- Why now: Earlier entries establish the contract before the dependent code is written and verified.
- Symbols: TenantIngressProbeService.probe。
- Repository evidence: 天枢 GateEvidenceValidator 需要实际地址、证书、每应用JS/404、Discovery 和 JWKS；共享 codec 对材料产生 canonical bytes。
- Dependencies and consumers: 本计划 Step 1 与玉衡 Kubernetes Plan 已提交的固定 RenderedReleaseBO 和 EndpointInventoryBO；Root 总编排和本 Step 测试。
- Contract/signature changes: TenantIngressProbeService.probe 对应上述 §2 owning contract。
- Input/output and state mapping: 停用 app/host/auth 必须404；失败不输出 PASSED。每目标和每请求有时间/并发/body界限。
- Error and edge behavior: 停用 app/host/auth 必须404；失败不输出 PASSED。每目标和每请求有时间/并发/body界限。
- Standards impact: 使用具名注入、一次约束验证、observedAt 与 Duration；MC-MODEL-001、MC-VALID-001、MC-TIME-001 与 MC-SCOPE-001 按实际职责适用。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11，按本路径实际职责执行 §4.8 源码约束及最后检查。
- Required change: 按 fixed routes 校验查询目标，DNS 结果精确匹配批准集合且逐地址真实 HTTPS；严格只读 Scope/nonce/短时；字节及安全响应头、issuer/native endpoints 和合法公钥验证；报告真实证据摘要。
- Verification contribution: §8 TEST-002 与独立 staging 范围核对。
- After this file: TenantIngressProbeService.probe 能作为 Step 的可复查输入。

#### File 5 — `MODIFY docs/egon/plan/2026-12-02-11-49-tenant-ingress-publisher-evidence.md`

- Purpose: 更新两个 Step 独立证据与源需求 final audit；保留 4B 的实际集群 acceptance 条件。
- Why now: Earlier entries establish the contract before the dependent code is written and verified.
- Symbols: Step 2 evidence。
- Repository evidence: Step 1 已提交计划，路径和验证可复核。
- Dependencies and consumers: 本计划 Step 1 与玉衡 Kubernetes Plan 已提交的固定 RenderedReleaseBO 和 EndpointInventoryBO；Root 总编排和本 Step 测试。
- Contract/signature changes: Step 2 evidence 对应上述 §2 owning contract。
- Input/output and state mapping: diff 隔离、无安装或访问真实环境。
- Error and edge behavior: diff 隔离、无安装或访问真实环境。
- Standards impact: 使用具名注入、一次约束验证、observedAt 与 Duration；MC-MODEL-001、MC-VALID-001、MC-TIME-001 与 MC-SCOPE-001 按实际职责适用。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11，按本路径实际职责执行 §4.8 源码约束及最后检查。
- Required change: 更新两个 Step 独立证据与源需求 final audit；保留 4B 的实际集群 acceptance 条件。
- Verification contribution: §8 TEST-002 与独立 staging 范围核对。
- After this file: Step 2 evidence 能作为 Step 的可复查输入。

- Validation working directory: 基于 Yuheng dev HEAD 的独立本地源码归档，JDK 25，独立 Maven 缓存。
- Verification command: `mvn -B -o -Daether.enhancedLocalRepository.trackingFilename=.codex-ingress-offline -Dmaven.repo.local=/private/tmp/stellar-tenant-phase4a/maven-phase4a -pl stellar-enclosure-yuheng-admin -am -Dtest=TenantIngressHttpsClientTest,TenantIngressReplicaAckServiceTest,TenantIngressProbeServiceTest,TenantIngressEndpointServiceTest,TenantIngressRouteRendererTest -Dsurefire.failIfNoSpecifiedTests=false test`。
- Expected result: 真实 loopback 受控 HTTPS 条件下正反用例全绿，各项绑定与边界通过。
- Failure returns to: 拥有单一依赖的接口或对应 step source，保留失败证据。
- Completion criteria: RED/GREEN、scope、17 Manual Checks、10 Java Rules、strict Plan 与行为已复核。
- Rollback: 只撤对应 semantic commit。配置回滚可关闭独立 publisher，未写数据。
- Commit paths: `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressReplicaAckServiceTest.java`, `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressProbeServiceTest.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressReplicaAckService.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressProbeService.java`, `docs/egon/plan/2026-12-02-11-49-tenant-ingress-publisher-evidence.md`。
- Commit: `feat(ingress): verify receiver and gateway publication evidence`。

### Step 3 — 补齐启用配置和权威返回 owning 边界检查

- Requirements: PLAN-REQ-001
- Dependencies: Step 1 已提交 `dba5047`，Step 2 已提交 `0eaabe2`，Root 父审指出 Authority 安全集成需要 32 MiB caller limit 及一次 Jakarta owning validation。
- Baseline state: Reactor TLS、范围安全和 lexical wire 已完成，32 MiB 调用和角色配置/语义元数据检查尚未覆盖。
- Observable outcome: 启用时完整配置可装配，拒绝缺角色、信任、scope context 和不完整权威返回；32 MiB authority 独立 budget 必须可用。
- End state: Root/Authority adapter 消费默认 DTO validation 与配置 Enabled groups；网络小响应调用者各自界限不变。
- Test-first gate: Required — 先观察 32 MiB transport caller 被旧 16 MiB transport cap 拒绝，同时非法 string revision 不被默认 DTO validation 拒绝。
- Manual Checks: `MC-ARCH-001, MC-REUSE-001, MC-DEP-001, MC-NAME-001, MC-VALID-001, MC-MODEL-001, MC-CONVERT-001, MC-LOG-001, MC-BEAN-001, MC-UTIL-001, MC-JSON-001, MC-TIME-001, MC-CONFIG-001, MC-PATTERN-001, MC-SCOPE-001, MC-TEST-001, MC-BLOCKER-001`
- Literal Rules: `Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11`
- Ordered files:

#### File 1 — `MODIFY stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressHttpsClientTest.java`

- Purpose: 先锁 32 MiB geometry、无配置默认关闭、启用分组拒不完整、wire invalid ID。
- Why now: 与 Root 启动绑定一同确认配置或共享容量的真实入口。
- Symbols: TenantIngressHttpsClientTest 的 owning boundary regression。
- Repository evidence: 当前 Step 1 只有 HTTP/strict lexical 断言，新增验证角色组与非空 head 字段。
- Dependencies and consumers: Step 1 和已提交 Step 2，Root Authority 与 Boot assembly。
- Contract/signature changes: 现有字段、方法与 wire 不变；新增已验证的要求元数据。
- Input/output and state mapping: 改动一步前观测 32 MiB cap 检查和非法 ID metadata 的 RED。
- Error and edge behavior: 改动一步前观测 32 MiB cap 检查和非法 ID metadata 的 RED。
- Standards impact: MC-VALID-001、MC-MODEL-001、MC-JSON-001、MC-CONFIG-001、MC-SCOPE-001。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11 在本文件 owning 行为和 diff 可复核。
- Required change: 先锁 32 MiB geometry、无配置默认关闭、启用分组拒不完整、wire invalid ID。
- Verification contribution: §8 TEST-004 以及原 Step 1、2 regression。
- After this file: Root 可消费既有 API 和精确目标边界。

#### File 2 — `MODIFY stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/config/TenantIngressPublisherProperties.java`

- Purpose: 将根、nested role、固定 receiver 集合、URI、完整 token context、预算加入 Jakarta owning 校验。
- Why now: 与 Root 启动绑定一同确认配置或共享容量的真实入口。
- Symbols: Enabled、Authority、Receiver validation groups。
- Repository evidence: Step 1 已集中配置，Authority 源码要复用一次 validation。
- Dependencies and consumers: Step 1 和已提交 Step 2，Root Authority 与 Boot assembly。
- Contract/signature changes: 现有字段、方法与 wire 不变；新增已验证的要求元数据。
- Input/output and state mapping: 未启用时保持默认关闭，不依赖注入 live secrets，启用时拒不完整/不合法配置。
- Error and edge behavior: 未启用时保持默认关闭，不依赖注入 live secrets，启用时拒不完整/不合法配置。
- Standards impact: MC-VALID-001、MC-MODEL-001、MC-JSON-001、MC-CONFIG-001、MC-SCOPE-001。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11 在本文件 owning 行为和 diff 可复核。
- Required change: 将根、nested role、固定 receiver 集合、URI、完整 token context、预算加入 Jakarta owning 校验。
- Verification contribution: §8 TEST-004 以及原 Step 1、2 regression。
- After this file: Root 可消费既有 API 和精确目标边界。

#### File 3 — `MODIFY stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/domain/dto/TenantIngressPublicationDTO.java`

- Purpose: 根与嵌套字段默认 Jakarta 校验，保留有效空 head、owner-ready 正在等待允许 null snapshot。
- Why now: 与 Root 启动绑定一同确认配置或共享容量的真实入口。
- Symbols: ResolveResult、CurrentTargetResult、SnapshotResult、PriorRevisionResult、ReportResult。
- Repository evidence: 当前 Tian owner 实际空 head 放全 null 和空 targets，非空结果有固定 ID/state/digest。
- Dependencies and consumers: Step 1 和已提交 Step 2，Root Authority 与 Boot assembly。
- Contract/signature changes: 现有字段、方法与 wire 不变；新增已验证的要求元数据。
- Input/output and state mapping: 字符串仍禁止 JSON number coercion，非法 wire 元数据进入拒绝路径。
- Error and edge behavior: 字符串仍禁止 JSON number coercion，非法 wire 元数据进入拒绝路径。
- Standards impact: MC-VALID-001、MC-MODEL-001、MC-JSON-001、MC-CONFIG-001、MC-SCOPE-001。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11 在本文件 owning 行为和 diff 可复核。
- Required change: 根与嵌套字段默认 Jakarta 校验，保留有效空 head、owner-ready 正在等待允许 null snapshot。
- Verification contribution: §8 TEST-004 以及原 Step 1、2 regression。
- After this file: Root 可消费既有 API 和精确目标边界。

#### File 4 — `MODIFY stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressHttpsClient.java`

- Purpose: 共享 transport 可接受显式 32 MiB 的上层 authority bound，保留 ACK/probe 调用点独立 256 KiB 和 1 MiB。
- Why now: 与 Root 启动绑定一同确认配置或共享容量的真实入口。
- Symbols: MAX_BYTES。
- Repository evidence: 现 authority 回读和 POST report 按 32 MiB 设计，原阶段独立 TLS 使用 16 MiB 总上限。
- Dependencies and consumers: Step 1 和已提交 Step 2，Root Authority 与 Boot assembly。
- Contract/signature changes: 现有字段、方法与 wire 不变；新增已验证的要求元数据。
- Input/output and state mapping: 拒高于全局 cap，TLS identity、no redirect、chunked 顺序/超时不变。
- Error and edge behavior: 拒高于全局 cap，TLS identity、no redirect、chunked 顺序/超时不变。
- Standards impact: MC-VALID-001、MC-MODEL-001、MC-JSON-001、MC-CONFIG-001、MC-SCOPE-001。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11 在本文件 owning 行为和 diff 可复核。
- Required change: 共享 transport 可接受显式 32 MiB 的上层 authority bound，保留 ACK/probe 调用点独立 256 KiB 和 1 MiB。
- Verification contribution: §8 TEST-004 以及原 Step 1、2 regression。
- After this file: Root 可消费既有 API 和精确目标边界。

#### File 5 — `MODIFY docs/egon/plan/2026-12-02-11-49-tenant-ingress-publisher-evidence.md`

- Purpose: 记录实际 RED、定向 gate 及最小修正 scope。
- Why now: 与 Root 启动绑定一同确认配置或共享容量的真实入口。
- Symbols: Step 3 corrective evidence。
- Repository evidence: Stage 1 与 2 独立提交可复核。
- Dependencies and consumers: Step 1 和已提交 Step 2，Root Authority 与 Boot assembly。
- Contract/signature changes: 现有字段、方法与 wire 不变；新增已验证的要求元数据。
- Input/output and state mapping: Root 集成所需类型字段和配置 path 不变。
- Error and edge behavior: Root 集成所需类型字段和配置 path 不变。
- Standards impact: MC-VALID-001、MC-MODEL-001、MC-JSON-001、MC-CONFIG-001、MC-SCOPE-001。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11 在本文件 owning 行为和 diff 可复核。
- Required change: 记录实际 RED、定向 gate 及最小修正 scope。
- Verification contribution: §8 TEST-004 以及原 Step 1、2 regression。
- After this file: Root 可消费既有 API 和精确目标边界。

- Validation working directory: Yuheng 独立源码归档；使用 JDK 25 和本地 Maven COW。
- Verification command: `mvn -B -o -Daether.enhancedLocalRepository.trackingFilename=.codex-ingress-offline -Dmaven.repo.local=/private/tmp/stellar-tenant-phase4a/maven-phase4a -pl stellar-enclosure-yuheng-admin -am -Dtest=TenantIngressHttpsClientTest,TenantIngressReplicaAckServiceTest,TenantIngressProbeServiceTest,TenantIngressEndpointServiceTest,TenantIngressRouteRendererTest -Dsurefire.failIfNoSpecifiedTests=false test`。
- Expected result: 新旧测试全部通过，任何错误按 owning boundary 失败。
- Failure returns to: 相关角色/响应字段或 transport owning path；保留失败证据。
- Completion criteria: RED/GREEN、严格 Plan、逐项 Java/Manual review 和精确 scoped commit。
- Rollback: 独立回退本 corrective commit；关闭 publisher 保留老入口。
- Commit paths: `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressHttpsClientTest.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/config/TenantIngressPublisherProperties.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/domain/dto/TenantIngressPublicationDTO.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressHttpsClient.java`, `docs/egon/plan/2026-12-02-11-49-tenant-ingress-publisher-evidence.md`。
- Commit: `fix(ingress): validate publisher configuration and authority wire`。

### Step 4 — 保留停用条目的固定应用列表并观察双域拒绝

- Requirements: PLAN-REQ-003
- Dependencies: Step 2 `0eaabe2`、Step 3 `f50e528`、现交付分支 `55f407f`；已接收的 Phase 0 schema 保留含 portal 的 applications，天枢 Resolve 使用原列表。
- Baseline state: 探测错误地把停用当作 applications 空集合，合法天枢停用响应在 DNS 前失败。
- Observable outcome: 合法停用条目无论保留多少已知应用，实际探测仅覆盖 app 根与 auth Discovery，二者均以无凭据的 HTTPS 404 作为证据；未知或重复应用拒绝。
- End state: 原列表继续用于天枢 scope 和 Root head 比较，启用探测沿用原材料与路径校验。
- Test-first gate: Required — 把实际 TLS fixture 的停用响应改为 Schema 合法的 portal/tianshu，观察旧探测在 DNS 前返回 TENANT_INGRESS_PROBE_INVALID。
- Manual Checks: `MC-ARCH-001, MC-REUSE-001, MC-DEP-001, MC-NAME-001, MC-VALID-001, MC-MODEL-001, MC-CONVERT-001, MC-LOG-001, MC-BEAN-001, MC-UTIL-001, MC-JSON-001, MC-TIME-001, MC-CONFIG-001, MC-PATTERN-001, MC-SCOPE-001, MC-TEST-001, MC-BLOCKER-001`
- Literal Rules: `Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11`
- Ordered files:

#### File 1 — `MODIFY stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressProbeServiceTest.java`

- Purpose: 使用天枢真实型非空 applications，要求两个路径与 404、无 bearer、无 probe header；未知和重复应用应在任何出站前失败。
- Why now: 修复已实现探测与实际原 wire 的单点差异。
- Symbols: aDisabledBindingReportsActual404WithoutCredentialOrInventedRevisionHeaders。
- Repository evidence: 已存在真实 HTTPS fixture 和启停行为断言。
- Dependencies and consumers: 现 ProbeService/CurrentTargetResult 及 Root coordinator。
- Contract/signature changes: 当前私有 DTO、owner Schema、启用 API 与调用签名保持原约定。
- Input/output and state mapping: target enabled 为 false 时返回两项负向观察证据。
- Error and edge behavior: 未知、重复或真实 HTTPS 非 404 仍拒绝；无启用凭据进入停用分支。
- Standards impact: MC-ARCH-001、MC-REUSE-001、MC-VALID-001、MC-SCOPE-001、MC-TEST-001。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11 在本次 diff 和负向用例可复核。
- Required change: 使用天枢真实型非空 applications，要求两个路径与 404、无 bearer、无 probe header；未知和重复应用应在任何出站前失败。
- Verification contribution: §8 TEST-005。
- After this file: 保持原 wire 并独立提交纠正。

#### File 2 — `MODIFY stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressProbeService.java`

- Purpose: 统一校验已知且不重复应用集合；只对启用目标校验 material 并逐应用找路径；停用只走两个原负向请求。
- Why now: 修复已实现探测与实际原 wire 的单点差异。
- Symbols: TenantIngressProbeService.observe / requireMaterial。
- Repository evidence: Schema applications 非空与 portal 对不同 enabled 状态同样成立，天枢 CurrentTargetResult 保留 document.applications。
- Dependencies and consumers: 现 ProbeService/CurrentTargetResult 及 Root coordinator。
- Contract/signature changes: 当前私有 DTO、owner Schema、启用 API 与调用签名保持原约定。
- Input/output and state mapping: target enabled 为 false 时返回两项负向观察证据。
- Error and edge behavior: 未知、重复或真实 HTTPS 非 404 仍拒绝；无启用凭据进入停用分支。
- Standards impact: MC-ARCH-001、MC-REUSE-001、MC-VALID-001、MC-SCOPE-001、MC-TEST-001。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11 在本次 diff 和负向用例可复核。
- Required change: 统一校验已知且不重复应用集合；只对启用目标校验 material 并逐应用找路径；停用只走两个原负向请求。
- Verification contribution: §8 TEST-005。
- After this file: 保持原 wire 并独立提交纠正。

#### File 3 — `MODIFY docs/egon/plan/2026-12-02-11-49-tenant-ingress-publisher-evidence.md`

- Purpose: 记录行为 RED/GREEN、精确 three paths 及后续 4B 环境条件。
- Why now: 修复已实现探测与实际原 wire 的单点差异。
- Symbols: Step 4 evidence。
- Repository evidence: Step 2/3 已独立提交并保留原 ownership。
- Dependencies and consumers: 现 ProbeService/CurrentTargetResult 及 Root coordinator。
- Contract/signature changes: 当前私有 DTO、owner Schema、启用 API 与调用签名保持原约定。
- Input/output and state mapping: target enabled 为 false 时返回两项负向观察证据。
- Error and edge behavior: 未知、重复或真实 HTTPS 非 404 仍拒绝；无启用凭据进入停用分支。
- Standards impact: MC-ARCH-001、MC-REUSE-001、MC-VALID-001、MC-SCOPE-001、MC-TEST-001。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11 在本次 diff 和负向用例可复核。
- Required change: 记录行为 RED/GREEN、精确 three paths 及后续 4B 环境条件。
- Verification contribution: §8 TEST-005。
- After this file: 保持原 wire 并独立提交纠正。

- Validation working directory: `55f407f` 的纯本机源码归档，JDK 25 与现有隔离 Maven。
- Verification command: `mvn -B -o -Daether.enhancedLocalRepository.trackingFilename=.codex-ingress-offline -Dmaven.repo.local=/private/tmp/stellar-tenant-phase4a/maven-phase4a -pl stellar-enclosure-yuheng-admin -am -Dtest=TenantIngressProbeServiceTest,TenantIngressHttpsClientTest,TenantIngressReplicaAckServiceTest -Dsurefire.failIfNoSpecifiedTests=false test`。
- Expected result: RED 后定向测试全绿，两个真实负向 HTTPS 路径均验证。
- Failure returns to: 独立 ProbeService 或其本机 fixture。
- Completion criteria: strict Plan 通过，scope 三个精确路径，旧 scope 和传输边界保持；离线验证全部通过。
- Rollback: 回退本次独立 ProbeService 纠正提交；没有持久化写入。
- Commit paths: `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressProbeServiceTest.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressProbeService.java`, `docs/egon/plan/2026-12-02-11-49-tenant-ingress-publisher-evidence.md`。
- Commit: `fix(ingress): probe disabled bindings with retained applications`。

### Step 5 — 闭合取证服务生成构造器的 Spring 注入规范

- Requirements: PLAN-REQ-001, PLAN-REQ-002, PLAN-REQ-003
- Dependencies: `04233d6` 已提交；现 `TenantIngressPublisherConfiguration` 的精确具名 Bean 参数；仓内 `lombok.config` 已复制 Qualifier。
- Baseline state: 两个业务服务具名 Bean 使用五参手写构造器，缺少强制生成构造器上的显式注入标记与参数限定。
- Observable outcome: 各类生成唯一五参 public Autowired constructor，参数逐一保留稳定 Qualifier；同类型歧义可解析，坏 Gateway 地址仍启动拒绝。
- End state: 调用签名和业务取证行为一致；本地测试额外端口和 resolver 构造不参与 Spring 注入。
- Test-first gate: Required — 用 reflection 检查两个现有 public 五参构造器上显式 Autowired 和五个 Qualifier，观察旧行为失配。
- Manual Checks: `MC-ARCH-001, MC-REUSE-001, MC-DEP-001, MC-NAME-001, MC-VALID-001, MC-MODEL-001, MC-CONVERT-001, MC-LOG-001, MC-BEAN-001, MC-UTIL-001, MC-JSON-001, MC-TIME-001, MC-CONFIG-001, MC-PATTERN-001, MC-SCOPE-001, MC-TEST-001, MC-BLOCKER-001`
- Literal Rules: `Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11`
- Ordered files:

#### File 1 — `MODIFY stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressProbeServiceTest.java`

- Purpose: 验证显式注入、完整限定、测试备用构造不参与 DI；隔离 Spring 真装配、坏配置、原 TLS 回归。
- Why now: 完成最终 MC-BEAN-001 与 Rule 4 审查。
- Symbols: generatedInjectionConstructorsPinEveryDependency, springRunsProbeConfigurationValidation。
- Repository evidence: 实际五参构造器与额外测试构造器按反射区分。
- Dependencies and consumers: 原两个具名 Bean、Root coordinator 及实际 HTTPS fixtures。
- Contract/signature changes: 五参公开类型和包内测试构造调用方式稳定。
- Input/output and state mapping: 构造注入 final 依赖，初始化保留 strict mapper/codec 和允许地址约束。
- Error and edge behavior: 非法 Gateway 配置仍启动拒绝；测试备用构造不参与注入。
- Standards impact: MC-BEAN-001、MC-VALID-001、MC-SCOPE-001、MC-TEST-001。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11 按 source diff 和验证门禁复核。
- Required change: 验证显式注入、完整限定、测试备用构造不参与 DI；隔离 Spring 真装配、坏配置、原 TLS 回归。
- Verification contribution: §8 TEST-006。
- After this file: scope 独立，可按既有计划与最终审查继续。

#### File 2 — `MODIFY stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressReplicaAckService.java`

- Purpose: 使用 Lombok 与复制 Qualifier，五个 final 依赖，原本严格 Jackson 派生；保留 fixture 的端口分支。
- Why now: 完成最终 MC-BEAN-001 与 Rule 4 审查。
- Symbols: TenantIngressReplicaAckService。
- Repository evidence: 现手写 public 五参适配，同时 fixture 接受实际本机端口。
- Dependencies and consumers: 原两个具名 Bean、Root coordinator 及实际 HTTPS fixtures。
- Contract/signature changes: 五参公开类型和包内测试构造调用方式稳定。
- Input/output and state mapping: 构造注入 final 依赖，初始化保留 strict mapper/codec 和允许地址约束。
- Error and edge behavior: 非法 Gateway 配置仍启动拒绝；测试备用构造不参与注入。
- Standards impact: MC-BEAN-001、MC-VALID-001、MC-SCOPE-001、MC-TEST-001。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11 按 source diff 和验证门禁复核。
- Required change: 使用 Lombok 与复制 Qualifier，五个 final 依赖，原本严格 Jackson 派生；保留 fixture 的端口分支。
- Verification contribution: §8 TEST-006。
- After this file: scope 独立，可按既有计划与最终审查继续。

#### File 3 — `MODIFY stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressProbeService.java`

- Purpose: 用 Lombok 与复制 Qualifier，五个 final 依赖，Spring 初始化时完成原派生和验证；额外 fixture 的端口、resolver 传入依旧独立。
- Why now: 完成最终 MC-BEAN-001 与 Rule 4 审查。
- Symbols: TenantIngressProbeService。
- Repository evidence: 现手写 public 五参，同时在构造检查请求预算和获准实际地址。
- Dependencies and consumers: 原两个具名 Bean、Root coordinator 及实际 HTTPS fixtures。
- Contract/signature changes: 五参公开类型和包内测试构造调用方式稳定。
- Input/output and state mapping: 构造注入 final 依赖，初始化保留 strict mapper/codec 和允许地址约束。
- Error and edge behavior: 非法 Gateway 配置仍启动拒绝；测试备用构造不参与注入。
- Standards impact: MC-BEAN-001、MC-VALID-001、MC-SCOPE-001、MC-TEST-001。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11 按 source diff 和验证门禁复核。
- Required change: 用 Lombok 与复制 Qualifier，五个 final 依赖，Spring 初始化时完成原派生和验证；额外 fixture 的端口、resolver 传入依旧独立。
- Verification contribution: §8 TEST-006。
- After this file: scope 独立，可按既有计划与最终审查继续。

#### File 4 — `MODIFY docs/egon/plan/2026-12-02-11-49-tenant-ingress-publisher-evidence.md`

- Purpose: 记录实际 RED/GREEN，单独提交，保留 Phase 4B 现场验证范围。
- Why now: 完成最终 MC-BEAN-001 与 Rule 4 审查。
- Symbols: Step 5 evidence。
- Repository evidence: Step 4 范围和 Spring 名称已可复核。
- Dependencies and consumers: 原两个具名 Bean、Root coordinator 及实际 HTTPS fixtures。
- Contract/signature changes: 五参公开类型和包内测试构造调用方式稳定。
- Input/output and state mapping: 构造注入 final 依赖，初始化保留 strict mapper/codec 和允许地址约束。
- Error and edge behavior: 非法 Gateway 配置仍启动拒绝；测试备用构造不参与注入。
- Standards impact: MC-BEAN-001、MC-VALID-001、MC-SCOPE-001、MC-TEST-001。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11 按 source diff 和验证门禁复核。
- Required change: 记录实际 RED/GREEN，单独提交，保留 Phase 4B 现场验证范围。
- Verification contribution: §8 TEST-006。
- After this file: scope 独立，可按既有计划与最终审查继续。

- Validation working directory: `04233d6` 的独立源码归档，JDK 25 与隔离 Maven COW。
- Verification command: `mvn -B -o -Daether.enhancedLocalRepository.trackingFilename=.codex-ingress-offline -Dmaven.repo.local=/private/tmp/stellar-tenant-phase4a/maven-phase4a -pl stellar-enclosure-yuheng-admin -am -Dtest=TenantIngressProbeServiceTest,TenantIngressReplicaAckServiceTest,TenantIngressHttpsClientTest -Dsurefire.failIfNoSpecifiedTests=false test`。
- Expected result: Scoped Spring 构造和两条真实 TLS 业务回归全部通过。
- Failure returns to: service 构造生成或生命周期 owning path；保留日志。
- Completion criteria: 明确 RED 和 GREEN，strict Plan 与精确阶段提交。
- Rollback: 回退这一规范纠正提交，原取证契约与数据库状态保持。
- Commit paths: `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressProbeServiceTest.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressReplicaAckService.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressProbeService.java`, `docs/egon/plan/2026-12-02-11-49-tenant-ingress-publisher-evidence.md`。
- Commit: `fix(ingress): generate qualified evidence service injection`。

## 8. Test, Validation, and Quality Gates

| Test | Command / method | Objective proof |
| --- | --- | --- |
| TEST-001 | TenantIngressHttpsClientTest 与真实本地证书。 | URL hostname/SAN 及指定 peer 独立，对错误 CA、SAN、重定向、timeout 和超限 body 故障。 |
| TEST-002 | TenantIngressReplicaAckServiceTest、TenantIngressProbeServiceTest 和原 Route/Endpoint regressions。 | 精确 ACK 和实际 DNS/TLS/HTTP证据，错误 nonce/epoch/JS/issuer/JWKS/状态拒绝。 |
| TEST-003 | strict Plan、`git diff --cached --check` 和 exact paths，比较原 Maven JAR checksum。 | Scope/受控环境约束。 |

| TEST-004 | 32 MiB transport caller、Spring Boot enabled/endpoint groups 和 Authority DTO semantic metadata。 | 正确空 head、普通非空结构与启用配置通过；无效字段关闭。 |

| TEST-005 | 停用 DNS/HTTPS fixture 与启用、ACK、限流回归。 | retained approved applications 不妨碍双域真实 404；未知/重复和非 404 拒绝。 |

| TEST-006 | 取证服务生成字节码构造反射、实际 Spring 生命周期、原本机 HTTPS 套件。 | 五参 Autowired 与精确 Qualifier，备用构造不注入；坏配置不启动。 |

## 9. Migration, Compatibility, Rollout, and Rollback

独立 publisher 默认关闭，无 SQL、镜像、RBAC、cluster 或 remote refs 原地操作。只有后续受审部署下发真实 DNS、证书挂载、publisher 身份和策略。普通 URL publisher 沿用已有 transport 和行为。

## 10. Requirement-to-Step Traceability Matrix

| Requirement | Step | Check |
| --- | --- | --- |
| PLAN-REQ-001 | 1, 3, 5 | TEST-001, TEST-003, TEST-004, TEST-006 |
| PLAN-REQ-002 | 2, 5 | TEST-002, TEST-003, TEST-006 |
| PLAN-REQ-003 | 2, 4, 5 | TEST-002, TEST-003, TEST-005, TEST-006 |

## 11. Risks, Blockers, and User Decisions

4B 验证真实 Kube endpoints、授权身份、Gateway DNS 与双域证书，发布协调必须在报告前复核当前 head/attempt、库存和 monotonic ACK。当前客户能力和固定本机夹具已在授权范围内。

## 12. Review and Acceptance

### 12.5 Blocking Manual Check

| Check ID | Applicability | Status | Evidence | Finding | Required action/exception |
| --- | --- | --- | --- | --- | --- |
| MC-ARCH-001 | Applicable | PASS | 传统 Admin 传输与 service，证据查询与 authority CAS 分工。 | Plan scope checked | None |
| MC-REUSE-001 | Applicable | PASS | 复用共享 codec/DTO、Boot SSL、Netty、固定 renderer 与 Endpoint inventory。 | Plan scope checked | None |
| MC-DEP-001 | Applicable | PASS | isolated Maven dependency:tree 已显示 1.3.8 compile，POM 无变更。 | Plan scope checked | None |
| MC-NAME-001 | Applicable | PASS | 配置、DTO、BO、TokenProvider 和业务读服务按职责。 | Plan scope checked | None |
| MC-VALID-001 | Applicable | PASS | 受信配置、exact response 字段与 signer/shape 一次校验；无任意 Host/URI。 | Plan scope checked | None |
| MC-MODEL-001 | Applicable | PASS | Lombok 绑定配置、不可变 DTO/证据和 defensively copied bytes。 | Plan scope checked | None |
| MC-CONVERT-001 | Not applicable | N/A | 没有持久、通用层间 converter；只有 owning wire 与独立证据。 | Plan scope checked | None |
| MC-LOG-001 | Applicable | PASS | 类型与既定错误码记录，无认证头、证书私钥或 payload。 | Plan scope checked | None |
| MC-BEAN-001 | Applicable | PASS | Root 声明显式具名 Bean，构造器注入，当前路径无 profile 自动发现。 | Plan scope checked | None |
| MC-UTIL-001 | Applicable | PASS | JDK hash/bytes/time/SSL、Netty、Spring。 | Plan scope checked | None |
| MC-JSON-001 | Applicable | PASS | 实际 owner wire 类型、可控 Jackson、枚举稳定名称、拒额外与重复。 | Plan scope checked | None |
| MC-TIME-001 | Applicable | PASS | Challenge 为 UTC instant，ACK 和总预算用同进程单调测量。 | Plan scope checked | None |
| MC-CONFIG-001 | Applicable | PASS | 单一默认关闭 namespace，无 profile 专有文件。 | Plan scope checked | None |
| MC-PATTERN-001 | Applicable | PASS | 远端传输和 ACK/probe 的 read adapters 独立，从固定配置取 capability。 | Plan scope checked | None |
| MC-SCOPE-001 | Applicable | PASS | 每 Step staged exact paths，既有普通 URL publisher 与 cluster 无触碰。 | Plan scope checked | None |
| MC-TEST-001 | Applicable | PASS | 各 Step 前后实际回归、loopback TLS、timeout 和伪证据负向。 | Plan scope checked | None |
| MC-BLOCKER-001 | Applicable | PASS | 远端实际配置由 4B 接续；本阶段真实受控 HTTPS 和运行契约可验证。 | Plan scope checked | None |

#### Step 1 execution evidence

| Check | Evidence |
| --- | --- |
| RED | `consumer-step1-red.log` records a real DNS-only SAN certificate failing the baseline literal-IP HTTPS request with `No subject alternative names matching IP address 127.0.0.1`. |
| GREEN | `consumer-step1-final.log` records 4 passed, zero failures/errors/skips. The fixed IP preserves virtual host and strict SAN/CA before any HTTP traffic. HTTPS fixture also covers a real 302, byte cap, slow streaming time cap, and credential-free failure. |
| Contract | `TenantIngressPublicationDTO.strictMapper` rejects numeric IDs, extra, duplicate and trailing fields. Wire enums expose fixed codes. All bodies and resulting headers are defensively copied. `TenantIngressPublisherProperties` defaults disabled. |
| Runtime limits | Netty fresh connections are bound to one peer without retries, redirects, proxy or decompression. The only non-pinned peer path is the deployment-fixed authority URI. |
| Local evidence | `/private/tmp/stellar-tenant-phase4a/consumer-step1-red.log` and `/private/tmp/stellar-tenant-phase4a/consumer-step1-final.log`; existing Netty 1.3.8 was verified on Yuheng Admin compile dependency tree. |

#### Step 2 execution evidence

| Check | Evidence |
| --- | --- |
| Baseline | Fixed Kubernetes Route and Endpoint implementation commit `109464d`; Step 1 transport commit `dba5047`. |
| RED | `consumer-step2-red.log` shows the valid TLS transport returned HTTP 200 to both fake ACK and fake OIDC discovery, and both semantic rejection assertions failed. |
| GREEN | `consumer-step2-green.log`: 21 tests passed, zero failure/error/skip. Four ACK and five probe cases exercised actual loopback HTTPS. The other 12 cases covered the shared client, Endpoint inventory and fixed Route renderer. |
| ACK | One real request coalesces two frozen targets on one observed replica. Nonce/receiver/Pod identity, process UUID, known tuple exactness, positive fresh TTL, missing readiness, inconsistent incarnations, 401 invalidation and previous-proof non-reuse are checked. |
| Probe | Actual Gateway-path request fixture verifies exact challenge echo, safe JS, Discovery, JWKS, disabled HTTP 404, wrong DNS membership, reaching a required IP, redirects and 401. Test-injected DNS sets isolate evidence checking from deployment DNS. Actual DNS authority and Kubernetes/certificate acceptance remain in Phase 4B. |
| Scope and compatibility | Per-Step exact paths, strict Plan, `git diff --cached --check`. Consumer remains read-only, no cluster or real identity changes. |

#### Step 3 execution evidence

| Check | Evidence |
| --- | --- |
| Baseline and RED | `0eaabe2` rejected the required 32 MiB request envelope and returned zero violations for an incompletely enabled publisher, as reproduced in `consumer-step3-red.log`. |
| GREEN | `consumer-step3-green.log` records 24 passed with no failures/errors/skips. A real TLS call accepts an explicit 32 MiB upper bound and rejects values beyond it. Other network paths retain their smaller caller-selected caps and continue passing. |
| Configuration contract | Root owning `Enabled` cascades to exact `Authority` and `Receiver` roles. Regression verified complete configuration, missing receiver, role-specific URL and Host, inconsistent TENANT/PLATFORM identity, and out-of-range request duration. |
| Authority shape | Default Jakarta validation covers nullable empty head, complete nonempty head, cascading tenant and snapshot validation and fixed control state. The test detects invalid `revision` and nested `targets[0].fence`. Existing strict Jackson tests cover lexical wire handling. |
| Runtime boundary | Real deployment DNS, CA, OAuth, Cilium, Kubelet and five candidate receiver endpoints remain for separate Phase 4B. |

#### Step 4 execution evidence

| Check | Evidence |
| --- | --- |
| RED | On `55f407f`, the fixture with `enabled=false` and retained `portal,tianshu` produced `TENANT_INGRESS_PROBE_INVALID` before outbound probing. Log `consumer-disabled-red.log`. |
| GREEN | `consumer-disabled-green.log` records 17 focused cases passed, with no failures/errors/skips. The repaired disabled fixture sees exactly two HTTPS requests, app root and auth Discovery, each returning 404 without Authorization or any candidate challenge headers. Unknown or duplicate applications reach neither DNS nor HTTPS. |
| Scope | Shared known/unique application validation also applies to enabled targets, and only enabled targets exercise snapshot/config/OIDC success. No TLS or ACK behavior, wire model, persistence, or deployment scope changes. |

#### Step 5 execution evidence

| Check | Evidence |
| --- | --- |
| RED | `consumer-injection-red.log` on baseline `04233d6` reports zero annotated constructors where the required public five-argument injection constructor is expected. |
| GREEN | `consumer-injection-green.log` records 19 passing with no failure, error or skip. Reflection finds each generated public five-argument constructor as the only `@Autowired` constructor and all five named qualifiers. The package test constructor has no injection annotation. |
| Lifecycle | A real Spring context starts both named business services with two Clock candidates and the correct named one. The context with duplicate Gateway addresses fails during Probe's `@PostConstruct` with `TENANT_INGRESS_PROBE_INVALID`. Actual loopback TLS ACK/probe cases also pass. |
| Scope | Exact four existing paths. Rule 4 and MC-BEAN-001 closed using source `@RequiredArgsConstructor`, immutable injected fields, repository `lombok.config` and generated parameter reflection. No Root config, dependencies, wire, deployment or persistence edits. |

### 12.6 Final verdict

PASS — Ready for user review
