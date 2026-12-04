package com.horsecoder.common.whuTalent.core.flow.bench.code;

import cc.eamon.open.flow.core.FlowEngine;
import cc.eamon.open.flow.core.stereotype.Flow;
import cc.eamon.open.flow.spring.FlowComponent;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 选项辨析（排除法）
 *
 * FLOW_BENCH_COMPARE
 *
 * 它不回答题目，只把四个选项的差异摆到明面上，并标出能被原文推翻的那些。
 *
 * 为什么需要它：LongBench v2 里最难的那批题，四个选项往往只差一个限定词
 * （all 与 most、before 与 after、包含与排除、一般办公与具体办案）。
 * 直接让模型裁决时，它会挑和原文重合字数最多的那个，而重合最多的恰恰常是错的
 * ——出题人就是靠替换一个词来造错误项。
 *
 * 第一版太软：实测它正确找出了 A 和 D 的差异，但 eliminated 是空的，
 * stillAlive 四个全在，note 写"没有逐字明确推翻其余选项"。等于只做了"找差异"，
 * 没做"排除"。所以这一版加了两条硬要求：
 * 一是 diff 必须落到具体词（原话里的词），不许写"范围更窄""更具体"这类描述；
 * 二是每个选项都要标 mentioned（原文有没有提到它那个限定条件），
 *    并且 eliminated 必须附原文引用，没有引用的不算排除。
 *
 * 和 VERIFY 的分工：COMPARE 在裁决之前横向比四个选项；
 * VERIFY 在裁决之后纵向核对某个答案。方向不同，不能互相替代。
 *
 * @param question 题干
 * @param choices  四个选项
 * @param evidence 证据材料
 * @result compare    辨析结果 JSON
 * @result conflicts  最像的两个差在哪个具体词
 * @result eliminated 已被原文推翻的选项（带引用才算），逗号分隔
 */
@FlowComponent
public class FlowCodeBenchCompare {

    /** 辨析不需要读完 16 万，8 万足够看清差异，省一半输入 */
    private static final int MAX_INPUT = 80_000;

    private static final String SYS =
            "你在做单选题的选项辨析，不回答题目。给定题干、四个选项和原文证据，完成三件事："
            + "1) 找出最相似的两个选项，把差异落到具体词上：diff 必须是原文或选项里真实出现的词，"
            + "写成\"X 用 office efficiency，Y 用 case handling\"这种形式。"
            + "禁止写\"范围更窄\"\"更具体\"\"侧重点不同\"这类描述性说法；"
            + "2) 对四个选项逐个标注 mentioned：原文有没有提到该选项特有的那个限定条件。"
            + "选项之间共有的部分不算，只看它区别于其他选项的那个词；"
            + "3) 只有原文明确推翻某选项的某个分句时，才把 status 标为 eliminated，"
            + "并且 quote 里必须原样引用推翻它的那句话。找不到推翻依据就标 alive，不要猜。"
            + "注意：与原文措辞高度重合、只替换了一个关键概念的选项，往往是被故意做成错误的，"
            + "不要因为重合度高就认为它成立。"
            + "只输出 JSON：{\"pairs\":[{\"a\":\"A\",\"b\":\"D\",\"diff\":\"...\","
            + "\"words\":[\"旧词\",\"新词\"]}],"
            + "\"options\":[{\"choice\":\"A\",\"mentioned\":true,"
            + "\"status\":\"alive|eliminated\",\"quote\":\"\"}],"
            + "\"stillAlive\":[\"A\",\"B\"],\"note\":\"一句话\"}，不要任何解释。";

    @Flow("FLOW_BENCH_COMPARE")
    public void flowCodeBenchCompare(
            String question,
            String choices,
            String evidence
    ) {
        String compare = "{}";
        String conflicts = "";
        String eliminated = "";
        try {
            String user = "题干：\n" + question + "\n\n四个选项：\n" + choices
                    + "\n\n原文证据：\n" + BenchSupport.truncate(evidence, MAX_INPUT)
                    + "\n\n请按要求输出辨析 JSON。";
            String out = BenchSupport.callLlm(SYS, user, 8000);

            int a = out.indexOf('{');
            int b = out.lastIndexOf('}');
            if (a >= 0 && b > a) {
                compare = out.substring(a, b + 1);
                JsonNode root = BenchSupport.JSON.readTree(compare);

                JsonNode pairs = root.path("pairs");
                if (pairs.isArray() && pairs.size() > 0) {
                    JsonNode p0 = pairs.get(0);
                    conflicts = p0.path("a").asText("?") + " vs " + p0.path("b").asText("?")
                            + "：" + p0.path("diff").asText("");
                }

                // 只认"标了 eliminated 且附了原文引用"的选项。
                // 没有引用的排除没有依据，宁可当它还存在。
                StringBuilder el = new StringBuilder();
                for (JsonNode o : root.path("options")) {
                    String status = o.path("status").asText("").trim().toLowerCase();
                    String quote = o.path("quote").asText("").trim();
                    String c = o.path("choice").asText("").trim().toUpperCase();
                    if ("eliminated".equals(status) && !quote.isEmpty() && c.length() == 1) {
                        if (el.length() > 0) {
                            el.append(",");
                        }
                        el.append(c);
                    }
                }
                eliminated = el.toString();
            } else {
                compare = "{\"raw\":\"" + BenchSupport.head(out, 500).replace("\"", "'") + "\"}";
            }
        } catch (Exception e) {
            compare = BenchSupport.errorJson(e);
        }
        FlowEngine.instance().register("compare", compare);
        FlowEngine.instance().register("conflicts", conflicts);
        FlowEngine.instance().register("eliminated", eliminated);
    }
}