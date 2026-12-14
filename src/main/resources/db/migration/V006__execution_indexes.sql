-- M5 Group 4 performance corrections: indexed work-item state lookup and bounded per-row selection history.
-- Additive only; existing tables, rows and triggers are unchanged.

CREATE INDEX work_item_run_state_kind_position ON work_item (run_id, state, kind, position);
CREATE INDEX active_translation_run_row ON active_translation (run_id, snapshot_id, row_key, target_language, sequence);
