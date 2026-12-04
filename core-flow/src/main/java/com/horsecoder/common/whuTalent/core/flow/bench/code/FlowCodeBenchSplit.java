package com.horsecoder.common.whuTalent.core.flow.bench.code;

import cc.eamon.open.flow.core.FlowEngine;
import cc.eamon.open.flow.core.stereotype.Flow;
import cc.eamon.open.flow.spring.FlowComponent;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 把整份原文切成可检索的小段
 *
 * FLOW_BENCH_SPLIT
 *
 * 和 QA 包的 FLOW_QA_SPLIT_CHUNKS 的关系：那段代码只差三处——
 * 一是取数走 QaSupport.loadItem(no)，这里换成本包的 loadItem(key)；
 * 二是段长写死 15 万字符，那是"一次读得完"的口径，这里改成 12000（可配）；
 * 三是它不输出段数，这里补上，编排时要用段数决定"要不要走检索"。
 *
 * 为什么 15 万必须改小：检索的颗粒度就是段的长度。一段 15 万字符，
 * 挑 3 段就是 45 万字符，照样进不了窗口，检索等于没做。
 *
 * @param key 题目标识（_id）
 * @result question 题干
 * @result choices 四个选项
 * @result answerKey 标准答案
 * @result segments 分段（每项 i / start / end / text）
 * @result segCount 段数
 * @result materialHead 材料开头 2500 字符（给 PROBE 判断文体用）
 * @result segChars 每段目标字符数（实际值，便于核对配置是否生效）
 */
@FlowComponent
public class FlowCodeBenchSplit {

    @Flow("FLOW_BENCH_SPLIT")
    public void flowCodeBenchSplit(String key) {
        String question = "";
        String choices = "{}";
        String answerKey = "";
        String segments = "[]";
        String materialHead = "";
        int segCount = 0;
        try {
            JsonNode item = BenchSupport.loadItem(key);
            if (item == null) {
                throw new IllegalStateException("数据集中找不到：" + key);
            }
            question = item.path("question").asText("");
            choices = BenchSupport.choicesOf(item);
            answerKey = item.path("answer").asText("");

            String ctx = item.path("context").asText("");
            // 材料开头交给 PROBE 判断文体与术语体系。它给检索短语时如果看不到原文，
            // 只能猜通用说法（technology empowerment），而出题材料写的是 informatization，
            // 词汇层会一个都打不中。2500 字符足够看出是年报、判决书、代码仓库还是词典。
            materialHead = ctx.length() > 2500 ? ctx.substring(0, 2500) : ctx;
            segments = BenchSupport.buildSegments(ctx);
            segCount = BenchSupport.JSON.readTree(segments).size();
        } catch (Exception e) {
            question = "[SPLIT_FAILED] " + e.toString();
        }
        FlowEngine.instance().register("question", question);
        FlowEngine.instance().register("choices", choices);
        FlowEngine.instance().register("answerKey", answerKey);
        FlowEngine.instance().register("segments", segments);
        FlowEngine.instance().register("segCount", String.valueOf(segCount));
        FlowEngine.instance().register("materialHead", materialHead);
        FlowEngine.instance().register("segChars", String.valueOf(BenchSupport.SEG_CHARS));
    }
}