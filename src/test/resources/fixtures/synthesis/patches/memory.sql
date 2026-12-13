-- Memory variant (translation-memory, design D11): supplied labels outside the default scope (chapters 1 and 43),
-- chapter 5 labels with upstream tags, flag cases, a blank (no-break space) label and a labeled row whose parent
-- is missing. Synthetic content only.
INSERT INTO chapter VALUES (5, 'Sleep chapter', 'Сон');
INSERT INTO rubric VALUES (101, 100, 1, 2, 'Personal note', NULL, 0, 0, 'Личная заметка', NULL, 'test path');
INSERT INTO rubric VALUES (4302, 4300, 43, 2, 'Old labeled', NULL, 0, 0, 'Старая метка', NULL, 'test path');
INSERT INTO rubric VALUES (500, NULL, 5, 1, 'Sleep', NULL, 0, 6, 'Сон', NULL, 'test path');
INSERT INTO rubric VALUES (501, 500, 5, 2, 'night', NULL, 0, 1, 'ночью', NULL, 'test path');
INSERT INTO rubric VALUES (502, 501, 5, 3, 'restless', NULL, 0, 0, '  Сон, беспокойный', NULL, '7.0 parent+text');
INSERT INTO rubric VALUES (503, 500, 5, 2, 'Yawning', NULL, 0, 0, 'Yawning', NULL, 'test text');
INSERT INTO rubric VALUES (504, 500, 5, 2, 'Dreams', NULL, 0, 0, 'сoн', NULL, 'test path');
INSERT INTO rubric VALUES (505, 500, 5, 2, 'morning', NULL, 0, 0, 'утром, a.m.', NULL, NULL);
INSERT INTO rubric VALUES (506, 500, 5, 2, 'Waking', NULL, 0, 0, ' ', NULL, 'test path');
INSERT INTO rubric VALUES (507, 999, 5, 2, 'Orphan', NULL, 0, 0, 'Сирота', NULL, 'test path');
INSERT INTO rubric VALUES (508, 500, 5, 2, 'Position', NULL, 0, 0, NULL, NULL, NULL);
