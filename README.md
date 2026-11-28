# rsi-data-spring-boot（后端项目）

第四周任务「基于人工上下文分段摘要的长序列 Agent 编排」的后端实现：在 rsi-flow 编排框架上，新增 26 个 QA 节点类，把 LongBench v2 十道长上下文选择题（Q01–Q10）编排成可一键执行的流程，并开放 HTTP 入口供前端调用。

- 流程定义：`core-flow/src/main/resources/flow/QA/*.json`（8 个 flow）
- 节点实现：`core-flow/src/main/java/com/horsecoder/common/whuTalent/core/flow/QA/code/`（26 个节点类 + `QaSupport` 公共底座）
- HTTP 入口：`core-web/src/main/java/.../flow/FlowEngineController.java`（`POST /api/engine/flow`，已开放跨域）

---

## 1. 环境要求

| 项 | 要求 |
|---|---|
| JDK | **1.8**（本仓库按 JDK 8 编译，其它版本不保证） |
| Maven | 3.6+（需联网下载依赖，首次约 3–8 分钟） |
| 操作系统 | Windows / Linux / macOS 均可 |
| 端口 | 默认 **39910**（`application.yaml` 里 `server.port`） |

检查：

```bash
java -version      # 需输出 1.8.x
mvn -v
```

如果不是 JDK 8，先设 `JAVA_HOME` 指向 JDK 8，再执行后续命令。

---

## 2. 编译

在**本仓库根目录**执行：

```bash
mvn install -DskipTests
mvn -pl core-test test-compile
mvn -pl core-test dependency:build-classpath -Dmdep.outputFile=cp.txt
```

- 第一条编译并安装所有模块（`core-core`、`core-dal`、`core-domain`、`core-flow`、`core-flow-domain`、`core-flow-common`、`core-integration`、`core-web`、`core-starter`、`core-test`）；
- 第二条单独编译 `core-test` 的测试类——**启动入口 `AppTestStarter` 位于 `core-test/src/test/java`**，不在 `core-starter`，所以不能用 `mvn spring-boot:run`；
- 第三条生成依赖 jar 列表到 `core-test/cp.txt`（启动时与各模块 `target/classes` 拼成 classpath）。

---

## 3. 启动

Windows：

```powershell
.\run-backend.ps1
```

Linux / macOS：

```bash
bash run-backend.sh
```

或手动：

```powershell
$cp = "core-test\target\test-classes;core-starter\target\classes;core-web\target\classes;core-common\target\classes;core-flow\target\classes;core-flow-domain\target\classes;" + (Get-Content core-test\cp.txt -Raw).Trim()
java -Dfile.encoding=UTF-8 -cp $cp com.horsecoder.common.whuTalent.core.test.starter.AppTestStarter
```

```bash
CP="core-test/target/test-classes:core-starter/target/classes:core-web/target/classes:core-common/target/classes:core-flow/target/classes:core-flow-domain/target/classes:$(cat core-test/cp.txt)"
java -Dfile.encoding=UTF-8 -cp "$CP" com.horsecoder.common.whuTalent.core.test.starter.AppTestStarter
```

启动约 30–105 秒。看到 `Started AppStarter` 后，端口 39910 就通了。

> **关于数据库**：`AppTestStarter` 会先尝试拉起内嵌 MariaDB，JDBC 指向 `dev.database.horsecoder.com:49910`；该地址在绝大多数机器上解析不到，但**十题流程不读写数据库**，DB 不通不影响流程执行，可以忽略相关报错日志。

---

## 4. 验证（不需要模型 key）

`FLOW_QA_Q10` 是纯代码流程（切段 → 正则取数 → 减法判定），全程不调用模型，可用来验证"引擎真的在执行节点"：

```bash
curl -X POST http://127.0.0.1:39910/api/engine/flow ^
  -H "Content-Type: application/json" ^
  -d "{\"flowId\":\"FLOW_QA_Q10\",\"params\":{\"qid\":\"Q10\"}}"
```

PowerShell：

```powershell
Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:39910/api/engine/flow' -ContentType 'application/json' -Body '{"flowId":"FLOW_QA_Q10","params":{"qid":"Q10"}}'
```

期望返回体（约 1.1 秒）：`data.value.answer = D`、`data.value.correct = true`，`stats = {"2023":37,"2024":41}`。

---

## 5. 跑其余九题：需要数据集与模型 key

### 5.1 数据集

十题的 `context` 存在一份 `repair-set.json`（约 17.5MB，取自 LongBench v2，含题目与标准答案）。本仓库不含该文件，获取方式二选一：

1. 从提交附件解压，放到仓库根目录的 `notes/repair-set.json`（**默认读取位置**）；
2. 或放在任意位置，用参数指定：
   - `-Dqa.data.path=D:\data\repair-set.json`
   - 或环境变量 `QA_DATA_PATH=D:\data\repair-set.json`

默认相对当前工作目录，所以**请在本仓库根目录启动**。

### 5.2 模型 key

九题在"语义判断"节点会调用 OpenAI 兼容网关，需要 key：

```powershell
$env:THINGO_API_KEY="sk-xxxx"          # 首选：环境变量
# 或写入 notes/.llm-key（一行文本）
```

网关与模型可换（默认 `gpt-5.6-sol`）：

```powershell
$env:QA_LLM_BASE="https://你的网关/v1"
$env:QA_LLM_MODEL="你的模型名"
```

> 推理模型注意：`max_tokens` 低于 8000 时，reasoning 可能占满预算导致 `content` 为空，表现为"只返回一个字母或空串"。

### 5.3 十题调用参数

| 题 | flowId | params |
|---|---|---|
| Q01 | `FLOW_QA_Q01` | `{"qid":"Q01"}` |
| Q02 | `FLOW_QA_Q02` | `{"qid":"Q02"}` |
| Q03 | `FLOW_QA_STREAM` | `{"qid":"Q03","idleLimit":"3"}` |
| Q04 | `FLOW_QA_TABLE` | `{"qid":"Q04"}` |
| Q05 | `FLOW_QA_Q05` | `{"qid":"Q05"}` |
| Q06 | `FLOW_QA_STREAM` | `{"qid":"Q06","idleLimit":"3"}` |
| Q07 | `FLOW_QA_Q07` | `{"qid":"Q07"}` |
| Q08 | `FLOW_QA_STREAM` | `{"qid":"Q08","idleLimit":"3"}` |
| Q09 | `FLOW_QA_Q09` | `{"qid":"Q09"}` |
| Q10 | `FLOW_QA_Q10` | `{"qid":"Q10"}` |

响应里 `data.value` 结构：`answer`（抽到的选项）、`correct`（与标准答案是否一致）、`verdict`/`memo`（判定理由）、`stats`（中间量，部分题有）。

---

## 6. 本次改动范围

| 位置 | 内容 |
|---|---|
| `core-flow/.../flow/QA/code/` | 新增 26 个节点类 + `QaSupport`（Q01–Q10 全部逻辑） |
| `core-flow/.../resources/flow/QA/` | 新增 8 个 flow json |
| `core-flow/.../flow/Run/code/FlowCodeRun.java` | 原示例流程只解析画布不执行节点，已替换为真实执行 |
| `core-web/.../flow/FlowEngineController.java` | 加 `@CrossOrigin(origins="*")`，供前端直连 |

框架本身（`rsi-flow`）未改动。

---

## 7. 已知限制

1. 十题中九题依赖模型 key，无 key 时只有 Q10 能跑通；
2. 数据集需单独获取（见 5.1），不在仓库内；
3. `mvn install` 首次需联网拉依赖，离线环境会失败；
4. `core-test/cp.txt` 是本机 classpath 快照，需按第 2 节重新生成，不要直接复用别人的。
