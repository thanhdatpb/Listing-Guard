"""Create a synthetic Amazon flat file in the format of WorkspaceDemoDataset.fileA."""
import argparse
from io import BytesIO
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile

from openpyxl import Workbook
from openpyxl.worksheet.datavalidation import DataValidation


def create(path):
    workbook = Workbook()
    sheet = workbook.active
    sheet.title = "Template"
    sheet.append(["TemplateType=SYNTHETIC-POD-A", "Version=0.0", "Settings=none"])
    # The column keys match the existing Amazon template of PERF-BIG-P in seed-perf-data.sh.
    sheet.append(["SKU", "Parent SKU", "Title", "Bullet 1", "Bullet 2", "Bullet 3", "Bullet 4",
                  "Bullet 5", "Description", "Search terms", "Price", "Quantity", "Colour", "Size"])
    sheet.append(["item_sku", "parent_sku", "item_name", "bullet_point1", "bullet_point2", "bullet_point3",
                  "bullet_point4", "bullet_point5", "product_description", "generic_keywords",
                  "standard_price", "quantity", "color_name", "size_name"])
    sheet.append(["UX0-MUG-01", None, "Plain amber mug", "An invented listing for the UI audit.",
                  None, None, None, None, "Synthetic sample data.", "plain amber mug", "12.50", "10", "Amber", "M"])
    colours = DataValidation(type="list", formula1='"Amber,Blue,Red"')
    sheet.add_data_validation(colours)
    colours.add("M4")
    buffer = BytesIO()
    workbook.save(buffer)
    with ZipFile(buffer) as xlsx, ZipFile(path, "w", ZIP_DEFLATED) as xlsm:
        for name in xlsx.namelist():
            value = xlsx.read(name)
            if name == "[Content_Types].xml":
                value = value.replace(b"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml",
                                      b"application/vnd.ms-excel.sheet.macroEnabled.main+xml")
            xlsm.writestr(name, value)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("path", type=Path)
    args = parser.parse_args()
    if args.path.suffix.lower() != ".xlsm":
        parser.error("output extension must be .xlsm")
    create(args.path)
