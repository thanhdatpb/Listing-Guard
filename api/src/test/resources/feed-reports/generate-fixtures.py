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
