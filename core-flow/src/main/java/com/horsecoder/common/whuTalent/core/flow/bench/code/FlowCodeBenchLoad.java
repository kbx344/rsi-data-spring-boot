package com.horsecoder.common.whuTalent.core.flow.bench.code;

import cc.eamon.open.flow.core.FlowEngine;
import cc.eamon.open.flow.core.stereotype.Flow;
import cc.eamon.open.flow.spring.FlowComponent;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 入口节点：按标识取出题目与原文
 *
 * FLOW_BENCH_LOAD
 *
 * 这是 QA 包那套节点缺的那一环。那边每个节点都自己调 QaSupport.loadItem(no)，
 * 只认 repair-set 的 no 字段，换到 data.json 一条也取不出来。
 * 这里把取数单独抽成一个节点，后面的 skill 都吃它的输出，不再各自读盘。
 *
 * 标识就是题目的 _id（503 题集，24 位十六进制），兼容 id 字段。
 * 纯数字题号不认——那条路属于十题集的 repair-set，留在 QA 包。
 *
 * @param key 题目标识（_id）
 * @result id 题目 id
 * @result meta 分类信息（domain / sub_domain / difficulty / length）
 * @result question 题干
 * @result choices 四个选项
 * @result answerKey 标准答案
 * @result context 原文（仅 ctxFull=true 时有内容，超过证据上限时为空，交给 SPLIT）
 * @result contextHead 原文前 2000 字符，长题也能看到开头判断文体
 * @result ctxChars 原文字符数
 * @result ctxFull 全文是否已给出（true/false）
 * @result loadError 取数失败原因，成功时为空串
 */
@FlowComponent
public class FlowCodeBenchLoad {

    @Flow("FLOW_BENCH_LOAD")
    public void flowCodeBenchLoad(String key) {
        String id = "";
        String meta = "{}";
        String question = "";
        String choices = "{}";
        String answerKey = "";
        String context = "";
        String contextHead = "";
        String ctxChars = "0";
        String ctxFull = "false";
        String loadError = "";
        try {
            JsonNode item = BenchSupport.loadItem(key);
            if (item == null) {
                throw new IllegalStateException("数据集中找不到：" + key
                        + "（当前数据源 " + BenchSupport.DATA_PATH + "）");
            }
            id = item.path("_id").asText(item.path("id").asText(""));
            question = item.path("question").asText("");
            choices = BenchSupport.choicesOf(item);
            answerKey = item.path("answer").asText("");

            String full = item.path("context").asText("");
            int n = full.length();
            ctxChars = String.valueOf(n);
            contextHead = BenchSupport.skeleton(full, 2000, 12000);


            // 超过证据上限的题不注册全文。
            // 最长那条 context 1618 万字符，register 进 flowScope 等于常驻 32MB，
            // 而这类题下游一定走 SPLIT 读盘，这份全文从头到尾没人用。
            // 短题（<= 16 万）照旧给全文，因为那是"一次读得完"的题，不必绕 SPLIT。
            if (n <= BenchSupport.EVIDENCE_MAX) {
                context = full;
                ctxFull = "true";
            }

            com.fasterxml.jackson.databind.node.ObjectNode m = BenchSupport.JSON.createObjectNode();
            m.put("domain", item.path("domain").asText(""));
            m.put("subDomain", item.path("sub_domain").asText(""));
            m.put("difficulty", item.path("difficulty").asText(""));
            m.put("length", item.path("length").asText(""));
            meta = m.toString();
        } catch (Exception e) {
            meta = BenchSupport.errorJson(e);
            // 失败必须留下痕迹。原来只把错误塞进 meta，其余字段是空串，
            // 下游拿着空 question 一路跑到底，最后在别处报错，现场就断了。
            loadError = e.getClass().getSimpleName() + ": "
                    + (e.getMessage() == null ? "" : e.getMessage());
        }
        FlowEngine.instance().register("id", id);
        FlowEngine.instance().register("meta", meta);
        FlowEngine.instance().register("question", question);
        FlowEngine.instance().register("choices", choices);
        FlowEngine.instance().register("answerKey", answerKey);
        FlowEngine.instance().register("context", context);
        FlowEngine.instance().register("evidence", context);
        FlowEngine.instance().register("contextHead", contextHead);
        FlowEngine.instance().register("ctxChars", ctxChars);
        FlowEngine.instance().register("ctxFull", ctxFull);
        FlowEngine.instance().register("loadError", loadError);
    }
}