# Demo app

Purchase orders with an items grid and a delivery address. Every change to an order is listed at the bottom of its page, old value in red and new value in green.

Requires Joget DX 9 Enterprise (Spreadsheet, Form Grid and CRUD menu).

## Set up

1. Install the plugin jar (`mvn package`, then upload `target/form-change-history-binder-*.jar` under Manage Plugins).
2. In App Center choose **Design New App > Import App** and upload [`ChangeHistoryDemo.jwa`](ChangeHistoryDemo.jwa). Import the data when prompted.
3. Publish the app and open **Orders**.

The sample dates are relative to the day the file was generated. To re-date them:

```bash
python3 demo/build_demo_app.py --anchor 2027-01-01
```

## Try it

Open **PO-1002**, which has no changes yet:

| Do this, then save | The history shows |
|---|---|
| Change the Standing desk quantity from 4 to 6 | `Items, row 1: Qty` 4 → 6 |
| Type a new item in the empty last row | `Items, row 3` with the new row's values |
| Right-click the Desk lamp row and choose **Remove row** | `Items, row 2` with the removed row's values |
| Change the delivery city | `Delivery address: City`, old and new |
| Change nothing | No new entry |

**All changes** lists the changes of every order.

## How it is wired

- **Form `order`** (table `chd_order`) uses Form Change History Binder as its store binder. Changes are saved through the **`history`** form (table `chd_history`).
- **`orderNew`** is the same form without the history, used for adding orders.
- **Items** is a Spreadsheet over the `item` form, and **Delivery address** is a subform over `address`. Both keep their normal binders; only the order form needs the plugin.
- **Change history** on the order page is a read-only grid that loads the order's records, newest first. It has no store binder, so the plugin ignores it.
- The red and green markers come from the plugin's **Summary Template** and a few lines of userview CSS. See `SUMMARY` and `CSS` in `build_demo_app.py`.
