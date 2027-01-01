# Description

**Form Change History Binder** saves a form as usual and records what changed in each save, as a new record in a separate history form.

## Features
* Records each changed field with its old and new value. Option fields show their labels.
* Records grid changes: each changed cell, and each added or deleted row with its values. Works with Grid, Form Grid, Advanced Grid, List Grid and Spreadsheet.
* Records changes inside subforms.
* Optional summary of each save, rendered from your own HTML template.
* Copies chosen fields, or any value (hash variables supported), into each history record.
* Records only saves that changed something, or every save.
* If the history can't be written, the form is still saved and the error is logged.

## Grids and subforms

Their changes are ordinary entries, so a summary template shows them without extra setup:

| Change | Field label | Before | After |
|---|---|---|---|
| Cell changed | Items, row 1: Qty | 1 | 5 |
| Row added | Items, row 2 | | Item: Cap, Qty: 9 |
| Row deleted | Items, row 2 | Item: Nut, Qty: 2 | |
| Subform field changed | Address: City | Rome | Oslo |

* Give each grid a label, otherwise its ID is shown.
* A changed cell with options (e.g. a select box) keeps both the label and the ID. An added or deleted row keeps the labels only.
* Scripts are removed from values in the summary. The JSON and text columns keep values exactly as entered, so escape them wherever you show them as HTML.
* The template can also use `{rowAction}` (`added`, `changed` or `deleted`) and `{rowID}`.
* Moving rows is not recorded.
* A grid needs a load binder as well as a store binder, or there is nothing to compare with.
* Not recorded: a grid or subform inside a grid row, fields in a section with its own store binder, and a file replaced by one with the same name.

It started from [form-store-binder-audit-trail](https://github.com/jogetoss/form-store-binder-audit-trail) and is a separate plugin: both can be installed side by side.

## Demo app

[`demo/`](demo/README.md) has a purchase order app you can import to try grid, subform and field changes.

# Getting Help

JogetOSS is a community-led team for open source software related to the [Joget](https://www.joget.org) no-code/low-code application platform.
Projects under JogetOSS are community-driven and community-supported.
To obtain support, ask questions, get answers and help others, please participate in the [Community Q&A](https://answers.joget.org/).

# Contributing

This project welcomes contributions and suggestions, please open an issue or create a pull request.

Please note that all interactions fall under our [Code of Conduct](https://github.com/jogetoss/repo-template/blob/main/CODE_OF_CONDUCT.md).

# Licensing

    Licensed under the Apache License, Version 2.0 (the "License");
    you may not use this file except in compliance with the License.
    You may obtain a copy of the License at

        http://www.apache.org/licenses/LICENSE-2.0

    Unless required by applicable law or agreed to in writing, software
    distributed under the License is distributed on an "AS IS" BASIS,
    WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
    See the License for the specific language governing permissions and
    limitations under the License.

NOTE: This software may depend on other packages that may be licensed under different open source licenses.
