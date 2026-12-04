package com.horsecoder.common.whuTalent.core.flow.bench.code;

import cc.eamon.open.flow.core.FlowEngine;
import cc.eamon.open.flow.core.stereotype.Flow;
import cc.eamon.open.flow.spring.FlowComponent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 关键词精确定位
 *
 * FLOW_BENCH_GREP
 *
 * 和 FLOW_BENCH_RETRIEVE 的分工：RETRIEVE 会猜词、会打分、会调模型，是为了"没有明确线索时
 * 找出证据"；GREP 不猜不打分不调模型，是"我确定要找这几个词，告诉我它在哪"。
 *
 * 后者便宜到可以随便调（毫秒级），所以它是 LLM 编排时最安全的探查动作：
 * 先 GREP 看一眼命中分布，再决定值不值得跑 RETRIEVE；或者题目里出现了明确的人名、
 * 编号、字段名时，直接 GREP 比 RETRIEVE 更准。
 *
 * 匹配用词边界而非子串：read 不会命中 already，box 不会命中 mailbox。
 * 多词短语里的空白按 \s+ 处理，因为原文会换行（表格、代码注释里尤其多）。
 *
 * @param segments 分段（FLOW_BENCH_SPLIT 产出）
 * @param terms    要找的词，JSON 数组 ["smart courts","judicial reform"]，也接受逗号或竖线分隔
 * @result hits      命中列表：[{"seg":3,"term":"...","pos":1234,"snippet":"..."}]
 * @result hitCount  命中条数
 * @result termStat  每个词的命中数：{"smart courts":4,...}
 */
@FlowComponent
public class FlowCodeBenchGrep {

    /** 每个词在每段里最多记这么多处，再多也没人看 */
    private static final int PER_TERM_PER_SEG = 2;

    /** 总命中上限，防止一个泛词刷满结果 */
    private static final int MAX_HITS = 40;

    /** 每处命中带多少上下文 */
    private static final int SNIPPET = 200;

    @Flow("FLOW_BENCH_GREP")
    public void flowCodeBenchGrep(String segments, String terms) {
        String hits = "[]";
        int hitCount = 0;
        String termStat = "{}";
        try {
            List<String> ts = splitTerms(terms);
            ObjectNode stat = BenchSupport.JSON.createObjectNode();
            ArrayNode out = BenchSupport.JSON.createArrayNode();
            JsonNode segArr = BenchSupport.JSON.readTree(
                    segments == null || segments.trim().isEmpty() ? "[]" : segments);

            for (String t : ts) {
                stat.put(t, 0);
            }

            for (int s = 0; s < segArr.size() && out.size() < MAX_HITS; s++) {
                String text = segArr.get(s).path("text").asText("");
                if (text.isEmpty()) {
                    continue;
                }
                int segNo = segArr.get(s).path("i").asInt(s);
                for (String t : ts) {
                    Pattern p = patternOf(t);
                    if (p == null) {
                        continue;
                    }
                    Matcher m = p.matcher(text);
                    int found = 0;
                    while (m.find() && found < PER_TERM_PER_SEG && out.size() < MAX_HITS) {
                        ObjectNode o = out.addObject();
                        o.put("seg", segNo);
                        o.put("term", t);
                        o.put("pos", m.start());
                        o.put("snippet", snippet(text, m.start(), m.end()));
                        found++;
                        hitCount++;
                        stat.put(t, stat.path(t).asInt(0) + 1);
                    }
                }
            }

            hits = out.toString();
            termStat = stat.toString();
        } catch (Exception e) {
            hits = "{\"error\":\"" + e.getClass().getSimpleName() + "\"}";
        }
        FlowEngine.instance().register("hits", hits);
        FlowEngine.instance().register("hitCount", String.valueOf(hitCount));
        FlowEngine.instance().register("termStat", termStat);
    }

    /** 多词短语转成"词之间允许任意空白"的边界匹配 */
    private Pattern patternOf(String term) {
        if (term == null || term.trim().isEmpty()) {
            return null;
        }
        String[] parts = term.trim().split("\\s+");
        StringBuilder re = new StringBuilder("(?i)\\b");
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                re.append("\\s+");
            }
            re.append(Pattern.quote(parts[i]));
        }
        re.append("\\b");
        try {
            return Pattern.compile(re.toString());
        } catch (Exception e) {
            return null;
        }
    }

    private String snippet(String text, int start, int end) {
        int a = Math.max(0, start - SNIPPET);
        int b = Math.min(text.length(), end + SNIPPET);
        StringBuilder sb = new StringBuilder();
        if (a > 0) {
            sb.append("…");
        }
        sb.append(text, a, b);
        if (b < text.length()) {
            sb.append("…");
        }
        return sb.toString();
    }

    /** JSON 数组优先，其次按逗号或竖线切，最后按换行切 */
    private List<String> splitTerms(String raw) {
        List<String> out = new ArrayList<String>();
        if (raw == null || raw.trim().isEmpty()) {
            return out;
        }
        String s = raw.trim();
        if (s.startsWith("[")) {
            try {
                JsonNode arr = BenchSupport.JSON.readTree(s);
                for (JsonNode n : arr) {
                    String v = n.asText("").trim();
                    if (!v.isEmpty() && !out.contains(v)) {
                        out.add(v);
                    }
                }
                return out;
            } catch (Exception ignore) {
                // 落到下面的切分
            }
        }
        String[] parts = s.split("[,\\n|]");
        for (String p : parts) {
            String v = p.trim().replaceAll("^[\"']|[\"']$", "");
            if (!v.isEmpty() && !out.contains(v)) {
                out.add(v);
            }
        }
        return out;
    }
}