package com.horsecoder.common.whuTalent.core.flow.bench.code;

import cc.eamon.open.flow.config.flow.FlowConfig;
import cc.eamon.open.flow.core.FlowEngine;
import cc.eamon.open.flow.core.stereotype.Flow;
import cc.eamon.open.flow.spring.FlowComponent;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;

@FlowComponent
public class FlowCodeBenchDumpExample {

    @Flow("FLOW_BENCH_DUMP_EXAMPLE")
    public void dumpExample() {
        String out = "";
        try {
            FlowConfig cfg = FlowEngine.instance().getFlows()
                    .get("@com.horsecoder.common.whuTalent.flowTesting.core/FLOW_QA_Q02");
            if (cfg == null) {
                out = "NOT_FOUND: FLOW_QA_Q02 不在注册表里";
            } else {
                ObjectMapper om = new ObjectMapper();
                om.setSerializationInclusion(JsonInclude.Include.NON_EMPTY);
                out = om.writeValueAsString(cfg);
            }
        } catch (Exception e) {
            out = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        System.out.println("=== EXAMPLE START ===");
        System.out.println(out);
        System.out.println("=== EXAMPLE END ===");
        FlowEngine.instance().register("exampleJson", out);
    }
}
