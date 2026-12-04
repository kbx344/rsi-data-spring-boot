package com.horsecoder.common.whuTalent.core.flow.bench.code;

import cc.eamon.open.flow.core.FlowEngine;
import cc.eamon.open.flow.core.stereotype.Flow;
import cc.eamon.open.flow.spring.FlowComponent;

/**
 * 裁决与判分
 *
 * FLOW_BENCH_DECIDE
 *
 * 来自 QA 包的 FLOW_QA_DECIDE。原版能直接用，改的只有系统提示里的一条：
 * 原文第二条写的是"同一措辞在两本书里含义可能不同"，那是 Q01 两本法学专著的场景，
 * 503 题里没有第二本书，留着会把模型带偏。换成通用的一条。
 *
 * 另外补了一条 LongBench v2 的口径说明：官方允许模型答"none of the above"，
 * 那种情况抽不出字母，按 0 分记（基线里 3 条 Invalid 就是这么来的），
 * 这里明确要求"四选一必选"，避免又出 Invalid。
 *
 * @param question 题干
 * @param choices 四个选项
 * @param evidence 证据材料
 * @param answerKey 标准答案
 * @result answer 模型给出的答案（A-D，异常时为 ? 或 ERR:xxx）
 * @result correct 是否正确
 * @result verdict 模型裁决原文
 */
@FlowComponent
public class FlowCodeBenchDecide {

    private static final String SYSTEM =
            "你是严格的事实裁决者。只依据用户给出的原文片段，判断 A/B/C/D 四个选项中哪一个为真。"
            + "注意六点："
            + "1) 字面与原文高度重合、只替换了一个关键概念的选项，通常为假；"
            + "2) 两个分句组成的选项，只要有一个分句被推翻，整条即为假；"
            + "3) 涉及数值、时间、排名的选项，必须在原文里找到对应数字，推算得来的结论不算；"
            + "4) 四个选项必须选一个最能回答题干所问的那一个，不允许答 none of the above。"
            + "5) 若题干问的是 overall process / 整体流程 / 框架结构，选项必须覆盖原文的主要步骤且顺序一致，"
            + "只描述了其中一个环节、即使措辞与原文高度重合的选项，也不能判定为真；"
            + "6)若片段确实不足以定论，也要选最不会被推翻的那一个，并在 reason 里写明依据薄弱。"
            + "只输出 JSON：{\"answer\":\"A\",\"reason\":\"一句话\"}";

    @Flow("FLOW_BENCH_DECIDE")
    public void flowCodeBenchDecide(
            String question,
            String choices,
            String evidence,
            String answerKey
    ) {
        String answer = "?";
        String correct = "false";
        String verdict = "";
        try {
            StringBuilder usr = new StringBuilder();
            usr.append("题干：").append(question).append("\n\n");
            usr.append("选项：\n").append(choices).append("\n\n");
            usr.append("原文片段：\n").append(BenchSupport.truncate(evidence, BenchSupport.EVIDENCE_MAX));

            String out = BenchSupport.callLlm(SYSTEM, usr.toString(), 8000);
            verdict = out;
            answer = BenchSupport.parseAnswer(out);
            if (answer != null && answer.length() == 1 && !"?".equals(answer)
                    && answerKey != null && answer.equalsIgnoreCase(answerKey.trim())) {
                correct = "true";
            }
        } catch (Exception e) {
            answer = "ERR:" + e.getClass().getSimpleName();
            verdict = e.getMessage() == null ? "" : e.getMessage();
        }
        FlowEngine.instance().register("answer", answer);
        FlowEngine.instance().register("correct", correct);
        FlowEngine.instance().register("verdict", verdict);
    }
}