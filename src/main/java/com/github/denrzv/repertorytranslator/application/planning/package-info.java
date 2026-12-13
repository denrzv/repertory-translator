/**
 * Translation planning use cases (translation-planning, design D1): {@code plan preview|create|show|list} and the
 * read-only glossary change preview. Planning reads snapshots, memory at a pinned revision and the glossary at a
 * pinned version, and writes only plan tables. It never contacts a provider.
 */
package com.github.denrzv.repertorytranslator.application.planning;
