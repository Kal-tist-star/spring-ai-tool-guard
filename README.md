# spring-ai-tool-guard

给 Spring AI 的工具调用（`ToolCallback`）加一层治理面：**策略校验 → 人工审批 → 超时执行 → 审计留痕**。外带一个独立的 RAG 检索评估小工具 `rag-eval`，以及一个不需要 API Key 就能跑起来的演示应用 `guard-demo`。

本仓库全部代码为原创实现，不包含第三方项目代码。

## 解决什么问题

Spring AI 的 Function Calling 链路里，模型返回的工具名和 JSON 参数会直接进入工具方法。真实业务里这中间缺了几样东西：

- **参数不可信**：模型可能漏参数、传错类型、把路径传成 `../../etc/passwd`。
- **写操作没有刹车**：查天气可以直接跑，转账/退课不能由模型一句话定。
- **身份来源混乱**：用户是谁应该由登录态决定，而不是模型在参数里说"我是 admin"。
- **出事没记录**：哪次调用是谁发起的、参数是什么、被哪条规则拦了，事后查不到。

`guard-core` 用装饰器模式包住原有 `ToolCallback`，业务工具代码一行不改，就能获得上面四件事。

## 模块

| 模块 | 说明 |
|---|---|
| `guard-core` | 核心库：`ToolGuardPolicy` 策略接口 + 4 个内置策略（外加 `PolicyChain` 组合器）、审批存储、审计事件、`GuardedToolCallback` 装饰器 |
| `rag-eval` | 独立 CLI 库：读 JSONL 检索结果，算 Hit@k / Recall@k / MRR / MAP@k 等指标，出 Markdown 报告和 A/B 对比 |
| `guard-demo` | Spring Boot 演示：脚本化 ChatModel 驱动真实 `@Tool` 回调，HTTP 接口演示审批全流程 |

## 架构

```mermaid
flowchart LR
    U[调用方 / HTTP] -->|"GuardContext(userId, roles, traceId)"| A[Agent 循环 / ChatModel]
    A -->|"tool name + arguments"| G[GuardedToolCallback]
    subgraph 治理层
      G --> C[PolicyChain]
      C --> P1[JsonSchemaValidationPolicy]
      C --> P2[PathTraversalPolicy]
      C --> P3[DangerLevelPolicy / 自定义]
      G -->|REQUIRE_APPROVAL| S[(ApprovalStore)]
      G --> X[AuditSink]
    end
    G -->|ALLOW 或审批已通过| T[真实 ToolCallback]
    T --> G
```

更细的时序、状态机、失败语义见 [docs/architecture.md](docs/architecture.md)。

## 快速开始

要求 JDK 21+、Maven 3.9+。

```bash
mvn test                 # 全部 83 个测试
mvn -q -pl guard-demo -am package -DskipTests
java -jar guard-demo/target/guard-demo-0.1.0-SNAPSHOT.jar   # 监听 8080
```

演示的身份用请求头模拟（真实项目应从 session / JWT / 网关拿）：`X-User-Id`、`X-User-Roles`。

```bash
# 1. 只读工具：直接执行
curl -s -X POST localhost:8080/api/chat \
  -H 'Content-Type: application/json' -H 'X-User-Id: alice' -H 'X-User-Roles: student' \
  -d '{"message":"查课 编译原理"}'

# 2. 写操作：挂起审批，返回 approvalId
curl -s -X POST localhost:8080/api/chat \
  -H 'Content-Type: application/json' -H 'X-User-Id: alice' -H 'X-User-Roles: student' \
  -d '{"message":"转账 bob 100"}'

# 3. 审批人通过（需要 approver 或 admin 角色）
curl -s -X POST localhost:8080/api/approvals/<approvalId>/approve \
  -H 'X-User-Id: teacher' -H 'X-User-Roles: approver'

# 4. 重发原请求，这次真正执行（审批单一次性消费）
curl -s -X POST localhost:8080/api/chat \
  -H 'Content-Type: application/json' -H 'X-User-Id: alice' -H 'X-User-Roles: student' \
  -d '{"message":"转账 bob 100"}'

# 查看审批单 / 审计
curl -s localhost:8080/api/approvals
curl -s 'localhost:8080/api/audit?limit=20'
```

演示用的内置命令：`查课 <关键词>`、`天气 <城市>`、`资料 <相对路径>`、`转账 <账号> <积分>`、`退课 <课程编号>`、`执行 <命令>`。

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

// 3. 调用方在入口处绑定身份（模型永远看不到也改不了它）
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
- 过期单（默认 10 分钟）自动标记 `EXPIRED`。
- 状态流转：`PENDING → APPROVED → CONSUMED`，或 `PENDING → REJECTED` / `EXPIRED`。

## 审计事件

每次工具调用（无论放行、拒绝、待审批、超时、出错）都记一条 `AuditEvent`：`traceId`、`userId`、`toolName`、参数摘要与原文、决策动作、规则名、原因、`approvalId`、是否真正执行、耗时、错误。审计写入失败会被吞掉，不影响主调用。

## rag-eval

在仓库根目录执行（Maven exec 插件，Linux / macOS / Windows 通用）：

```bash
mvn -q -pl rag-eval compile exec:java -Dexec.args="--baseline rag-eval/samples/baseline.jsonl --optimized rag-eval/samples/optimized.jsonl --threshold 0.45 --top-k 3 --out rag-eval/samples/report.md"
```

输入是 JSONL，每行一条查询：`{"id":"q1","query":"...","relevantIds":["doc-1"],"retrieved":[{"docId":"doc-1","score":0.78}, ...]}`。输出 Markdown 报告：汇总指标 + 低置信度查询列表 + A/B 对比。

`rag-eval/samples/` 里的两份数据集是**合成演示数据**，只用于验证指标计算与报告渲染，不代表任何真实模型、真实检索系统的效果。示例输出见 [rag-eval/samples/report.md](rag-eval/samples/report.md)。

## 已知边界

- `InMemoryApprovalStore` / `ListAuditSink` 是单机实现，多实例部署需要替换为 Redis / 数据库 / 消息队列（接口已经预留）。
- `ToolGuardContext` 基于 `ThreadLocal`：在已绑定的线程里同步执行没问题；若下游切线程或走 Reactor，要么显式传 `ToolContext`，要么自己做上下文传播。
- 执行超时会返回 `timeout` 并从 `Future` 取消，但取消并不能保证正在跑的工具方法立刻停下。
- `ScriptedChatModel` 是确定性的命令解析器，只用于演示治理链路，不是语言模型。
- 本项目定位是可复用的库与演示，不包含登录认证、密钥管理、权限模型本身。

## License

[MIT](LICENSE)
