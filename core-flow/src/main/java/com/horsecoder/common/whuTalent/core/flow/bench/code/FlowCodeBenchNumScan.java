package com.horsecoder.common.whuTalent.core.flow.bench.code;

import cc.eamon.open.flow.core.FlowEngine;
import cc.eamon.open.flow.core.stereotype.Flow;
import cc.eamon.open.flow.spring.FlowComponent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 数值抽取
 *
 * FLOW_BENCH_NUM_SCAN
 *
 * 从指定段里抽「行标识 + 指标 + 数值」三元组，供后面的节点比较、求和、判大小。
 *
 * 补的是能力空洞：表格题（Structured，全量口径 66.7%）现在完全靠 DECIDE 一边读
 * 一边心算，而多行多列的数值比较恰恰是语言模型最不稳的地方——它会把相邻两行的
 * 数字看串，或者把"同比增长 12%"当成绝对值。
 *
 * 把抽取和比较拆成两步做，比较就有明确的输入：三元组。后面无论是让模型比，
 * 还是将来接纯代码比较，都建立在同一份结构化结果上。
 *
 * 三条硬约束写进了提示词：只抽原文明确写出的数字、同一格有多个值就拆成多条、
 * 没有数字时返回空数组。不加这些约束，模型会替你推算和补全，那就等于又把
 * 心算环节塞回了抽取这一步。
 *
 * @param segments 分段（FLOW_BENCH_SPLIT 产出）
 * @param question 题干（告诉模型要找什么指标，可为空）
 * @param segIds   要扫的段号，逗号分隔（如 "3,7,12"）；为空时扫前 8 段
 * @result numbers    三元组 JSON：[{"seg":3,"row":"2022","metric":"revenue","value":1234,"unit":"..."}]
 * @result numCount   抽到多少条
 * @result scannedSegs 实际扫了哪些段
 */
@FlowComponent
public class FlowCodeBenchNumScan {

    /** 没指定段号时扫前这么多段。8 段约 9.6 万字符，正好能进窗口 */
    private static final int DEFAULT_SEGS = 8;

    /** 指定段号时最多扫这么多段，防止编排时一口气传 60 个段号把输入撑爆 */
    private static final int MAX_SEGS = 12;

    private static final String SYS =
            "你在从原文材料里抽取可比较的数值事实，供后续计算使用。"
            + "对材料中每一条明确的数值陈述，抽出一个四元组："
            + "row（行标识：年份、公司名、地区、条款编号、条目名）、"
            + "metric（指标名：营收、数量、比例、排名）、"
            + "value（数字，纯数值，不要带单位）、unit（单位，如 million USD、%、人）。"
            + "硬性要求："
            + "1) 只抽原文明确写出的数字，不要推算、不要补全、不要从其他段落推断；"
            + "2) 同一个格子里出现多个值（如\"X、Y 和 Z\"）就拆成多条，各占一行；"
            + "3) 比例与绝对值分开记，不要把同比增长当成实际值；"
            + "4) 原文里没有可用数字时输出空数组 []。"
            + "只输出 JSON 数组，不要任何解释。";

    @Flow("FLOW_BENCH_NUM_SCAN")
    public void flowCodeBenchNumScan(
            String segments,
            String question,
            String segIds
    ) {
        String numbers = "[]";
        int numCount = 0;
        String scanned = "";
        try {
            JsonNode segArr = BenchSupport.JSON.readTree(
                    segments == null || segments.trim().isEmpty() ? "[]" : segments);

            Set<Integer> want = parseIds(segIds);
            StringBuilder input = new StringBuilder();
            StringBuilder scannedSb = new StringBuilder();
            int used = 0;

            for (int i = 0; i < segArr.size() && used < MAX_SEGS; i++) {
                int segNo = segArr.get(i).path("i").asInt(i);
                if (!want.isEmpty() && !want.contains(segNo)) {
                    continue;
                }
                if (want.isEmpty() && used >= DEFAULT_SEGS) {
                    break;
                }
                String text = segArr.get(i).path("text").asText("");
                if (text.isEmpty()) {
                    continue;
                }
                input.append("【段 ").append(segNo).append("】\n").append(text).append("\n\n");
                if (scannedSb.length() > 0) {
                    scannedSb.append(",");
                }
                scannedSb.append(segNo);
                used++;
            }
            scanned = scannedSb.toString();

            if (input.length() == 0) {
                numbers = "[]";
            } else {
                String user = (question == null || question.trim().isEmpty()
                        ? "" : "题目（用来判断该关注哪些指标）：\n" + question + "\n\n")
                        + "材料：\n" + BenchSupport.truncate(input.toString(), BenchSupport.EVIDENCE_MAX)
                        + "\n\n请按要求抽取数值四元组。";
                String out = BenchSupport.callLlm(SYS, user, 8000);
                int a = out.indexOf('[');
                int b = out.lastIndexOf(']');
                if (a >= 0 && b > a) {
                    numbers = out.substring(a, b + 1);
                    JsonNode arr = BenchSupport.JSON.readTree(numbers);
                    if (arr.isArray()) {
                        numCount = arr.size();
                    } else {
                        numbers = "[]";
                    }
                } else {
                    numbers = "[]";
                }
            }
        } catch (Exception e) {
            numbers = BenchSupport.errorJson(e);
        }
        FlowEngine.instance().register("numbers", numbers);
        FlowEngine.instance().register("numCount", String.valueOf(numCount));
        FlowEngine.instance().register("scannedSegs", scanned);
    }

    private Set<Integer> parseIds(String raw) {
        Set<Integer> out = new LinkedHashSet<Integer>();
        if (raw == null || raw.trim().isEmpty()) {
            return out;
        }
        List<String> parts = new ArrayList<String>();
        if (raw.trim().startsWith("[")) {
            try {
                for (JsonNode n : BenchSupport.JSON.readTree(raw)) {
                    parts.add(n.asText(""));
                }
            } catch (Exception ignore) {
                // 落到下面的切分
            }
        } else {
            for (String p : raw.split("[,\\s]+")) {
                parts.add(p);
            }
        }
        for (String p : parts) {
            try {
                out.add(Integer.parseInt(p.trim()));
            } catch (Exception ignore) {
                // 非数字直接跳过
            }
        }
        return out;
    }
}