package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.application.provider.DispatchItem;
import com.github.denrzv.repertorytranslator.application.provider.DispatchPlan;
import com.github.denrzv.repertorytranslator.application.provider.ProviderQueries;
import com.github.denrzv.repertorytranslator.application.provider.StoredPlanItem;
import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.planning.Route;
import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import com.github.denrzv.repertorytranslator.domain.planning.TranslationUnit;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Provider reads of published plans on a read-only connection (add-translation-providers, task 2.2). */
final class SqliteProviderQueries extends SqlitePlanQueries implements ProviderQueries {

    private static final int TERM_FIELDS = 3;
    private static final int IN_CHUNK = 500;
    private static final String PLAN = "SELECT plan_id, plan_digest, snapshot_ref, dataset_id, source_language,"
            + " target_language, memory_only, memory_revision, glossary_version, profile_sha256, profile_json"
            + " FROM translation_plan WHERE status = 'PUBLISHED' AND plan_id = ?";
    private static final String ITEMS_SELECT = "SELECT i.position, i.row_key, i.route, i.remote_translation,"
            + " u.unit_id, u.source_language, u.target_language, u.strategy, u.source_text, u.context_json,"
            + " e.effective_input_id, e.glossary_json, e.hints_json, i.local_apply, i.remote_verification,"
            + " i.reuse_text, i.reuse_evidence_json, i.item_json FROM plan_item i"
            + " JOIN translation_plan p ON p.plan_id = i.plan_id AND p.status = 'PUBLISHED'"
            + " JOIN translation_unit u ON u.unit_id = i.unit_id"
            + " JOIN effective_input e ON e.effective_input_id = i.effective_input_id"
            + " WHERE i.plan_id = ?";
    private static final String ITEMS_ORDER = " ORDER BY i.position";
    private static final String PROVIDER_ITEMS = ITEMS_SELECT + " AND i.route = 'PROVIDER'" + ITEMS_ORDER;
    private static final String ACTIVE_GLOSSARY = "SELECT e.entry_id FROM glossary_entry e"
            + " LEFT JOIN glossary_retirement r ON r.entry_id = e.entry_id"
            + " WHERE e.entry_id IN (%s) AND e.approved_in_version <= ?"
            + " AND (r.retired_in_version IS NULL OR r.retired_in_version > ?)";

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
                            r.getInt(9), r.getString(10), r.getString(11)));
                }
            }
        });
    }

    @Override
    public List<DispatchItem> providerItems(long planId) {
        return read(() -> dispatchItems(PROVIDER_ITEMS, planId, List.of()));
    }

    @Override
    public List<DispatchItem> providerItems(long planId, Collection<Integer> positions) {
        List<Integer> ordered = positions.stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (ordered.isEmpty()) {
            return List.of();
        }
        return read(() -> {
            List<DispatchItem> items = new ArrayList<>();
            for (int from = 0; from < ordered.size(); from += IN_CHUNK) {
                List<Integer> chunk = ordered.subList(from, Math.min(ordered.size(), from + IN_CHUNK));
                String sql = ITEMS_SELECT + " AND i.route = 'PROVIDER' AND i.position IN ("
                        + placeholders(chunk.size()) + ")" + ITEMS_ORDER;
                List<DispatchItem> page = dispatchItems(sql, planId, chunk);
                items.addAll(page);
            }
            items.sort(Comparator.comparingInt(DispatchItem::position));
            return List.copyOf(items);
        });
    }

    private List<DispatchItem> dispatchItems(String sql, long planId, List<Integer> positions) throws SQLException {
        List<DispatchItem> items = new ArrayList<>();
        try (PreparedStatement s = connection.prepareStatement(sql)) {
            s.setLong(1, planId);
            for (int i = 0; i < positions.size(); i++) {
                s.setInt(i + 2, positions.get(i));
            }
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    StoredPlanItem item = item(r);
                    items.add(new DispatchItem(item.position(), item.rowKey(), item.unit(), item.input(),
                            item.remoteTranslation()));
                }
            }
        }
        return items;
    }

    @Override
    public Set<String> activeGlossaryEntries(int version, Collection<String> entryIds) {
        List<String> ordered = entryIds.stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (ordered.isEmpty()) {
            return Set.of();
        }
        return read(() -> {
            Set<String> active = new LinkedHashSet<>();
            for (int from = 0; from < ordered.size(); from += IN_CHUNK) {
                List<String> chunk = ordered.subList(from, Math.min(ordered.size(), from + IN_CHUNK));
                String sql = ACTIVE_GLOSSARY.formatted(placeholders(chunk.size()));
                try (PreparedStatement s = connection.prepareStatement(sql)) {
                    bindAll(s, 1, chunk);
                    s.setInt(chunk.size() + 1, version);
                    s.setInt(chunk.size() + 2, version);
                    try (ResultSet r = s.executeQuery()) {
                        while (r.next()) {
                            active.add(r.getString(1));
                        }
                    }
                }
            }
            return Set.copyOf(active);
        });
    }

    @Override
    public List<StoredPlanItem> planItems(long planId) {
        return read(() -> {
            List<StoredPlanItem> items = new ArrayList<>();
            try (PreparedStatement s = connection.prepareStatement(ITEMS_SELECT + ITEMS_ORDER)) {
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

    private static StoredPlanItem item(ResultSet r) throws SQLException {
        String itemJson = r.getString(18);
        boolean segment = JsonCodec.hasField(itemJson, "flatParentRowKey");
        TranslationUnit unit = new TranslationUnit(r.getString(5), r.getString(6), r.getString(7),
                Strategy.valueOf(r.getString(8)), JsonCodec.parseStrings(r.getString(10)), r.getString(9));
        EffectiveInput input = input(r);
        String evidence = r.getString(17);
        return new StoredPlanItem(r.getInt(1), r.getString(2), Route.valueOf(r.getString(3)), unit, input,
                r.getString(14), r.getString(4), r.getString(15), r.getString(16),
                evidence == null ? null : JsonCodec.parseStrings(evidence),
                segment ? JsonCodec.optionalString(itemJson, "flatParentRowKey") : null, segment);
    }

    private static EffectiveInput input(ResultSet r) throws SQLException {
        List<String> flat = JsonCodec.parseStrings(r.getString(12));
        if (flat.size() % TERM_FIELDS != 0) {
            throw new SQLException("stored glossary terms of effective input " + r.getString(11) + " are malformed");
        }
        List<EffectiveInput.Term> terms = new ArrayList<>(flat.size() / TERM_FIELDS);
        for (int i = 0; i < flat.size(); i += TERM_FIELDS) {
            terms.add(new EffectiveInput.Term(flat.get(i), flat.get(i + 1), flat.get(i + 2)));
        }
        return new EffectiveInput(r.getString(11), r.getString(5), terms, JsonCodec.parseStrings(r.getString(13)));
    }
}
