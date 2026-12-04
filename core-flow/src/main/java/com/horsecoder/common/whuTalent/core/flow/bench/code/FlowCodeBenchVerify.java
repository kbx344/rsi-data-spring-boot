package com.horsecoder.common.whuTalent.core.flow.bench.code;

import cc.eamon.open.flow.core.FlowEngine;
import cc.eamon.open.flow.core.stereotype.Flow;
import cc.eamon.open.flow.spring.FlowComponent;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.HashMap;
import java.util.Map;

/**
 * 答案核验（对比式）
 *
 * FLOW_BENCH_VERIFY
 *
 * 拿已经选出来的答案，回头判断它是不是四个里最站得住的那个。
 *
 * 第一版是"确认式"：问模型"当前答案的每个分句能不能在原文里找到支持"。
 * 实测发现这条路走不通——同一道题传进错误答案 A（标准答案是 D），
 * 三个分句全被判 support，verdict 给了 pass。原因是原文确实写了技术战略、
 * 信息化、效率提升，A 的说法"沾边"，只是比 D 笼统。确认式的问题就在这：
 * 只要有一句原文能沾上边，几乎任何选项都能过。
 *
 * 改成对比式：先对四个选项各给一个支持强度（strong / partial / absent / contradicted），
 * 再问哪个最强。单选题要的本来就是"最准确的一个"，而不是"能不能被支持"。
 *
 * 更关键的是解析层加了一致性校验：不管模型自己写 pass 还是 fail，
 * 代码都会比较四个强度，只要当前答案不是最强的那个就强制翻案。
 * 模型在"给结论"这件事上偏保守（倾向维持原答案），这层校验就是防它。
 *
 * @param question 题干
 * @param choices  四个选项
 * @param answer   当前答案（A-D）
 * @param evidence 证据材料
 * @result verify    核验细节 JSON
 * @result verdict   pass / fail / unknown
 * @result newAnswer  核验后的最终答案
 */
@FlowComponent
public class FlowCodeBenchVerify {

    private static final String[] ABCD = {"A", "B", "C", "D"};

    private static final String SYS =
            "你在核验一道单选题的候选答案。做法是对比，不是确认。"
            + "给你题干、四个选项、当前答案和原文证据。按三步走："
            + "第一步，对四个选项逐个评估原文支持强度："
            + "strong —— 原文有直接陈述，且该选项的每个限定条件都在原文里得到印证；"
            + "partial —— 原文只支持其中一部分，或者原文的表述比该选项更宽泛、更笼统；"
            + "absent —— 原文没提到该选项的关键内容；"
            + "contradicted —— 原文明确推翻该选项的某个分句。"
            + "第二步，在四个里挑支持强度最高的。并列时，选限定条件被原文印证得更细的那个。"
            + "第三步，最高强度若不是当前答案，verdict 填 fail 并把它填进 better；否则 verdict 填 pass，better 留空。"
            + "两条重要约束："
            + "1) 宁可承认多个选项都被部分支持，也不要为了给结论硬说某个选项 strong；"
            + "2) 也不能因为都能沾边就判当前答案 pass——被支持得更宽泛、更笼统的选项，强度只能给 partial。"
            + "只输出 JSON：{\"choice\":\"A\",\"scores\":[{\"choice\":\"A\",\"strength\":\"partial\","
            + "\"evidence\":\"引用原文一句\"},{\"choice\":\"B\",...},{\"choice\":\"C\",...},"
            + "{\"choice\":\"D\",...}],\"verdict\":\"pass|fail\",\"better\":\"D\",\"reason\":\"一句话\"}";

    @Flow("FLOW_BENCH_VERIFY")
    public void flowCodeBenchVerify(
            String question,
            String choices,
            String answer,
            String evidence
    ) {
        String verify = "{}";
        String verdict = "unknown";
        String newAnswer = answer == null ? "?" : answer.trim().toUpperCase();
        try {
            String user = "题干：\n" + question + "\n\n四个选项：\n" + choices
                    + "\n\n当前答案：" + newAnswer
                    + "\n\n原文证据：\n" + BenchSupport.truncate(evidence, BenchSupport.EVIDENCE_MAX)
                    + "\n\n请对四个选项逐一评估支持强度，再判断当前答案是不是最强的那个。";

            String out = BenchSupport.callLlm(SYS, user, 8000);
            int a = out.indexOf('{');
            int b = out.lastIndexOf('}');
            if (a >= 0 && b > a) {
                verify = out.substring(a, b + 1);
                JsonNode root = BenchSupport.JSON.readTree(verify);

                Map<String, String> strength = new HashMap<String, String>();
                for (JsonNode s : root.path("scores")) {
                    String c = s.path("choice").asText("").trim().toUpperCase();
                    String st = s.path("strength").asText("").trim().toLowerCase();
                    if (c.length() == 1 && "ABCD".indexOf(c.charAt(0)) >= 0) {
                        strength.put(c, st);
                    }
                }

                // 代码级校验：不信任模型自己的 verdict，按强度重新算一遍。
                // 模型倾向维持原答案，只靠它自己说 fail 基本等不到。
                String cur = newAnswer;
                int curRank = rank(strength.get(cur));
                String best = cur;
                int bestRank = curRank;
                for (String c : ABCD) {
                    int r = rank(strength.get(c));
                    if (r > bestRank) {
                        bestRank = r;
                        best = c;
                    }
                }

                if (curRank < 0 && bestRank < 0) {
                    verdict = "unknown";
                } else if (!best.equals(cur) && bestRank >= 1) {
                    verdict = "fail";
                    newAnswer = best;
                } else if (bestRank >= 1) {
                    verdict = "pass";
                } else {
                    verdict = "unknown";
                }

                // 模型给了 fail 且指向一个有效选项，但代码算出来是 pass 时，
                // 以代码为准（强度表不支持翻案），避免来回横跳。
            } else {
                verify = "{\"raw\":\"" + BenchSupport.head(out, 500).replace("\"", "'") + "\"}";
                verdict = "unknown";
            }
        } catch (Exception e) {
            verify = BenchSupport.errorJson(e);
            verdict = "unknown";
        }
        FlowEngine.instance().register("verify", verify);
        FlowEngine.instance().register("verdict", verdict);
        FlowEngine.instance().register("newAnswer", newAnswer);
    }

    /** 支持强度排序：strong > partial > absent > contradicted */
    private static int rank(String s) {
        if (s == null) {
            return -1;
        }
        String v = s.trim().toLowerCase();
        if ("strong".equals(v)) {
            return 3;
        }
        if ("partial".equals(v)) {
            return 2;
        }
        if ("absent".equals(v)) {
            return 1;
        }
        if ("contradicted".equals(v)) {
            return 0;
        }
        return -1;
    }
}