package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.provider.DispatchItem;
import com.github.denrzv.repertorytranslator.application.provider.DispatchPlan;
import com.github.denrzv.repertorytranslator.application.provider.ProviderQueries;
import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import com.github.denrzv.repertorytranslator.domain.planning.TranslationUnit;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Provider reads of published plans on a read-only connection (add-translation-providers, task 2.2). */
final class SqliteProviderQueries extends SqlitePlanQueries implements ProviderQueries {

    private static final int TERM_FIELDS = 3;
    private static final String PLAN = "SELECT plan_id, plan_digest, snapshot_ref, dataset_id, source_language,"
            + " target_language, memory_only, memory_revision, glossary_version, profile_json FROM translation_plan"
            + " WHERE status = 'PUBLISHED' AND plan_id = ?";
    private static final String ITEMS = "SELECT i.position, i.row_key, i.remote_translation, u.unit_id,"
            + " u.source_language, u.target_language, u.strategy, u.source_text, u.context_json,"
            + " e.effective_input_id, e.glossary_json, e.hints_json FROM plan_item i"
            + " JOIN translation_plan p ON p.plan_id = i.plan_id AND p.status = 'PUBLISHED'"
            + " JOIN translation_unit u ON u.unit_id = i.unit_id"
            + " JOIN effective_input e ON e.effective_input_id = i.effective_input_id"
            + " WHERE i.plan_id = ? AND i.route = 'PROVIDER' ORDER BY i.position";

    SqliteProviderQueries(Connection connection) {
        super(connection);
    }

    @Override
    public Optional<DispatchPlan> dispatchPlan(long planId) {
        return read(() -> {
            try (PreparedStatement s = connection.prepareStatement(PLAN)) {
                s.setLong(1, planId);
                try (ResultSet r = s.executeQuery()) {
                    if (!r.next()) {
                        return Optional.<DispatchPlan>empty();
                    }
                    return Optional.of(new DispatchPlan(r.getLong(1), r.getString(2), r.getString(3),
                            r.getString(4), r.getString(5), r.getString(6), r.getInt(7) == 1, r.getLong(8),
                            r.getInt(9), r.getString(10)));
                }
            }
        });
    }

    @Override
    public List<DispatchItem> providerItems(long planId) {
        return read(() -> {
            List<DispatchItem> items = new ArrayList<>();
            try (PreparedStatement s = connection.prepareStatement(ITEMS)) {
                s.setLong(1, planId);
                try (ResultSet r = s.executeQuery()) {
                    while (r.next()) {
                        items.add(item(r));
                    }
                }
            }
            return items;
        });
    }

    private static DispatchItem item(ResultSet r) throws SQLException {
        TranslationUnit unit = new TranslationUnit(r.getString(4), r.getString(5), r.getString(6),
                Strategy.valueOf(r.getString(7)), JsonCodec.parseStrings(r.getString(9)), r.getString(8));
        List<String> flat = JsonCodec.parseStrings(r.getString(11));
        if (flat.size() % TERM_FIELDS != 0) {
            throw new SQLException("stored glossary terms of effective input " + r.getString(10) + " are malformed");
        }
        List<EffectiveInput.Term> terms = new ArrayList<>(flat.size() / TERM_FIELDS);
        for (int i = 0; i < flat.size(); i += TERM_FIELDS) {
            terms.add(new EffectiveInput.Term(flat.get(i), flat.get(i + 1), flat.get(i + 2)));
        }
        EffectiveInput input = new EffectiveInput(r.getString(10), unit.unitId(), terms,
                JsonCodec.parseStrings(r.getString(12)));
        return new DispatchItem(r.getInt(1), r.getString(2), unit, input, r.getString(3));
    }
}
