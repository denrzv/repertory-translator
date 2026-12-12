DROP VIEW rubric_remedy_named;
DROP VIEW rubric_path;
DROP VIEW rubric_path_ru;
DROP TABLE rubric;
CREATE TABLE rubric(id int, parent_id int, chapter_id int, level int,
                    text text, see_also text, n_remedies int, n_children int, text_ru text, comment_ru text, text_ru_source text,
                    PRIMARY KEY (id)) WITHOUT ROWID;
