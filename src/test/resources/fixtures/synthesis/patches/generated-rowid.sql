-- A generated column named rowid shadows the physical rowid and is omitted by pragma_table_info.
-- SQLite refuses to add it with ALTER TABLE, so the table is rebuilt with the same rows and rowids.
PRAGMA legacy_alter_table = ON;
CREATE TABLE rubric_shadowed(id int, parent_id int, chapter_id int, level int,
                    text text, see_also text, n_remedies int, n_children int, text_ru text, comment_ru text,
                    text_ru_source text, rowid int GENERATED ALWAYS AS (-id) VIRTUAL);
INSERT INTO rubric_shadowed (_rowid_, id, parent_id, chapter_id, level, text, see_also, n_remedies, n_children,
                    text_ru, comment_ru, text_ru_source)
    SELECT _rowid_, id, parent_id, chapter_id, level, text, see_also, n_remedies, n_children, text_ru, comment_ru,
                    text_ru_source FROM rubric;
DROP TABLE rubric;
ALTER TABLE rubric_shadowed RENAME TO rubric;
PRAGMA legacy_alter_table = OFF;
