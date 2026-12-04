package com.horsecoder.common.whuTalent.core.flow.bench.code;

import cc.eamon.open.flow.core.FlowEngine;
import cc.eamon.open.flow.core.stereotype.Flow;
import cc.eamon.open.flow.spring.FlowComponent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 检索：从上千段里挑出每个选项的证据
 *
 * FLOW_BENCH_RETRIEVE
 *
 * 为什么必须有这一步：long 档 108 条，字符数中位数 184 万，最大 1618 万；
 * 而裁决窗口上限 16 万。等于说给模型看的材料不到原文的十分之一，
 * 剩下十分之九要靠这一步选对。基线里 39 条超窗题记 0 分，就是没有这一层的代价。
 *
 * 做法分两阶段，一段纯 CPU、一段一次模型调用：
 *
 * 阶段一 词汇粗筛（求召回，不漏）
 *   把段和检索短语都切成 token，做词形归一后按"连续 token 序列"匹配。
 *   不用子串匹配，因为 read 会命中 already、box 会命中 mailbox，误匹配太多。
 *   每个选项各取前 10 段，四选项合计去重后约 30-40 段。
 *
 * 阶段二 模型精排（求精度，排准）
 *   粗筛每段只出一个 600×2 字符的命中窗口（约 1200 字符），40 段合计 4.8 万字符，
 *   一次调用让模型为每个选项挑 2 条。模型处理语义、同义词，词汇层不用管。
 *
 * 为什么按选项分别检索而不是全局取 top-k：全局排序时材料最丰富的那一两个选项
 * 会占满名额，另外三个一段都拿不到，裁决就没得比。分开检索才让四个选项各有一组证据。
 *
 * @param question     题干
 * @param choices      四个选项
 * @param propositions 每个选项的检索短语（FLOW_BENCH_PROBE 产出）
 * @param segments     分段（FLOW_BENCH_SPLIT 产出）
 * @result evidence    拼好的证据，按选项分组
 * @result hitStats    本次检索的统计与兜底情况（排查用）
 * @result retrieveMode short=整份直给 / retrieve=走了检索 / fallback-head=两级都失败
 */
@FlowComponent
public class FlowCodeBenchRetrieve {

    /** 命中窗口半宽：命中处前后各取这么多字符送进精排 */
    private static final int WINDOW = intProp("bench.retrieve.window",
            envOr("BENCH_RETRIEVE_WINDOW", "600"), 600);

    /** 粗筛每个选项保留多少候选。10 是给精排留余量，不是最终条数 */
    private static final int TOP = intProp("bench.retrieve.top",
            envOr("BENCH_RETRIEVE_TOP", "10"), 10);

    /** 精排后每个选项最终留几段 */
    private static final int PICK = intProp("bench.retrieve.pick",
            envOr("BENCH_RETRIEVE_PICK", "2"), 2);

    /** 两阶段都失败时，直接取开头这么多段（约 9.6 万字符，仍能进窗口） */
    private static final int HEAD_SEGS = 8;

    private static final String[] ABCD = {"A", "B", "C", "D"};

    /** 精排用哪一档模型。默认跟裁决一致，可单独换便宜的 */
    private static final String RERANK_MODEL = envOr("BENCH_RERANK_MODEL", BenchSupport.LLM_MODEL);

    private static final String SYS =
            "你是检索重排器。用户给你一道单选题、四个选项，以及一批带编号的原文片段，"
            + "请为每个选项挑出最能支撑或推翻它的 2 条片段。"
            + "规则：1) 只能使用给定的编号，不许新编号；2) 四组互相独立，同一条片段可以同时被多个选项选中；"
            + "3) 优先选含具体数字、定义、原文原话的片段，泛泛提及的排后面；"
            + "4) 片段可能被截断，判断以片段里能读到的内容为准。"
            + "只输出 JSON：{\"A\":[编号,编号],\"B\":[…],\"C\":[…],\"D\":[…]}，不要任何解释。";

    @Flow("FLOW_BENCH_RETRIEVE")
    public void flowCodeBenchRetrieve(
            String question,
            String choices,
            String propositions,
            String segments
    ) {
        long t0 = System.currentTimeMillis();
        String evidence = "";
        String mode = "retrieve";
        ObjectNode stats = BenchSupport.JSON.createObjectNode();

        JsonNode segArr = null;
        long ctxChars = 0;
        try {
            segArr = BenchSupport.JSON.readTree(
                    segments == null || segments.trim().isEmpty() ? "[]" : segments);
            for (int i = 0; i < segArr.size(); i++) {
                ctxChars += segArr.get(i).path("text").asText("").length();
            }
            stats.put("segCount", segArr.size());
            stats.put("ctxChars", ctxChars);
            stats.put("window", WINDOW);
            stats.put("topPerChoice", TOP);

            if (segArr.size() == 0) {
                throw new IllegalStateException("segments 为空，需先跑 FLOW_BENCH_SPLIT");
            }

            // 短路：整份装得下就整份给。检索的意义是省窗口不是必选题，
            // 对短题动检索只会把基线本来能答对的题搞坏。
            if (ctxChars <= BenchSupport.EVIDENCE_MAX) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < segArr.size(); i++) {
                    sb.append("【段 ").append(segArr.get(i).path("i").asInt(i)).append("】\n")
                            .append(segArr.get(i).path("text").asText("")).append("\n\n");
                }
                evidence = sb.toString();
                mode = "short";
                stats.put("note", "整份小于证据上限，跳过检索");
            } else {
                evidence = retrieve(segArr, question, choices, propositions, stats);
            }
        } catch (Exception e) {
            mode = "fallback-head";
            evidence = headSegments(segArr, HEAD_SEGS);
            stats.put("error", e.getClass().getSimpleName() + ": "
                    + (e.getMessage() == null ? "" : e.getMessage()));
        }

        stats.put("mode", mode);
        stats.put("evidenceChars", evidence.length());
        stats.put("ms", System.currentTimeMillis() - t0);

        FlowEngine.instance().register("evidence", evidence);
        FlowEngine.instance().register("hitStats", stats.toString());
        FlowEngine.instance().register("retrieveMode", mode);
    }

    // ------------------------------------------------------------------ 两阶段主体

    private String retrieve(JsonNode segArr, String question, String choices,
                            String propositions, ObjectNode stats) throws Exception {
        Map<String, List<String>> probes = parseProbes(propositions, choices);

        // --- 阶段一：粗筛。每个选项各排各的，互不挤占名额
        Rank rank = roughRank(segArr, probes, question);
        List<List<Cand>> tops = rank.tops;

        ObjectNode topsStat = stats.putObject("tops");
        for (int c = 0; c < 4; c++) {
            topsStat.put(ABCD[c], tops.get(c).size());
        }

        // 某个选项一段都没打中，说明 PROBE 猜的用词和原文对不上。
        // 这时用题干关键词补候选：题干问什么，原文哪一段就在讨论这个，
        // 这条线索比选项的抽象概括语稳得多。补进来的候选降权，不许压过精确命中。
        ObjectNode filledStat = stats.putObject("filled");
        stats.put("questionCands", rank.byQuestion.size());
        for (int c = 0; c < 4; c++) {
            List<Cand> l = tops.get(c);
            if (l.size() >= PICK) {
                continue;
            }
            Map<Integer, Boolean> have = new HashMap<Integer, Boolean>();
            for (Cand cd : l) {
                have.put(cd.seg, Boolean.TRUE);
            }
            int added = 0;
            for (Cand q : rank.byQuestion) {
                if (l.size() >= TOP) {
                    break;
                }
                if (have.containsKey(q.seg)) {
                    continue;
                }
                Cand cd = new Cand();
                cd.seg = q.seg;
                cd.score = q.score * 0.5;
                cd.pos = q.pos;
                cd.fromQuestion = true;
                l.add(cd);
                have.put(q.seg, Boolean.TRUE);
                added++;
            }
            if (added > 0) {
                filledStat.put(ABCD[c], added);
            }
        }

        // --- 候选池：四组去重，编号从 1 开始（不是段号，避免模型混淆）
        List<Cand> pool = new ArrayList<Cand>();
        Map<Integer, Cand> bySeg = new LinkedHashMap<Integer, Cand>();
        for (int c = 0; c < 4; c++) {
            for (Cand cd : tops.get(c)) {
                Cand old = bySeg.get(cd.seg);
                if (old == null) {
                    cd.choices = ABCD[c];
                    bySeg.put(cd.seg, cd);
                } else {
                    old.score = Math.max(old.score, cd.score);
                    old.pos = Math.min(old.pos < 0 ? Integer.MAX_VALUE : old.pos,
                            cd.pos < 0 ? Integer.MAX_VALUE : cd.pos);
                    old.choices = old.choices + "," + ABCD[c];
                }
            }
        }
        pool.addAll(bySeg.values());
        // 分高的在前，编号 1 就是最相关的那条
        Collections.sort(pool, BY_SCORE);

        stats.put("pool", pool.size());

        // --- 配片段（每段只给命中窗口，不然 40 段全文塞不进模型）
        Map<Integer, String> fragOf = new HashMap<Integer, String>();
        StringBuilder candBlock = new StringBuilder();
        for (int i = 0; i < pool.size(); i++) {
            Cand cd = pool.get(i);
            cd.no = i + 1;
            String text = segArr.get(cd.seg).path("text").asText("");
            String frag = window(text, cd.pos, WINDOW);
            fragOf.put(cd.no, frag);
            candBlock.append("[").append(cd.no).append("] ").append(frag).append("\n\n");
        }

        // --- 阶段二：精排。一次调用做四个选项，分开调用反而看不到彼此的差异
        Map<String, List<Integer>> picked = new LinkedHashMap<String, List<Integer>>();
        String rerank = "ok";
        try {
            String user = "题目：\n" + question + "\n\n四个选项：\n" + choices
                    + "\n\n候选片段（共 " + pool.size() + " 条，编号仅用于本次挑选）：\n"
                    + candBlock
                    + "\n请为 A/B/C/D 各挑 " + PICK + " 条最相关的片段，只输出 JSON。";
            String out = BenchSupport.callLlm(SYS, user, 8000, RERANK_MODEL);
            picked = parsePick(out, pool.size());
            for (String k : ABCD) {
                if (picked.get(k) == null || picked.get(k).isEmpty()) {
                    throw new IllegalStateException("精排结果缺少选项 " + k);
                }
            }
        } catch (Exception e) {
            rerank = "fail: " + e.getClass().getSimpleName();
            picked.clear();
        }

        // --- 兜底：精排不可用就用粗筛的 top-2，粗筛也没有就用别的选项补
        if (picked.isEmpty()) {
            for (int c = 0; c < 4; c++) {
                List<Integer> ids = new ArrayList<Integer>();
                for (Cand cd : tops.get(c)) {
                    if (ids.size() >= PICK) {
                        break;
                    }
                    ids.add(cd.no);
                }
                picked.put(ABCD[c], ids);
            }
        }
        stats.put("rerank", rerank);

        ObjectNode pickStat = stats.putObject("picked");
        for (String k : ABCD) {
            ArrayNode a = pickStat.putArray(k);
            List<Integer> ids = picked.get(k);
            if (ids != null) {
                for (Integer id : ids) {
                    a.add(id);
                }
            }
        }

        // --- 拼证据：模型给的是编号，回到段全文（不是片段），每段最多 12000 字符
        StringBuilder ev = new StringBuilder();
        Map<Integer, Cand> byNo = new HashMap<Integer, Cand>();
        for (Cand cd : pool) {
            byNo.put(cd.no, cd);
        }
        for (String k : ABCD) {
            ev.append("【选项 ").append(k).append(" 的证据】\n");
            List<Integer> ids = picked.get(k);
            int used = 0;
            if (ids != null) {
                for (Integer id : ids) {
                    Cand cd = byNo.get(id);
                    if (cd == null) {
                        continue;
                    }
                    ev.append("〔候选 ").append(id).append("，段 ")
                            .append(segArr.get(cd.seg).path("i").asInt(cd.seg)).append("〕\n")
                            .append(BenchSupport.truncate(
                                    segArr.get(cd.seg).path("text").asText(""), BenchSupport.SEG_CHARS))
                            .append("\n\n");
                    used++;
                    if (ev.length() > BenchSupport.EVIDENCE_MAX) {
                        break;
                    }
                }
            }
            if (used == 0) {
                ev.append("（本选项未检索到候选段，请依据其他选项的证据交叉判断）\n\n");
            }
        }
        return ev.toString();
    }

    // ------------------------------------------------------------------ 粗筛

    /**
     * 每个选项独立排序取前 TOP。
     *
     * 段只切一次 token，同时比对四个选项的检索短语，比对完就丢，不缓存——
     * 最长的一条有 1349 段，缓存全部 token 要上百 MB。
     *
     * 同一遍遍历里顺带算一份"题干关键词"得分，留给补候选用：
     * 选项短语全落空时，题干是唯一还靠得住的线索。
     */
    private Rank roughRank(JsonNode segArr, Map<String, List<String>> probes, String question) {
        // 题干关键词先归一，之后每段只做一次 set 查找
        Map<String, Boolean> qWords = new HashMap<String, Boolean>();
        for (String w : BenchSupport.keywords(question, 10)) {
            qWords.put(stem(w), Boolean.TRUE);
        }

        // 短语先归一成 token 序列，并建"首 token → 短语"的索引，
        // 这样每段只需扫一遍 token，不用 40 条短语各扫一遍
        List<List<String[]>> probeToks = new ArrayList<List<String[]>>();
        Map<String, List<int[]>> firstIdx = new HashMap<String, List<int[]>>();
        for (int c = 0; c < 4; c++) {
            List<String[]> arr = new ArrayList<String[]>();
            List<String> raw = probes.get(ABCD[c]);
            if (raw != null) {
                for (String p : raw) {
                    String[] tk = tokensOf(p);
                    if (tk.length == 0) {
                        continue;
                    }
                    int pi = arr.size();
                    arr.add(tk);
                    List<int[]> l = firstIdx.get(tk[0]);
                    if (l == null) {
                        l = new ArrayList<int[]>();
                        firstIdx.put(tk[0], l);
                    }
                    l.add(new int[]{c, pi});
                }
            }
            probeToks.add(arr);
        }

        List<List<Cand>> tops = new ArrayList<List<Cand>>();
        for (int c = 0; c < 4; c++) {
            tops.add(new ArrayList<Cand>());
        }
        List<Cand> qCands = new ArrayList<Cand>();

        for (int s = 0; s < segArr.size(); s++) {
            String text = segArr.get(s).path("text").asText("");
            if (text.isEmpty()) {
                continue;
            }
            Tok tk = tokenize(text);
            if (tk.t.length == 0) {
                continue;
            }
            // 每个选项每个短语的命中次数与首次命中位置
            Map<Integer, Integer> hits = new HashMap<Integer, Integer>();
            Map<Integer, Integer> firstAt = new HashMap<Integer, Integer>();
            int qh = 0;
            int qPos = -1;

            for (int i = 0; i < tk.t.length; i++) {
                if (qWords.containsKey(tk.t[i])) {
                    qh++;
                    if (qPos < 0) {
                        qPos = tk.pos[i];
                    }
                }
                List<int[]> cands = firstIdx.get(tk.t[i]);
                if (cands == null) {
                    continue;
                }
                for (int[] cp : cands) {
                    int c = cp[0];
                    int pi = cp[1];
                    String[] pat = probeToks.get(c).get(pi);
                    if (!matchAt(tk.t, i, pat)) {
                        continue;
                    }
                    Integer key = c * 1000 + pi;
                    Integer old = hits.get(key);
                    hits.put(key, old == null ? 1 : old + 1);
                    if (!firstAt.containsKey(key)) {
                        firstAt.put(key, tk.pos[i]);
                    }
                    i += pat.length - 1; // 命中后跳过，避免同一处重复计数
                    break;
                }
            }

            int chars = text.length();
            double norm = Math.sqrt(Math.max(chars, 1000) / 1000.0);
            if (qh > 0) {
                Cand qc = new Cand();
                qc.seg = s;
                qc.score = qh / norm;
                qc.pos = qPos < 0 ? 0 : qPos;
                qCands.add(qc);
            }
            for (int c = 0; c < 4; c++) {
                List<String[]> arr = probeToks.get(c);
                double raw = 0;
                int pos = Integer.MAX_VALUE;
                for (int pi = 0; pi < arr.size(); pi++) {
                    Integer key = c * 1000 + pi;
                    Integer n = hits.get(key);
                    if (n == null) {
                        continue;
                    }
                    // 同一短语出现多次有加成，但封顶 3 次：末尾附注式的重复不该压过正文
                    raw += Math.min(n, 3) * arr.get(pi).length;
                    Integer at = firstAt.get(key);
                    if (at != null && at < pos) {
                        pos = at;
                    }
                }
                if (raw <= 0) {
                    continue;
                }
                Cand cd = new Cand();
                cd.seg = s;
                cd.score = raw / norm;
                cd.pos = pos == Integer.MAX_VALUE ? 0 : pos;
                tops.get(c).add(cd);
            }
        }

        for (int c = 0; c < 4; c++) {
            List<Cand> l = tops.get(c);
            Collections.sort(l, BY_SCORE);
            if (l.size() > TOP) {
                tops.set(c, new ArrayList<Cand>(l.subList(0, TOP)));
            }
        }

        // 题干候选留 15 条就够补位用，太多了会把无关段带进池子
        Collections.sort(qCands, BY_SCORE);
        if (qCands.size() > 15) {
            qCands = new ArrayList<Cand>(qCands.subList(0, 15));
        }

        Rank r = new Rank();
        r.tops = tops;
        r.byQuestion = qCands;
        return r;
    }

    private static final Comparator<Cand> BY_SCORE = new Comparator<Cand>() {
        @Override
        public int compare(Cand a, Cand b) {
            return Double.compare(b.score, a.score);
        }
    };

    private static final class Rank {
        List<List<Cand>> tops;
        List<Cand> byQuestion;
    }

    /** 在 seg 的 from 位置起比对 pat 是否整段连续相等 */
    private boolean matchAt(String[] seg, int from, String[] pat) {
        if (from + pat.length > seg.length) {
            return false;
        }
        for (int i = 0; i < pat.length; i++) {
            if (!seg[from + i].equals(pat[i])) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ 分词与词形归一

    private static final class Tok {
        final String[] t;
        final int[] pos;

        Tok(String[] t, int[] pos) {
            this.t = t;
            this.pos = pos;
        }
    }

    /**
     * 切 token，丢掉停用词和单字符，每个 token 记下它在原文里的起始下标（截窗口要用）。
     */
    private Tok tokenize(String text) {
        List<String> ts = new ArrayList<String>();
        List<Integer> ps = new ArrayList<Integer>();
        int n = text.length();
        int i = 0;
        while (i < n) {
            char ch = text.charAt(i);
            if (Character.isLetterOrDigit(ch)) {
                int j = i;
                while (j < n && Character.isLetterOrDigit(text.charAt(j))) {
                    j++;
                }
                String raw = text.substring(i, j).toLowerCase(Locale.ROOT);
                if (!BenchSupport.STOP.contains(raw)) {
                    String tk = stem(raw);
                    if (tk.length() >= 2) {
                        ts.add(tk);
                        ps.add(i);
                    }
                }
                i = j;
            } else {
                i++;
            }
        }
        String[] arr = new String[ts.size()];
        int[] pos = new int[ts.size()];
        for (int k = 0; k < ts.size(); k++) {
            arr[k] = ts.get(k);
            pos[k] = ps.get(k);
        }
        return new Tok(arr, pos);
    }

    /** 短语切 token，规则与段一致，保证两边归一后能对上 */
    private String[] tokensOf(String phrase) {
        Tok t = tokenize(phrase == null ? "" : phrase);
        return t.t;
    }

    /**
     * 简化词形归一，20 条规则。
     *
     * 不引 lucene 也不内联完整 Porter：检索只要"查询词和原文词落到同一个形态"，
     * 不要求语言学正确，规则过密反而把 read 之类截成 r。
     * 每条规则都带长度门槛，剩余不足就放弃裁切（sing 不许变 s，during 不许变 dur）。
     */
    static String stem(String w) {
        if (w.length() <= 3) {
            return w;
        }
        String s = w;
        // 复数
        if (s.endsWith("ies") && s.length() > 4) {
            return s.substring(0, s.length() - 3) + "y";
        }
        if (s.endsWith("sses") || s.endsWith("ches") || s.endsWith("shes")
                || s.endsWith("xes") || s.endsWith("zes")) {
            s = cut(s, 2); // boxes→box matches→match
        } else if (s.endsWith("s") && !s.endsWith("ss") && !s.endsWith("us") && !s.endsWith("is")) {
            s = cut(s, 1);
        }
        // 副词
        if (s.endsWith("ingly") && s.length() > 7) {
            s = cut(s, 5);
        } else if (s.endsWith("edly") && s.length() > 6) {
            s = cut(s, 4);
        } else if (s.endsWith("ly") && s.length() > 5) {
            s = cut(s, 2);
        }
        // 动名词 / 过去式
        if (s.endsWith("ing") && s.length() > 5) {
            String t = cut(s, 3);
            if (hasVowel(t)) {
                s = undouble(t);
            }
        } else if (s.endsWith("ed") && s.length() > 4) {
            String t = cut(s, 2);
            if (hasVowel(t)) {
                s = undouble(t);
            }
        }
        // 名词化后缀
        if (s.endsWith("ation") && s.length() > 7) {
            s = cut(s, 5);
        } else if (s.endsWith("tion") && s.length() > 6) {
            s = cut(s, 4);
        } else if (s.endsWith("sion") && s.length() > 6) {
            s = cut(s, 4);
        } else if (s.endsWith("ment") && s.length() > 6) {
            s = cut(s, 4);
        } else if (s.endsWith("ness") && s.length() > 6) {
            s = cut(s, 4);
        } else if (s.endsWith("ity") && s.length() > 6) {
            s = cut(s, 3);
        }
        // 比较级 / 最高级
        if (s.endsWith("est") && s.length() > 6) {
            s = cut(s, 3);
        } else if (s.endsWith("er") && s.length() > 5) {
            s = cut(s, 2);
        }
        return s.length() >= 2 ? s : w;
    }

    private static String cut(String s, int n) {
        return s.substring(0, s.length() - n);
    }

    private static boolean hasVowel(String s) {
        if (s.length() < 3) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if ("aeiou".indexOf(s.charAt(i)) >= 0) {
                return true;
            }
        }
        return false;
    }

    /** running→runn 这种双写辅音还原成 run */
    private static String undouble(String s) {
        int n = s.length();
        if (n >= 3) {
            char a = s.charAt(n - 1);
            char b = s.charAt(n - 2);
            if (a == b && "aeiou".indexOf(a) < 0) {
                return s.substring(0, n - 1);
            }
        }
        return s;
    }

    // ------------------------------------------------------------------ 精排解析

    /**
     * 从模型输出里抽 {A:[..],B:[..],C:[..],D:[..]}。
     * 推理模型常在外面包一层解释，所以截第一个 { 到最后一个 }。
     * 越界编号直接丢弃，不拿它当错误——少一条总比整题作废好。
     */
    private Map<String, List<Integer>> parsePick(String out, int poolSize) throws Exception {
        if (out == null) {
            throw new IllegalStateException("精排返回空");
        }
        int a = out.indexOf('{');
        int b = out.lastIndexOf('}');
        if (a < 0 || b <= a) {
            throw new IllegalStateException("精排输出里没有 JSON");
        }
        JsonNode root = BenchSupport.JSON.readTree(out.substring(a, b + 1));
        Map<String, List<Integer>> m = new LinkedHashMap<String, List<Integer>>();
        for (String k : ABCD) {
            JsonNode arr = root.path(k);
            List<Integer> ids = new ArrayList<Integer>();
            if (arr.isArray()) {
                for (JsonNode v : arr) {
                    int id = v.asInt(-1);
                    if (id >= 1 && id <= poolSize && !ids.contains(id) && ids.size() < PICK) {
                        ids.add(id);
                    }
                }
            }
            m.put(k, ids);
        }
        return m;
    }

    // ------------------------------------------------------------------ 杂项

    /** 命中处前后各 half 字符，边缘加省略号表示被截断 */
    private String window(String text, int pos, int half) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        if (text.length() <= half * 2) {
            return text;
        }
        int a = Math.max(0, pos - half);
        int b = Math.min(text.length(), pos + half);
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

    /** 兜底用：取开头几段，至少让裁决有东西可看 */
    private String headSegments(JsonNode segArr, int n) {
        if (segArr == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(n, segArr.size()); i++) {
            sb.append("【段 ").append(segArr.get(i).path("i").asInt(i)).append("】\n")
                    .append(segArr.get(i).path("text").asText("")).append("\n\n");
        }
        return sb.toString();
    }

    private Map<String, List<String>> parseProbes(String propositions, String choices) {
        Map<String, List<String>> m = new LinkedHashMap<String, List<String>>();
        try {
            JsonNode arr = BenchSupport.JSON.readTree(
                    propositions == null || propositions.trim().isEmpty() ? "[]" : propositions);
            if (arr.isArray()) {
                for (JsonNode e : arr) {
                    String id = e.path("id").asText("").toUpperCase(Locale.ROOT);
                    if (!m.containsKey(id)) {
                        m.put(id, new ArrayList<String>());
                    }
                    for (JsonNode p : e.path("probes")) {
                        String s = p.asText("");
                        if (!s.trim().isEmpty()) {
                            m.get(id).add(s);
                        }
                    }
                }
            }
        } catch (Exception ignore) {
            // 解析不了就走下面的兜底
        }

        // 兜底：PROBE 没跑或该选项短语为空，拿选项原文当短语，命中率低但不会停
        JsonNode c = null;
        try {
            c = BenchSupport.JSON.readTree(choices == null ? "{}" : choices);
        } catch (Exception ignore) {
            // 选项也坏了就只能空着
        }
        for (String k : ABCD) {
            List<String> l = m.get(k);
            if (l != null && !l.isEmpty()) {
                continue;
            }
            List<String> fb = c == null ? new ArrayList<String>()
                    : BenchSupport.keywords(c.path(k).asText(""), 8);
            m.put(k, fb);
        }
        return m;
    }

    private static final class Cand {
        int seg;
        int no;
        double score;
        int pos;
        /** 该段被哪些选项选中，如 "A,B" */
        String choices;
        /** 是不是靠题干关键词补进来的（不是选项短语直接命中） */
        boolean fromQuestion;

        @Override
        public String toString() {
            return "Cand{seg=" + seg + ", no=" + no + ", score=" + score + "}";
        }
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
}