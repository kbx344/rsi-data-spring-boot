package com.horsecoder.common.whuTalent.core.flow.bench.code;

import cc.eamon.open.flow.core.FlowEngine;
import cc.eamon.open.flow.core.stereotype.Flow;
import cc.eamon.open.flow.spring.FlowComponent;

import java.util.Locale;

/**
 * 读法建议
 *
 * FLOW_BENCH_ROUTE
 *
 * 这个节点不调模型，只把"这题该用什么读法"算成一个确定性结论。
 * 它不替编排做决定，只给一个依据充分的建议和理由，最终接不接、怎么接还是上层的事。
 *
 * 为什么值得单独成节点：LLM 每次拿到新题都要重新判断"全读还是检索"，
 * 而这个判断其实有硬指标（字符数、段数、问法），每次都重新推理既慢又不稳定。
 * 固化成规则之后，同一道题永远得到同一个建议，编排才可复现。
 *
 * 判断顺序是有讲究的：
 * 1) 装得下就整份读——短题上检索只会把本来能答对的题搞坏；
 * 2) 概括类问题（主旨、目的、最佳标题）必须通读，检索挑出来的局部段落
 *    天然回答不了"整体在讲什么"，这类题走 STREAM；
 * 3) 段数多到检索也难覆盖（超过 200 段，等于 240 万字符以上）时，
 *    先用 GREP 定位再读，比在 200 段里挑 top-10 可靠；
 * 4) 其余走 RETRIEVE。
 *
 * @param question 题干
 * @param choices  四个选项
 * @param ctxChars 原文字符数（LOAD 或 SPLIT 产出）
 * @param segCount 段数（SPLIT 产出）
 * @param meta     分类信息（LOAD 产出，可为空）
 * @result suggestion full / stream / grep_first / retrieve
 * @result reason     一句话依据
 * @result routeFacts 判断依据（排查与对账用）
 */
@FlowComponent
public class FlowCodeBenchRoute {

    /** 超过这么多段，检索的 top-k 覆盖不了全局，先定位更稳 */
    private static final int GREP_FIRST_SEGS = 200;

    /** 概括类问法的特征词 */
    private static final String[] SUMMARY_HINTS = {
            "main idea", "main purpose", "primarily about", "mainly about", "best title",
            "best summarizes", "overall", "summarize", "summary of", "central theme",
            "author's purpose", "primary purpose", "mainly discuss", "general topic"
    };

    @Flow("FLOW_BENCH_ROUTE")
    public void flowCodeBenchRoute(
            String question,
            String choices,
            String ctxChars,
            String segCount,
            String meta
    ) {
        String suggestion = "retrieve";
        String reason = "";
        String facts = "{}";
        try {
            long chars = parseLong(ctxChars);
            int segs = (int) parseLong(segCount);
            String q = question == null ? "" : question.toLowerCase(Locale.ROOT);

            StringBuilder sb = new StringBuilder("{");
            sb.append("\"ctxChars\":").append(chars).append(",");
            sb.append("\"segCount\":").append(segs).append(",");

            boolean summaryQ = false;
            for (String h : SUMMARY_HINTS) {
                if (q.contains(h)) {
                    summaryQ = true;
                    reason = "题干问的是整体（命中 \"" + h + "\"），局部检索回答不了";
                    break;
                }
            }
            sb.append("\"summaryQuestion\":").append(summaryQ).append(",");

            if (chars > 0 && chars <= BenchSupport.EVIDENCE_MAX) {
                suggestion = "full";
                reason = "全文 " + chars + " 字符，在证据上限 "
                        + BenchSupport.EVIDENCE_MAX + " 之内，整份读即可";
            } else if (summaryQ) {
                suggestion = "stream";
            } else if (segs > GREP_FIRST_SEGS) {
                suggestion = "grep_first";
                reason = "共 " + segs + " 段，超过 " + GREP_FIRST_SEGS
                        + " 段，在这么多段里取 top-k 覆盖不了全局，先按关键词定位再读";
            } else if (chars > 0) {
                suggestion = "retrieve";
                reason = "全文 " + chars + " 字符、共 " + segs + " 段，超出窗口需检索";
            } else {
                reason = "缺少字符数信息，按检索处理";
            }

            sb.append("\"hint\":\"").append(escape(reason)).append("\"}");
            facts = sb.toString();
        } catch (Exception e) {
            reason = "判断异常：" + e.getClass().getSimpleName();
            facts = BenchSupport.errorJson(e);
        }
        FlowEngine.instance().register("suggestion", suggestion);
        FlowEngine.instance().register("reason", reason);
        FlowEngine.instance().register("routeFacts", facts);
    }

    private static long parseLong(String s) {
        if (s == null) {
            return 0;
        }
        String t = s.trim();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append(c);
            } else if (sb.length() > 0) {
                break;
            }
        }
        if (sb.length() == 0) {
            return 0;
        }
        try {
            return Long.parseLong(sb.toString());
        } catch (Exception e) {
            return 0;
        }
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "'");
    }
}