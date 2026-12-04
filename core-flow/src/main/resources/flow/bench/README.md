# bench —— 全量评测（503 题）skill 库

与 `flow/QA` 分开：那套是十道修复题（repair-set.json，靠 `no` 取题）的端到端流程，
这套是给 data.json 503 题用的可复用 skill。两套互不依赖，删掉任一套都不影响另一套。

包路径 `com.horsecoder.common.whuTalent.core.flow.bench.code`。
`AppStarter` 的 `@FlowScan(flowPackages="...core.flow")` 已经覆盖，不需要改扫描配置。

## 迁移清单

| 本包 | 来源 | 处理 |
|---|---|---|
| `BenchSupport` | `QaSupport` | **改写**。取数改按 `_id` / `id` 匹配（不再认纯数字题号，那属于十题集）、段长 12000 可配、去掉 Q01 专用的 `buildSegments`（原来里面硬编码了 `"The Elementary Forms"` 分两本书） |
| `FlowCodeBenchLoad` | — | **新增**。入口节点，把取数从各节点里抽出来 |
| `FlowCodeBenchSplit` | `FlowCodeQaSplitChunks` | **改动**。取数换成 loadItem(key)；段长 15 万 → 12000（可配）；补输出 `segCount` |
| `FlowCodeBenchStream` | `FlowCodeQaStreamRead` | **原样搬**。逻辑一字未改，只换支撑类 |
| `FlowCodeBenchProbe` | `FlowCodeQaProbeBuild` | **小改**。系统提示里"招股书/年报/手册/法律文件"改成通用领域；`max_tokens` 抬到 8000 |
| `FlowCodeBenchFuse` | `FlowCodeQaFuse` | **原样搬**。只改文案，`stats` 允许为空 |
| `FlowCodeBenchDecide` | `FlowCodeQaDecide` | **小改**。删掉"两本书"那条（Q01 专用），补"必选一个、不许答 none of the above"（对应基线里 3 条 Invalid） |

没搬过来的，以及原因：

- `SPLIT_DOCS`：页眉正则写死 `Annual Report on International Commercial Arbitration in China (20\d\d)`，只认法学年报
- `SUMMARIZE`：系统提示写死"司法审查、仲裁协议、案件数量与标的额"，只认法律文档
- `NUM_SCAN`：正则写死 Nike 年报句式
- `TABLE_SCAN` / `ENTITY_SCAN` / `GATHER_CAUSE` / `GATHER_STATS` / `CALC_DECIDE` / `DECIDE_NOT` / `DECIDE_CONFLICT` / `LOCATE` / `SPLIT` / `SPLIT_ENTITY` / `HYPOTHESIZE*`：绑题型

## 节点名

全部以 `FLOW_BENCH_` 开头，与 QA 包的 `FLOW_QA_` 不冲突，可以同时注册。

- `FLOW_BENCH_LOAD` —— 按 key 取题，输出 meta/question/choices/answerKey/context
- `FLOW_BENCH_SPLIT` —— 按 key 取题并切段，输出 segments/segCount
- `FLOW_BENCH_PROBE` —— 选项 → 原文检索短语，输出 propositions
- `FLOW_BENCH_STREAM` —— 逐段顺序读，输出 memo
- `FLOW_BENCH_FUSE` —— 拼接证据，输出 evidence
- `FLOW_BENCH_DECIDE` —— 裁决判分，输出 answer/correct/verdict

## 还没做的（待讨论）

- `FLOW_BENCH_RETRIEVE` —— 按 propositions 给各段打分、挑 top-k 拼证据。这是救超窗题的核心，纯 CPU 不调模型
- `FLOW_BENCH_EVAL` —— 跑完按 id 和基线 jsonl 对账，出准确率表
- `FLOW_BENCH_PLAN` —— LLM 看探针特征决定走哪条读法

## 改完代码必须重新 install 两个模块

这一点不写清楚必踩：`core-starter` 的 pom 里有 `maven-remote-resources-plugin`，
把 `core-flow` 的 resources（也就是 `flow/**.json`）打进自己的 jar。而 classpath 里
`core-starter-1.0.0.jar` 排在 `core-flow/target/classes` 前面，框架
`ResourceLoader` 用 `getResource("flow")` 只取第一个命中的目录。

结果就是：只跑 `mvn compile` 时，框架读的仍是 jar 里的旧 json，新加的流程一律
「流程未找到」，而日志里只有一行 `ClassNotFoundException: ...flow.domain...` 的干扰信息。

正确顺序：

```
mvn -pl core-flow install -DskipTests
mvn -pl core-starter install -DskipTests
```

验证是否生效：`jar tf %USERPROFILE%\.m2\...\core-starter-1.0.0.jar | findstr flow/bench`
应该能看到 `flow/bench/flow-bench-*.json`。

## 配置项

| 参数 | 环境变量 | 默认 |
|---|---|---|
| `-Dbench.data.path` | `BENCH_DATA_PATH` | `data/data.json` |
| `-Dbench.seg.chars` | `BENCH_SEG_CHARS` | `12000` |
| `-Dbench.evidence.max` | `BENCH_EVIDENCE_MAX` | `160000` |
| `-Dbench.key.path` | `BENCH_KEY_PATH` | `notes/.llm-key` |
| — | `THINGO_API_KEY` | 优先于 key 文件 |