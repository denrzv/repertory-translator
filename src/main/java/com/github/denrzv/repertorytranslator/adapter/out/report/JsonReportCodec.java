package com.github.denrzv.repertorytranslator.adapter.out.report;

import com.github.denrzv.repertorytranslator.application.planning.ReportCodec;
import tools.jackson.databind.json.JsonMapper;

/**
 * Compact JSON in insertion order of the report maps. Plain Java values only, so the bytes depend on the report
 * content and the application release alone.
 */
public final class JsonReportCodec implements ReportCodec {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Override
    public String encode(Object tree) {
        return mapper.writeValueAsString(tree);
    }
}
