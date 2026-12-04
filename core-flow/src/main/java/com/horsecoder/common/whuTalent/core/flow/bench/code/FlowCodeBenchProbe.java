package com.horsecoder.common.whuTalent.core.flow.bench.code;

import cc.eamon.open.flow.core.FlowEngine;
import cc.eamon.open.flow.core.stereotype.Flow;
import cc.eamon.open.flow.spring.FlowComponent;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 把四个选项翻译成原文里的检索短语
 *
 * FLOW_BENCH_PROBE
 *
 * 来自 QA 包的 FLOW_QA_PROBE_BUILD，改动只有一处：把"招股书、年报、手册、法律文件"
 * 换成通用的"各类长文档"，因为 503 题里有代码仓库、对话记录、学术论文、财报、词典。
 *
 * 它解决的是检索层最要命的一个问题：选项是人写的概括语（"High R&D investment"），
 * 原文写的是 "research and development expenses"，拿选项原文去匹配几乎打不中。
 * 所以先用一次很便宜的模型调用（输入只有题干加四个选项），把每个选项翻成
 * 3-6 个"原文里会逐字出现"的短语，再拿去打分。
 *
 * 这一节点是 RETRIEVE 能否有用的前提。它挂了还有兜底（直接拿选项原文当短语），
 * 但兜底的命中率明显差。
 *
 * @param question 题干
 * @param choices 四个选项
 * @param materialHead 材料开头，用于判断文体与术语体系
 * @result propositions 每个选项一组检索短语：[{"id":"A","claim":"...","probes":["..."]}]
 */
@FlowComponent
public class FlowCodeBenchProbe {

    private static final String SYS =
            "你在把单选题的四个选项翻译成原文里的检索短语，供全文精确检索使用。"
            + "用户会先给你这份材料的开头，只用来判断它的文体、领域和术语体系，不要据此答题。"
            + "每个选项给出 3 到 6 个英文短语，要求："
            + "1) 必须用材料自己的术语，而不是选项里的抽象概括词。材料讲 informatization 就写 "
            + "informatization，不要写 technology empowerment；材料讲 judicial reform 就写 "
            + "judicial reform，不要写 improving the system。抄材料里已经出现过的说法最保险；"
            + "2) 优先给名词短语和短标识（代码里的标识符、文档里的固定搭配、表格里的列名都算），"
            + "不要给整句；"
            + "3) 覆盖同义说法与常见缩写（如 research and development / R&D，"
            + "initial public offering / IPO / listing）；"
            + "4) 不要给过于宽泛的词（the、company、data、value 这种几乎每页都有的不算）；"
            + "5) 短语保持原文大小写形态，但比对时不区分大小写。"
            + "只输出 JSON 数组：[{\"id\":\"A\",\"claim\":\"选项原文\",\"probes\":[\"...\",\"...\"]}, ...]，"
            + "四个元素，只输出 JSON，不要任何解释。";

    @Flow("FLOW_BENCH_PROBE")
    public void flowCodeBenchProbe(
            String question,
            String choices,
            String materialHead
    ) {
        String propositions = "[]";
        try {
            String user = "材料开头（仅用于判断文体与术语，不要答题）：\n"
                    + BenchSupport.head(materialHead, 12000)
                    + "\n\n题目：\n" + question + "\n\n四个选项：\n" + choices
                    + "\n\n请为每个选项输出 3-6 个材料里会出现原文的检索短语。";
            String out = BenchSupport.callLlm(SYS, user, 8000);
            int a = out.indexOf('[');
            int b = out.lastIndexOf(']');
            if (a >= 0 && b > a) {
                propositions = out.substring(a, b + 1);
            }
            JsonNode arr = BenchSupport.JSON.readTree(propositions);
            if (!arr.isArray() || arr.size() == 0) {
                propositions = fallback(choices);
            }
        } catch (Exception e) {
            propositions = fallback(choices);
        }
        FlowEngine.instance().register("propositions", propositions);
    }

    /** 模型挂了就拿选项原文兜底，至少能跑 */
    private String fallback(String choices) {
        try {
            JsonNode c = BenchSupport.JSON.readTree(choices == null ? "{}" : choices);
            StringBuilder sb = new StringBuilder("[");
            boolean first = true;
            for (String k : new String[]{"A", "B", "C", "D"}) {
                String v = c.path(k).asText("");
                if (v.isEmpty()) {
                    continue;
                }
                if (!first) {
                    sb.append(",");
                }
                sb.append("{\"id\":\"").append(k).append("\",\"claim\":\"")
                        .append(v.replace("\"", "'")).append("\",\"probes\":[\"")
                        .append(v.toLowerCase().replace("\"", "'")).append("\"]}");
                first = false;
            }
            sb.append("]");
            return sb.toString();
        } catch (Exception e) {
            return "[]";
        }
    }
}