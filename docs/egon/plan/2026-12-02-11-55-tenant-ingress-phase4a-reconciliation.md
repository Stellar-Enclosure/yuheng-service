# Phase 4A 玉衡入口持续对账与天枢回执闭环

| Field | Value |
| --- | --- |
| Document | 2026-12-02-11-55-tenant-ingress-phase4a-reconciliation.md |
| Template Version | 6 |
| Status | Review |
| Created | 2026-12-02 11:55 America/Puerto_Rico |
| Updated | 2026-12-02 12:10 America/Puerto_Rico |
| Owner | Parent tenant ingress delivery |
| Repository | yuheng-service |
| Scope | 固定权威SERVICE适配、Gate管线、历史排空和独立非web进程 |
| Source Requirement | 用户批准Phase3，当前只授权Phase4A源码、本机依赖和隔离验证，要求持续ACK/真实探测/回执/退役闭环 |
| Baseline Revision | 109464d3fe0afeb0cb4c83dbaa67204f507ec83b，dev；接收端cde90a7；网络先决提交在各Step锁定时记录 |
| Implements Spec | [入口契约](../../../../platform-deploy/docs/egon/spec/2026-12-02-tenant-ingress-phase0/contract.md) |
| Spec Status | Approved — Phase 1–3 交付已批准；当前仅授权 Phase 4A 源码、本机依赖与隔离验证，Phase 4B 未授权 |
| Spec Revision | 2026-12-02 11:25 America/Puerto_Rico，Phase4A用户授权和实施附录 |
| Effective Specs | [入口契约](../../../../platform-deploy/docs/egon/spec/2026-12-02-tenant-ingress-phase0/contract.md), [4A实施协议](../../../../platform-deploy/docs/egon/spec/2026-12-02-tenant-ingress-phase4a/contract.md) |
| Depends On Plans | [固定K8s适配器](2026-12-02-11-25-tenant-ingress-kubernetes.md), [真实TLS和副本证据](2026-12-02-11-49-tenant-ingress-publisher-evidence.md) |
| Supersedes | None |
| Superseded By | None |
| Related Plans | [天枢权威](../../../../tianshu-service/docs/egon/plan/2026-12-02-11-25-tenant-ingress-phase4a-authority.md), [接收端ACK](../../../../tianquan-shoubing-service/docs/egon/plans/2026-12-02-11-27-tenant-ingress-phase4a-receiver.md) |

## 1. Summary

两个独立步骤先接通严格权威与固定SERVICE身份，再装配完整发布/探测/回执/历史排空管线。源码只写本Plan精确文件，本仓库不新增持久化或业务Event。运行真值仍由天枢PRIMARY、实际K8s对象、实际Pod ACK和真实HTTPS拨测分别拥有，不能用事件或本地变量伪造完成。

## 2. Target Spec and Effective Design

主契约§2、§4.2、§6/7和4A实施附录§1–6，映射用户4A第1–3项。普通URL发行、旧overlay/前端、既有SERVICE资源与用户授权边界保持。步骤由父任务审阅，用户已经明确授权4A实施，不把本Plan审阅当作新增阶段审批。完整内部wire以天枢当前DdcTenantIngressRoutePublicationDTO与共享接收端wire为准。

只有已受信的当前desired query可创建release能力。所有成功目标必须源于同一个current change/R/attempt/fence/digest，before/after实际EndpointSlice及主容器代次保持、Route精确收敛、实际probe匹配并在最终批量ACK有效期内。任何旧hint触发也重新读权威；丢hint靠有界周期对账修复。部分失败保存所有目标原因，不隐式重跑已失败业务版本，必须沿现UI retry新attempt。

正常兼容历史R先确认Route不再引用，再STOP_RENEWAL；重新观察已提交REVOKED起本机monotonic18秒并同时满足主库drainNotBefore，再请求RETIRE。停用/应用移除的Route撤销使用同一双门禁。实例与authority任一变化使当期证据无效；进程重启重新等待，不能读wall-clock跳变缩短等待。task SUCCESS后漂移以OBSERVE失败回执保留原成功历史，精确head/attempt的UI重试可恢复同R。

## 3. Effective Requirements and Acceptance

| Requirement | Source Spec section | Expected behavior | Observable acceptance |
| --- | --- | --- | --- |
| PLAN-REQ-001 | 4A§2/4、P4A-03/04 | 固定控制身份、窄HTTPS authority与严格真实材料。 | 精确请求/应答/错误类，实际TLS、错issuer/数字ID/摘要/旧响应拒绝。 |
| PLAN-REQ-002 | 4A§1–4、P4A-02–05 | 逐副本ACK先切Route，后真实探测再终结当前完整head。 | 缺ACK零attach、并发重启阻断、探测错不SUCCESS，全量通过真实report结构。 |
| PLAN-REQ-003 | 4A§2.2/5、P4A-05/06 | UI retry、成功后持续对账、旧版本双时钟排空和退役。 | 当前FAILED不自动成功；OBSERVE新失败；旧attempt/head/R不写，18s前不撤不退。 |
| PLAN-REQ-004 | 用户4A边界、P4A-07/08 | 源码本机隔离，独立非web无DB写角色，旧入口完整。 | 小Spring上下文无DataSource/普通writer，主Maven旧artifact与保护文件保持，本地精确提交。 |

## 4. Implementation Strategy and Dependency Order

Step1依赖网络Step1的稳定DTO/HTTPS/TokenProvider提交；Step2依赖网络Step2与K8s adapter已提交后再开始。Owner仓库的SQL和网络安全各自有真实隔离测试，本管线通过真实类型和受控依赖的决定性时序验证，然后用实际TLS authority及完整窄Spring上下文验证接线。独立代理路径不与本Plan重叠，同仓HEAD变化在锁Step时对账。

### 4.5 Spec Simplicity and Implementation-necessity Audit

| Spec element | Spec necessity verdict/section | Current repository evidence | Direct/reuse alternative | Interaction/implementation cost | Plan decision |
| --- | --- | --- | --- | --- | --- |
| Authority适配 | Required4A§2 | 天枢已有固定read/report，HTTP owner client已有SDK范式 | 复用新共享TLS和单一wire，不建RPC模块 | 两个固定POST | Implement |
| 持续管线 | Required4A§1–5 | K8s和ACK/probe组件已各自有边界 | 单一有界管线和现owner回执，不加SQL/队列/状态机引擎 | 一在途批次，按能力合并查副本 | Implement |
| 独立运行角色 | Required4A§6 | 普通publisher依赖DB/Outbox/动态URL inventory | 保留该role，新的小Spring上下文只导入必要Boot配置 | 明确新子命令，无新模块 | Implement |

### 4.6 Change-unit Dependency Matrix

| Change unit | Requirements | Proof/RED point | Prerequisites | Step |
| --- | --- | --- | --- | --- |
| Authority和SERVICE | PLAN-REQ-001 | 正常authorityfixture在stub因未实现返回503 | 网络Step1提交、固定Tianwire | Step1 |
| 完整Gate及进程装配 | PLAN-REQ-002,PLAN-REQ-003,PLAN-REQ-004 | 有效ACK/探测不能驱动stub至成功，或独立context缺门槛 | Step1、K8s和网络Step2提交 | Step2 |

### 4.7 Java, Spring, and Egon-COLA Implementation Standards

| Concern | Current repository evidence | Effective Spec decision | Planned implementation consequence | Owning Steps/checks |
| --- | --- | --- | --- | --- |
| Traditional architecture | 原Admin service/config/bootstrap，K8s独立适配 | 保留三层，没有新DDD/application模块 | 所有源文件仍在Admin的该业务包 | 每Step MC-ARCH-001 |
| Reuse | IdpServiceOAuth2Client、ValidationUtils、Jackson2、SslBundles、现Outbox owner | 新publisher不持久任何业务数据/事件 | 不加POM或数据库，只调用真实owner | 每Step MC-DEP-001 |
| Modeling/validation | network唯一wire records、配置Lombok | input按owning edge一次校验，状态按owner事实守卫 | records复制集合；手工只做领域状态不变式 | 每Step MC-VALID-001 |
| Beans/time | 现lombok.config复制Qualifier/Value | 明确命名bean、RequiredArgsConstructor/Autowired、Clock/nanoTime | 有界资源，safe日志，UTC与单调分离 | 每Step MC-BEAN-001/MC-TIME-001 |

| Need | Candidates inspected | Exact evidence | Fit/gap | Decision | Added dependency/custom code | Owning Step/check |
| --- | --- | --- | --- | --- | --- | --- |
| OAuth/HTTP | TianWorker、Idp SDK、新HttpsClient | boundedSDK与受保护credential projection实际接口 | 足够 | Reuse | 窄应用adapter，不加坐标 | Step1 MC-REUSE-001 |
| DDL/Outbox | Tian current authority | 业务最终事实由同PRIMARY报告提交 | 本进程无数据写，不需要第二runner或Outbox | Reuse远端owner | None | Step2 MC-ARCH-001 |
| Spring启动 | Boot已有Jackson2/Validation/SslAutoConfiguration | 原Admin默认扫描会创建普通发行角色 | 显式导入小上下文 | Implement启动边界 | 不加依赖 | Step2 MC-CONFIG-001 |

### 4.8 User-mandated Java Rule Implementation Matrix

| Literal rule | Spec source | Repository evidence | Exact files and order | Implementation obligations | Validation gate | Steps | Status/blocker |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Rule 1 | 4A§1–6 | 源码复用表及§7逐文件 | §5/§7 | 语义Service/Client/Application/Result，复用唯一wire类型不建重复层 | §8实测及独立检查 | 1/2 | PASS |
| Rule 2 | 4A§1–6 | 源码复用表及§7逐文件 | §5/§7 | HTTP权威响应owningClient一次严格Jackson/Jakarta，配置启用时一次验证；内部只守状态 | §8实测及独立检查 | 1/2 | PASS |
| Rule 3 | 4A§1–6 | 源码复用表及§7逐文件 | §5/§7 | immutable记录不持mutable任务；依赖Lombok，模型投影不旁路MapStruct；无PO转换 | §8实测及独立检查 | 1/2 | PASS |
| Rule 4 | 4A§1–6 | 源码复用表及§7逐文件 | §5/§7 | Slf4j、stable namedBeans、final与RequiredArgsConstructor(onConstructor_=Autowired)、Qualifier明确复制 | §8实测及独立检查 | 1/2 | PASS |
| Rule 5 | 4A§1–6 | 源码复用表及§7逐文件 | §5/§7 | JDK/Spring/已批准Egon与网络组件，不新增库/POM | §8实测及独立检查 | 1/2 | PASS |
| Rule 6 | 4A§1–6 | 源码复用表及§7逐文件 | §5/§7 | BootJackson2，ID/R/fence字符串，report显式固定码与精确错误/UTC | §8实测及独立检查 | 1/2 | PASS |
| Rule 7 | 4A§1–6 | 源码复用表及§7逐文件 | §5/§7 | 新角色外部单一properties结构，原Admin/local/publisher profiles不改 | §8实测及独立检查 | 1/2 | PASS |
| Rule 9 | 4A§1–6 | 源码复用表及§7逐文件 | §5/§7 | 实际管线/策略ports和阶段守卫，简单字段检查直接保持 | §8实测及独立检查 | 1/2 | PASS |
| Rule 10 | 4A§1–6 | 源码复用表及§7逐文件 | §5/§7 | InstantUTCZ、Duration和nanoTime；18s重启重等，无OS时区权威 | §8实测及独立检查 | 1/2 | PASS |
| Rule 11 | 4A§1–6 | 源码复用表及§7逐文件 | §5/§7 | 既有Admin三层，业务命令经Tian受管MP/现Outboxowner；本地无新DB/event | §8实测及独立检查 | 1/2 | PASS |

### 4.9 Time semantics and conversion contract

Time contract: Required

| Time ID | Fields/symbols | Semantics | Java/runtime type | Storage policy | Wire policy | Business zone source | Display zone source | Boundary / DST rules | Precision / Clock | Compatibility | Verification |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| TIME-001 | authority/probe/ACK observedAt,report时刻 | Occurred instant | Instant | Not persisted | UTC Z | UTC，不用日历运算 | 本地回执，无UI转换 | report≤10s、probe≤60s且final ACK有效，最大2s未来漂移 | injectedUTCClock和字段原precision | Tian用PRIMARY复核；原协议不变 | Step 1 TEST-001; Step 2 TEST-002 |
| TIME-002 | drainElapsed,batchBudget,ACKexpiry | Duration | Duration/nanoTime | Not persisted | Internal | Not applicable: elapsed time不依赖时区 | Not applicable: 不显示日历 | 已提交REVOKED首次观察起18s；进程重启重等；不可从响应到达延lease | injectedLongSupplier，保守舍入毫秒 | 主库18s下界仍由owner独立核对 | Step 2 TEST-002 |

## 5. Change File Tree

- CREATE `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressAuthorityClientTest.java` — Step 1
- CREATE `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressPublisherServiceTokensTest.java` — Step 1
- CREATE `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressPublisherServiceTokens.java` — Step 1
- CREATE `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressAuthorityClient.java` — Step 1
- CREATE `docs/egon/plan/2026-12-02-11-55-tenant-ingress-phase4a-reconciliation.md` — Step 1
- CREATE `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressReconcilerTest.java` — Step 2
- CREATE `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/config/TenantIngressPublisherConfigurationTest.java` — Step 2
- CREATE `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/converter/TenantIngressRouteEvidenceConverter.java` — Step 2
- CREATE `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressReconciler.java` — Step 2
- CREATE `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/config/TenantIngressPublisherConfiguration.java` — Step 2
- CREATE `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/bootstrap/TenantIngressPublisherApplication.java` — Step 2
- MODIFY `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/bootstrap/GatewayAdminApplication.java` — Step 2

## 6. Prerequisites, Constraints, and Plan Clarifications

新私有Starter来自本轮独立COW Maven `/private/tmp/stellar-tenant-phase4a/maven-phase4a`，JAR SHA-256 `bccccdec3e7ec0947e6f520296338bcd68ca036d2b182afd6de5e3beed884f5c`，主缓存原Phase3 jar保持。JDK25、现离线插件和classpath；所有验证以归档提交再覆盖Step精确文件的隔离树运行，禁止共享target并发。无远端依赖下载，没有任何真实环境调用。root新增类型只消费已验证权限port；初始管理员、peer CIDR、CA/Secret/实际元组由4B注入，不硬编码。

专用角色只在精确CLI分支启动，不通过application-publisher.yml继承普通URL角色。独立config name为tenant-entry-publisher，读取4B挂载配置；没有默认投影文件或隐式endpoint。修改root源需要既有owner校验时优先使用现工具和fixture，不创建未决scripts/work脚本。本Step测试是各业务永久JUnit suite，非一次性独立harness。

## 7. Ordered File-by-file Implementation Steps

### Step 1 — 接通严格权威与固定SERVICE身份

- Requirements: PLAN-REQ-001
- Dependencies: 网络Step1提交及当前已接受Tianwire；锁定本仓最新HEAD。
- Baseline state: RED由网络Step 1提交 `dba5047ee2f23f173fad4a53992d40119c01acf0` 归档；GREEN前置固定在 `f50e528988e9c07089bc05402198519f5f133f25`，各归档只覆盖本Step文件。
- Observable outcome: 固定HTTPS authority与SERVICE维度完整，错误数据不成为可信current。
- End state: 精确路径经本节的全部行为和手工规则验证后独立本地提交。
- Test-first gate: Required。先测试，再提供最小可编译stub让目标断言因缺行为RED，后最小GREEN；不用编译错误/缺fixture当RED。
- Manual Checks: MC-ARCH-001, MC-REUSE-001, MC-DEP-001, MC-NAME-001, MC-VALID-001, MC-MODEL-001, MC-CONVERT-001, MC-LOG-001, MC-BEAN-001, MC-UTIL-001, MC-JSON-001, MC-TIME-001, MC-CONFIG-001, MC-PATTERN-001, MC-SCOPE-001, MC-TEST-001, MC-BLOCKER-001
- Literal Rules: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11
- Ordered files:

#### File 1 — `CREATE stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressAuthorityClientTest.java`

- Purpose: 固定真实HTTPS权威读取与报告关联。
- Symbols: `TenantIngressAuthorityClientTest`。
- Repository evidence: 现GatewayKubernetesClientTest真实TLS fixture；Tian新实际DdcTenantIngressRoutePublicationDTO和同PRIMARY报告测试。
- Dependencies and consumers: Root权威client和shared HTTPS transport/TokenProvider。
- Why now: 先建立该项明确失败断言。
- Contract/signature changes: resolve/read真实loopbackTLS，错误scope/status/contenttype/unknown/重复/数字ID/摘要/旧响应拒绝，report echo/idempotent/409处理。
- Input/output and state mapping: 取固定配置与真实外部协议/当前head，输出不可变当前事实或安全错误，不写本地DB。
- Error and edge behavior: 未知/缺失/超限/过期/错caller或当前head变更fail closed；无重定向/降级/DB副作用，旧默认入口不变。
- Required change: resolve/read真实loopbackTLS，错误scope/status/contenttype/unknown/重复/数字ID/摘要/旧响应拒绝，report echo/idempotent/409处理。
- Standards impact: MC-ARCH-001, MC-REUSE-001, MC-DEP-001, MC-NAME-001, MC-VALID-001, MC-MODEL-001, MC-LOG-001, MC-BEAN-001, MC-UTIL-001, MC-JSON-001, MC-TIME-001, MC-CONFIG-001, MC-PATTERN-001, MC-SCOPE-001, MC-TEST-001；原三层、命名、Jakarta单边界、immutable records、BootJackson、具名Lombok注入、受控时间及无额外依赖。测试不假称跨进程环境接受。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11；按§4.8逐项执行，Rule11总适用，不能以通过测试豁免模型/命名或注入。
- Verification contribution: TEST-001 验证上述行为，不重复以本地渲染当实际外部拨测。
- After this file: 该责任形成可复查的阶段输出，下一文件无需发明跨服务协议。

#### File 2 — `CREATE stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressPublisherServiceTokensTest.java`

- Purpose: 固定投影身份及scope生命周期。
- Symbols: `TenantIngressPublisherServiceTokensTest`。
- Repository evidence: 现Tian Worker显式构建IdpServiceOAuth2Client；同库已有固定token key与projection tests。
- Dependencies and consumers: Root OAuth adapter和publisher properties。
- Why now: 先建立该项明确失败断言。
- Contract/signature changes: 以真实IdpServiceTokenRequest/ServiceAuthorizationKey固定配置，拒绝非配置endpoint/错issuer；authorizeBounded/invalidateBounded预算与scope精确，用户目标ID不能替代控制身份。
- Input/output and state mapping: 取固定配置与真实外部协议/当前head，输出不可变当前事实或安全错误，不写本地DB。
- Error and edge behavior: 未知/缺失/超限/过期/错caller或当前head变更fail closed；无重定向/降级/DB副作用，旧默认入口不变。
- Required change: 以真实IdpServiceTokenRequest/ServiceAuthorizationKey固定配置，拒绝非配置endpoint/错issuer；authorizeBounded/invalidateBounded预算与scope精确，用户目标ID不能替代控制身份。
- Standards impact: MC-ARCH-001, MC-REUSE-001, MC-DEP-001, MC-NAME-001, MC-VALID-001, MC-MODEL-001, MC-LOG-001, MC-BEAN-001, MC-UTIL-001, MC-JSON-001, MC-TIME-001, MC-CONFIG-001, MC-PATTERN-001, MC-SCOPE-001, MC-TEST-001；原三层、命名、Jakarta单边界、immutable records、BootJackson、具名Lombok注入、受控时间及无额外依赖。测试不假称跨进程环境接受。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11；按§4.8逐项执行，Rule11总适用，不能以通过测试豁免模型/命名或注入。
- Verification contribution: TEST-001 验证上述行为，不重复以本地渲染当实际外部拨测。
- After this file: 该责任形成可复查的阶段输出，下一文件无需发明跨服务协议。

#### File 3 — `CREATE stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressPublisherServiceTokens.java`

- Purpose: 通过原OAuth SDK取得固定SERVICE凭证。
- Symbols: `TenantIngressPublisherServiceTokens.bearer/invalidate`。
- Repository evidence: IdpServiceOAuth2Client.authorizeBounded/invalidateBounded和原Tian HttpDdcTenantIngressProvisioningClient。
- Dependencies and consumers: Root配置组装，Authority/ACK/Probe clients。
- Why now: 前置公开类型及本Step测试已锁，完成这一责任供后续管线消费。
- Contract/signature changes: 实现TenantIngressPublisherTokenProvider的bearer/invalidate；仅使用已验证配置ServiceEndpointBO和四个固定scope，绑定registration/app/audience/context/controlTenant；使用authorizationKey核实issuer，网络预算来自调用者。
- Input/output and state mapping: 取固定配置与真实外部协议/当前head，输出不可变当前事实或安全错误，不写本地DB。
- Error and edge behavior: 未知/缺失/超限/过期/错caller或当前head变更fail closed；无重定向/降级/DB副作用，旧默认入口不变。
- Required change: 实现TenantIngressPublisherTokenProvider的bearer/invalidate；仅使用已验证配置ServiceEndpointBO和四个固定scope，绑定registration/app/audience/context/controlTenant；使用authorizationKey核实issuer，网络预算来自调用者。
- Standards impact: MC-ARCH-001, MC-REUSE-001, MC-DEP-001, MC-NAME-001, MC-VALID-001, MC-MODEL-001, MC-LOG-001, MC-BEAN-001, MC-UTIL-001, MC-JSON-001, MC-TIME-001, MC-CONFIG-001, MC-PATTERN-001, MC-SCOPE-001, MC-TEST-001；原三层、命名、Jakarta单边界、immutable records、BootJackson、具名Lombok注入、受控时间及无额外依赖。测试不假称跨进程环境接受。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11；按§4.8逐项执行，Rule11总适用，不能以通过测试豁免模型/命名或注入。
- Verification contribution: TEST-001 验证上述行为，不重复以本地渲染当实际外部拨测。
- After this file: 该责任形成可复查的阶段输出，下一文件无需发明跨服务协议。

#### File 4 — `CREATE stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressAuthorityClient.java`

- Purpose: 固定天枢HTTPS权威和回执端口。
- Symbols: `TenantIngressAuthorityClient.resolve/report/AuthorityException`。
- Repository evidence: 现HTTP owner client绑定issuer和budget；Tian RoutePublicationDTO为唯一owner契约。
- Dependencies and consumers: Reconciler依赖；服务只外呼不写DB。
- Why now: 前置公开类型及本Step测试已锁，完成这一责任供后续管线消费。
- Contract/signature changes: resolve发送空JSON到配置精确路径；严格读取全部当前目标/完整材料并核对codec digest/身份/host/R，report只到同origin精确report路径，核对返回reportId/action状态；固定无重定向的shared TLS transport、32MiB/5s上界、UTC/ID类型、当前schema、401失效和409可辨认失败。
- Input/output and state mapping: 取固定配置与真实外部协议/当前head，输出不可变当前事实或安全错误，不写本地DB。
- Error and edge behavior: 未知/缺失/超限/过期/错caller或当前head变更fail closed；无重定向/降级/DB副作用，旧默认入口不变。
- Required change: resolve发送空JSON到配置精确路径；严格读取全部当前目标/完整材料并核对codec digest/身份/host/R，report只到同origin精确report路径，核对返回reportId/action状态；固定无重定向的shared TLS transport、32MiB/5s上界、UTC/ID类型、当前schema、401失效和409可辨认失败。
- Standards impact: MC-ARCH-001, MC-REUSE-001, MC-DEP-001, MC-NAME-001, MC-VALID-001, MC-MODEL-001, MC-LOG-001, MC-BEAN-001, MC-UTIL-001, MC-JSON-001, MC-TIME-001, MC-CONFIG-001, MC-PATTERN-001, MC-SCOPE-001, MC-TEST-001；原三层、命名、Jakarta单边界、immutable records、BootJackson、具名Lombok注入、受控时间及无额外依赖。测试不假称跨进程环境接受。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11；按§4.8逐项执行，Rule11总适用，不能以通过测试豁免模型/命名或注入。
- Verification contribution: TEST-001 验证上述行为，不重复以本地渲染当实际外部拨测。
- After this file: 该责任形成可复查的阶段输出，下一文件无需发明跨服务协议。

#### File 5 — `CREATE docs/egon/plan/2026-12-02-11-55-tenant-ingress-phase4a-reconciliation.md`

- Purpose: 冻结执行范围和逐步实测。
- Symbols: `本Plan`。
- Repository evidence: EGON v6和已批准4A实施附录。
- Dependencies and consumers: 本地review、执行和最终Spec audit。
- Why now: 前置公开类型及本Step测试已锁，完成这一责任供后续管线消费。
- Contract/signature changes: 记录两步精确路径、必要协议澄清、真实失败/通过、独立17MC与10Rule和本地提交，不将本阶段等同4B。
- Input/output and state mapping: 取固定配置与真实外部协议/当前head，输出不可变当前事实或安全错误，不写本地DB。
- Error and edge behavior: 未知/缺失/超限/过期/错caller或当前head变更fail closed；无重定向/降级/DB副作用，旧默认入口不变。
- Required change: 记录两步精确路径、必要协议澄清、真实失败/通过、独立17MC与10Rule和本地提交，不将本阶段等同4B。
- Standards impact: MC-ARCH-001, MC-REUSE-001, MC-DEP-001, MC-NAME-001, MC-VALID-001, MC-MODEL-001, MC-LOG-001, MC-BEAN-001, MC-UTIL-001, MC-JSON-001, MC-TIME-001, MC-CONFIG-001, MC-PATTERN-001, MC-SCOPE-001, MC-TEST-001；原三层、命名、Jakarta单边界、immutable records、BootJackson、具名Lombok注入、受控时间及无额外依赖。测试不假称跨进程环境接受。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11；按§4.8逐项执行，Rule11总适用，不能以通过测试豁免模型/命名或注入。
- Verification contribution: TEST-004 验证上述行为，不重复以本地渲染当实际外部拨测。
- After this file: 该责任形成可复查的阶段输出，下一文件无需发明跨服务协议。

- Validation working directory: 隔离yuheng-service归档根。
- Verification command: `mvn -B -o -Dmaven.repo.local=/private/tmp/stellar-tenant-phase4a/maven-phase4a -Daether.enhancedLocalRepository.trackingFilename=.codex-ingress-offline -pl stellar-enclosure-yuheng-admin -am -Dtest=TenantIngressAuthorityClientTest,TenantIngressPublisherServiceTokensTest -Dsurefire.failIfNoSpecifiedTests=false test`。
- Expected result: 定向类全部实际执行、0失败/错误/跳过；真TLS或Spring注入证据与测试边界一致。
- Failure returns to: 当前owning文件或明确先决组件，保持Step In Progress。
- Completion criteria: 正/负及失败路径、17MC/10Rule、strictPlan和git diff --check逐项通过，原保护状态不变。
- Rollback: 仅本步骤源码回退；实际Route撤销/DDL/恢复仍受4B授权和单调排空规则。
- Commit paths: `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressAuthorityClientTest.java`, `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressPublisherServiceTokensTest.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressPublisherServiceTokens.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressAuthorityClient.java`, `docs/egon/plan/2026-12-02-11-55-tenant-ingress-phase4a-reconciliation.md`。
- Commit: `feat(ingress): bind publisher authority to projected service identity`。

#### Step 1 执行证据

- 真实 TLS 回归复用原 `TlsFixtureBO` 在 loopback 上生成 CA/SAN 并运行 HTTPS。RED 在可编译最小 stub 上实际跑了 8 项，4 项断言失败、3 项业务错误、0 跳过。缺少真实 resolve/report 与令牌绑定产生预期失败。
- 冻结 `f50e528988e9c07089bc05402198519f5f133f25` 精确归档后，五个类（两个本Step类及 HTTPS、ACK、Probe 关联类）总计 25 项通过，0 失败、0 错误、0 跳过。主 Maven 的 Phase 3 Starter SHA-256 复算为 `043f57f2a1a608230dedc327c692d4d2653a0075ff4a9969b13413adf6c391b4`。
- 两个自有验证类在候选执行 9 项，0 失败、0 错误、0 跳过。正路径核对固定请求路径、有效 TLS、当前材料及摘要、相同 reportId 重送；负路径验证数字ID、重复或未知字段、尾随JSON、错误时区、陈旧时刻、材料与Host/摘要不符、返回类型与报文不符、reportId不符和409分类。401按确切请求scope失效且当前请求不重放。
- 令牌实际调用维度使用 SDK 的 `IdpServiceTokenRequest`。隔离SDK模拟器核对 registration、app、issuer、audience、TENANT/PLATFORM、控制租户和单一scope。启动路径读取投影绑定版本及授权键，验证精确issuer；测试未请求真实令牌。天枢权威只使用 TENANT 控制上下文，接收方使用逐项核准的配置上下文。
- Step 2 的具名Bean使用 `TenantIngressPublisherServiceTokens(IdpServiceOAuth2Client, TenantIngressPublisherProperties)` 与 `TenantIngressAuthorityClient(TenantIngressPublisherProperties, TenantIngressHttpsClient, TenantIngressPublisherTokenProvider, ObjectMapper, Clock, ValidationUtils)`。固定API为 `verifyConfiguration()`、`resolve(Duration)` 和 `report(ReportCommand, Duration)`，对账可读取 `AuthorityException.status()/code()`。

| Check | Step 1 result and evidence |
| --- | --- |
| MC-ARCH-001 | PASS，现Admin业务包内的两个client通过私有端口消费远端权威。 |
| MC-REUSE-001 | PASS，复用共用HTTPS、Starter OAuth与材料codec。 |
| MC-DEP-001 | PASS，五路径范围无POM及依赖变更。 |
| MC-NAME-001 | PASS，按照职责使用AuthorityClient、PublisherServiceTokens和受控异常。 |
| MC-VALID-001 | PASS，strict DTO、Jakarta一次验证及真实状态元组核对。 |
| MC-MODEL-001 | PASS，共用不可变DTO及安全副本，授权键使用既有SDK值对象。 |
| MC-CONVERT-001 | N/A，直接使用共用JSON DTO与共享codec。 |
| MC-LOG-001 | PASS，诊断仅异常类型和固定安全码。 |
| MC-BEAN-001 | PASS，具名发放给Step 2，依赖为final并使用Lombok与Qualifier。 |
| MC-UTIL-001 | PASS，JDK和已有组件。 |
| MC-JSON-001 | PASS，单一wire、精确字段和JSON UTF-8，类型及大小失败路径实测。 |
| MC-TIME-001 | PASS，UTC Z、注入Clock和一个单调5秒上界贯穿授权与请求。 |
| MC-CONFIG-001 | PASS，沿用Phase 4A的固定配置对象和既有投影密钥。 |
| MC-PATTERN-001 | PASS，两个端口责任独立，状态归档由天枢拥有。 |
| MC-SCOPE-001 | PASS，精确五路径，原配置和数据由外部所有者保持。 |
| MC-TEST-001 | PASS，隔离RED/GREEN实际执行，所选路径没有跳过。 |
| MC-BLOCKER-001 | PASS，网络依赖已锁且实际验证。 |

| Rule | Step 1 independent evidence |
| --- | --- |
| Rule 1 | PASS，命名按现有Service/Client与不可变Result边界。 |
| Rule 2 | PASS，DTO标准验证与业务元组检查位于权威拥有的适配端。 |
| Rule 3 | PASS，复用不可变wire和SDK对象，当前阶段无实体。 |
| Rule 4 | PASS，Slf4j、final、带Autowired的Lombok构造、明确Qualifier与具名配置边界。 |
| Rule 5 | PASS，沿用Java/Spring/Egon SDK与已有transport。 |
| Rule 6 | PASS，固定字符串码、强类型ID、枚举和UTC字段。 |
| Rule 7 | PASS，沿用单一启用配置，现profiles保持。 |
| Rule 9 | PASS，OAuth供给端和权威读写适配职责分离，藉严格元组防陈旧响应。 |
| Rule 10 | PASS，Instant/Duration与单调调用截止时间。 |
| Rule 11 | PASS，现有Admin层次，真实持久化留给天枢PRIMARY。 |

### Step 2 — 持续发布Gate、排空与独立进程

- Execution state: Committed（本节随本Step精确源码提交；完整SHA由交付索引保存，避免提交自身SHA自引用）；baseline `55f407f6237b748fe76fc19c0be0da0999efb66f`，Step 1 已提交，网络 `f50e5289` 与 K8s `109464d3` 已提交；进入时本仓工作区干净。
- Intent-preserving detail: 副本库存以相同全部模板的 union 前后各读取一次；初始和最终 ACK 按物理 Pod 合并，进程映射必须完全相等，报告前重查最终 ACK 单调有效性。应用移除的 entry/portal 更新同样需排空，缺 ACK 时独立旧子 Route 仍可在双排空后撤销。历史六槽允许未收到 controller condition 的 observedGeneration 为空，但外来/读取失败/形状错误不构成无引用证明。DB 排空比较 fresh PRIMARY `issuedAt` 与 `drainNotBefore`，本地另等 18 秒；不是 publisher wall clock。
- Review-driven refinement: 初轮实现后6项决定性RED复现合法停用apps、最后authority读取耗尽ACK、history旧Route观测重盖时间、跨版本物理REVOKED排空起点、外来Route冲突不能UI retry。原需求不变：Route渲染仅使用effective enabled apps，原wire apps留作身份比较；每次history副作用前重读六槽并以本地monotonic10秒约束观测年龄，实际POST前重查最终ACK；所有REVOKED prior满足最终排空，Route撤销另外按本head失效版本守卫；确定的ownership冲突回写完整FAILED逐项回执。必要单向Route模型投影新增上述一个Converter路径（本仓现依赖足够）。上游网络停用探测corrective `04233d6c`已提交，最终归档包含该先决。
- Failure observation refinement: 第二轮2项实际RED证明，FAILED/OBSERVE也不能将authority往返前的旧Route事实重盖为新时间。确定Route冲突在报告前重新取六槽并重新判断；每个报告都强制在最后authority读后执行显式monotonic freshness gate，移除无gate的报告重载。正常等待则保留PUBLISHING，不用陈旧证据制造持久FAILED。
- Scheduling detail: 一个在途管线、一个有界调度器及有限 probe pool；预算在每个外呼/每次授权副作用前后检查，单次 K8s 操作沿已验证超时和分页上界。超时后不能签发任何 Route 写许可或成功回执。启动调度由精确独立 CLI 在 Spring 容器就绪后显式执行；窄上下文测试不触发环境调用。

- Requirements: PLAN-REQ-002, PLAN-REQ-003, PLAN-REQ-004
- Dependencies: 本Plan Step1、K8s与网络Step2提交，真实Tian报告与Starter已隔离验证。
- Baseline state: Step锁时记录实际HEAD、他人已提交路径及原protected状态，未有本Step目标行为。
- Observable outcome: 缺任何Gate不写成功，全部证据通过终结当前head；历史可安全退休，独立角色不会扫描普通Admin。
- End state: 精确路径经本节的全部行为和手工规则验证后独立本地提交。
- Test-first gate: Required。先测试，再提供最小可编译stub让目标断言因缺行为RED，后最小GREEN；不用编译错误/缺fixture当RED。
- Manual Checks: MC-ARCH-001, MC-REUSE-001, MC-DEP-001, MC-NAME-001, MC-VALID-001, MC-MODEL-001, MC-CONVERT-001, MC-LOG-001, MC-BEAN-001, MC-UTIL-001, MC-JSON-001, MC-TIME-001, MC-CONFIG-001, MC-PATTERN-001, MC-SCOPE-001, MC-TEST-001, MC-BLOCKER-001
- Literal Rules: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11
- Ordered files:

#### File 1 — `CREATE stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressReconcilerTest.java`

- Purpose: 验证控制链和故障交错。
- Symbols: `TenantIngressReconcilerTest`。
- Repository evidence: routes Plan的真实CAS/库存测试与Tian同PRIMARY状态机测试。
- Dependencies and consumers: 根管线调用顺序与正确端口责任。
- Why now: 先建立该项明确失败断言。
- Contract/signature changes: 真实Renderer结合可控制的authority/K8s/Endpoint/ACK/probe边界，缺ACK零attach、迟到查询/旧attempt/fence不写、探测失败回写FAILED、全目标新鲜才SUCCESS、before/after容器变化阻断；本地monotonic18s与主库drainNotBefore双守卫、正常旧R无引用后STOP/RETIRE、重启重新等；覆盖100目标批量ACK。
- Input/output and state mapping: 所有query/ACK/Route/probe属于同一head/attempt，失败保留真实原因，终态由远端owner原子提交；时间不自续租。
- Error and edge behavior: 未知/缺失/超限/过期/错caller或当前head变更fail closed；无重定向/降级/DB副作用，旧默认入口不变。
- Required change: 真实Renderer结合可控制的authority/K8s/Endpoint/ACK/probe边界，缺ACK零attach、迟到查询/旧attempt/fence不写、探测失败回写FAILED、全目标新鲜才SUCCESS、before/after容器变化阻断；本地monotonic18s与主库drainNotBefore双守卫、正常旧R无引用后STOP/RETIRE、重启重新等；覆盖100目标批量ACK。
- Standards impact: MC-ARCH-001, MC-REUSE-001, MC-DEP-001, MC-NAME-001, MC-VALID-001, MC-MODEL-001, MC-LOG-001, MC-BEAN-001, MC-UTIL-001, MC-JSON-001, MC-TIME-001, MC-CONFIG-001, MC-PATTERN-001, MC-SCOPE-001, MC-TEST-001；原三层、命名、Jakarta单边界、immutable records、BootJackson、具名Lombok注入、受控时间及无额外依赖。测试不假称跨进程环境接受。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11；按§4.8逐项执行，Rule11总适用，不能以通过测试豁免模型/命名或注入。
- Verification contribution: TEST-002 验证上述行为，不重复以本地渲染当实际外部拨测。
- After this file: 该责任形成可复查的阶段输出，下一文件无需发明跨服务协议。

#### File 2 — `CREATE stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/config/TenantIngressPublisherConfigurationTest.java`

- Purpose: 证明独立非web进程与配置/凭证闭环。
- Symbols: `TenantIngressPublisherConfigurationTest`。
- Repository evidence: 现GatewayUrlExposurePublisherConfiguration独立角色/guard；TianWorker已显式绑定受保护projection。
- Dependencies and consumers: 独立配置和现boot入口。
- Why now: 先建立该项明确失败断言。
- Contract/signature changes: 真实Spring窄上下文检查需要显式启用和投影、issuer/key匹配、TLS Bundle/参数缺失拒绝；无DataSource/Controller/普通publisher writer/Outbox worker；普通Admin不创建新writer；核对现main分支只在精确子命令启动。
- Input/output and state mapping: 所有query/ACK/Route/probe属于同一head/attempt，失败保留真实原因，终态由远端owner原子提交；时间不自续租。
- Error and edge behavior: 未知/缺失/超限/过期/错caller或当前head变更fail closed；无重定向/降级/DB副作用，旧默认入口不变。
- Required change: 真实Spring窄上下文检查需要显式启用和投影、issuer/key匹配、TLS Bundle/参数缺失拒绝；无DataSource/Controller/普通publisher writer/Outbox worker；普通Admin不创建新writer；核对现main分支只在精确子命令启动。
- Standards impact: MC-ARCH-001, MC-REUSE-001, MC-DEP-001, MC-NAME-001, MC-VALID-001, MC-MODEL-001, MC-LOG-001, MC-BEAN-001, MC-UTIL-001, MC-JSON-001, MC-TIME-001, MC-CONFIG-001, MC-PATTERN-001, MC-SCOPE-001, MC-TEST-001；原三层、命名、Jakarta单边界、immutable records、BootJackson、具名Lombok注入、受控时间及无额外依赖。测试不假称跨进程环境接受。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11；按§4.8逐项执行，Rule11总适用，不能以通过测试豁免模型/命名或注入。
- Verification contribution: TEST-003 验证上述行为，不重复以本地渲染当实际外部拨测。
- After this file: 该责任形成可复查的阶段输出，下一文件无需发明跨服务协议。

#### File 3 — `CREATE stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/converter/TenantIngressRouteEvidenceConverter.java`

- Purpose: 将已验证Route事实投影为唯一回执wire，消除手工模型转换。
- Symbols: `TenantIngressRouteEvidenceConverter.toTarget`。
- Repository evidence: 现Admin的MapStruct1.6.3及BaseForwardConverter，GatewayUrlExposureViewConverter已有相同单向投影惯例。
- Dependencies and consumers: 只依赖同业务RouteEvidenceBO和RouteEvidenceDTO；Reconciler通过现Mappers工厂使用生成器结果。
- Why now: 测试已先锁定完整回执，组装前提供必要模型投影。
- Contract/signature changes: 新增一个单向Mapper接口，无REST/DTO或依赖变化。
- Input/output and state mapping: 长整型R/fence精确字符串、null保持null；observedGeneration仅使用两个控制条件一致时的值。
- Error and edge behavior: 显式unmappedTarget ERROR，空对象/未观察条件不能伪造当前代次。
- Required change: MapStruct接口继承Egon BaseForwardConverter，消费其生成实现，无手工setter或JSON映射。
- Standards impact: MC-CONVERT-001 改 Applicable；MC-MODEL/JSON/REUSE及Rule3以现组件及生成源码关闭。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11；MapStruct接口不是受管具体业务Bean，不增加注入构造。
- Verification contribution: TEST-002的完整回执和缺controller generation/超JS安全整型的投影断言，以及生成源码复核。
- After this file: 管线只组合已生成的Route投影与真实ACK/probe证据。

#### File 4 — `CREATE stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressReconciler.java`

- Purpose: 协调从权威到真实Gate再到回执。
- Symbols: `TenantIngressReconciler.reconcile/start/close/ReconcileResult`。
- Repository evidence: Renderer/KubernetesService/EndpointService源于已提交109464d；ACK/probe port与Tian三个阶段负责各自证据。
- Dependencies and consumers: Scheduler→各窄port，唯一业务写经Tian报告；不新建DB/队列/通用runner。
- Why now: 前置公开类型及本Step测试已锁，完成这一责任供后续管线消费。
- Contract/signature changes: 单在途有界周期管线：读当前head、READY与能力渲染、union实例库存、批量ACK、逐路由freshAuthority和UID/RV写、真实公开探测、库存/Route/当前head重验、最终批量ACK后report。FAILED必须显式UI retry；SUCCESS持续对账退化OBSERVE，正常不制造重复成功。历史按已提交REVOKED首次本地nanoTime及DB18s双门禁，再撤/退役，Map容量有界且重启重等。所有外呼不处SQL事务。
- Input/output and state mapping: 所有query/ACK/Route/probe属于同一head/attempt，失败保留真实原因，终态由远端owner原子提交；时间不自续租。
- Error and edge behavior: 未知/缺失/超限/过期/错caller或当前head变更fail closed；无重定向/降级/DB副作用，旧默认入口不变。
- Required change: 单在途有界周期管线：读当前head、READY与能力渲染、union实例库存、批量ACK、逐路由freshAuthority和UID/RV写、真实公开探测、库存/Route/当前head重验、最终批量ACK后report。FAILED必须显式UI retry；SUCCESS持续对账退化OBSERVE，正常不制造重复成功。历史按已提交REVOKED首次本地nanoTime及DB18s双门禁，再撤/退役，Map容量有界且重启重等。所有外呼不处SQL事务。
- Standards impact: MC-ARCH-001, MC-REUSE-001, MC-DEP-001, MC-NAME-001, MC-VALID-001, MC-MODEL-001, MC-LOG-001, MC-BEAN-001, MC-UTIL-001, MC-JSON-001, MC-TIME-001, MC-CONFIG-001, MC-PATTERN-001, MC-SCOPE-001, MC-TEST-001；原三层、命名、Jakarta单边界、immutable records、BootJackson、具名Lombok注入、受控时间及无额外依赖。测试不假称跨进程环境接受。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11；按§4.8逐项执行，Rule11总适用，不能以通过测试豁免模型/命名或注入。
- Verification contribution: TEST-002 验证上述行为，不重复以本地渲染当实际外部拨测。
- After this file: 该责任形成可复查的阶段输出，下一文件无需发明跨服务协议。

#### File 5 — `CREATE stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/config/TenantIngressPublisherConfiguration.java`

- Purpose: 装配独立权限受限的发布进程。
- Symbols: `TenantIngressPublisherConfiguration`。
- Repository evidence: Tian DdcTenantIngressWorkerConfiguration:投影授权构建，原URL publisher明确耦合DB/Outbox且不能直接共用。
- Dependencies and consumers: Spring独立入口消费同一受控properties；所有operator值外部注入。
- Why now: 前置公开类型及本Step测试已锁，完成这一责任供后续管线消费。
- Contract/signature changes: 只在tenant-entry-publisher角色且非Web上下文启用，明确命名Jackson2/Validation/SslBundles/Clock/nanoTime/bounded executors；复用Tian Worker的projected registrations+transport binding+IdpServiceOAuth2Client原API，检查全部固定scope issuer/audience；仅配置声明的专用SA/API与固定Renderer scope构造K8s writer，串联Root和已验证adapter，不扫描Admin/MP/普通Outbox。
- Input/output and state mapping: 所有query/ACK/Route/probe属于同一head/attempt，失败保留真实原因，终态由远端owner原子提交；时间不自续租。
- Error and edge behavior: 未知/缺失/超限/过期/错caller或当前head变更fail closed；无重定向/降级/DB副作用，旧默认入口不变。
- Required change: 只在tenant-entry-publisher角色且非Web上下文启用，明确命名Jackson2/Validation/SslBundles/Clock/nanoTime/bounded executors；复用Tian Worker的projected registrations+transport binding+IdpServiceOAuth2Client原API，检查全部固定scope issuer/audience；仅配置声明的专用SA/API与固定Renderer scope构造K8s writer，串联Root和已验证adapter，不扫描Admin/MP/普通Outbox。
- Standards impact: MC-ARCH-001, MC-REUSE-001, MC-DEP-001, MC-NAME-001, MC-VALID-001, MC-MODEL-001, MC-LOG-001, MC-BEAN-001, MC-UTIL-001, MC-JSON-001, MC-TIME-001, MC-CONFIG-001, MC-PATTERN-001, MC-SCOPE-001, MC-TEST-001；原三层、命名、Jakarta单边界、immutable records、BootJackson、具名Lombok注入、受控时间及无额外依赖。测试不假称跨进程环境接受。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11；按§4.8逐项执行，Rule11总适用，不能以通过测试豁免模型/命名或注入。
- Verification contribution: TEST-003 验证上述行为，不重复以本地渲染当实际外部拨测。
- After this file: 该责任形成可复查的阶段输出，下一文件无需发明跨服务协议。

#### File 6 — `CREATE stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/bootstrap/TenantIngressPublisherApplication.java`

- Purpose: 启动不扫描管理后端的应用。
- Symbols: `TenantIngressPublisherApplication.run`。
- Repository evidence: Boot mainClass已固定GatewayAdminApplication，独立publisher role是已有进程约定。
- Dependencies and consumers: 现GatewayAdminApplication.main调用，配置文件由4B mount。
- Why now: 前置公开类型及本Step测试已锁，完成这一责任供后续管线消费。
- Contract/signature changes: 精确子命令由现main委派，SpringApplication只载上述配置，显式WebApplicationType.NONE和tenant-entry-publisher附加profile、独立config name；不加载Admin application本体，不运行迁移或发布镜像。
- Input/output and state mapping: 所有query/ACK/Route/probe属于同一head/attempt，失败保留真实原因，终态由远端owner原子提交；时间不自续租。
- Error and edge behavior: 未知/缺失/超限/过期/错caller或当前head变更fail closed；无重定向/降级/DB副作用，旧默认入口不变。
- Required change: 精确子命令由现main委派，SpringApplication只载上述配置，显式WebApplicationType.NONE和tenant-entry-publisher附加profile、独立config name；不加载Admin application本体，不运行迁移或发布镜像。
- Standards impact: MC-ARCH-001, MC-REUSE-001, MC-DEP-001, MC-NAME-001, MC-VALID-001, MC-MODEL-001, MC-LOG-001, MC-BEAN-001, MC-UTIL-001, MC-JSON-001, MC-TIME-001, MC-CONFIG-001, MC-PATTERN-001, MC-SCOPE-001, MC-TEST-001；原三层、命名、Jakarta单边界、immutable records、BootJackson、具名Lombok注入、受控时间及无额外依赖。测试不假称跨进程环境接受。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11；按§4.8逐项执行，Rule11总适用，不能以通过测试豁免模型/命名或注入。
- Verification contribution: TEST-003 验证上述行为，不重复以本地渲染当实际外部拨测。
- After this file: 该责任形成可复查的阶段输出，下一文件无需发明跨服务协议。

#### File 7 — `MODIFY stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/bootstrap/GatewayAdminApplication.java`

- Purpose: 保持旧主入口并接通显式新角色。
- Symbols: `GatewayAdminApplication.main`。
- Repository evidence: 当前main有migrate-only显式CLI且常规SpringBootApplication扫描所有Admin。
- Dependencies and consumers: 旧命令/服务入口、新私有publisher role。
- Why now: 前置公开类型及本Step测试已锁，完成这一责任供后续管线消费。
- Contract/signature changes: 保留migrate-only和原Admin行为，新增仅args[0]精确tenant-entry-publisher分支，将剩余args交给独立小应用；不改变Maven mainClass或rootdefaultprofile。
- Input/output and state mapping: 所有query/ACK/Route/probe属于同一head/attempt，失败保留真实原因，终态由远端owner原子提交；时间不自续租。
- Error and edge behavior: 未知/缺失/超限/过期/错caller或当前head变更fail closed；无重定向/降级/DB副作用，旧默认入口不变。
- Required change: 保留migrate-only和原Admin行为，新增仅args[0]精确tenant-entry-publisher分支，将剩余args交给独立小应用；不改变Maven mainClass或rootdefaultprofile。
- Standards impact: MC-ARCH-001, MC-REUSE-001, MC-DEP-001, MC-NAME-001, MC-VALID-001, MC-MODEL-001, MC-LOG-001, MC-BEAN-001, MC-UTIL-001, MC-JSON-001, MC-TIME-001, MC-CONFIG-001, MC-PATTERN-001, MC-SCOPE-001, MC-TEST-001；原三层、命名、Jakarta单边界、immutable records、BootJackson、具名Lombok注入、受控时间及无额外依赖。测试不假称跨进程环境接受。
- Literal rule enforcement: Rule 1, Rule 2, Rule 3, Rule 4, Rule 5, Rule 6, Rule 7, Rule 9, Rule 10, Rule 11；按§4.8逐项执行，Rule11总适用，不能以通过测试豁免模型/命名或注入。
- Verification contribution: TEST-003 验证上述行为，不重复以本地渲染当实际外部拨测。
- After this file: 该责任形成可复查的阶段输出，下一文件无需发明跨服务协议。

- Validation working directory: 隔离yuheng-service归档根。
- Verification command: `mvn -B -o -Dmaven.repo.local=/private/tmp/stellar-tenant-phase4a/maven-phase4a -Daether.enhancedLocalRepository.trackingFilename=.codex-ingress-offline -pl stellar-enclosure-yuheng-admin -am -Dtest=TenantIngressReconcilerTest,TenantIngressPublisherConfigurationTest,TenantIngressAuthorityClientTest,TenantIngressPublisherServiceTokensTest,TenantIngressHttpsClientTest,TenantIngressReplicaAckServiceTest,TenantIngressProbeServiceTest,TenantIngressKubernetesServiceTest,TenantIngressEndpointServiceTest,GatewayTenantIngressConfigurationTest,GatewayAdminApplicationConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false test`。
- Expected result: 定向类全部实际执行、0失败/错误/跳过；真TLS或Spring注入证据与测试边界一致。
- Failure returns to: 当前owning文件或明确先决组件，保持Step In Progress。
- Completion criteria: 正/负及失败路径、17MC/10Rule、strictPlan和git diff --check逐项通过，原保护状态不变。
- Rollback: 仅本步骤源码回退；实际Route撤销/DDL/恢复仍受4B授权和单调排空规则。
- Commit paths: `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/converter/TenantIngressRouteEvidenceConverter.java`, `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressReconcilerTest.java`, `stellar-enclosure-yuheng-admin/src/test/java/top/egon/cola/component/yuheng/admin/tenantingress/config/TenantIngressPublisherConfigurationTest.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/service/TenantIngressReconciler.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/tenantingress/config/TenantIngressPublisherConfiguration.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/bootstrap/TenantIngressPublisherApplication.java`, `stellar-enclosure-yuheng-admin/src/main/java/top/egon/cola/component/yuheng/admin/bootstrap/GatewayAdminApplication.java`，并更新本Plan原有执行证据。
- Commit: `feat(ingress): reconcile tenant routes through verified publication gates`。

#### Step 2 执行证据

- 最终先决：`a1a4443b96edee8466135676013cfacb3dce00e4`，包含网络原Step的停用应用与Lombok构造corrective；天枢权威为 `765a7a9493e179cac2d43e9572b20674edd5d21a`。Root自身Step1已提交 `55f407f6237b748fe76fc19c0be0da0999efb66f`。
- RED：初始可编译stub的真实正例得到 expected SUCCESS / actual PUBLISHING；独立review的22项中6项预期失败、0错误（合法停用、末次读取后ACK过期、history重读/年龄、物理REVOKED、所有权冲突）；第二轮2项均为 expected PUBLISHING / actual FAILED，证明失败观测也须保留真实年龄。均为本机正常JUnit，非编译错误或缺fixture。
- GREEN：最终18个类共 **152项，0失败、0错误、0跳过**，JDK25、离线COW Maven。含Root26、真实Spring配置6、真实TLS authority/ACK/probe、固定Renderer/K8s库存，以及旧发布器/配置/架构/双连接器回归。Root周期测试实际启动调度器，从空head发现未发通知的新head并完成，单在途和100目标两轮批量ACK均覆盖。
- `scripts/verify-tenant-ingress-route-fixtures.py` 对实际Java输出验证36条HTTPRoute覆盖8种启用组合，整停用0条；原frozen Schema29和双fixture路由/CRD/204匹配回归仍通过。823个保护文件、四前端HEAD/status/dist和原Maven Starter均与基线一致。
- 独立只读复核已关闭全部已报告finding。最终成功、history及失败报告无无gate旁路；最后authority读后重新检查monotonic证据期限。MapStruct生成器实际输出正确的精确十进制字符串和nullable observedGeneration，未创造控制器确认。
- 核心日志：`/private/tmp/stellar-tenant-phase4a/root-final-acceptance.log`；各RED日志同目录；稳定汇总、完整命令、逐提交路径和最终Spec审计写入 platform-deploy 的 `evidence/pve-test/2026-12-02-tenant-ingress-phase4a/`。scope为七个源码/测试文件和本Plan，共8个精确路径。

| Check ID | Applicability | Status | Evidence | Finding | Required action/exception |
| --- | --- | --- | --- | --- | --- |
| MC-ARCH-001 | Applicable | PASS | 新类仍为Admin tenantingress service/config/converter和原bootstrap；PackageArchitecture3项通过 | 无新层或持久化 | None |
| MC-REUSE-001 | Applicable | PASS | 固定Renderer/K8s/ACK/Probe、现OAuth SDK/Boot SSL/Jackson/Validation、现BaseForwardConverter | 复用足够 | None |
| MC-DEP-001 | Applicable | PASS | 8路径无POM/新依赖；MapStruct1.6.3既有processor生成实现 | 无新增坐标 | None |
| MC-NAME-001 | Applicable | PASS | Reconciler/Application/Configuration/Converter、内含Result与BO身份/证据键 | 角色明确 | None |
| MC-VALID-001 | Applicable | PASS | 配置Enabled组一次校验；网络DTO已有owning-edge验证，管线仅状态/新鲜度/同head守卫；配置6项与取证回归 | 无新外部未校验入口 | None |
| MC-MODEL-001 | Applicable | PASS | 私有身份键/ProbeResult不可变record及List.copyOf；不含Entity/PO | 合理immutable模型 | None |
| MC-CONVERT-001 | Applicable | PASS | TenantIngressRouteEvidenceConverter继承BaseForwardConverter，实际生成类与大ID/null观察代次JUnit | 关闭初轮手工投影finding | None |
| MC-LOG-001 | Applicable | PASS | Reconciler/Config使用Slf4j，只记环境、固定码/异常类型；纯bootstrap不承载业务或凭据 | 无原文/token/material | None |
| MC-BEAN-001 | Applicable | PASS | 具名Bean、Root Lombok Autowired/Qualifier；callee a1a4443真实reflection及Spring双Clock限定注入 | 关闭原取证构造finding | None |
| MC-UTIL-001 | Applicable | PASS | JDK集合/并发/java.time、Spring及已有MapStruct/Egon；没有新增Utils | allowlist符合 | None |
| MC-JSON-001 | Applicable | PASS | 唯一Boot Jackson2 DTO、显式wire枚举码、Long转String由MapStruct；TLS协议与大ID测试 | 字段合同保持 | None |
| MC-TIME-001 | Applicable | PASS | UTC Clock仅用于回执；nanoTime控制批次/18秒/10秒，PRIMARY issuedAt比较DB下界；wall jump和restart测试 | 不由wall续租或缩排空 | None |
| MC-CONFIG-001 | Applicable | PASS | 独立CLI config name、external完整结构、profiles parity7项；普通Web上下文不装配 | 原profiles未改 | None |
| MC-PATTERN-001 | Applicable | PASS | 明确单管线阶段、真实IO ports、opaque模板能力；状态最终由远端owner决定 | 无多余事件/runner | None |
| MC-SCOPE-001 | Applicable | PASS | 精确8路径；原823保护、四前端/旧overlay/原Maven jar复算 | 无环境/推送 | None |
| MC-TEST-001 | Applicable | PASS | 152项真实执行零跳过、上述RED/GREEN及36Route CRD；未把外部port fixture称为真实pve | 界限准确 | None |
| MC-BLOCKER-001 | Applicable | PASS | 独立review finding全部关闭；原步骤corrective已提交且合并回归 | 本Step无未决项 | None |

| Literal rule | Applicability | Status | Diff/path/symbol evidence | Test/static evidence | Finding | Required action/exception |
| --- | --- | --- | --- | --- | --- | --- |
| Rule 1 | Applicable | PASS | Application/Configuration/Converter/Reconciler及Result/BO后缀 | javac及Architecture测试 | 语义角色明确 | None |
| Rule 2 | Applicable | PASS | properties Enabled一次、网络wire复用owning boundary，内部状态守卫 | 配置正负、旧head/attempt/fence/期限失败测试 | 无未保护外部输入 | None |
| Rule 3 | Applicable | PASS | immutable records/List.copyOf；单向MapStruct BaseForwardConverter | 生成源码、nullable代次及大ID投影 | 无手工模型转换 | None |
| Rule 4 | Applicable | PASS | Slf4j/具名Bean/final+Autowired Lombok+Qualifier，a1a4443callee修正 | 真Spring与reflection和完整回归 | 注入规范已闭合 | None |
| Rule 5 | Applicable | PASS | java.time/并发/集合与现框架、无新Utils/坐标 | 8路径diff与POM不变 | allowlist符合 | None |
| Rule 6 | Applicable | PASS | BootJackson2、唯一DTO枚举、精确R/fence文本 | 真TLS序列化与MapStruct测试 | wire不变 | None |
| Rule 7 | Applicable | PASS | 只显式新CLI读受保护单结构配置 | 7项profile parity+6配置测试 | 旧环境配置保持 | None |
| Rule 9 | Applicable | PASS | 管线/门禁/端口按真实变化点分责，单状态owner | 并发busy、周期补偿、全目标原子回执测试 | 简单字段无过度模式 | None |
| Rule 10 | Applicable | PASS | Clock/Instant/Duration/LongSupplier纳秒 | 双时钟、重启、最终ACK及10秒事实期限 | 无java.util日期 | None |
| Rule 11 | Applicable | PASS | 原三层Admin包、无新DB/Event，真实命令到天枢PRIMARY | 架构、旧发布器、真实PG owner前置证明 | 无混合结构 | None |

## 8. Test, Validation, and Quality Gates

| Test | Required proof | Exact boundary |
| --- | --- | --- |
| TEST-001 | 固定authority安全请求、协议拒绝、token维度/预算与失效、真正TLS | Step1实际loopbackTLS与SDK metadata，不运行真实issuer |
| TEST-002 | 全量Gate/缺ACK不切、旧回调、容器切换、current全部通过、fail重试、drift、18s双时钟、100targets | Stage管线测试的外部port受控；各port另外实际TLS/K8s/PG验证，不冒充真实Envoy |
| TEST-003 | 小Spring上下文，无DB/普通writer，固定配置/投影/TLS缺失拒绝 | isolated source/runtime，只临时本地文件 |
| TEST-004 | strictv6、17MC/10Rule、精确提交、原jar和823文件/fourfrontend保护 | 每Step与最终Spec独立审查 |

## 9. Migration, Compatibility, Rollout, and Rollback

本仓不增加SQL或Outbox；所有业务事实由Tian同PRIMARY报告拥有。原Admin/普通URLpublisher和旧SERVICE/token/frontend保持。4B须按其手册部署新角色/私有TLS/准入/RBAC，明确维护窗、备份恢复及注入参数。不能用本机成功声明真实K8s/数据库升级/镜像可切流。进程重启只丢失缓存和排空观察，会保守重新等待，不复活旧R/fence。

## 10. Requirement-to-Step Traceability Matrix

| Requirement | Step | Check |
| --- | --- | --- |
| PLAN-REQ-001 | 1 | TEST-001/004 |
| PLAN-REQ-002 | 2 | TEST-002/003/004 |
| PLAN-REQ-003 | 2 | TEST-002/004 |
| PLAN-REQ-004 | 1/2 | TEST-003/004 |

## 11. Risks, Blockers, and User Decisions

实际TLS/CA/SAN和DNS地址、privileged SERVICE投影、Pod网络来源/peerCIDR、Cilium传播和100租户实际预算性能由4B参数与运行验收闭环。4A验证所有源码安全边界并保留明确证据，不访问该环境。网络先决未提交时只写Plan或独立测试设计，不把stub当完成。

## 12. Review and Acceptance

### 12.5 Blocking Manual Check

| Check ID | Applicability | Status | Evidence | Finding | Required action/exception |
| --- | --- | --- | --- | --- | --- |
| MC-ARCH-001 | Applicable | PASS | §4复用/状态和§7精确边界，§8对应实际验证 | 本Plan已完整列出要求，执行时以最终差异独立关闭 | 按Step执行不提前声称运行通过 |
| MC-REUSE-001 | Applicable | PASS | §4复用/状态和§7精确边界，§8对应实际验证 | 本Plan已完整列出要求，执行时以最终差异独立关闭 | 按Step执行不提前声称运行通过 |
| MC-DEP-001 | Applicable | PASS | §4复用/状态和§7精确边界，§8对应实际验证 | 本Plan已完整列出要求，执行时以最终差异独立关闭 | 按Step执行不提前声称运行通过 |
| MC-NAME-001 | Applicable | PASS | §4复用/状态和§7精确边界，§8对应实际验证 | 本Plan已完整列出要求，执行时以最终差异独立关闭 | 按Step执行不提前声称运行通过 |
| MC-VALID-001 | Applicable | PASS | §4复用/状态和§7精确边界，§8对应实际验证 | 本Plan已完整列出要求，执行时以最终差异独立关闭 | 按Step执行不提前声称运行通过 |
| MC-MODEL-001 | Applicable | PASS | §4复用/状态和§7精确边界，§8对应实际验证 | 本Plan已完整列出要求，执行时以最终差异独立关闭 | 按Step执行不提前声称运行通过 |
| MC-CONVERT-001 | Applicable | PASS | Step2新增单一MapStruct/BaseForwardConverter投影，实际生成源码和边界断言在Step收尾复核 | 无手工模型转换 | 按Step执行，未验证前不标完成 |
| MC-LOG-001 | Applicable | PASS | §4复用/状态和§7精确边界，§8对应实际验证 | 本Plan已完整列出要求，执行时以最终差异独立关闭 | 按Step执行不提前声称运行通过 |
| MC-BEAN-001 | Applicable | PASS | §4复用/状态和§7精确边界，§8对应实际验证 | 本Plan已完整列出要求，执行时以最终差异独立关闭 | 按Step执行不提前声称运行通过 |
| MC-UTIL-001 | Applicable | PASS | §4复用/状态和§7精确边界，§8对应实际验证 | 本Plan已完整列出要求，执行时以最终差异独立关闭 | 按Step执行不提前声称运行通过 |
| MC-JSON-001 | Applicable | PASS | §4复用/状态和§7精确边界，§8对应实际验证 | 本Plan已完整列出要求，执行时以最终差异独立关闭 | 按Step执行不提前声称运行通过 |
| MC-TIME-001 | Applicable | PASS | §4复用/状态和§7精确边界，§8对应实际验证 | 本Plan已完整列出要求，执行时以最终差异独立关闭 | 按Step执行不提前声称运行通过 |
| MC-CONFIG-001 | Applicable | PASS | §4复用/状态和§7精确边界，§8对应实际验证 | 本Plan已完整列出要求，执行时以最终差异独立关闭 | 按Step执行不提前声称运行通过 |
| MC-PATTERN-001 | Applicable | PASS | §4复用/状态和§7精确边界，§8对应实际验证 | 本Plan已完整列出要求，执行时以最终差异独立关闭 | 按Step执行不提前声称运行通过 |
| MC-SCOPE-001 | Applicable | PASS | §4复用/状态和§7精确边界，§8对应实际验证 | 本Plan已完整列出要求，执行时以最终差异独立关闭 | 按Step执行不提前声称运行通过 |
| MC-TEST-001 | Applicable | PASS | §4复用/状态和§7精确边界，§8对应实际验证 | 本Plan已完整列出要求，执行时以最终差异独立关闭 | 按Step执行不提前声称运行通过 |
| MC-BLOCKER-001 | Applicable | PASS | §4复用/状态和§7精确边界，§8对应实际验证 | 本Plan已完整列出要求，执行时以最终差异独立关闭 | 按Step执行不提前声称运行通过 |

### 12.6 Final verdict

PASS — Ready for user review
