DROP VIEW rubric_remedy_named;
DROP VIEW rubric_path;
DROP VIEW rubric_path_ru;
CREATE TABLE rubric_new(id int, parent_id int, chapter_id int, level text,
                    text text, see_also text, n_remedies int, n_children int, text_ru text, comment_ru text, text_ru_source text);
INSERT INTO rubric_new (rowid, id, parent_id, chapter_id, level, text, see_also, n_remedies, n_children, text_ru, comment_ru, text_ru_source)
  SELECT rowid, id, parent_id, chapter_id, level, text, see_also, n_remedies, n_children, text_ru, comment_ru, text_ru_source FROM rubric;
DROP TABLE rubric;
ALTER TABLE rubric_new RENAME TO rubric;
