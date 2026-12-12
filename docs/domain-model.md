# Domain model

A Dataset names a logical source. A DatasetSnapshot binds one source to an input digest, language, edition, adapter version, permissions and structure kind. A SourceRubric owns the verbatim record and source key. RubricPath describes explicit ancestry or derived navigation and preserves that distinction.

A TranslationUnit defines the exact phrase, contextual ancestors, language pair and strategy. One unit can have multiple immutable TranslationCandidates. ActiveTranslation selects one candidate per source row and target language. Retain the supplied value independently of the selection. Only an explicit correction can supersede an existing localization in an output.

TranslationMemoryEntry aggregates permitted evidence. GlossaryEntry expresses a versioned terminology decision. Each derived candidate references its evidence and policy so changes can mark downstream results stale without deleting history. A QualityFinding records a rule version, severity and explanation independently of execution status.

A TranslationPlan freezes selection, estimates, input and policy versions. Each TranslationRun owns WorkItems and attempts. UsageEvent and BudgetReservation account for dispatch. A future RubricAlignment can propose cross-source comparisons but has no authority to alter identity or grades.
