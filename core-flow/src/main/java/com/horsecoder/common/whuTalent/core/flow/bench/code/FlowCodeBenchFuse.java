package com.horsecoder.common.whuTalent.core.flow.bench.code;

import cc.eamon.open.flow.core.FlowEngine;
import cc.eamon.open.flow.core.stereotype.Flow;
import cc.eamon.open.flow.spring.FlowComponent;

/**
 * 把几路证据拼成一份材料
 *
 * FLOW_BENCH_FUSE
 *
 * 来自 QA 包的 FLOW_QA_FUSE，只把"三份文档"改成"各路"，逻辑没动。
 * 它自己不做任何判断，纯拼接：把检索命中的原文、段摘要、统计表按固定体例接起来，
 * 让后面的 DECIDE 只需要接一个 evidence 入参。
 *
 * 放在编排里有两个用处：一是控制顺序（先拼什么后拼什么，模型读的顺序有影响）；
 * 二是当某一路没有产出时，仍然给 DECIDE 一份结构完整的输入，而不是空串。
 *
 * @param evidence 检索命中的原文片段
 * @param digest 段摘要或滚动笔记
 * @param stats 统计表（可为空）
 * @result evidence 合成后的证据材料
 */
@FlowComponent
public class FlowCodeBenchFuse {

    @Flow("FLOW_BENCH_FUSE")
    public void flowCodeBenchFuse(
            String evidence,
            String digest,
            String stats
    ) {
        String out;
        try {
            StringBuilder sb = new StringBuilder();
            if (stats != null && !stats.trim().isEmpty()) {
                sb.append("【统计】\n").append(stats).append("\n\n");
            }
            if (digest != null && !digest.trim().isEmpty()) {
                sb.append("【摘要/笔记】\n").append(digest).append("\n\n");
            }
            sb.append("【原文片段】\n").append(evidence == null ? "" : evidence);
            out = sb.toString();
        } catch (Exception e) {
            out = "[FUSE_FAILED] " + e.toString();
        }
        FlowEngine.instance().register("evidence", out);
    }
}