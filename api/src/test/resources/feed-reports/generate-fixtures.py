"""Synthetic, invented Processing Report shapes; never use a customer report here."""
from pathlib import Path
from openpyxl import Workbook

root = Path(__file__).parent
header = "Seller SKU\tSeverity\tError Code\tError Message\tField\n"
(root / "row-per-message.txt").write_text(header +
    "DEMO-1\tERROR\tE-1\tInvented error\tTitle\n" +
    "DEMO-1\tWARNING\tW-1\tInvented warning\tBullet\n" +
    "OUTSIDE-1\tINFO\t\tInvented notice\t\n", encoding="utf-8")
(root / "utf8-bom.txt").write_bytes((header + "DEMO-1\tERROR\t\tInvented message\t\n").encode("utf-8-sig"))
(root / "windows-1252.txt").write_bytes((header + "DEMO-1\tERROR\t\tCafé issue\t\n").encode("cp1252"))
(root / "empty.txt").write_bytes(b"")
(root / "unknown.txt").write_text("Identifier\tResult\tDetails\nDEMO-1\tError\tIssue\n", encoding="utf-8")
(root / "five-thousand.txt").write_text(header + "".join(
    f"DEMO-{i}\tERROR\tE-{i}\tInvented issue {i}\tTitle\n" for i in range(5000)), encoding="utf-8")

book = Workbook()
sheet = book.active
sheet.title = "Messages"
sheet.append(["Seller SKU", "Severity", "Error Code", "Error Message", "Field"])
sheet.append(["DEMO-1", "ERROR", "E-1", "Invented error", "Title"])
book.save(root / "row-per-message.xlsx")

book = Workbook()
sheet = book.active
sheet.title = "Returned"
sheet.append(["Synthetic template settings", "", ""])
sheet.append(["SKU", "Title", "Processing Status", "Message", "Code", "Field"])
sheet.append(["DEMO-1", "Invented listing", "ERROR", "Invented issue", "E-1", "Title"])
sheet.append(["DEMO-2", "Invented listing", "SUCCESS", "", "", ""])
book.save(root / "returned-template.xlsx")

# Hyphenated header names, a summary above the header (and a data row whose cells read like header names),
# a message without a SKU, and a level nobody knows.
(root / "hyphen-headers.txt").write_text(
    "seller-sku\terror-code\terror-type\terror-message\nDEMO-1\tE-1\tError\tInvented error\n", encoding="utf-8")
(root / "preamble.txt").write_text(
    "Feed Processing Summary:\t\t\t\n\tNumber of records processed\t\t2\n\tNumber of records successful\t\t1\n\t\t\t\n"
    "original-record-number\tsku\terror-code\terror-type\terror-message\n"
    "1\tDEMO-1\tE-1\tError\tInvented error\n2\tsku\tE-2\tWarning\tmessage\n", encoding="utf-8")
(root / "blank-sku.txt").write_text(header +
    "\tERROR\tE-9\tInvented file problem\t\nDEMO-1\tERROR\tE-1\tInvented error\tTitle\n", encoding="utf-8")
(root / "unknown-severity.txt").write_text(header + "DEMO-1\tSEVERE-DEMO\tE-1\tInvented message\tTitle\n", encoding="utf-8")
