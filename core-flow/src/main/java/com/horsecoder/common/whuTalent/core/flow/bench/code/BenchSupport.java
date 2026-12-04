package com.horsecoder.common.whuTalent.core.flow.bench.code;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 全量评测（503 题）skill 库的共用支撑，替代 QA 包的 QaSupport。
 *
 * 与 QaSupport 的根本区别只有一条：取数口径。
 * QaSupport 靠 node.path("no") 取题，只能跑 repair-set.json 那十道题；
 * 这里三路匹配（no / id / _id），既能跑十题，也能跑 data.json 的 503 题。
 *
 * 不放 @Flow：这里只是工具，不对应任何节点。
 */
final class BenchSupport {

    static final ObjectMapper JSON = new ObjectMapper();

    /**
     * 数据集路径。优先级：-Dbench.data.path > 环境变量 BENCH_DATA_PATH > 相对工作目录的 data/data.json
     */
    static final String DATA_PATH = System.getProperty("bench.data.path",
            envOr("BENCH_DATA_PATH", "data" + File.separator + "data.json"));

    /**
     * 检索颗粒。
     *
     * 这个值和 QA 包的 60 万字符不是一个用途：那边是"一次能读完多少"，
     * 这边是"检索时的最小单位"。段越小检索越准，但段数越多。
     * 12000 字符 ≈ 3000 token，1600 万字符的题切成 1300 多段，纯 CPU 打分毫秒级。
     */
    static final int SEG_CHARS = intProp("bench.seg.chars",
            envOr("BENCH_SEG_CHARS", "12000"), 12000);

    /** 切段时向前找句子边界的最大回退距离，避免把检索词切断 */
    static final int BACKOFF_LIMIT = 2000;

    /** 送进裁决窗口的证据总字数上限，超出要按得分截断 */
    static final int EVIDENCE_MAX = intProp("bench.evidence.max",
            envOr("BENCH_EVIDENCE_MAX", "160000"), 160_000);

    static final String LLM_BASE = envOr("BENCH_LLM_BASE",
            envOr("QA_LLM_BASE", "https://intlapi.thingo.com.cn/v1"));
    static final String LLM_MODEL = envOr("BENCH_LLM_MODEL", envOr("QA_LLM_MODEL", "gpt-5.6-sol"));

    /** Key 文件路径，仅在未设置环境变量 THINGO_API_KEY 时读取 */
    static final String KEY_FILE = System.getProperty("bench.key.path",
            envOr("BENCH_KEY_PATH", "notes" + File.separator + ".llm-key"));

    /** 只被当成噪声的虚词，检索打分时直接丢掉 */
    static final Set<String> STOP = new HashSet<String>(Arrays.asList(
            "the", "and", "for", "are", "was", "were", "been", "being", "with", "that", "this",
            "these", "those", "from", "have", "has", "had", "will", "would", "could", "should",
            "which", "what", "who", "whom", "whose", "when", "where", "why", "how", "into",
            "than", "then", "there", "their", "they", "them", "its", "his", "her", "she", "him",
            "not", "but", "all", "any", "some", "each", "both", "other", "such", "same", "more",
            "most", "much", "many", "very", "also", "only", "just", "can", "may", "might", "must",
            "according", "based", "following", "above", "below", "true", "false", "none", "one",
            "two", "first", "second", "between", "during", "after", "before", "over", "under"
    ));

    private BenchSupport() {
    }

    private static String envOr(String name, String dft) {
        String v = System.getenv(name);
        return (v == null || v.trim().isEmpty()) ? dft : v.trim();
    }

    private static int intProp(String prop, String raw, int dft) {
        String v = System.getProperty(prop);
        if (v == null || v.trim().isEmpty()) {
            v = raw;
        }
        try {
            int n = Integer.parseInt(v.trim());
            return n > 0 ? n : dft;
        } catch (Exception e) {
            return dft;
        }
    }

    // ------------------------------------------------------------------ 取数

    /**
     * 按 _id 取题（503 题集），兼容 id 字段。
     *
     * 只认 id，不认题号：纯数字那个入口属于十题集的 repair-set（靠 no 字段），
     * 留在 QA 包里，这套全量 skill 不参与。
     *
     * 逐条流式解析，不整体建树：data.json 443MB，最长一条 context 1600 万字符，
     * 全量 parse 一次就 OOM。
     */
    static JsonNode loadItem(String key) throws Exception {
        String k = key == null ? "" : key.trim();
        if (k.isEmpty()) {
            throw new IllegalArgumentException("题目标识为空");
        }

        File f = new File(DATA_PATH);
        if (!f.exists()) {
            throw new IllegalStateException("数据集不存在：" + DATA_PATH
                    + "（用 -Dbench.data.path 或 BENCH_DATA_PATH 指定）");
        }
        JsonParser p = JSON.getFactory().createParser(f);
        try {
            if (p.nextToken() != JsonToken.START_ARRAY) {
                throw new IllegalStateException("数据集顶层不是数组：" + DATA_PATH);
            }
            while (p.nextToken() == JsonToken.START_OBJECT) {
                JsonNode node = JSON.readTree(p);
                if (k.equals(node.path("_id").asText(""))) {
                    return node;
                }
                if (k.equals(node.path("id").asText(""))) {
                    return node;
                }
            }
        } finally {
            p.close();
        }
        return null;
    }

    /** 题目的四个选项统一成 {"A":..,"B":..,"C":..,"D":..} */
    static String choicesOf(JsonNode item) {
        ObjectNode c = JSON.createObjectNode();
        for (String k : new String[]{"A", "B", "C", "D"}) {
            c.put(k, item.path("choice_" + k).asText(""));
        }
        return c.toString();
    }

    // ------------------------------------------------------------------ 切段

    /**
     * 把整份 context 按固定字数切段，每段都带上材料首行。
     *
     * 为什么每段要重复首行：表格题的列名只在首行出现，切完段后不带上，
     * 单看某一段就不知道那几列是什么（SPLIT_CHUNKS 里那个 headerLine 的用意）。
     */
    static String buildSegments(String ctx) {
        ArrayNode arr = JSON.createArrayNode();
        if (ctx == null || ctx.isEmpty()) {
            return arr.toString();
        }
        String head = headerLine(ctx);
        int budget = Math.max(2000, SEG_CHARS - head.length() - 1);
        int n = ctx.length();
        int i = 0;
        int idx = 0;
        while (i < n) {
            int end = Math.min(n, i + budget);
            if (end < n) {
                end = backoff(ctx, i, end, budget);
            }
            addSeg(arr, idx++, i, end, join(head, ctx.substring(i, end)));
            i = end;
        }
        return arr.toString();
    }

    private static int backoff(String ctx, int start, int end, int budget) {
        int floor = Math.max(start + budget / 2, end - BACKOFF_LIMIT);
        for (int i = end; i > floor; i--) {
            if (i < ctx.length() && ctx.charAt(i - 1) == '\n') {
                return i;
            }
            if (i < ctx.length() && ctx.charAt(i - 1) == '.' && ctx.charAt(i) == ' ') {
                return i;
            }
        }
        return end;
    }

    /** 材料首行。表格题的列名只在这一行出现，切段后每段都得带上 */
    static String headerLine(String ctx) {
        if (ctx == null) {
            return "";
        }
        int nl = ctx.indexOf('\n');
        if (nl <= 0 || nl > 1000) {
            return "";
        }
        return ctx.substring(0, nl).trim();
    }

    private static String join(String head, String body) {
        return head.isEmpty() ? body : head + "\n" + body;
    }

    private static void addSeg(ArrayNode arr, int i, int start, int end, String text) {
        ObjectNode o = JSON.createObjectNode();
        o.put("i", i);
        o.put("start", start);
        o.put("end", end);
        o.put("text", text);
        arr.add(o);
    }

    // ------------------------------------------------------------------ 检索词

    /**
     * 从题干和四个选项里抽检索词。
     *
     * 这里只做最粗的一层（长度 >= 4 且不在停用词表），因为真正的"翻译成原文用词"
     * 由 FLOW_BENCH_PROBE 那一步用模型做。这个函数是它的兜底，也是 RETRIEVE 在
     * 没有 probe 结果时的输入。
     */
    static List<String> keywords(String text, int limit) {
        List<String> out = new ArrayList<String>();
        if (text == null) {
            return out;
        }
        Matcher m = Pattern.compile("[A-Za-z][A-Za-z0-9_\\-]{3,}").matcher(text);
        while (m.find() && out.size() < limit) {
            String w = m.group();
            String lw = w.toLowerCase(Locale.ROOT);
            if (STOP.contains(lw)) {
                continue;
            }
            if (!out.contains(lw)) {
                out.add(lw);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ 模型

    static String callLlm(String system, String user) throws Exception {
        return callLlm(system, user, 4096);
    }

    static String callLlm(String system, String user, int maxTokens) throws Exception {
        return callLlm(system, user, maxTokens, LLM_MODEL);
    }

    /**
     * 指定模型的重载。检索精排那一步用它单独换一档便宜的模型，
     * 不影响裁决走哪个：裁决要最强，精排只要"分得清相关就行"。
     */
    static String callLlm(String system, String user, int maxTokens, String model) throws Exception {
        // 推理模型的 max_tokens 低于 8000 时偶发整段空内容，这一点已在十题上踩过
        int budget = Math.max(maxTokens, 8000);
        String key = llmKey();
        if (key.isEmpty()) {
            throw new IllegalStateException("缺少 LLM key：设置 THINGO_API_KEY，或写入 " + KEY_FILE);
        }

        ObjectNode body = JSON.createObjectNode();
        body.put("model", model == null || model.trim().isEmpty() ? LLM_MODEL : model.trim());
        body.put("temperature", 0.1);
        body.put("max_tokens", budget);
        ArrayNode msgs = body.putArray("messages");
        ObjectNode m1 = msgs.addObject();
        m1.put("role", "system");
        m1.put("content", system);
        ObjectNode m2 = msgs.addObject();
        m2.put("role", "user");
        m2.put("content", user);

        HttpURLConnection conn = (HttpURLConnection) new URL(LLM_BASE + "/chat/completions").openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(300_000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setRequestProperty("Authorization", "Bearer " + key);

        OutputStream os = conn.getOutputStream();
        try {
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            os.flush();
        } finally {
            os.close();
        }

        int code = conn.getResponseCode();
        InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
        } finally {
            is.close();
        }
        String resp = new String(bos.toByteArray(), StandardCharsets.UTF_8);

        if (code < 200 || code >= 300) {
            throw new IllegalStateException("模型接口 HTTP " + code + "：" + head(resp, 300));
        }
        JsonNode root = JSON.readTree(resp);
        JsonNode choice = root.path("choices").path(0);
        String content = choice.path("message").path("content").asText("");
        if (content.isEmpty()) {
            throw new IllegalStateException("模型返回空内容（finish_reason="
                    + choice.path("finish_reason").asText("?") + "）");
        }
        return content;
    }

    static String llmKey() {
        String k = System.getenv("THINGO_API_KEY");
        if (k != null && !k.trim().isEmpty()) {
            return k.trim();
        }
        try {
            File f = new File(KEY_FILE);
            if (f.exists()) {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
            }
        } catch (Exception ignore) {
            // 读不到按缺失处理
        }
        return "";
    }

    static String parseAnswer(String out) {
        if (out == null) {
            return "?";
        }
        Matcher m = Pattern.compile("\"answer\"\\s*:\\s*\"?([A-Da-d])\"?").matcher(out);
        if (m.find()) {
            return m.group(1).toUpperCase(Locale.ROOT);
        }
        return "?";
    }

    // ------------------------------------------------------------------ 杂项

    static String errorJson(Exception e) {
        ObjectNode o = JSON.createObjectNode();
        o.put("error", e.getClass().getSimpleName() + ": "
                + (e.getMessage() == null ? "" : e.getMessage()));
        return o.toString();
    }

    static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "\n...[已截断]";
    }

    static String head(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
    /**
     * 全文骨架：开头一段 + 正文均匀抽样若干段。
     *
     * 只取开头判断不出术语体系——代码仓库开头全是 import 和路由声明，
     * 真正的函数名（flux_generation、ReActorFaceSwap）在几万字符之后。
     * 抽样让 PROBE 看到正文里真实出现的标识符，检索短语才打得中。
     */
    public static String skeleton(String text, int headChars, int budget) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        if (text.length() <= budget) {
            return text;
        }
        StringBuilder sb = new StringBuilder();
        int h = Math.min(headChars, text.length());
        sb.append(text, 0, h);
        int chunks = 8;
        int per = Math.max(200, (budget - h) / chunks);
        int span = text.length() - h;
        for (int i = 1; i <= chunks; i++) {
            int a = h + (int) ((long) span * i / (chunks + 1));
            if (a >= text.length()) {
                break;
            }
            int b = Math.min(text.length(), a + per);
            sb.append("\n\n……（以下抽自第 ").append(a).append(" 字符处）……\n\n");
            sb.append(text, a, b);
        }
        return sb.toString();
    }

}