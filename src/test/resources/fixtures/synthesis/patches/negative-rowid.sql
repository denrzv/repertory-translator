-- Negative source rowids (translation-memory review, MAJOR-03): a valid chapter whose labeled rubrics are stored
-- at rowids -9223372036854775808, -2 and -1, which M1 preserves as source positions. Synthetic content only.
INSERT INTO chapter VALUES (6, 'Negative chapter', 'Отрицательная глава');
INSERT INTO rubric (rowid, id, parent_id, chapter_id, level, text, see_also, n_remedies, n_children, text_ru,
                    comment_ru, text_ru_source)
    VALUES (-9223372036854775808, 600, NULL, 6, 1, 'Thirst', NULL, 0, 2, 'Жажда', NULL, 'test path');
INSERT INTO rubric (rowid, id, parent_id, chapter_id, level, text, see_also, n_remedies, n_children, text_ru,
                    comment_ru, text_ru_source)
    VALUES (-2, 601, 600, 6, 2, 'evening', NULL, 0, 0, 'вечером', NULL, 'test path');
INSERT INTO rubric (rowid, id, parent_id, chapter_id, level, text, see_also, n_remedies, n_children, text_ru,
                    comment_ru, text_ru_source)
    VALUES (-1, 602, 600, 6, 2, 'night', NULL, 0, 0, 'ночью', NULL, 'test path');
