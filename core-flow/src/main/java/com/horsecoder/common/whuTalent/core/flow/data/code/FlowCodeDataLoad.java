package com.horsecoder.common.whuTalent.core.flow.data.code;

import cc.eamon.open.flow.core.FlowEngine;
import cc.eamon.open.flow.core.stereotype.Flow;
import cc.eamon.open.flow.spring.FlowComponent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 从全量数据集里按 id 取一题，拆成下游节点需要的四个字段。
 *
 * FLOW_DATA_LOAD
 *
 * 这是「把数据集搬上去」的那一层：上层编排（人写的或大模型写的）不用关心数据在哪、
 * 有多大，只给一个 id，就能拿到题干、选项、标准答案和原始 context。
 *
 * 输出的字段名与 QA 系列流程保持一致（question / choices / answerKey），
 * 因此老的 SPLIT_CHUNKS 之后的所有节点都能直接接在这个节点后面。
 *
 * @param qid 题 id（_id 字符串，或 1..503 的序号；Q07 / 7 都认）
 * @result id 规范化后的题 id
 * @result no 题序号
 * @result question 题干
 * @result choices 选项，json 对象 {"A":..,"B":..,"C":..,"D":..}
 * @result answerKey 标准答案
 * @result context 原始上下文全文
 * @result meta 元信息，json 对象（领域 / 子领域 / 难度 / 长度分类 / context 字符数）
 */
@FlowComponent
public class FlowCodeDataLoad {

    @Flow("FLOW_DATA_LOAD")
    public void flowCodeDataLoad(
            String qid
    ) {
        String id = "";
        String no = "0";
        String question = "";
        String choices = "{}";
        String answerKey = "";
        String context = "";
        String meta = "{}";
        try {
            JsonNode item = DatasetSupport.byId(qid);
            if (item == null) {
                throw new IllegalStateException("数据集中没有这题：" + qid);
            }
            id = item.path("_id").asText("");
            no = String.valueOf(item.path("no").asInt(0));
            question = item.path("question").asText("");
            answerKey = item.path("answer").asText("");
            context = item.path("context").asText("");

            ObjectNode c = DatasetSupport.JSON.createObjectNode();
            for (String k : new String[]{"A", "B", "C", "D"}) {
                c.put(k, item.path("choice_" + k).asText(""));
            }
            choices = c.toString();

            ObjectNode m = DatasetSupport.JSON.createObjectNode();
            m.put("domain", item.path("domain").asText(""));
            m.put("sub_domain", item.path("sub_domain").asText(""));
            m.put("difficulty", item.path("difficulty").asText(""));
            m.put("length", item.path("length").asText(""));
            m.put("context_chars", context.length());
            meta = m.toString();
        } catch (Exception e) {
            question = "[DATA_LOAD_FAILED] " + e.toString();
        }
        FlowEngine.instance().register("id", id);
        FlowEngine.instance().register("no", no);
        FlowEngine.instance().register("question", question);
        FlowEngine.instance().register("choices", choices);
        FlowEngine.instance().register("answerKey", answerKey);
        FlowEngine.instance().register("context", context);
        FlowEngine.instance().register("meta", meta);
    }
}