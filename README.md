<div align="center">

# Spring AI Tool Guard

**让 AI Agent 的工具调用可审批、可拒绝、可追溯。**

`Java 21` · `Spring Boot 3.4.4` · `Spring AI 1.0.0` · `Maven` · `MIT`

[快速运行](#快速运行) · [场景演示](#场景演示一次受保护的退课请求) · [RAG 评估报告](#rag-eval-合成样例报告) · [架构说明](docs/architecture.md)

**本地演示无需 API Key** | **[83/83 项自动化测试通过](https://github.com/Kal-tist-star/spring-ai-tool-guard/actions/runs/51575483279)** | **3 个独立模块**

</div>

> **项目定位**：AI 辅助实现的 Java 开源实践项目，将工具调用治理与离线检索评估做成可复现的工程演示；不是已投产的权限、审批或数据库系统。所有演示身份、课程与检索案例均为合成数据。

## 为什么做这个项目？

传统 Function Calling 把模型输出的工具名与 JSON 参数交给业务方法执行；模型并不天然知道哪些请求越权、哪些操作必须审批。

| 业务风险 | Tool Guard 的治理方式 |
|---|---|
| 工具参数不可靠 | JSON Schema 校验、路径检查、工具名策略 |
| 写操作缺少确认 | 只读直接执行；写操作需人工审批；高风险执行默认拒绝 |
| 身份被模型伪造 | 身份来自应用调用上下文，而非模型生成的参数 |
| 出错无法追溯 | 审计事件记录决策、审批编号、调用结果与耗时 |

只需用装饰器包装业务 `ToolCallback`，无需修改原工具方法。

## 场景演示：一次受保护的退课请求

```mermaid
flowchart LR
    A["学生 Alice<br/>退课 CS301"] --> B["Agent 生成工具调用"]
    B --> C{"策略链<br/>参数校验 + 危险分级"}
    C -->|高风险或非法| D["DENY · 不执行"]
    C -->|只读| E["调用业务工具"]
    C -->|写操作| F["PENDING<br/>返回审批单"]
    F --> G{"人工决定"}
    G -->|拒绝 / 超期| H["保持不执行"]
    G -->|批准| I["相同用户 + 工具 + 参数<br/>重新发送请求"]
    I --> J["原子消费审批单"]
    J --> E
    D --> K["审计"]
    F --> K
    E --> K
```

**实际演示入口**：`guard-demo` 的 HTTP API，使用确定性的 `ScriptedChatModel` 驱动真实 Spring AI `@Tool` 回调，不调用任何外部模型；业务工具只返回合成结果，不操作课程系统或真实余额。

| 步骤 | 可观察的结果 |
|---|---|
| `查课 编译原理` | 只读请求执行，审计 `ALLOW / executed=true` |
| `退课 CS301` | `pending_approval`，审计 `REQUIRE_APPROVAL / executed=false` |
| 学生尝试批准 | HTTP 403 |
| 审批人批准原单 | `APPROVED` |
| 重发同一退课请求 | 原审批单一次性消费，返回模拟退课结果；审计记录已执行 |
| 再次重复请求 | 新审批单，不能用旧审批无限执行 |
| `执行 whoami` | `denied`，不会执行命令 |

<details>
<summary>查看本次真实运行摘录（GitHub Actions，无外部模型）</summary>

```text
1 READ: 工具 searchCourses 返回："课程搜索结果（关键字=编译原理）：CS301 编译原理（余量 12）、CS205 操作系统（余量 4）"
2 WRITE: pending_approval PENDING approval bound to alice/cancelCourse/arguments
3 STUDENT APPROVAL: 403
4 HUMAN APPROVAL: APPROVED
5 RESUBMIT: 工具 cancelCourse 返回："（模拟）已退选课程 CS301"
6 REPLAY: pending_approval new approval required
7 EXEC: denied
8 AUDIT: [["searchCourses", "ALLOW", true], ["cancelCourse", "REQUIRE_APPROVAL", false], ["cancelCourse", "REQUIRE_APPROVAL", true], ["cancelCourse", "REQUIRE_APPROVAL", false], ["runMaintenanceCommand", "DENY", false]]
```

摘录来自 [2026-12-24 实跑日志](https://github.com/Kal-tist-star/spring-ai-tool-guard/actions/runs/51575483279)，不是 UI 效果图。输出中的课程、帐号、身份均为演示数据。

</details>

## 快速运行

准备 **JDK 21+、Maven 3.9+**。在仓库根目录执行：

```bash
mvn test
mvn -q -pl guard-demo -am package -DskipTests
java -jar guard-demo/target/guard-demo-0.1.0-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=8080
```

另开 Bash 终端（需要 `curl` 与 Python 3），用现有 HTTP API 走完整的审批流程：

```bash
BASE=http://127.0.0.1:8080/api

# 1. 只读调用
curl -sS -X POST "$BASE/chat" -H 'Content-Type: application/json' \
  -H 'X-User-Id: alice' -H 'X-User-Roles: student' \
  -d '{"message":"查课 编译原理"}'

# 2. 写操作挂起；从真实响应提取审批单号
PENDING=$(curl -fsS -X POST "$BASE/chat" -H 'Content-Type: application/json' \
  -H 'X-User-Id: alice' -H 'X-User-Roles: student' \
  -d '{"message":"退课 CS301"}')
printf '%s\n' "$PENDING"
ID=$(printf '%s' "$PENDING" | python3 -c 'import json,sys;print(json.loads(json.load(sys.stdin)["traces"][0]["result"])["approvalId"])')

# 3. 演示审批人批准
curl -fsS -X POST "$BASE/approvals/$ID/approve" \
  -H 'X-User-Id: teacher' -H 'X-User-Roles: approver'

# 4. 同一学生、同一参数，重新发送请求（一次性消费审批单）
curl -fsS -X POST "$BASE/chat" -H 'Content-Type: application/json' \
  -H 'X-User-Id: alice' -H 'X-User-Roles: student' \
  -d '{"message":"退课 CS301"}'

# 5. 查看审批与调用审计
curl -fsS "$BASE/approvals"
curl -fsS "$BASE/audit?limit=20"
```

演示支持 `查课 <关键词>`、`天气 <城市>`、`资料 <相对路径>`、`转账 <账号> <积分>`、`退课 <课程编号>`、`执行 <命令>`。请求头只用于模拟身份，不能当作线上认证；请勿将演示服务暴露公网。

## RAG Eval 合成样例报告

独立的 `rag-eval` CLI 读取 JSONL 检索结果，计算 Hit@k、Recall@k、Precision@k、MRR、MAP@k 以及低置信度查询，输出 Markdown 对照报告。
以下数据来自仓库随附的两份**合成样例**：每组 8 条查询、topK=3、阈值=0.45；不代表任何真实模型或向量库的性能，也不是实际分块或重排优化实验。

| 指标 | 基线样例 | 优化样例 |
|---|---:|---:|
| Hit@3 | 62.5% (5/8) | 100% (8/8) |
| Recall@3 | 56.3% | 100% |
| MRR | 0.5000 | 1.0000 |
| MAP@3 | 0.4375 | 1.0000 |
| 低置信度占比 | 62.5% (5/8) | 0% (0/8) |

[完整原始报告](rag-eval/samples/report.md) · [基线样例](rag-eval/samples/baseline.jsonl) · [优化样例](rag-eval/samples/optimized.jsonl)

```bash
mvn -q -pl rag-eval compile exec:java -Dexec.args="--baseline rag-eval/samples/baseline.jsonl --optimized rag-eval/samples/optimized.jsonl --threshold 0.45 --top-k 3 --out rag-eval/samples/report.md"
```

JSONL 每行一条查询，如 `{"id":"q1","query":"课程查询","relevant":["doc-1"],"retrieved":[{"docId":"doc-1","score":0.78}]}`；`relevantIds` 也是支持的别名。

## 模块与架构

| 模块 | 职责 |
|---|---|
| `guard-core` | 4 个内置策略、策略链组合、审批存储、审计事件与 `GuardedToolCallback` 装饰器 |
| `guard-demo` | Spring Boot 本地演示：脚本化 ChatModel 驱动真实 `@Tool` 回调、HTTP 审批及审计 |
| `rag-eval` | 独立 Java CLI：评估已取得的检索结果、低置信度查询和 A/B 对比 |

```mermaid
flowchart LR
    U[调用方 / HTTP] -->|"GuardContext(userId, roles, traceId)"| A[Agent 循环 / ChatModel]
    A -->|"tool name + arguments"| G[GuardedToolCallback]
    subgraph 治理层
      G --> C[PolicyChain]
      C --> P1[参数 Schema]
      C --> P2[路径校验]
      C --> P3[危险分级 / 自定义]
      G -->|REQUIRE_APPROVAL| S[(ApprovalStore)]
      G --> X[AuditSink]
    end
    G -->|ALLOW 或审批已通过| T[真实 ToolCallback]
    T --> G
```

详细时序、状态机、失败语义与扩展点见 [docs/architecture.md](docs/architecture.md)。

## 验证记录

2026-12-24 在独立验证分支 `verify/showcase-20261224`（业务源码来自默认分支 `a721143`）用 JDK 21 完整执行 `mvn verify`、RAG CLI 和本地 HTTP 演示；[查看本次 CI 结果](https://github.com/Kal-tist-star/spring-ai-tool-guard/actions/runs/51575483279)。

| 模块 | 通过 / 总数 |
|---|---:|
| guard-core：策略、审批、超时、审计 | 50/50 |
| rag-eval：数据、指标、报告与 CLI | 20/20 |
| guard-demo：模型循环和 HTTP | 13/13 |
| **合计** | **83/83（0 失败、0 错误、0 跳过）** |

额外验收：实际启动演示 JAR、8 步审批/拒绝/审计检查通过；运行 RAG CLI 后生成的报告与随仓库提交的样例**逐字一致**。这是本地合成数据与确定性脚本模型的验证；真实 LLM、实际学校数据、生产并发和安全审计不在本次验证范围。主分支业务源码未改动。



## 核心用法

```java
// 1. 组策略链（按顺序评估，第一条非 ALLOW 的决定生效）
PolicyChain policy = PolicyChain.of(
        new JsonSchemaValidationPolicy(),                          // 参数不符合工具自己的 JSON Schema -> DENY
        new PathTraversalPolicy(),                                 // 路径类字段含 .. / 绝对路径 / NUL -> DENY
        new DangerLevelPolicy(Map.of(                              // READ->ALLOW, WRITE->REQUIRE_APPROVAL, EXEC->DENY
                "searchCourses", DangerLevel.READ,
                "transferPoints", DangerLevel.WRITE,
                "runMaintenanceCommand", DangerLevel.EXEC),
                DangerLevel.WRITE, GuardAction.DENY));

// 2. 包装原来的 ToolCallback（业务工具代码不动）
ApprovalStore store = new InMemoryApprovalStore();
AuditSink audit = new ListAuditSink(1000);
List<ToolCallback> guarded = ToolGuards.wrapAll(rawCallbacks, policy, store, audit,
        ToolGuardOptions.defaults());   // 超时 30s，审批 TTL 10min，failClosed=true

// 3. 调用方在入口绑定身份（不使用模型生成的工具参数作为身份来源）
ToolGuardContext.callWith(new GuardContext("alice", Set.of("student"), null),
        () -> agentLoop.run(userMessage));
```

工具被拒、等待审批、超时、出错时，模型看到的是一段小型 JSON envelope，而不是内部异常信息：

```json
{"guard":"spring-ai-tool-guard","status":"pending_approval","approvalId":"...","approvalStatus":"PENDING","rule":"danger-level","reason":"...","message":"..."}
```

## 内置策略

| 策略 | 作用 | 触发动作 |
|---|---|---|
| `ToolNamePolicy` | 工具名白名单 / 黑名单 | DENY |
| `JsonSchemaValidationPolicy` | 用工具自己声明的 JSON Schema 校验模型参数（内置一个小型校验器） | DENY |
| `PathTraversalPolicy` | 字段名像 file/path/dir/folder 的字符串含 `..`、绝对路径、NUL | DENY |
| `DangerLevelPolicy` | 按工具危险级别映射：READ→ALLOW / WRITE→审批 / EXEC→可配置（默认 DENY） | 按级别 |
| `PolicyChain` | 顺序组合，第一条非 ALLOW 生效 | — |

自定义策略只需实现 `ToolGuardPolicy`（无状态、线程安全）：拿到 `ToolInvocation`（工具名、原始参数 JSON、inputSchema、身份、toolContext），返回 `GuardDecision`。

## 审批模型

- 审批绑定 `(userId, toolName, SHA-256(argumentsJson))` 三元组：换个用户、换个参数都不能复用。
- 同一三元组重复请求复用同一个 PENDING 单，不会把审批队列刷爆。
- `APPROVED` 后第一次通过校验的调用会原子消费审批单（`APPROVED → CONSUMED`），重放需重新审批。
- 仍处于 PENDING 的审批单达到有效期（默认 10 分钟）后标记为 `EXPIRED`；APPROVED 状态不受该 TTL 影响。
- 状态流转：`PENDING → APPROVED → CONSUMED`，或 `PENDING → REJECTED` / `EXPIRED`。

## 审计事件

每次工具调用（无论放行、拒绝、待审批、超时、出错）都记一条 `AuditEvent`：`traceId`、`userId`、`toolName`、参数摘要与原文、决策动作、规则名、原因、`approvalId`、是否成功返回工具结果、耗时、错误。超时或异常的 `executed=false` 不证明业务侧没有发生副作用；审计写入失败不会影响主调用。

## 已知边界

- `InMemoryApprovalStore` / `ListAuditSink` 是单机实现，多实例部署需要替换为 Redis / 数据库 / 消息队列（接口已经预留）。
- `ToolGuardContext` 基于 `ThreadLocal`：在已绑定的线程里同步执行没问题；若下游切线程或走 Reactor，要么显式传 `ToolContext`，要么自己做上下文传播。
- 执行超时会返回 `timeout` 并尝试取消 `CompletableFuture`；取消不保证已运行的方法停止、撤销或回滚。审批消费也不等于工具成功，需要业务层自行保证幂等、事务与风险控制。
- `ScriptedChatModel` 是确定性的命令解析器，只用于演示治理链路，不是语言模型。
- 本项目定位是可复用的库与演示，不包含登录认证、密钥管理、权限模型本身。演示中的身份请求头和可访问的审计接口不能作为生产认证；审计包含参数原文，生产接入需落实鉴权、脱敏、访问控制及保留策略。

## License

[MIT](LICENSE)
