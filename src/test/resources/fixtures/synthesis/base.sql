-- Synthetic Synthesis-shaped fixture (import-synthesis D12). Declared schema as verified in design D4,
-- including the three views; every row below is invented test data.
CREATE TABLE chapter(id integer primary key, name text, name_ru text);
CREATE TABLE rubric(id int, parent_id int, chapter_id int, level int,
                    text text, see_also text, n_remedies int, n_children int, text_ru text, comment_ru text, text_ru_source text);
CREATE TABLE remedy(code integer primary key, abbreviation text, full_name text, name_source text);
CREATE TABLE author(code integer primary key, tag text, name_source text);
CREATE TABLE rubric_remedy(rubric_id int, remedy_code int, grade int, author_code int, flags int);
CREATE TABLE note(rubric_id int, remedy_code int, grade int, author_code int, type int, text text);
CREATE TABLE rubric_image(rubric_id int, file text);
CREATE INDEX rubric_remedy_by_rubric on rubric_remedy(rubric_id);
CREATE INDEX rubric_remedy_by_remedy on rubric_remedy(remedy_code);
CREATE INDEX rubric_by_parent on rubric(parent_id);
CREATE INDEX rubric_by_id on rubric(id);
CREATE INDEX note_by_rubric on note(rubric_id);
CREATE VIEW rubric_path as
  with recursive p(id, path) as (
    select id, text from rubric where parent_id is null
    union all
    select r.id, p.path || ' > ' || r.text from rubric r join p on r.parent_id = p.id)
  select * from p;
CREATE VIEW rubric_remedy_named as
  select rr.rubric_id, p.path, rr.remedy_code, m.abbreviation, m.full_name,
         rr.grade, rr.author_code, a.tag as author
  from rubric_remedy rr
  join rubric_path p on p.id = rr.rubric_id
  left join remedy m on m.code = rr.remedy_code
  left join author a on a.code = rr.author_code;
CREATE VIEW rubric_path_ru as
  with recursive p(id, path) as (
    select id, coalesce(text_ru, text) from rubric where parent_id is null
    union all
    select r.id, p.path || ' > ' || coalesce(r.text_ru, r.text) from rubric r join p on r.parent_id = p.id)
  select * from p;
-- A table outside the allowlist; the adapter never reads it.
CREATE TABLE extra_table(x text);
INSERT INTO extra_table VALUES ('never read');

INSERT INTO chapter VALUES (1, 'Personal', 'Личное');
INSERT INTO chapter VALUES (2, 'Head chapter', 'Глава');
INSERT INTO chapter VALUES (3, 'Skin chapter', NULL);
INSERT INTO chapter VALUES (43, 'Old Symptoms', 'Старые симптомы');

-- rowid 1: chapter 1 root, unlabeled.
INSERT INTO rubric VALUES (100, NULL, 1, 1, 'Personal root', NULL, 0, 0, NULL, NULL, NULL);
-- rowids 2-5: labeled, unlabeled and whitespace-labeled chain in chapter 2.
INSERT INTO rubric VALUES (200, NULL, 2, 1, 'Head', NULL, 3, 4, 'Голова', NULL, 'test path');
INSERT INTO rubric VALUES (201, 200, 2, 2, 'Pain', NULL, 1, 1, NULL, NULL, NULL);
INSERT INTO rubric VALUES (202, 201, 2, 3, 'Stitching', 'Pain, stitching', 1, 0, 'Колющая', NULL, 'test text');
INSERT INTO rubric VALUES (203, 200, 2, 2, 'Ache', NULL, 0, 1, '   ', NULL, 'test text');
-- rowid 6 is a child stored before its parent (rowid 7).
INSERT INTO rubric VALUES (205, 204, 2, 3, 'Left', NULL, 0, 0, 'Слева', NULL, 'test path');
INSERT INTO rubric VALUES (204, 200, 2, 2, 'Side', NULL, 0, 2, 'Сторона', 'synthetic comment', 'test parent+text');
-- rowids 8-9: two leaves with native ID 42 under different parents.
INSERT INTO rubric VALUES (42, 204, 2, 3, 'Morning', NULL, 1, 0, 'Утро', NULL, 'test text');
INSERT INTO rubric VALUES (42, 203, 2, 3, 'Evening', NULL, 0, 0, NULL, NULL, NULL);
-- rowids 10-11: level mismatch (level 4 under level 1) with one descendant.
INSERT INTO rubric VALUES (210, 200, 2, 4, 'Level gap', NULL, 0, 1, 'Уровень', NULL, 'test text');
INSERT INTO rubric VALUES (211, 210, 2, 5, 'Below gap', NULL, 0, 0, 'Ниже', NULL, 'test text');
-- rowids 12-14: chapter 3 root; a chapter 2 child under it (chapter mismatch) with one descendant.
INSERT INTO rubric VALUES (300, NULL, 3, 1, 'Skin', NULL, 0, 1, 'Кожа', NULL, 'test path');
INSERT INTO rubric VALUES (301, 300, 2, 2, 'Crossed', NULL, 0, 1, 'Через', NULL, 'test text');
INSERT INTO rubric VALUES (302, 301, 2, 3, 'Below cross', NULL, 0, 0, NULL, NULL, NULL);
-- rowids 15-16: chapter 43 with an unlabeled root.
INSERT INTO rubric VALUES (4300, NULL, 43, 1, 'Old Symptoms', NULL, 0, 1, NULL, NULL, NULL);
INSERT INTO rubric VALUES (4301, 4300, 43, 2, 'Old rubric', NULL, 0, 0, NULL, NULL, NULL);

-- Remedy links: a pair with grades 2 and 3 from different authors, an identical repeat, a gap row's link,
-- grade 5 as the only link of a row, an ambiguous reference (42) and a missing reference (999).
INSERT INTO rubric_remedy VALUES (200, 1, 2, 10, 0);
INSERT INTO rubric_remedy VALUES (200, 1, 3, 11, 0);
INSERT INTO rubric_remedy VALUES (201, 2, 1, 10, 0);
INSERT INTO rubric_remedy VALUES (202, 3, 5, 10, 0);
INSERT INTO rubric_remedy VALUES (42, 1, 2, 10, 0);
INSERT INTO rubric_remedy VALUES (999, 1, 2, 10, 1);
INSERT INTO rubric_remedy VALUES (200, 1, 2, 10, 0);

INSERT INTO remedy VALUES (1, 'Rem-a.', 'Remedium alpha', 'test');
INSERT INTO remedy VALUES (2, 'Rem-b.', 'Remedium beta', NULL);
INSERT INTO remedy VALUES (3, 'Rem-c.', NULL, NULL);
INSERT INTO author VALUES (10, 'A1', 'test');
INSERT INTO author VALUES (11, 'A2', NULL);
INSERT INTO note VALUES (200, 1, 2, 10, 1, 'synthetic note');
INSERT INTO note VALUES (201, NULL, NULL, 77, 1, 'note naming an unknown author');
INSERT INTO rubric_image VALUES (202, 'img-001.png');
