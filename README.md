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

### 2.1 先解决框架依赖（唯一的外部前提）

#### 2.1.1 安装 flow 0.4.15 本地包（必做）

`pom.xml` 里 `cc.eamon.open:flow-spring-boot-starter` 的版本是 **0.4.15**。这个版本**没有发布到任何仓库**——私服上 `0.4.15` 目录直接 404，`maven-metadata.xml` 里也没有它，公网同样没有。它是从 `rsi-flow` 仓库 `dev_rsi` 分支源码本地构建出来的。

所以本仓库自带了一份编译产物：`libs/flow-0.4.15/`（8 个模块，合计 0.26 MB）。**编译前先把它装进本地仓库**：

Windows：

```powershell
powershell -ExecutionPolicy Bypass -File scripts\install-flow-0.4.15.ps1
```

macOS / Linux / Git Bash：

```bash
bash scripts/install-flow-0.4.15.sh
```

看到 8 行 `[ok]`（`flow`、`flow-model`、`flow-config`、`flow-remote`、`flow-route`、`flow-core`、`flow-spring-boot-starter`、`flow-test`）即成功。若 `mvn` 不在 PATH：Windows 加参数 `-Mvn "你的 mvn.cmd 完整路径"`，Linux 用 `MVN=/path/to/mvn bash scripts/install-flow-0.4.15.sh`。

> 为什么不让使用者自己从 `rsi-flow` 源码构建：`dev_rsi` 分支里只有**根 pom** 是 0.4.15，7 个子模块的 `<parent><version>` 仍写着 0.4.14，直接 `mvn clean install` 会静默产出 0.4.14 的 jar，`0.4.15` 目录永远不会出现。这里的包是先把 7 处 parent 版本对齐到 0.4.15 再构建的结果。

#### 2.1.2 私服凭据（`auth` / `common` 仍需联网拉取）

`pom.xml` 还依赖 `com.horsecoder:auth:0.1.15`、`com.horsecoder:common:0.1.15`，它们只发布在课程私服 `http://central.horsecoder.com:8081/repository/maven-releases/`，**未认证访问返回 401**。所以 `~/.m2/settings.xml` 里必须有课程下发的 `<server>` 配置，否则 `mvn install` 会停在 `Could not resolve dependencies`。

课程下发的 `settings.xml` 已包含所需凭据，关键是这条（`id` 必须是 `releases`，与 `pom.xml` 里的仓库 id 对齐）：

```xml
<server>
  <id>releases</id>
  <username>horsecoder-test</username>
  <password>（课程给的密码）</password>
</server>
```

放进 `~/.m2/settings.xml`（Windows 为 `%USERPROFILE%\.m2\settings.xml`）即可，Maven 会自动从私服拉取，无需其他操作。

> 已实测：**空本地仓库** + 2.1.1 的安装脚本 + 该 settings，`mvn install` 12 个模块全部 `BUILD SUCCESS`（`auth`/`common` 从私服正常拉取，未受 flow 包影响）。

### 2.2 编译

> Windows 上若后端进程还在运行，`clean` 会因 `core-starter-1.0.0-executable.jar` 被占用而报 `Failed to delete ...`。**编译前先关掉后端**。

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

`run-backend.ps1` / `run-backend.sh` 会把**工作目录固定到仓库根**，所以从任何位置调用都能找到 `notes/repair-set.json`。若手敲下面的 `java -cp` 命令，请先 `cd` 到仓库根——工作目录不对时流程不会报错，只会静默拿不到 context，表现为 Q10 返回 `answer: "?"`。

或手动：

```powershell
$cp = (Get-Content core-test\cp.txt -Raw).Trim() + ";core-test\target\test-classes;core-starter\target\classes;core-web\target\classes;core-common\target\classes;core-flow\target\classes;core-flow-domain\target\classes"
java -Dfile.encoding=UTF-8 -cp $cp com.horsecoder.common.whuTalent.core.test.starter.AppTestStarter
```

```bash
CP="$(cat core-test/cp.txt):core-test/target/test-classes:core-starter/target/classes:core-web/target/classes:core-common/target/classes:core-flow/target/classes:core-flow-domain/target/classes"
java -Dfile.encoding=UTF-8 -cp "$CP" com.horsecoder.common.whuTalent.core.test.starter.AppTestStarter
```

> **顺序不能颠倒**：依赖 jar（`cp.txt` 的内容，第一条是 `core-starter-1.0.0.jar`）必须排在 `target/classes` 前面。
> 框架的 flow 加载器取 classpath 中**第一个**名为 `flow` 的资源并从 jar 里枚举 `flow-*.json`；若目录型的 `target/classes/flow` 先被命中，会抛 `no protocol: f` 并把 8 个流程全部跳过，接口就只剩「流程未找到」。`run-backend.ps1` / `run-backend.sh` 已经按这个顺序拼好了。

启动实测 16–25 秒（首次要初始化内嵌 MariaDB 约 40 秒，机器较慢时更久）。看到 `Started AppStarter` 后端口 39910 就通了，可以先只用 Q10 验证（见第 4 节），确认引擎正常再去配数据集和 key。

> **关于数据库**：`AppTestStarter` 会先尝试拉起内嵌 MariaDB，JDBC 指向 `dev.database.horsecoder.com:49910`；该地址在绝大多数机器上解析不到，但**十题流程不读写数据库**，DB 不通不影响流程执行，可以忽略相关报错日志。

---

## 4. 验证（不需要模型 key）

`FLOW_QA_Q10` 是纯代码流程（切段 → 正则取数 → 减法判定），全程不调用模型，可用来验证"引擎真的在执行节点"。

> 前提：**先把数据集放好**（第 5.1 节）。Q10 虽然不调模型，但第一步仍要从 `repair-set.json` 里按 `qid` 取出题目原文与选项，缺这个文件同样会失败。

> **flowId 必须带命名空间前缀**：流程在 json 里的完整 id 是
> `@com.horsecoder.common.whuTalent.flowTesting.core/FLOW_QA_Q10`，
> 引擎是按这个完整 id 精确匹配的。只传 `FLOW_QA_Q10` 会得到 `流程未找到: FLOW_QA_Q10`。
> 前缀常量写在前端 `src/xpages/Login/test/qa_flows.ts` 的 `NS`，两边必须一致。

```bash
curl -X POST http://127.0.0.1:39910/api/engine/flow ^
  -H "Content-Type: application/json" ^
  -d "{\"flowId\":\"@com.horsecoder.common.whuTalent.flowTesting.core/FLOW_QA_Q10\",\"params\":{\"qid\":\"Q10\"}}"
```

PowerShell：

```powershell
$body = '{"flowId":"@com.horsecoder.common.whuTalent.flowTesting.core/FLOW_QA_Q10","params":{"qid":"Q10"}}'
Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:39910/api/engine/flow' -ContentType 'application/json' -Body $body
```

期望返回（实测约 0.6 秒）：`data.value.answer = D`、`data.value.correct = true`、`stats = {"2023":37,"2024":41}`。看到这组值，说明编译、装配、节点执行、HTTP 入口整条链路都通了。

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

下表的 flowId 是短名，实际请求要拼前缀，即 `@com.horsecoder.common.whuTalent.flowTesting.core/<下表的 flowId>`：

| 题 | flowId（短名） | params |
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

一次跑一题的 PowerShell 模板（把 `$short` 和 `$params` 换掉即可）：

```powershell
$short  = 'FLOW_QA_Q01'
$params = '{"qid":"Q01"}'
$body   = '{"flowId":"@com.horsecoder.common.whuTalent.flowTesting.core/' + $short + '","params":' + $params + '}'
(Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:39910/api/engine/flow' -ContentType 'application/json' -Body $body).data.value
```

响应里 `data.value` 结构：`answer`（抽到的选项）、`correct`（与标准答案是否一致）、`verdict`/`memo`（判定理由）、`stats`（中间量，部分题有）。

---

## 6. 本次改动范围

| 位置 | 内容 |
|---|---|
| `core-flow/.../flow/QA/code/` | 新增 26 个节点类 + `QaSupport`（Q01–Q10 全部逻辑） |
| `core-flow/.../resources/flow/QA/` | 新增 8 个 flow json |
| `core-flow/.../flow/Run/code/FlowCodeRun.java` | 原示例流程只解析画布不执行节点，已替换为真实执行 |
| `core-web/.../flow/FlowEngineController.java` | 加 `@CrossOrigin(origins="*")`，供前端直连 |
| `core-flow/.../flow/data/code/` + `resources/flow/data/` | 新增 `FLOW_DATA_LOAD` 流程：从 LongBench v2 全量 503 题中按 `qid` 取题（`DatasetSupport` 走 `index.json` 字节偏移，不整份载入内存） |
| `libs/flow-0.4.15/` | 框架 0.4.15 的 8 个模块产物（0.26 MB），因该版本未发布到任何仓库，随仓库自带 |
| `scripts/install-flow-0.4.15.{ps1,sh}` | 把上述 8 个模块装进本地 Maven 仓库的一键脚本 |
| `pom.xml` | `flow-version` 由 `0.4.14` 升到 `0.4.15`（为了 `FlowEngine.addFlow` / `getFlows`） |

框架 `rsi-flow` 的**源码**没有改动，但本地构建时修了它的一处版本号缺陷：`dev_rsi` 分支的 7 个子模块 `pom.xml` 里 `<parent><version>` 仍是 `0.4.14`，而根 pom 已是 `0.4.15`，导致构建产物静默落回 `0.4.14`。对齐这 7 处之后才得到 0.4.15 的 jar，即 `libs/flow-0.4.15/` 中的内容。

---

## 7. 已知限制

1. 十题中九题依赖模型 key，无 key 时只有 Q10 能跑通；
2. 数据集需单独获取（见 5.1），不在仓库内；
3. `mvn install` 首次需联网拉依赖，离线环境会失败；
4. `core-test/cp.txt` 是本机 classpath 快照，需按第 2 节重新生成，不要直接复用别人的。
