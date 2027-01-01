# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

A Joget DX8/DX9 plugin (OSGi bundle) that provides a single custom Form Binder,
`FormChangeHistoryBinder`, which stores data as audit trail data when a form is saved. It
wraps Joget's built-in `WorkflowFormBinder`: on `store()`, it diffs the previous row (n-1) against
the incoming row (n), builds a JSON + plain-text diff of the changed fields, and writes that diff as
a new row into a separate "audit trail" form/table, foreign-keyed to the parent record. The parent
save then proceeds as normal via `super.store(...)`.

## Build

```bash
mvn clean package
```

Produces `target/form-change-history-binder-<version>.jar`, an OSGi bundle built with the Felix
`maven-bundle-plugin` (see `Bundle-Activator` / `Export-Package`/`Private-Package` in
[pom.xml](pom.xml)). Deploy by dropping the jar into a running Joget instance's plugin directory
(e.g. `wflow/app_plugins`).

Compiler target is Java 8 (`pom.xml`), so avoid language features newer than that even though the
dev JDK may be newer.

The `wflow-core` dependency (`provided` scope) must be resolvable — it's expected in the local
`~/.m2` repository (built/installed from the main `jw-community` Joget repo) since it isn't on
Maven Central.

## Tests

`mvn test` / `mvn clean package` runs JUnit via surefire (also bound to `integration-test` phase).
There are currently no test sources under `src/test` — add them there following standard Maven
layout if adding tests.

## Architecture

- [Activator.java](src/main/java/org/joget/marketplace/Activator.java) — OSGi `BundleActivator`
  that registers `FormChangeHistoryBinder` as an OSGi service on bundle start. This is the
  plugin registration point; a new plugin class would need to be registered here too.
- [FormChangeHistoryBinder.java](src/main/java/org/joget/marketplace/FormChangeHistoryBinder.java)
  — the entire plugin logic. `load()` is plain `WorkflowFormBinder`. `store()`:
  1. `buildHistoryRow()` compares before the save and prepares the history record. New records (no
     previous data) get none.
  2. `super.store()` saves the form.
  3. The history record is stored last. Steps 1 and 3 catch and log every error: a history problem
     must never stop the user's save.
  - `compareFields()` — one record's own fields, in form order. A key missing from the previous row
    is a column that was NULL, so it counts as blank.
  - `compareChildren()` — walks to subforms and grids. Joget stores those *before* the main form, so
    their old rows must come from `formData.getLoadBinderData(...)`; the database already has the new ones.
  - `compareGrid()` matches rows by ID. `pairByContent()` is for a grid kept as JSON in a form field,
    whose rows have no ID. `compareRows()` makes one entry per changed cell and one per added or deleted row.
  - Every entry has the same keys (`fieldID`, `fieldLabel`, `before/afterContentValue`), so existing
    summary templates and formatters show grid changes too. Keep it that way.
  - Never store or `putAll` the submitted `FormRow`: it carries the pending uploads, which would move to
    the history form's folder.
  - Don't use Guava or other libraries: they are not in the bundle's `Import-Package`, so they compile
    but fail at runtime with `NoClassDefFoundError`.

- [FormChangeHistoryBinder.json](src/main/resources/properties/form/FormChangeHistoryBinder.json)
  defines the plugin's property editor (shown in the Joget Form Builder when selecting this
  binder). Key properties, all read in `store()` via `getPropertyString(...)`:
  - `formDefId` — the *current* form being audited; informational context for whoever configures
    the binder (not read directly in `store()`).
  - `auditTrailFormId` / `jsonDataField` / `textualDataField` — which form/table receives the audit
    row, and which of its columns hold the JSON diff and text diff respectively.
  - `fieldMappings` — a grid of `from`/`to` field-ID pairs; each row copies that field's current
    value from the parent form verbatim into the named column on the audit trail row (no diffing).
    Applied before the dedicated columns above/below are set, so a mapping can never clobber them.
    This is the deterministic, opt-in replacement for a single hardcoded `from`/`to` field (plus an
    `includeCopiedFieldInDiff` toggle to exclude it from the diff) that this plugin used to have, and
    for a copy-everything-that-matches behavior that briefly existed as an accidental side effect of
    `auditRow.putAll(rows.get(0))` during the file-upload bugfix (see git history) — that call is
    intentionally not used; only explicitly configured fields are ever copied.
  - `fieldValues` — a grid of `field`/`value` pairs; each row inserts an arbitrary value - not
    necessarily copied from the current form - into the named column on the audit trail row. Each
    `value` is processed as a Joget hash variable (e.g. `#currentUser.fullName#`), so it isn't
    limited to static text. Applied alongside `fieldMappings`, before the dedicated columns below.
  - `foreignKey` — the column on the audit trail form that stores the parent record's primary key.
  - `tracksEverything` — if checked, an audit row is written on every save even when nothing
    changed; if unchecked, audit rows are only written when at least one tracked field differs.
  - Labels/descriptions for these properties live in
    [FormChangeHistoryBinder.properties](src/main/resources/messages/form/FormChangeHistoryBinder.properties)
    (Joget's `@@key@@` message-bundle convention — keep JSON property `label`/`description` keys and
    this properties file in sync when adding/renaming a property).

## Notes

- Started from `jogetoss/form-store-binder-audit-trail` (branch `feature/audit-trail-enhancements`). It is a
  separate plugin with its own class and bundle name, so that plugin's users are not affected. Property
  keys are the same, so a form can switch by changing only the binder's class name.
- This plugin is one of many independent plugins under the `jogetoss` GitHub org that share the same
  single-plugin-per-repo, Felix-bundle Maven layout — don't assume shared build tooling beyond
  `pom.xml` in this repo.
- `demo/ChangeHistoryDemo.jwa` is a sample app for testing this plugin by hand. Regenerate it with
  `python3 demo/build_demo_app.py`; it is not part of the Maven build.
- Summary values go through `StringUtil.stripHtmlRelaxed`, because summaries are shown as HTML. Don't remove it.
