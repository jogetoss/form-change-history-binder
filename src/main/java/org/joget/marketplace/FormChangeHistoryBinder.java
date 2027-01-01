package org.joget.marketplace;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.joget.apps.app.dao.FormDefinitionDao;
import org.joget.apps.app.model.FormDefinition;
import org.joget.apps.app.model.AppDefinition;
import org.joget.apps.app.service.AppPluginUtil;
import org.joget.apps.app.service.AppService;
import org.joget.apps.app.service.AppUtil;
import org.joget.apps.form.model.*;
import org.joget.apps.form.service.FormUtil;
import org.joget.apps.form.lib.Grid;
import org.joget.apps.form.lib.WorkflowFormBinder;
import org.joget.commons.util.LogUtil;
import org.joget.commons.util.StringUtil;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Workflow form binder that also records what changed in each save, as a new
 * record in a separate history form.
 */
public class FormChangeHistoryBinder extends WorkflowFormBinder {

    private final static String MESSAGE_PATH = "messages/form/FormChangeHistoryBinder";

    //maintained by Joget, never reported as a change
    private final static Set<String> SYSTEM_FIELDS = new HashSet<String>(Arrays.asList(
            FormUtil.PROPERTY_ID, FormUtil.PROPERTY_DATE_CREATED, FormUtil.PROPERTY_DATE_MODIFIED,
            FormUtil.PROPERTY_CREATED_BY, FormUtil.PROPERTY_CREATED_BY_NAME,
            FormUtil.PROPERTY_MODIFIED_BY, FormUtil.PROPERTY_MODIFIED_BY_NAME));

    @Override
    public String getName() {
        return AppPluginUtil.getMessage("FormChangeHistoryBinder.name", getClassName(), MESSAGE_PATH);
    }

    @Override
    public String getVersion() {
        return "8.0.1";
    }

    @Override
    public String getDescription() {
        return AppPluginUtil.getMessage("FormChangeHistoryBinder.desc", getClassName(), MESSAGE_PATH);
    }

    @Override
    public String getLabel() {
        return AppPluginUtil.getMessage("FormChangeHistoryBinder.name", getClassName(), MESSAGE_PATH);
    }

    @Override
    public String getPropertyOptions() {
        return AppUtil.readPluginResource(getClassName(), "/properties/form/FormChangeHistoryBinder.json", null, true, MESSAGE_PATH);
    }

    @Override
    public FormRowSet load(Element element, String primaryKey, FormData formData) {
        return super.load(element, primaryKey, formData);
    }

    @Override
    public FormRowSet store(Element element, FormRowSet rows, FormData formData) {
        //prepared before the save, while the submitted rows are untouched
        FormRow historyRow = null;
        try {
            //empty when the record does not exist yet, e.g. a new record with a preset ID
            FormRowSet previousData = formData.getLoadBinderData(element);
            if (previousData != null && !previousData.isEmpty() && rows != null && !rows.isEmpty()) {
                historyRow = buildHistoryRow(element, previousData.get(0), rows.get(0), formData);
            }
        } catch (Exception ex) {
            LogUtil.error(getClassName(), ex, "Error comparing changes, the form is saved without a history record");
        }

        FormRowSet result = super.store(element, rows, formData);

        //written after the save, so a failure here can never lose the user's data
        if (historyRow != null) {
            try {
                String historyFormId = getPropertyString("auditTrailFormId");
                FormDefinitionDao formDefinitionDao = (FormDefinitionDao) FormUtil.getApplicationContext().getBean("formDefinitionDao");
                FormDefinition formDef = formDefinitionDao.loadById(historyFormId, AppUtil.getCurrentAppDefinition());
                FormRowSet historyRows = new FormRowSet();
                historyRows.add(historyRow);
                AppService appService = (AppService) FormUtil.getApplicationContext().getBean("appService");
                appService.storeFormData(historyFormId, formDef.getTableName(), historyRows, null);
            } catch (Exception ex) {
                LogUtil.error(getClassName(), ex, "Error storing history record, the form itself is saved");
            }
        }
        return result;
    }

    /**
     * Compares the whole form with its previous data.
     * @return the history record to store, or null when there is nothing to record
     */
    protected FormRow buildHistoryRow(Element element, FormRow before, FormRow after, FormData formData) {
        String primaryKey = after.getId();
        if (primaryKey == null || primaryKey.isEmpty()) {
            primaryKey = element.getPrimaryKeyValue(formData);
        }

        ChangeLog log = new ChangeLog();
        compareFields(element, before, after, Collections.<String>emptySet(), "", "", primaryKey, formData, log);
        compareChildren(element, "", "", primaryKey, formData, log);

        //only if there is changes
        if (log.changes.length() == 0 && !Boolean.parseBoolean(getPropertyString("tracksEverything"))) {
            return null;
        }

        //Built from scratch, never from the submitted row object: FormRow carries the pending file uploads
        //(and FormRow.putAll copies them), so storing it here would move the files to the history form's folder.
        FormRow historyRow = new FormRow();

        //Optional: field values copied from the form as they are. Set first, so the columns below always win.
        for (Map mapping : gridProperty("fieldMappings")) {
            String from = text(mapping.get("from")).trim();
            String to = text(mapping.get("to")).trim();
            if (!from.isEmpty() && !to.isEmpty()) {
                historyRow.put(to, after.get(from));
            }
        }
        //Optional: any other value, with hash variables
        for (Map entry : gridProperty("fieldValues")) {
            String field = text(entry.get("field")).trim();
            if (!field.isEmpty()) {
                historyRow.put(field, AppUtil.processHashVariable(text(entry.get("value")), formData.getAssignment(), null, null));
            }
        }

        historyRow.setId(UUID.randomUUID().toString());
        historyRow.put(getPropertyString("foreignKey"), primaryKey);
        historyRow.put(getPropertyString("jsonDataField"), log.changes.toString());
        String textField = getPropertyString("textualDataField");
        if (!textField.isEmpty()) {
            historyRow.put(textField, log.text.toString());
        }
        String summaryField = getPropertyString("summaryField");
        String summaryTemplate = getPropertyString("summaryTemplate");
        if (!summaryField.isEmpty() && !summaryTemplate.isEmpty()) {
            String processedTemplate = AppUtil.processHashVariable(summaryTemplate, formData.getAssignment(), null, null);
            historyRow.put(summaryField, renderSummaryTemplate(processedTemplate, log.changes));
        }
        return historyRow;
    }

    /**
     * Compares the fields of a single record, in the order they appear on the form.
     * @param idPrefix    put before each field ID, e.g. "address." for a subform
     * @param labelPrefix put before each field label, e.g. "Address: "
     */
    protected void compareFields(Element form, FormRow before, FormRow after, Set<String> ignored, String idPrefix, String labelPrefix, String primaryKey, FormData formData, ChangeLog log) {
        Map<String, Element> fields = new LinkedHashMap<String, Element>();
        collectFields(form, formData, fields);
        for (Map.Entry<String, Element> entry : fields.entrySet()) {
            String fieldId = entry.getKey();
            Element field = entry.getValue();
            if (!after.containsKey(fieldId) || SYSTEM_FIELDS.contains(fieldId) || ignored.contains(fieldId)) {
                continue;
            }
            //a column that was never filled is missing from the previous data
            String oldValue = before != null ? text(before.getProperty(fieldId)) : "";
            String newValue = text(after.getProperty(fieldId));
            if (same(oldValue, newValue)) {
                continue;
            }
            String label = labelPrefix + label(field, fieldId);
            if (isGrid(field)) {
                //grid that only displays rows from its own source
                if (field.getLoadBinder() != null) {
                    continue;
                }
                //grid without its own table: the rows are a JSON array in this field
                List<FormRow> oldRows = parseRows(oldValue);
                List<FormRow> newRows = parseRows(newValue);
                if (oldRows != null && newRows != null) {
                    compareRows(field, pairByContent(oldRows, newRows), Collections.<String>emptySet(), idPrefix + fieldId, label, primaryKey, log);
                    continue;
                }
            }
            log.add(idPrefix + fieldId, label, oldValue, newValue, options(field, fieldId, primaryKey, formData, log), null, null);
        }
    }

    /**
     * Finds the subforms and grids. Joget stores them before the main form, so their previous
     * data is taken from what was loaded for this request: the database already has the new data.
     */
    protected void compareChildren(Element parent, String idPrefix, String labelPrefix, String primaryKey, FormData formData, ChangeLog log) {
        Collection<Element> children = parent.getChildren(formData);
        if (children == null) {
            return;
        }
        for (Element child : children) {
            if (!isStored(child, formData)) {
                continue;
            }
            String id = child.getPropertyString(FormUtil.PROPERTY_ID);
            try {
                if (child instanceof AbstractSubForm) {
                    compareSubForm(child, idPrefix + id + ".", labelPrefix, formData, log);
                } else if (isGrid(child)) {
                    if (child.getStoreBinder() != null && child.getLoadBinder() != null) {
                        compareGrid(child, idPrefix + id, labelPrefix + label(child, id), primaryKey, formData, log);
                    }
                } else {
                    compareChildren(child, idPrefix, labelPrefix, primaryKey, formData, log);
                }
            } catch (Exception ex) {
                LogUtil.error(getClassName(), ex, "Error comparing " + id + ", its changes are not recorded");
            }
        }
    }

    protected void compareSubForm(Element subForm, String idPrefix, String labelPrefix, FormData formData, ChangeLog log) {
        Collection<Element> forms = subForm.getChildren(formData);
        if (forms == null) {
            return;
        }
        String label = subForm.getPropertyString("label").trim();
        String prefix = label.isEmpty() ? labelPrefix : labelPrefix + label + ": ";
        Set<String> ignored = new HashSet<String>();
        ignored.add(subForm.getPropertyString(AbstractSubForm.PROPERTY_SUBFORM_PARENT_ID)); //link to the main record
        for (Element form : forms) {
            //a form using this same binder keeps its own history
            if (!(form instanceof Form) || form.getStoreBinder() == null || form.getStoreBinder() instanceof FormChangeHistoryBinder || !isStored(form, formData)) {
                continue;
            }
            FormRowSet after = formData.getStoreBinderData(form.getStoreBinder());
            if (after == null || after.isEmpty()) {
                continue;
            }
            FormRowSet before = form.getLoadBinder() != null ? formData.getLoadBinderData(form) : null;
            String primaryKey = after.get(0).getId();
            compareFields(form, before != null && !before.isEmpty() ? before.get(0) : null, after.get(0), ignored, idPrefix, prefix, primaryKey, formData, log);
            compareChildren(form, idPrefix, prefix, primaryKey, formData, log);
        }
    }

    /**
     * Grid with its own table: rows are matched by their ID.
     */
    protected void compareGrid(Element grid, String gridId, String gridLabel, String primaryKey, FormData formData, ChangeLog log) {
        FormRowSet before = formData.getLoadBinderData(grid);
        FormRowSet after = formData.getStoreBinderData(grid.getStoreBinder());
        if (before == null || after == null) {
            return; //not loaded: every row would wrongly look new
        }

        Set<String> ignored = new HashSet<String>();
        for (Object binder : new Object[]{grid.getStoreBinder(), grid.getLoadBinder()}) {
            if (binder instanceof FormBinder) {
                ignored.add(((FormBinder) binder).getPropertyString("foreignKey"));
            }
        }

        Map<String, RowPair> previous = new LinkedHashMap<String, RowPair>();
        int number = 0;
        for (FormRow row : before) {
            number++;
            previous.put(text(row.getId()), new RowPair(row, null, number));
        }
        List<RowPair> pairs = new ArrayList<RowPair>();
        number = 0;
        for (FormRow row : after) {
            number++;
            RowPair old = previous.remove(text(row.getId()));
            pairs.add(new RowPair(old != null ? old.before : null, row, number));
        }
        pairs.addAll(previous.values());
        compareRows(grid, pairs, ignored, gridId, gridLabel, primaryKey, log);
    }

    /**
     * Rows without an ID: identical rows are matched first, then each remaining row goes with the
     * old row it shares most values with. Rows left over were added or deleted.
     */
    protected List<RowPair> pairByContent(List<FormRow> before, List<FormRow> after) {
        FormRow[] matches = new FormRow[after.size()];
        boolean[] used = new boolean[before.size()];
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < matches.length; i++) {
                int best = -1;
                int bestScore = 0;
                for (int j = 0; matches[i] == null && j < used.length; j++) {
                    if (used[j]) {
                        continue;
                    }
                    int score = sharedValues(before.get(j), after.get(i));
                    boolean identical = new HashMap<Object, Object>(before.get(j)).equals(new HashMap<Object, Object>(after.get(i)));
                    if (identical) {
                        score = Integer.MAX_VALUE;
                    } else if (pass == 0) {
                        continue;
                    } else if (score > 0 && i == j) {
                        score++; //prefer the row in the same place
                    }
                    if (score > bestScore) {
                        best = j;
                        bestScore = score;
                    }
                }
                if (best >= 0) {
                    matches[i] = before.get(best);
                    used[best] = true;
                }
            }
        }
        List<RowPair> pairs = new ArrayList<RowPair>();
        for (int i = 0; i < matches.length; i++) {
            pairs.add(new RowPair(matches[i], after.get(i), i + 1));
        }
        for (int j = 0; j < used.length; j++) {
            if (!used[j]) {
                pairs.add(new RowPair(before.get(j), null, j + 1));
            }
        }
        return pairs;
    }

    /**
     * One entry per changed cell, and one for each added or deleted row with all its values.
     */
    protected void compareRows(Element grid, List<RowPair> pairs, Set<String> ignored, String gridId, String gridLabel, String primaryKey, ChangeLog log) {
        FormData rowFormData = new FormData();
        Map<String, Element> fields = new LinkedHashMap<String, Element>();
        if (grid instanceof GridInnerDataRetriever) {
            try {
                Element innerForm = ((GridInnerDataRetriever) grid).getInnerForm();
                if (innerForm != null) {
                    collectFields(innerForm, rowFormData, fields);
                }
            } catch (Exception ex) {
                LogUtil.debug(getClassName(), "No inner form for grid " + gridId);
            }
        }

        Set<String> skip = new HashSet<String>(SYSTEM_FIELDS);
        skip.addAll(ignored);
        //row position, changes on every row when one is moved
        skip.add(grid.getPropertyString("sortField"));
        skip.add(grid.getPropertyString("sortingField"));

        //the grid's own columns first, then the other fields of its form
        Map<String, String> columns = new LinkedHashMap<String, String>();
        Object columnProperty = grid.getProperty(FormUtil.PROPERTY_OPTIONS);
        if (columnProperty instanceof FormRowSet) {
            for (FormRow column : (FormRowSet) columnProperty) {
                String id = text(column.getProperty("value"));
                String label = text(column.getProperty("label")).trim();
                if (!id.isEmpty() && !skip.contains(id)) {
                    columns.put(id, label.isEmpty() ? label(fields.get(id), id) : label);
                }
            }
        }
        Set<String> shown = new LinkedHashSet<String>(columns.keySet());
        for (Map.Entry<String, Element> field : fields.entrySet()) {
            if (!columns.containsKey(field.getKey()) && !skip.contains(field.getKey())) {
                columns.put(field.getKey(), label(field.getValue(), field.getKey()));
            }
        }
        if (shown.isEmpty()) {
            shown = columns.keySet();
        }

        for (RowPair pair : pairs) {
            String rowLabel = gridLabel + ", row " + pair.number;
            if (pair.before != null && pair.after != null) {
                for (Map.Entry<String, String> column : columns.entrySet()) {
                    String id = column.getKey();
                    String oldValue = text(pair.before.getProperty(id));
                    String newValue = text(pair.after.getProperty(id));
                    if (pair.after.containsKey(id) && !same(oldValue, newValue)) {
                        log.add(gridId + "." + id, rowLabel + ": " + column.getValue(), oldValue, newValue,
                                options(fields.get(id), id, primaryKey, rowFormData, log), "changed", pair.after.getId());
                    }
                }
            } else {
                FormRow row = pair.after != null ? pair.after : pair.before;
                List<String> values = new ArrayList<String>();
                for (String id : shown) {
                    String value = text(row.getProperty(id));
                    if (!value.isEmpty()) {
                        String valueLabel = mapValuesToLabels(value, options(fields.get(id), id, primaryKey, rowFormData, log));
                        values.add(columns.get(id) + ": " + (valueLabel.isEmpty() ? value : valueLabel));
                    }
                }
                String content = String.join(", ", values);
                if (pair.after != null) {
                    log.add(gridId, rowLabel, "", content, null, "added", row.getId());
                } else {
                    log.add(gridId, rowLabel, content, "", null, "deleted", row.getId());
                }
            }
        }
    }

    /**
     * The same checks Joget does before it stores an element.
     */
    protected boolean isStored(Element element, FormData formData) {
        return !element.isReadonly(formData) && element.isAuthorize(formData) && element.continueValidation(formData);
    }

    protected boolean isGrid(Element element) {
        return element instanceof GridInnerDataRetriever || element instanceof Grid;
    }

    /**
     * Fields stored in the form's own record, so not those inside subforms and grids.
     */
    protected void collectFields(Element parent, FormData formData, Map<String, Element> fields) {
        Collection<Element> children = parent.getChildren(formData);
        if (children == null) {
            return;
        }
        for (Element child : children) {
            //a section or grid with its own store binder keeps its fields elsewhere
            if (child instanceof AbstractSubForm || child.getStoreBinder() != null) {
                continue;
            }
            String id = child.getPropertyString(FormUtil.PROPERTY_ID);
            if (!id.isEmpty() && !(child instanceof Section) && !(child instanceof Column) && !fields.containsKey(id)) {
                fields.put(id, child);
            }
            if (!isGrid(child)) {
                collectFields(child, formData, fields);
            }
        }
    }

    /**
     * Value and label pairs of a field that has options, otherwise null.
     */
    protected FormRowSet options(Element field, String fieldId, String primaryKey, FormData formData, ChangeLog log) {
        if (field == null) {
            return null;
        }
        if (!log.options.containsKey(field)) {
            log.options.put(field, loadOptions(field, fieldId, primaryKey, formData));
        }
        return log.options.get(field);
    }

    private FormRowSet loadOptions(Element field, String fieldId, String primaryKey, FormData formData) {
        //Only filled when the options were already loaded in this request (e.g. a form submitted on screen),
        //so otherwise (API, background process, grid cell) load them from the field's options binder.
        FormRowSet selectRows = formData.getOptionsBinderData(field, fieldId);
        if (selectRows == null) {
            FormLoadBinder optionsBinder = FormUtil.findOptionsBinder(field);
            if (optionsBinder != null) {
                try {
                    selectRows = optionsBinder.load(field, primaryKey, formData);
                } catch (Exception ex) {
                    LogUtil.error(getClassName(), ex, "Error loading options binder data for field " + fieldId);
                }
            }
        }
        //Select fields backed by a list (e.g. the marketplace "Dynamic Options Select Box") have no options
        //binder. They return their rows through FormReferenceDataRetriever and name the value and label
        //columns in "idField" and "displayField".
        if (selectRows == null && field instanceof FormReferenceDataRetriever) {
            String idField = field.getPropertyString("idField");
            String displayField = field.getPropertyString("displayField");
            if (!displayField.isEmpty()) {
                try {
                    FormRowSet referenceRows = ((FormReferenceDataRetriever) field).loadFormRows(new String[0], formData);
                    if (referenceRows != null) {
                        selectRows = new FormRowSet();
                        for (FormRow referenceRow : referenceRows) {
                            FormRow optionRow = new FormRow();
                            optionRow.setProperty("value", text(!idField.isEmpty() ? referenceRow.getProperty(idField) : referenceRow.getId()));
                            optionRow.setProperty("label", text(referenceRow.getProperty(displayField)));
                            selectRows.add(optionRow);
                        }
                    }
                } catch (Exception ex) {
                    LogUtil.error(getClassName(), ex, "Error loading reference data for field " + fieldId);
                }
            }
        }
        if (selectRows == null && field.getProperty(FormUtil.PROPERTY_OPTIONS) instanceof FormRowSet) {
            selectRows = (FormRowSet) field.getProperty(FormUtil.PROPERTY_OPTIONS);
        }
        return selectRows;
    }

    private List<Map> gridProperty(String name) {
        List<Map> result = new ArrayList<Map>();
        Object property = getProperty(name);
        if (property instanceof Object[]) {
            for (Object row : (Object[]) property) {
                if (row instanceof Map) {
                    result.add((Map) row);
                }
            }
        }
        return result;
    }

    /**
     * @return the rows of a grid value, or null when it is not one
     */
    private static List<FormRow> parseRows(String value) {
        List<FormRow> rows = new ArrayList<FormRow>();
        if (value.trim().isEmpty()) {
            return rows;
        }
        try {
            JSONArray array = new JSONArray(value);
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.getJSONObject(i);
                FormRow row = new FormRow();
                for (Iterator it = object.keys(); it.hasNext();) {
                    String key = (String) it.next();
                    row.setProperty(key, object.optString(key));
                }
                rows.add(row);
            }
            return rows;
        } catch (JSONException ex) {
            return null;
        }
    }

    private static int sharedValues(FormRow a, FormRow b) {
        int shared = 0;
        for (Object key : b.keySet()) {
            String value = text(b.getProperty(key.toString()));
            if (!value.isEmpty() && value.equals(a.getProperty(key.toString()))) {
                shared++;
            }
        }
        return shared;
    }

    //Hidden fields have no label: use the field ID
    private static String label(Element field, String fieldId) {
        String label = field != null ? field.getPropertyString("label") : "";
        return label.trim().isEmpty() ? fieldId : label;
    }

    private static String text(Object value) {
        return value != null ? value.toString() : "";
    }

    //browsers submit \r\n where the stored value may have \n
    private static boolean same(String before, String after) {
        return before.equals(after) || before.replace("\r\n", "\n").equals(after.replace("\r\n", "\n"));
    }

    /**
     * A grid row before and after the save. Either side is missing for an added or deleted row.
     */
    protected static class RowPair {
        final FormRow before;
        final FormRow after;
        final int number;

        RowPair(FormRow before, FormRow after, int number) {
            this.before = before;
            this.after = after;
            this.number = number;
        }
    }

    /**
     * The changes found in one save, as JSON and as plain text.
     */
    protected static class ChangeLog {
        final JSONArray changes = new JSONArray();
        final StringBuilder text = new StringBuilder();
        final Map<Element, FormRowSet> options = new IdentityHashMap<Element, FormRowSet>();

        void add(String fieldId, String label, String before, String after, FormRowSet optionRows, String rowAction, String rowId) {
            String beforeLabel = mapValuesToLabels(before, optionRows);
            String afterLabel = mapValuesToLabels(after, optionRows);
            boolean hasLabels = !beforeLabel.isEmpty() || !afterLabel.isEmpty();
            try {
                JSONObject change = new JSONObject();
                change.put("fieldID", fieldId);
                change.put("fieldLabel", label);
                change.put("beforeContentValue", hasLabels ? beforeLabel : before);
                change.put("afterContentValue", hasLabels ? afterLabel : after);
                if (hasLabels) {
                    change.put("beforeContentID", before);
                    change.put("afterContentID", after);
                }
                if (rowAction != null) {
                    change.put("rowAction", rowAction);
                    change.put("rowID", FormChangeHistoryBinder.text(rowId));
                }
                changes.put(change);
            } catch (JSONException ex) {
                LogUtil.error(FormChangeHistoryBinder.class.getName(), ex, "Error building changes object");
                return;
            }
            text.append("Field Label: ").append(label).append(",\nField ID: ").append(fieldId)
                    .append(",\nBefore Content Value: ").append(hasLabels ? beforeLabel : before)
                    .append(",\nAfter Content Value: ").append(hasLabels ? afterLabel : after);
            if (hasLabels) {
                text.append(",\nBefore ID Value: ").append(before).append(",\nAfter ID Value: ").append(after);
            }
            text.append("\n\n");
        }
    }

    /**
     * Renders the "Summary Template" property into a human-readable summary of the field changes.
     * The template is plain text/HTML; a single <foreach>...</foreach> block, if present, is repeated
     * once per entry in fieldDiffs, with {key} placeholders substituted from that entry's JSON properties
     * (fieldID, fieldLabel, beforeContentValue, afterContentValue, and beforeContentID/afterContentID when
     * present). Text outside the <foreach> block is emitted once, unchanged (hash variables such as
     * #currentUser.fullName# are expected to already be processed by the caller).
     */
    private static String renderSummaryTemplate(String template, JSONArray fieldDiffs) {
        if (template == null || template.isEmpty()) {
            return "";
        }

        String header = template;
        String loopBlock = "";
        String footer = "";

        int foreachStart = template.indexOf("<foreach>");
        int foreachEnd = template.indexOf("</foreach>");
        if (foreachStart != -1 && foreachEnd != -1 && foreachEnd > foreachStart) {
            header = template.substring(0, foreachStart);
            loopBlock = template.substring(foreachStart + "<foreach>".length(), foreachEnd);
            footer = template.substring(foreachEnd + "</foreach>".length());
        }

        StringBuilder summary = new StringBuilder();
        summary.append(header);
        for (int i = 0; i < fieldDiffs.length(); i++) {
            JSONObject fieldDiff = fieldDiffs.optJSONObject(i);
            if (fieldDiff == null) {
                continue;
            }
            String rendered = loopBlock;
            for (Iterator it = fieldDiff.keys(); it.hasNext();) {
                String key = (String) it.next();
                //the summary is shown as HTML: keep formatting (e.g. rich text), drop scripts typed into a field
                rendered = rendered.replace("{" + key + "}", StringUtil.stripHtmlRelaxed(fieldDiff.optString(key, "")));
            }
            //strip placeholders that had no matching key in this entry (e.g. ID placeholders on non-lookup fields)
            rendered = rendered.replaceAll("\\{[a-zA-Z0-9_]+\\}", "");
            summary.append(rendered);
        }
        summary.append(footer);
        return summary.toString();
    }

    public static String mapValuesToLabels(String rawValue, FormRowSet options) {
        if (rawValue == null || options == null) {
            return "";
        }

        // Build value-to-label map
        Map<String, String> valueToLabelMap = new HashMap<>();
        for (FormRow row : options) {
            String value = row.get("value") != null ? row.get("value").toString().trim() : "";
            String label = row.get("label") != null ? row.get("label").toString().trim() : "";
            valueToLabelMap.put(value, label);
        }

        // Split input and map each value
        String[] values = rawValue.split(";");
        List<String> mappedLabels = new ArrayList<>();
        for (String val : values) {
            String trimmedVal = val.trim();
            String mappedLabel = valueToLabelMap.getOrDefault(trimmedVal, trimmedVal); // fallback to value if label not found

            if (mappedLabel.isEmpty()) {
                mappedLabel = "\"\"";
            }

            mappedLabels.add(mappedLabel);
        }

        boolean allEmptyStrings = true;
        for (String label : mappedLabels) {
            if (!"\"\"".equals(label)) {
                allEmptyStrings = false;
                break;
            }
        }
        if (allEmptyStrings) {
            return "";
        }

        return String.join(";", mappedLabels);
    }
}
