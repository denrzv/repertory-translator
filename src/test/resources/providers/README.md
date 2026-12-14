# Provider test fixtures

All files here are synthetic. They contain no repertory content, no keys and no captured provider traffic.

| File | Encodes | Source (checked 2026-12-13) |
|---|---|---|
| `deepl-translate-request.json` | Golden `POST /v2/translate` body of `deepl-translate-v1` | https://developers.deepl.com/api-reference/translate |
| `deepl-translate-response.json` | `200` translate reply with `detected_source_language`, `billed_characters` and `model_type_used`, in request order | https://developers.deepl.com/api-reference/translate |
| `deepl-glossary-created.json` | `201` reply of `POST /v3/glossaries` with `glossary_id`, `name`, `dictionaries[].entry_count` and `creation_time` | https://developers.deepl.com/api-reference/multilingual-glossaries |
| `deepl-error-456.json` | Error body of a `456` reply; only the status is used, the message never is | https://developers.deepl.com/docs/getting-started/your-first-api-request |
| `openai-responses-request.json` | Golden `POST /v1/responses` body of `openai-responses-v1` with `oa-translate-v1` | https://developers.openai.com/api/reference/resources/responses/methods/create |
| `openai-responses-completed.json` | `completed` reply with a `reasoning` item, one `message` with one `output_text`, and usage with cached and reasoning tokens | https://developers.openai.com/api/reference/resources/responses/methods/create, https://developers.openai.com/api/docs/guides/reasoning |
| `openai-error-insufficient-quota.json` | `429` error body with code `insufficient_quota`; only the code is used | https://developers.openai.com/api/docs/guides/error-codes |
| `preview-siblings.jsonl` | Three sibling labels under a translated path; one gets a memory hint from `mem-a` | Synthetic |
| `smoke-tree-en.jsonl`, `smoke-tree-de.jsonl` | The 4-label smoke fixture (2 EN, 2 DE labels; a dataset has one source language) of the optional live smoke test; their SHA-256 values are pinned in `support/SmokeTree` and checked by `ResponseFixturesTest` and `ProviderLiveSmokeIT` | Synthetic |
