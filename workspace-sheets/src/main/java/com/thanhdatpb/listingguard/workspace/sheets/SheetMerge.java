package com.thanhdatpb.listingguard.workspace.sheets;

/** A merged range of a sheet: zero-based rows and columns, both ends included. The value of the range is the one of its first cell. */
public record SheetMerge(int firstRow, int lastRow, int firstColumn, int lastColumn) {
}
