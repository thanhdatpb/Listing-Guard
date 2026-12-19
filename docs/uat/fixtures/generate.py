"""Writes the synthetic workbooks of the UAT pack. Every SKU, title and word is invented; never put a real file here."""
from pathlib import Path

from openpyxl import Workbook
from openpyxl.worksheet.datavalidation import DataValidation

root = Path(__file__).parent
FIELDS = ["item_sku", "update_delete", "feed_product_type", "item_name", "brand_name", "product_description",
          "bullet_point1", "standard_price", "quantity", "parent_child", "parent_sku", "variation_theme", "size_name"]
LONG_TITLE = "Nobrand synthetic ceramic mug with a deliberately long invented title that goes past the limit " * 2


def row(sku, title, parentage="", parent="", theme="", size="", product_type="DRINKING_CUP"):
    return [sku, "Update", product_type, title, "Nobrand", "A synthetic mug for a test.", "Ceramic", 9.5, 3,
            parentage, parent, theme, size]


def listings(name, operations, rows):
    book = Workbook()
    sheet = book.active
    sheet.title = "Template"
    sheet.append(["TemplateType=synthetic", "Version=0.0"])
    sheet.append(["Label of " + field for field in FIELDS])
    sheet.append(FIELDS)
    for cells in rows:
        sheet.append(cells)
    allowed = DataValidation(type="list", formula1='"' + ",".join(operations) + '"', allow_blank=True)
    sheet.add_data_validation(allowed)
    allowed.add("B4:B1000")
    definitions = book.create_sheet("Data Definitions")
    definitions.append(["Field Name", "Required?"])
    for field in ("item_sku", "item_name", "brand_name"):
        definitions.append([field, "Required"])
    book.save(root / name)


listings("listing-import.xlsx", ["Update", "PartialUpdate", "Delete"], [
    row("DEMO-1", "Nobrand synthetic mug blue"),
    row("DEMO-2", LONG_TITLE.strip()),
    row("DEMO-3", "Nobrand synthetic mug without a product type", product_type=""),
    row("DEMO-P", "Nobrand synthetic mug set", "parent", "", "Size"),
    row("DEMO-P-S", "Nobrand synthetic mug set small", "child", "DEMO-P", "Size", "S"),
    row("DEMO-P-L", "Nobrand synthetic mug set large", "child", "DEMO-P", "Size", "L"),
])
listings("listing-import-no-delete.xlsx", ["Update", "PartialUpdate"], [row("NODEL-1", "Nobrand synthetic mug green")])

ads = Workbook()
sheet = ads.active
sheet.title = "Sponsored Products"
sheet.append(["Product", "Entity", "Operation", "Campaign ID", "Campaign Name", "Ad Group Name", "SKU", "Keyword Text", "Match Type",
              "Daily Budget", "Bid", "Start Date", "Targeting Type", "Bidding Strategy", "State"])
for column, values in (("I", "Exact,Phrase,Broad"), ("N", "Synthetic Fixed")):
    listed = DataValidation(type="list", formula1=f'"{values}"', allow_blank=True)
    sheet.add_data_validation(listed)
    listed.add(f"{column}2:{column}1000")
ads.save(root / "ads-sp-template.xlsx")


def ads_template(name, title, columns, lists):
    """A synthetic layout of Sponsored Brands or Display (ADR-102): headers and values are invented, not the Ads console's."""
    book = Workbook()
    sheet = book.active
    sheet.title = title
    sheet.append(columns)
    for column, values in lists.items():
        letter = sheet.cell(1, columns.index(column) + 1).column_letter
        listed = DataValidation(type="list", formula1=f'"{values}"', allow_blank=True)
        sheet.add_data_validation(listed)
        listed.add(f"{letter}2:{letter}1000")
    book.save(root / name)


SHARED = ["Product", "Entity", "Operation", "Campaign ID", "Ad Group ID", "Ad ID", "Campaign Name", "Ad Group Name", "SKU", "Bid",
          "Budget Type", "Budget", "State", "Start Date", "End Date"]
ads_template("ads-sb-template.xlsx", "Sponsored Brands", SHARED + [
    "Keyword ID", "Product Targeting ID", "Keyword Text", "Match Type", "Targeting Expression", "Ad Format", "Landing Page URL",
    "Brand Entity ID", "Brand Name", "Headline", "Logo Asset ID", "Custom Image Asset ID", "Video Asset ID"],
    {"Match Type": "Exact,Phrase,Broad", "Budget Type": "Synthetic Daily", "Ad Format": "Synthetic Format"})
ads_template("ads-sd-template.xlsx", "Sponsored Display", SHARED + [
    "Targeting ID", "Targeting Expression", "Audience ID", "Tactic", "Cost Type", "Bid Optimization"],
    {"Budget Type": "Synthetic Daily", "Tactic": "T00", "Cost Type": "cpx", "Bid Optimization": "Synthetic Goal"})
