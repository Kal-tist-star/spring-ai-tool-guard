# 架构说明

## 1. 目标与非目标

**目标**：在不改动业务工具方法的前提下，为 Spring AI `ToolCallback` 增加可插拔的治理面——参数校验、危险分级、人工审批、超时控制、审计留痕——并让模型只看到最小必要的结果信息。

**非目标**：不做用户登录认证本身、不做密钥管理、不做提示词注入检测、不做分布式审批存储的内置实现。这些都在组件之外，通过接口对接。

## 2. 组件图

```mermaid
flowchart TB
    subgraph 调用方
      API[HTTP / 定时任务 / 消息消费者]
      ID[身份解析：session / JWT / 网关]
      API --> ID
    end
    ID -->|GuardContext| CTX[ToolGuardContext<br/>ThreadLocal]
    API --> LOOP[Agent 循环<br/>ChatModel.call → 工具调用 → 回填 → 再调]
    LOOP -->|"ToolCallback.call(args, ToolContext)"| WRAP

    subgraph guard-core
      WRAP[GuardedToolCallback] --> RES[身份解析<br/>ToolContext > ThreadLocal > anonymous]
      WRAP --> CHAIN[PolicyChain]
      CHAIN --> P1[JsonSchemaValidationPolicy]
      CHAIN --> P2[PathTraversalPolicy]
      CHAIN --> P3[DangerLevelPolicy]
      CHAIN --> PX[自定义 Policy]
      WRAP --> STORE[ApprovalStore]
      WRAP --> AUDIT[AuditSink]
      WRAP --> EXEC[带超时的执行器]
    end

    EXEC --> TOOL[原始 ToolCallback / @Tool 方法]
    TOOL --> EXEC
```

`GuardedToolCallback` 是唯一的装饰器，策略、审批、审计全部通过构造参数注入：

```java
new GuardedToolCallback(delegate, policyChain, approvalStore, auditSink, options)
```

## 3. 一次工具调用的时序

```mermaid
sequenceDiagram
    participant M as ChatModel
    participant A as Agent 循环
    participant G as GuardedToolCallback
    participant P as PolicyChain
    participant S as ApprovalStore
    participant T as 业务 Tool
    participant L as AuditSink

    M->>A: tool_calls: [{name, arguments}]
    A->>G: call(arguments, toolContext)
    G->>G: 解析身份（ToolContext > ThreadLocal > anonymous）
    G->>P: evaluate(ToolInvocation)
    alt DENY
      P-->>G: DENY(rule, reason)
      G->>L: record(decision, executed=false)
      G-->>A: {"status":"denied", rule, reason}
    else REQUIRE_APPROVAL
      P-->>G: REQUIRE_APPROVAL(rule, reason)
      G->>S: findReusable(userId, tool, digest)
      alt PENDING
        S-->>G: pending record
        G->>L: record(executed=false)
        G-->>A: {"status":"pending_approval", approvalId, ...}
      else APPROVED
        G->>S: consume(approvalId)   // 原子 APPROVED → CONSUMED
        alt consume 成功
          G->>T: call(arguments)      // 带超时
          T-->>G: result / 异常
          G->>L: record(executed=true, durationMs)
          G-->>A: result 或 {"status":"timeout"|"error"}
        else 竞争失败
          G-->>A: {"status":"pending_approval", ...}
        end
      else 无记录
        G->>S: request(pending)
        G->>L: record(executed=false)
        G-->>A: {"status":"pending_approval", approvalId, ...}
      end
    else ALLOW
      G->>T: call(arguments)          // 带超时
      T-->>G: result / 异常
      G->>L: record(executed=true, durationMs)
      G-->>A: result 或 {"status":"timeout"|"error"}
    end
```

## 4. 策略链语义

- `PolicyChain` 按添加顺序评估，**第一条非 ALLOW 的决定立即返回**；全部通过返回 `ALLOW`。
- 策略实现必须无副作用、线程安全。
- 策略自身抛异常时：`failClosed=true`（默认）→ 整次调用按 DENY 处理，规则名 `policy-error`；`failClosed=false` → 视为放行。生产上默认值更安全（宁可拦错，不可放错）。
- 推荐顺序：**schema 校验 → 路径检查 → 危险分级 → 业务自定义**。把无条件校验放前面，危险分级放后面，这样越权的参数不会因为"需要审批"而被送去审批。

## 5. 身份解析优先级

1. Spring AI `ToolContext` 中的 `userId` / `roles` / `traceId` 键（调用链上游显式传入）。
2. `ToolGuardContext` 的 `ThreadLocal` 值（在入口处 `callWith` 设置）。
3. 都没有则为 `anonymous`，角色为空。

模型生成的工具参数永远不参与身份判定。`GuardContext` 构造时会补全空值：`userId` 空 → `anonymous`，`traceId` 空 → 随机 UUID，角色会去空、去重、trim。

## 6. 审批状态机

```mermaid
stateDiagram-v2
    [*] --> PENDING: request
    PENDING --> APPROVED: approve(actor)
    PENDING --> REJECTED: reject(actor)
    PENDING --> EXPIRED: 超过 TTL
    APPROVED --> CONSUMED: consume() 原子消费
    CONSUMED --> [*]
    REJECTED --> [*]
    EXPIRED --> [*]
```

- 审批键：`(userId, toolName, SHA-256(argumentsJson))`。`matches()` 同时比对这三项。
- `request()` 发现同键的 PENDING 或 APPROVED 记录时直接返回已有记录（去重）。
- `consume()` 只对 APPROVED 生效；`InMemoryApprovalStore` 上所有方法 `synchronized`，保证单进程内原子性。多实例场景需由外部存储提供同样的 CAS 语义。
- `approve()`/`reject()` 遇到非 PENDING 状态抛 `IllegalStateException`（演示里映射成 HTTP 409），未知 id 抛 `IllegalArgumentException`（映射成 404）。
- 仅 PENDING 状态会因超时变为 EXPIRED；APPROVED 不受超时影响。

## 7. 失败语义

| 场景 | 模型/调用方看到的结果 | 审计 |
|---|---|---|
| 策略拒绝 | `{"status":"denied","rule","reason"}` | decision=DENY，executed=false |
| 等待审批 | `{"status":"pending_approval","approvalId","approvalStatus","rule","reason","message"}` | decision=REQUIRE_APPROVAL，executed=false |
| 策略评估抛异常 | failClosed=true 时按 denied / rule=policy-error | 同上 |
| 执行超过 `executionTimeoutMs` | `{"status":"timeout","message":"tool execution exceeded ...ms"}` | executed=false，error 记录超时毫秒数 |
| 执行抛异常 | `{"status":"error","message":"tool execution failed"}`，不外泄内部异常信息 | executed=false，error 只记异常类名（若可取得原因） |
| 线程被中断 | `{"status":"error","message":"tool execution interrupted"}`，恢复中断标记 | executed=false，error=interrupted |
| AuditSink 抛异常 | 被吞掉，不影响工具结果 | 丢失该条 |

模型侧看到的 envelope 统一带 `"guard":"spring-ai-tool-guard"` 标记，方便调用方和测试区分"普通工具输出"与"治理层输出"。

## 8. 设计取舍

- **装饰器而不是 AOP 或改业务代码**：Spring AI 的工具调用最终都落到 `ToolCallback`。包装它，既能配合 `ToolCallbacks.from(@Tool 对象)` 自动生成的工厂回调，也能包装手写的 `ToolCallback`；业务代码零侵入。
- **审批与参数摘要绑定**：如果只绑定工具名，审批"转账 100"之后模型可以传"转账 100000"复用同一张审批单。用 SHA-256(argumentsJson) 绑定具体参数，换参即新单。
- **审批单一次性消费**：避免一张审批被重复用于多次写操作；消费与执行在同一把锁/同一原子步骤里竞争，保证只有一个调用者能执行。
- **默认 fail-closed**：策略层出 bug 时宁可拒绝，因为放行的代价可能是一次错误转账。
- **只回传最小信息**：内部异常栈、存储错误不返回给模型，减少提示词注入者可以通过工具结果探测内部状态的面。
- **超时后 Future.cancel(true)**：能通知阻塞的实现中断，但 Java 无法强制停止不响应中断的代码——这是已知边界，文档明说，不假装能解决。
- **RAG 评估与治理层分模块**：前者只依赖 Jackson，无 Spring 依赖，可单独当 CLI 用；两者同仓库只是为了同一条"AI 工程化"主线。

## 9. 测试

- `guard-core`（50）：策略链与各策略边界、Mini JSON Schema 校验器、审批存储状态机与 TTL、装饰器的放行/拒绝/审批复用/重放/换参/越权/超时/异常/审计失败/failClosed。
- `rag-eval`（20）：JSONL 加载与容错、各项指标数值、百分位、报告渲染、A/B 对比、CLI 参数与退出码。
- `guard-demo`（13）：无 Spring 的 Agent 循环测试（审批全流程、身份隔离）与 MockMvc HTTP 测试（403/404/409、审批消费、审计接口）。

合计 83 个测试，`mvn test` 全绿。

## 10. 扩展点

| 需求 | 做法 |
|---|---|
| 多实例部署共享审批 | 实现 `ApprovalStore`（Redis / 数据库），保持 `consume` 的原子性 |
| 审计入 SQL / MQ | 实现 `AuditSink` 或在 `record(AuditEvent)` 转发 |
| 接入真实大模型 | 把 `ScriptedChatModel` 换成真实 `ChatModel` bean；治理层不变 |
| 领域规则（如金额上限、角色限制） | 实现 `ToolGuardPolicy`，读取 `invocation.context().roles()` 与 `argumentsJson` |
| 新增工具 | 写 `@Tool` 方法并用 `ToolGuards.wrapAll` 包装；危险级别加进 `DangerLevelPolicy` 映射 |
| 调整审批有效期 | `ToolGuardOptions.builder().approvalTtl(Duration.ofHours(1))` |
| 调整策略行为 | 修改策略链顺序，或把 `failClosed` 设为 false（不推荐） |
