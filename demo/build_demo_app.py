#!/usr/bin/env python3
"""Builds ChangeHistoryDemo.jwa: purchase orders with an items grid and a delivery
address subform, whose changes are recorded by Form Change History Binder.

    python3 demo/build_demo_app.py [--anchor 2027-01-01]

Import it in App Center > Design New App > Import App, with its data.
Requires Joget DX 9 Enterprise (Spreadsheet, Form Grid, CRUD menu).
"""
import argparse
import datetime
import json
import os
import uuid
import zipfile
import xml.etree.ElementTree as ET

APP_ID = "changeHistoryDemo"
APP_NAME = "Change History Demo"
APP_VERSION = "1"
TABLE = "chd_order"
HERE = os.path.dirname(os.path.abspath(__file__))
WF = "org.joget.apps.form.lib.WorkflowFormBinder"
MULTI = "org.joget.plugin.enterprise.MultirowFormBinder"
UNITS = [("pcs", "Pieces"), ("box", "Boxes"), ("roll", "Rolls")]
STATUSES = [("draft", "Draft"), ("sent", "Sent to supplier"), ("received", "Received")]


def validator(cls="", **props):
    """Wraps className+properties - used for validators, binders, permissions,
    i.e. every "plugin slot" on a form/list/userview element. An empty call
    (validator()) means "none configured"."""
    return {"className": cls, "properties": props}


def text_field(fid, label, mandatory=False, placeholder="", numeric=False):
    props = {"id": fid, "label": label, "value": "", "readonly": "", "placeholder": placeholder,
             "readonlyLabel": "", "maxlength": "", "size": "", "encryption": "", "workflowVariable": ""}
    if mandatory or numeric:
        props["validator"] = validator("org.joget.apps.form.lib.DefaultValidator",
                                        mandatory="true" if mandatory else "",
                                        type="numeric" if numeric else "",
                                        min="0" if numeric else "", max="" if numeric else "")
    else:
        props["validator"] = validator()
    return {"className": "org.joget.apps.form.lib.TextField", "properties": props}


def text_area(fid, label, mandatory=False, rows="5"):
    return {"className": "org.joget.apps.form.lib.TextArea", "properties": {
        "id": fid, "label": label, "value": "", "readonly": "", "readonlyLabel": "",
        "rows": rows, "workflowVariable": "",
        "validator": validator("org.joget.apps.form.lib.DefaultValidator", mandatory="true") if mandatory else validator()}}


def select_box(fid, label, options, mandatory=False, multiple=False, binder=None):
    props = {"id": fid, "label": label, "value": "", "readonly": "", "readonlyLabel": "",
             "multiple": "true" if multiple else "", "size": "", "controlField": "", "workflowVariable": "",
             "options": [{"value": v, "label": l, "grouping": ""} for v, l in options],
             "optionsBinder": binder or validator()}
    props["validator"] = validator("org.joget.apps.form.lib.DefaultValidator", mandatory="true") if mandatory else validator()
    return {"className": "org.joget.apps.form.lib.SelectBox", "properties": props}


def date_picker(fid, label, mandatory=False):
    return {"className": "org.joget.apps.form.lib.DatePicker", "properties": {
        "id": fid, "label": label, "value": "", "readonly": "", "readonlyLabel": "", "placeholder": "",
        "format": "", "dataFormat": "yyyy-MM-dd", "yearRange": "c-10:c+10", "allowManual": "true",
        "datePickerType": "", "currentDateAs": "", "startDateFieldId": "", "endDateFieldId": "",
        "disableWeekends": "", "workflowVariable": "",
        "validator": validator("org.joget.apps.form.lib.DefaultValidator", mandatory="true") if mandatory else validator()}}


def hidden_field(fid, default_value=""):
    return {"className": "org.joget.apps.form.lib.HiddenField", "properties": {
        "id": fid, "value": default_value, "workflowVariable": ""}}


def grid_columns(*columns):
    return [{"value": c[0], "label": c[1], "formatType": c[2] if len(c) > 2 else "", "format": c[3] if len(c) > 3 else "",
             "width": c[4] if len(c) > 4 else "", "readonly": "", "regexValidator": "", "formula": ""} for c in columns]


def items_grid():
    """Edited like a spreadsheet; each row is a record of the item form."""
    rows = {"formDefId": "item", "foreignKey": "order_id"}
    return {"className": "org.joget.plugin.enterprise.SpreadSheetGrid", "properties": {
        "id": "items", "label": "Items", "readonly": "", "readonlyLabel": "", "disabledAdd": "", "disabledDelete": "",
        "showRowNumber": "true", "headerSorting": "", "fixedColumnsLeft": "0", "minSpareRows": "1", "sortingField": "",
        "validateMinRow": "", "validateMaxRow": "", "errorMessage": "", "customSettings": "", "validator": validator(),
        "options": grid_columns(("item", "Item", "", "", "320"), ("qty", "Qty", "numeric", "", "100"),
                                ("unit", "Unit", "dropdown", "item", "140"), ("price", "Price", "numeric", "", "120")),
        "loadBinder": validator(MULTI, **rows), "storeBinder": validator(MULTI, **rows)}}


def address_subform():
    return {"className": "org.joget.apps.form.lib.SubForm", "properties": {
        "id": "address", "label": "Delivery address", "formDefId": "address", "readonly": "", "readonlyLabel": "", "noframe": "true",
        "parentSubFormId": "", "subFormParentId": "order_id", "loadBinder": validator(WF), "storeBinder": validator(WF)}}


def history_grid():
    """Display only: it has no store binder, so the plugin skips it."""
    sql = ("SELECT id, SUBSTRING(CAST(dateCreated AS CHAR), 1, 16) AS saved_on, createdByName AS saved_by, c_summary AS summary FROM app_fd_chd_history "
           "WHERE c_order_id = ? ORDER BY dateCreated DESC")
    return {"className": "org.joget.plugin.enterprise.FormGrid", "properties": {
        "id": "history", "label": "", "formDefId": "history", "readonly": "true", "readonlyLabel": "", "disabledAdd": "true", "disabledDelete": "true",
        "enableSorting": "", "sortField": "", "showRowNumber": "", "pageSize": "", "deleteGridData": "", "validator": validator(),
        "validateMinRow": "", "validateMaxRow": "", "errorMessage": "", "uniqueKey": "", "requestParams": [],
        "options": grid_columns(("saved_on", "When", "", "", "170px"), ("saved_by", "Who", "", "", "140px"), ("summary", "What changed", "html")),
        "loadBinder": validator("org.joget.plugin.enterprise.JdbcLoadBinder", jdbcDatasource="default", sql=sql), "storeBinder": validator()}}


def change_history_binder():
    """The plugin: the order form saves through it."""
    return validator("org.joget.marketplace.FormChangeHistoryBinder",
        formDefId="order", auditTrailFormId="history", foreignKey="order_id", jsonDataField="changes", textualDataField="",
        summaryField="summary", summaryTemplate=SUMMARY, tracksEverything="",
        fieldMappings=[{"from": "number", "to": "order_number"}], fieldValues=[])


#An empty side (row added or deleted) is hidden by the CSS
SUMMARY = "<foreach><div class=\"chd-change\"><b>{fieldLabel}</b> <span class=\"chd-old\">{beforeContentValue}</span> <span class=\"chd-new\">{afterContentValue}</span></div></foreach>"
CSS = """
.chd-old, .chd-new { padding: 1px 6px; border-radius: 4px; }
.chd-old { background: #fdecec; color: #9b1c1c; text-decoration: line-through; }
.chd-new { background: #e6f4ea; color: #14622f; }
.chd-old:empty, .chd-new:empty { display: none; }
.chd-change { padding: 2px 0; line-height: 1.7; }
[name=history] .grid-action-cell, [name=history] .grid-action-header { display: none !important; }
"""


def section(sid, label, *columns):
    return {"className": "org.joget.apps.form.model.Section", "properties": {
        "id": sid, "label": label, "readonly": "", "readonlyLabel": "", "join": "", "reverse": "", "visibilityControl": "",
        "visibilityValue": "", "regex": "", "permissionReadonly": "", "comment": "", "loadBinder": validator(),
        "storeBinder": validator(), "permission": validator()},
        "elements": [{"className": "org.joget.apps.form.model.Column", "properties": {"width": "%d%%" % (100 // len(columns))},
                      "elements": elements} for elements in columns]}


def form_json(form_id, name, table, sections, store=None):
    return {"className": "org.joget.apps.form.model.Form", "properties": {
        "id": form_id, "name": name, "tableName": table, "description": "", "noPermissionMessage": "", "postProcessorRunOn": "create",
        "loadBinder": validator(WF), "storeBinder": store or validator(WF), "permission": validator(), "postProcessor": validator()},
        "elements": sections}


def list_json(list_id, name, columns, sql, order_by, order):
    return {"id": list_id, "name": name, "pageSize": "20", "order": order, "orderBy": order_by,
            "showPageSizeSelector": "true", "pageSizeSelectorOptions": "10,20,30,40,50,100",
            "buttonPosition": "topLeft", "checkboxPosition": "left", "useSession": "",
            "actions": [], "rowActions": [], "filters": [],
            "binder": validator("org.joget.plugin.enterprise.JdbcDataListBinder", jdbcDatasource="default", sql=sql, primaryKey="id",
                                optimisePaging="", cacheRowCount=""),
            "columns": [{"id": "column_%d" % i, "name": c[0], "label": c[1], "filterable": False, "hidden": "false", "sortable": "true",
                         "renderHtml": "true" if len(c) > 2 else ""} for i, c in enumerate(columns)],
            "template": validator(), "description": ""}


def new_id():
    return uuid.uuid4().hex.upper()


def crud_menu(label, custom_id, list_id, add_form_id, edit_form_id):
    return {"className": "org.joget.plugin.enterprise.CrudMenu", "properties": {
        "id": new_id(), "customId": custom_id, "label": label, "datalistId": list_id,
        "addFormId": add_form_id, "editFormId": edit_form_id, "keyName": "", "rowCount": "true",
        "selectionType": "multiple", "checkboxPosition": "left", "buttonPosition": "topLeft",
        "list-showDeleteButton": "yes", "list-moreActions": [], "edit-moreActions": [],
        "add-afterSaved": "list", "edit-afterSaved": "edit", "edit-readonly": "", "edit-readonlyLabel": "true",
        "userviewCacheDuration": "", "userviewCacheScope": "",
    }}


def list_menu(label, custom_id, list_id):
    return {"className": "org.joget.apps.userview.lib.DataListMenu", "properties": {
        "id": new_id(), "customId": custom_id, "label": label, "datalistId": list_id, "rowCount": "", "buttonPosition": "topLeft",
        "checkboxPosition": "no", "selectionType": "multiple", "customHeader": "", "customFooter": "", "keyName": "",
        "userviewCacheDuration": "", "userviewCacheScope": ""}}


def theme():
    """The look of Joget's own DX Showcase app, saved in theme.json."""
    with open(os.path.join(HERE, "theme.json")) as f:
        t = json.load(f)
    t["properties"].update(userMenu=[], shortcut=[], css=CSS, js="")
    return t


def userview_json(app_name, menus, userview_id="v"):
    return {
        "className": "org.joget.apps.userview.model.Userview",
        "categories": [{
            "className": "org.joget.apps.userview.model.UserviewCategory",
            "properties": {"id": "category-" + new_id(), "label": "Purchasing"},
            "menus": menus,
        }],
        "properties": {"id": userview_id, "name": app_name, "description": "", "logoutText": "Logout",
                       "welcomeMessage": "#date.EEE, d MMM yyyy#", "footerMessage": "Powered by Joget"},
        "setting": {"properties": {
            "userviewId": userview_id, "userviewName": app_name, "userviewDescription": "",
            "tempDisablePermissionChecking": "", "noPermissionMessage": "",
            "hideThisUserviewInAppCenter": "", "userview_thumbnail": "", "userview_category": "",
            "permission": {"className": "org.joget.apps.userview.lib.LoggedInUserPermission", "properties": {}},
            "theme": theme(),
        }},
    }


def build_app_xml(forms, lists, userviews):
    now = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%d %H:%M:%S.0 UTC")
    root = ET.Element("appDefinition")

    def add(parent, tag, text=None, **attrs):
        el = ET.SubElement(parent, tag, attrs)
        if text is not None:
            el.text = text
        return el

    add(root, "appId", APP_ID)
    add(root, "id", APP_ID)
    add(root, "version", APP_VERSION)
    add(root, "name", APP_NAME)
    add(root, "dateCreated", now, **{"class": "java.sql.Timestamp"})
    add(root, "dateModified", now, **{"class": "java.sql.Timestamp"})

    add(root, "packageDefinitionList")

    def definition(list_tag, item_tag, def_id, name, payload, extra=None):
        container = root.find(list_tag)
        if container is None:
            container = add(root, list_tag)
        item = add(container, item_tag)
        add(item, "id", def_id)
        add(item, "appId", APP_ID)
        add(item, "appVersion", APP_VERSION)
        add(item, "name", name)
        for k, v in (extra or {}).items():
            add(item, k, v)
        add(item, "json", json.dumps(payload, indent=4))
        add(item, "dateCreated", now, **{"class": "java.sql.Timestamp"})
        add(item, "dateModified", now, **{"class": "java.sql.Timestamp"})

    for form_id, name, payload, table in forms:
        definition("formDefinitionList", "formDefinition", form_id, name, payload, {"tableName": table or TABLE})
    for list_id, name, payload in lists:
        definition("datalistDefinitionList", "datalistDefinition", list_id, name, payload)
    for uv_id, name, payload in userviews:
        definition("userviewDefinitionList", "userviewDefinition", uv_id, name, payload, {"description": ""})

    add(root, "pluginDefaultPropertiesList")
    add(root, "environmentVariableList")
    add(root, "messageList")
    add(root, "createdBy", "admin")
    ET.indent(root, space="   ")
    return ET.tostring(root, encoding="unicode")


def change(field_id, label, before, after, row=None, ids=None):
    """One entry, as the plugin writes it."""
    c = {"fieldID": field_id, "fieldLabel": label, "beforeContentValue": before, "afterContentValue": after}
    if ids:
        c.update(beforeContentID=ids[0], afterContentID=ids[1])
    if row:
        c.update(rowAction=row[0], rowID=row[1])
    return c


def summary(changes):
    return "".join('<div class="chd-change"><b>%s</b> <span class="chd-old">%s</span> <span class="chd-new">%s</span></div>' % (
        c["fieldLabel"], c["beforeContentValue"], c["afterContentValue"]) for c in changes)


def sample_data(anchor):
    data = {"chd_order": [], "chd_item": [], "chd_address": [], "chd_history": []}

    def add(table, rid, days_ago, minute, **values):
        at = datetime.datetime.combine(anchor, datetime.time(9, 0)) - datetime.timedelta(days=days_ago) + datetime.timedelta(seconds=minute * 60)
        data[table].append({"id": rid, "dateCreated": str(at), "dateModified": str(at), "createdBy": "admin", "createdByName": "Admin Admin",
                            "modifiedBy": "admin", "modifiedByName": "Admin Admin", **values})

    orders = [
        ("po-1001", "PO-1001", "Northwind Office Supplies", "sent", 6, 7, "Leave at the reception desk.", ("Maya Chen", "12 Harbour Road", "Penang"),
         [("A4 paper", "20", "box", "4.5"), ("Ballpoint pens", "100", "pcs", "0.4"), ("Packing tape", "12", "roll", "1.8")]),
        ("po-1002", "PO-1002", "Blue Ridge Furniture", "draft", 2, 21, "", ("Sam Ortiz", "8 Mill Lane", "Ipoh"),
         [("Standing desk", "4", "pcs", "320"), ("Desk lamp", "4", "pcs", "28")]),
        ("po-1003", "PO-1003", "Apex Network Parts", "received", 14, -3, "", ("Maya Chen", "12 Harbour Road", "Penang"),
         [("Network cable", "3", "roll", "45"), ("Wall sockets", "25", "pcs", "3.2")]),
    ]
    for oid, number, supplier, status, ago, due, notes, (person, street, city), items in orders:
        add("chd_order", oid, ago, 0, number=number, supplier=supplier, status=status, notes=notes, needed_by=str(anchor + datetime.timedelta(days=due)))
        #the subform shares the order's ID
        add("chd_address", oid, ago, 0, order_id=oid, contact=person, street=street, city=city)
        for i, (item, qty, unit, price) in enumerate(items, 1):
            add("chd_item", "%s-%d" % (oid, i), ago, i, order_id=oid, item=item, qty=qty, unit=unit, price=price)

    def history(oid, number, days_ago, minute, changes):
        add("chd_history", "%s-h%d" % (oid, minute), days_ago, minute, order_id=oid, order_number=number, changes=json.dumps(changes), summary=summary(changes))

    history("po-1001", "PO-1001", 5, 30, [change("items.qty", "Items, row 1: Qty", "10", "20", ("changed", "po-1001-1")),
                                         change("items", "Items, row 3", "", "Item: Packing tape, Qty: 12, Unit: Rolls, Price: 1.8", ("added", "po-1001-3"))])
    history("po-1001", "PO-1001", 4, 75, [change("status", "Status", "Draft", "Sent to supplier", ids=("draft", "sent")),
                                         change("address.city", "Delivery address: City", "Ipoh", "Penang")])
    history("po-1003", "PO-1003", 3, 20, [change("status", "Status", "Sent to supplier", "Received", ids=("sent", "received"))])
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--anchor", type=datetime.date.fromisoformat, default=datetime.date.today(), help="day the sample dates are relative to")
    args = parser.parse_args()

    def order_sections():
        return [section("details", "Order",
                        [text_field("number", "Order number", mandatory=True), text_field("supplier", "Supplier", mandatory=True)],
                        [select_box("status", "Status", STATUSES), date_picker("needed_by", "Needed by")]),
                section("goods", "", [items_grid()]),
                section("delivery", "", [address_subform()], [text_area("notes", "Notes")])]

    forms = [
        ("order", "Order", form_json("order", "Order", "chd_order", order_sections() + [section("changes", "Change history", [history_grid()])],
                                     change_history_binder()), "chd_order"),
        ("orderNew", "New order", form_json("orderNew", "New order", "chd_order", order_sections()), "chd_order"),
        ("item", "Item", form_json("item", "Item", "chd_item", [section("section1", "", [
            text_field("item", "Item"), text_field("qty", "Qty"), select_box("unit", "Unit", UNITS), text_field("price", "Price"),
            hidden_field("order_id")])]), "chd_item"),
        ("address", "Address", form_json("address", "Address", "chd_address", [section("section1", "", [
            text_field("contact", "Contact"), text_field("street", "Street"), text_field("city", "City"), hidden_field("order_id")])]), "chd_address"),
        ("history", "History", form_json("history", "History", "chd_history", [section("section1", "", [
            text_field("order_id", "Order ID"), text_field("order_number", "Order number"), text_area("summary", "Summary"),
            text_area("changes", "Changes (JSON)")])]), "chd_history"),
    ]
    lists = [
        ("orders", "Orders", list_json("orders", "Orders",
            [("number", "Order"), ("supplier", "Supplier"), ("status", "Status"), ("needed_by", "Needed by"), ("items", "Items"), ("edits", "Changes")],
            "SELECT o.id, o.c_number AS number, o.c_supplier AS supplier, CASE o.c_status " +
            " ".join("WHEN '%s' THEN '%s'" % s for s in STATUSES) + " ELSE '' END AS status, o.c_needed_by AS needed_by, "
            "(SELECT COUNT(*) FROM app_fd_chd_item i WHERE i.c_order_id = o.id) AS items, "
            "(SELECT COUNT(*) FROM app_fd_chd_history h WHERE h.c_order_id = o.id) AS edits FROM app_fd_chd_order o", "number", "2")),
        ("all_changes", "All changes", list_json("all_changes", "All changes",
            [("saved_on", "When"), ("order_number", "Order"), ("saved_by", "Who"), ("summary", "What changed", True)],
            "SELECT h.id, SUBSTRING(CAST(h.dateCreated AS CHAR), 1, 16) AS saved_on, h.c_order_number AS order_number, h.createdByName AS saved_by, h.c_summary AS summary "
            "FROM app_fd_chd_history h", "saved_on", "1")),
    ]
    menus = [crud_menu("Orders", "orders", "orders", "orderNew", "order"), list_menu("All changes", "changes", "all_changes")]
    jwa = os.path.join(HERE, "ChangeHistoryDemo.jwa")
    with zipfile.ZipFile(jwa, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("appDefinition.xml", build_app_xml(forms, lists, [("v", APP_NAME, userview_json(APP_NAME, menus))]))
        for table, rows in sample_data(args.anchor).items():
            z.writestr("data/%s.json" % table, json.dumps(rows, indent=1))
    print("wrote", jwa)


if __name__ == "__main__":
    main()
