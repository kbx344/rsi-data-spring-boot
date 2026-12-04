package com.horsecoder.common.whuTalent.core.flow.bench.code;

import cc.eamon.open.flow.core.FlowEngine;
import cc.eamon.open.flow.core.stereotype.Flow;
import cc.eamon.open.flow.spring.FlowComponent;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

@FlowComponent
public class FlowCodeBenchPlan {

    private static final String NS = "@com.horsecoder.common.whuTalent.flowTesting.core/";

    /** 当编排示例用的现成流程 */
    private static final String EXAMPLE_FLOW = NS + "FLOW_QA_Q02";

    /** 给模型看的零件清单：入参、出参、成本 */
    private static final String CATALOG =
            "FLOW_BENCH_LOAD｜取题。原文不超过16万字符时给全文，可直接裁决；超过则只给开头2000字。入 key。出 question/choices/answerKey/context/contextHead/ctxChars/ctxFull/evidence。evidence 与 context 内容相同，供 DECIDE 直接消费。\n"
            + "FLOW_BENCH_SPLIT｜切段。入 key。出 question/choices/answerKey/segments/segCount/materialHead。纯代码0.2秒。适用于原文超过16万字符、必须分段的题。与 LOAD 二选一，绝不能同时出现。\n"
                    + "FLOW_BENCH_ROUTE｜输出一段读法建议文字，纯代码零成本，但不改变流程走向，下游没有零件消费它。除非你要留痕，否则不必用。\n"
                    + "FLOW_BENCH_GREP｜按词精确检索。入 segments/terms（terms 是 JSON 数组字符串，关键词由你给出）。出 hits/hitCount。纯代码毫秒级。适用于题干里出现明确的人名、编号、字段名、专有名词，想先定位到具体段落再细读。\n"
                    + "FLOW_BENCH_PROBE｜把四个选项翻译成原文里的用词。入 question/choices/materialHead。出 propositions。模型25秒。只要后面要检索，前面就必须有它，否则 RETRIEVE 没有检索词。\n"
                    + "FLOW_BENCH_RETRIEVE｜按选项检索证据片段。入 question/choices/propositions/segments。出 evidence/hitStats。模型12秒。适用于长文，需要从几十上百段里挑出与选项相关的几段。\n"
                    + "FLOW_BENCH_STREAM｜顺序通读全篇。入 segments/question/choices/idleLimit。出 memo。模型，每段一次调用，61段约10分钟。只在必须读完全篇才能回答的概括题、总结题上用，其他场景一律不要用。\n"
                    + "FLOW_BENCH_NUM_SCAN｜表格题、统计题、排名题专用。从段落中抽取 行名/指标/数值/单位 四元组。入 segments/question/segIds。出 numbers/numCount。模型15秒。题目问数字、比例、排名、最大最小、增长多少时必须考虑它。\n"
                    + "FLOW_BENCH_COMPARE｜四个选项横向辨析。入 question/choices/evidence。出 compare/conflicts/eliminated。模型16秒。适用于选项表述接近、都在原文出现过、容易混淆的情况；选项差异一目了然时不必用。\n"
                    + "FLOW_BENCH_FUSE｜把多路证据按固定体例合并成一份。入 evidence/digest/stats。出 evidence。纯代码。当前面同时有 STREAM 的笔记和 RETRIEVE 的片段、需要合并时用。\n"
                    + "FLOW_BENCH_DECIDE｜裁决。入 question/choices/evidence/answerKey。出 answer/correct/verdict。模型15秒。流程必须以它结尾。\n"
                    + "FLOW_BENCH_VERIFY｜对已给出的答案做二次核验，可能翻案。入 question/choices/answer/evidence。出 verify/verdict/newAnswer。模型90秒，最贵。只在你不确定、或选项之间存在强干扰时用；确定就别加，它会把整个流程拖到两分钟以上。";

    @Flow("FLOW_BENCH_PLAN")
    public void flowCodeBenchPlan(String key) {
        String planFlowId = "";
        String prompt = "";
        String plan = "";
        String error = "";
        try {
            JsonNode item = BenchSupport.loadItem(key);
            if (item == null) {
                throw new IllegalStateException("数据集中找不到：" + key);
            }
            String ctx = item.path("context").asText("");
            int chars = ctx.length();
            int segs = Math.max(1, (chars + BenchSupport.SEG_CHARS - 1) / BenchSupport.SEG_CHARS);

            ObjectMapper om = new ObjectMapper();
            om.setSerializationInclusion(JsonInclude.Include.NON_EMPTY);
            String example = om.writeValueAsString(FlowEngine.instance().getFlows().get(EXAMPLE_FLOW));

            String suffix = key.length() > 6 ? key.substring(key.length() - 6) : key;
            String planId = NS + "FLOW_PLAN_" + suffix;

            prompt = "以下是流程配置格式，以及一个已经跑通的示例：\n"
                    + example
                    + "\n\n参考如上示例的编排结构，为下面这道题生成一个新的流程配置 JSON。\n"
                    + "要生成的流程 id 为：" + planId + "\n"
                    + "这个编排的目标是：从给定长文档中定位依据，为一道四选一单选题选出唯一正确答案。\n\n"
                    + "题目信息：\n"
                    + "题干：" + item.path("question").asText("") + "\n"
                    + "四个选项：\n" + BenchSupport.choicesOf(item) + "\n"
                    + "原文字符数：" + chars + "（切段后约 " + segs + " 段，每段 " + BenchSupport.SEG_CHARS + " 字符）\n"
                    + "题型：domain=" + item.path("domain").asText("")
                    + "，difficulty=" + item.path("difficulty").asText("")
                    + "，length=" + item.path("length").asText("") + "\n"
                    + "原文开头 1500 字符：\n" + BenchSupport.head(ctx, 1500) + "\n\n"
                    + "先判断全文装不装得下，这决定整条流程的骨架：\n"
                    + "- 原文不超过16万字符：LOAD 拿全文 → DECIDE，就两个节点。全文已经在上下文里，不要再加 RETRIEVE、GREP、NUM_SCAN，它们是为分段场景设计的；\n"
                    + "- 原文超过16万字符：SPLIT 切段，再按需要加零件——定位证据加 PROBE+RETRIEVE；问数字/比例/排名加 NUM_SCAN；题干有明确人名编号可先 GREP；选项接近加 COMPARE；没把握加 VERIFY。\n"
                    + "节点数由题目决定，2 到 6 个都正常，不要照抄示例的数量。\n"
                    + "- 题目问数字、比例、排名、最大最小、增长多少：必须加 NUM_SCAN；\n"
                    + "- 题干里有明确的人名、编号、字段名：可以先 GREP 定位再读；\n"
                    + "- 四个选项表述接近、都像原文里的句子：加 COMPARE；差异明显就不必；\n"
                    + "- 只有必须通读全篇才能总结的概括题才用 STREAM，它极慢。\n"
                    + "规则：\n"
                    + "- 每个节点的 results 必须逐字照抄零件清单里该零件的出参名，不许改名、不许合并、不许自创；\n"
                    + "- LOAD 和 SPLIT 二选一，绝对不能同时出现；\n"
                    + "- 第一个零件必须是 LOAD 或 SPLIT，最后一个必须是 DECIDE；\n"
                    + "- 节点之间线性串联，routes 的 condition 一律写 \"true\"，不要写条件表达式；\n"
                    + "- 流程级 results 只声明实际有节点产出的变量；\n"
                    + "- 流程入参只有一个 key（String）；前面节点的输出名必须对应后续节点的输入名，名字不一致下游拿到空值。\n\n"
                    + CATALOG;

            plan = BenchSupport.callLlm("你是流程编排器，只输出 JSON，不要任何解释。", prompt, 8000);
            // 模型输出可能带 ```json 包裹，先剥出花括号区间再解析
            String json = plan.trim();
            int a = json.indexOf('{');
            int b = json.lastIndexOf('}');
            if (a < 0 || b <= a) {
                throw new IllegalStateException("编排结果里没有 JSON");
            }
            json = json.substring(a, b + 1);

            // 动态注册：只放进内存注册表，不执行
            FlowEngine.instance().addFlow(json);

            // addFlow 的失败是静默的——框架内部 catch 住只打日志，
            // 之后 run 才报“流程未找到”，现场就断了。所以必须自己回查。
            if (!FlowEngine.instance().getFlows().containsKey(planId)) {
                throw new IllegalStateException("注册失败，流程没进注册表：" + planId);
            }
            planFlowId = planId;
        } catch (Exception e) {
            error = e.getClass().getSimpleName() + ": " + (e.getMessage() == null ? "" : e.getMessage());
        }
        FlowEngine.instance().register("prompt", prompt);
        FlowEngine.instance().register("plan", plan);
        FlowEngine.instance().register("planError", error);
        FlowEngine.instance().register("planFlowId", planFlowId);
    }
}
