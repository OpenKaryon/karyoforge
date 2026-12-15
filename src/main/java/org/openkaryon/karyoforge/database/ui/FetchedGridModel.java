package org.openkaryon.karyoforge.database.ui;

import org.openkaryon.karyoforge.database.core.QueryPage;

import javax.swing.JTable;
import javax.swing.table.AbstractTableModel;
import java.util.List;

/** A view of already fetched rows, including local filtering, sorting and clipping. */
final class FetchedGridModel extends AbstractTableModel {
    private final List<QueryPage.Column> columns;
    private final List<QueryPage.Row> rows;

    FetchedGridModel(List<QueryPage.Column> columns, List<QueryPage.Row> rows) {
        this.columns = List.copyOf(columns);
        this.rows = List.copyOf(rows);
    }

    @Override public int getRowCount() { return rows.size(); }
    @Override public int getColumnCount() { return columns.size(); }
    @Override public String getColumnName(int column) { return columns.get(column).label(); }
    @Override public Object getValueAt(int row, int column) { return rows.get(row).cells().get(column).display(); }

    static Selection selected(JTable table) {
        int row = table.getSelectedRow();
        int column = table.getSelectedColumn();
        if (row < 0 || column < 0 || !(table.getModel() instanceof FetchedGridModel model)) return null;
        int index = table.convertColumnIndexToModel(column);
        var cells = model.rows.get(table.convertRowIndexToModel(row)).cells();
        return new Selection(model.columns.get(index), cells.get(index));
    }

    record Selection(QueryPage.Column column, QueryPage.Cell cell) {
        String description() {
            return column.label() + " · " + column.typeName() + " · " + cell.kind()
                    + (cell.clipped() ? " · truncated during fetch" : "");
        }

        String text() { return cell.kind() == QueryPage.Cell.Kind.NULL ? "SQL NULL" : cell.value(); }
        @Override public String toString() { return "Selected " + cell.kind(); }
    }
}
