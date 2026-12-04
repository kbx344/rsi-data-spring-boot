package com.horsecoder.common.whuTalent.core.flow.data.code;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * LongBench v2 全量数据集（503 题）的读取入口。
 *
 * 不打整棵树：443MB 的 items.jsonl，一次 parse 内存翻好几倍，而且每题 context 动辄几百万字符。
 * 这里走「索引 + 字节偏移」——index.json 里存了每行在 items.jsonl 中的 off/len，
 * 取一题只 seek 那一行，读几 MB 就够，耗时是毫秒级。
 *
 * 目录优先级：-Dqa.dataset.dir=... > 环境变量 QA_DATASET_DIR > 相对工作目录 data/longbench-v2
 */
final class DatasetSupport {

    static final ObjectMapper JSON = new ObjectMapper();

    static final String DIR =
            envOr("QA_DATASET_DIR",
                    envOr("qa.dataset.dir", "data" + File.separator + "longbench-v2"));

    private static volatile JsonNode INDEX;

    private DatasetSupport() {
    }

    private static String envOr(String name, String dft) {
        String v = System.getenv(name);
        if (v != null && !v.trim().isEmpty()) {
            return v.trim();
        }
        v = System.getProperty(name);
        if (v != null && !v.trim().isEmpty()) {
            return v.trim();
        }
        return dft;
    }

    private static File indexFile() {
        return new File(DIR, "index.json");
    }

    private static File itemsFile() {
        return new File(DIR, "items.jsonl");
    }

    /** 索引只读一次，之后常驻 */
    static JsonNode index() throws Exception {
        JsonNode local = INDEX;
        if (local != null) {
            return local;
        }
        synchronized (DatasetSupport.class) {
            if (INDEX == null) {
                File f = indexFile();
                if (!f.exists()) {
                    throw new IllegalStateException("数据集索引不存在：" + f.getAbsolutePath());
                }
                INDEX = JSON.readTree(f);
            }
            return INDEX;
        }
    }

    static int size() throws Exception {
        return index().path("count").asInt(0);
    }

    /** 全量题 id，顺序与数据集一致 */
    static List<String> ids() throws Exception {
        List<String> out = new ArrayList<String>();
        for (JsonNode n : index().path("order")) {
            out.add(n.asText());
        }
        return out;
    }

    static JsonNode meta(String id) throws Exception {
        return index().path("items").path(id);
    }

    /**
     * 按 id 取整题。id 可以是 _id 字符串，也可以是 1..503 的序号。
     * 返回 null 表示没有这题（调用方自行决定怎么报错）。
     */
    static JsonNode byId(String id) throws Exception {
        if (id == null || id.trim().isEmpty()) {
            throw new IllegalArgumentException("qid 为空");
        }
        String key = id.trim();
        JsonNode items = index().path("items");
        JsonNode m = items.path(key);
        if (m.isMissingNode()) {
            // 允许直接传序号：Q07、7、"007" 都能落到第 7 条
            if (key.matches(".*\\d+.*")) {
                String digits = key.replaceAll("[^0-9]", "");
                if (!digits.isEmpty()) {
                    int no = Integer.parseInt(digits);
                    JsonNode order = index().path("order");
                    if (no >= 1 && no <= order.size()) {
                        key = order.get(no - 1).asText();
                        m = items.path(key);
                    }
                }
            }
        }
        if (m.isMissingNode()) {
            return null;
        }
        long off = m.path("off").asLong(-1);
        int len = m.path("len").asInt(-1);
        if (off < 0 || len <= 0) {
            throw new IllegalStateException("索引损坏：" + key);
        }
        return readLine(off, len);
    }

    private static JsonNode readLine(long off, int len) throws Exception {
        File f = itemsFile();
        if (!f.exists()) {
            throw new IllegalStateException("数据集文件不存在：" + f.getAbsolutePath());
        }
        byte[] buf = new byte[len];
        RandomAccessFile raf = new RandomAccessFile(f, "r");
        try {
            raf.seek(off);
            raf.readFully(buf);
        } finally {
            raf.close();
        }
        String line = new String(buf, StandardCharsets.UTF_8).trim();
        return JSON.readTree(line);
    }
}