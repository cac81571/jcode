package com.jcode.ui.explorer;

import com.jcode.service.ProjectCatalog;
import com.jcode.service.SearchHistory;

import javax.swing.DefaultComboBoxModel;
import javax.swing.JComboBox;
import java.awt.Dimension;
import java.nio.file.Path;
import java.util.function.Consumer;

/**
 * Project-name combo for switching workspace.
 * Plain dropdown (no typeahead filtering).
 */
public final class ProjectChooserCombo extends JComboBox<String> {

    private static final int PREFERRED_WIDTH = 160;

    private final DefaultComboBoxModel<String> model = new DefaultComboBoxModel<>();
    private final SearchHistory.Kind historyKind;
    private Consumer<Path> onSelect = path -> {
    };
    private Path currentFolder;
    private boolean updating;

    public ProjectChooserCombo(SearchHistory.Kind historyKind) {
        this.historyKind = historyKind;
        setModel(model);
        setEditable(false);
        setMaximumRowCount(12);
        setToolTipText("Switch project");
        setPreferredSize(new Dimension(PREFERRED_WIDTH, getPreferredSize().height));
        setMinimumSize(new Dimension(120, getMinimumSize().height));
        setPrototypeDisplayValue("XXXXXXXXXXXXXXXX");
        reloadNames();
        addActionListener(e -> {
            if (updating) {
                return;
            }
            commitSelection();
        });
    }

    public void setOnSelect(Consumer<Path> onSelect) {
        this.onSelect = onSelect != null ? onSelect : path -> {
        };
    }

    /** Reloads catalog names while keeping the current selection when possible. */
    public void reloadNames() {
        String selected = currentDisplay();
        updating = true;
        try {
            model.removeAllElements();
            for (String name : ProjectCatalog.names()) {
                model.addElement(name);
            }
            if (selected != null && model.getIndexOf(selected) >= 0) {
                setSelectedItem(selected);
            } else {
                setSelectedIndex(-1);
            }
        } finally {
            updating = false;
        }
    }

    /** Shows the display name for {@code folder}, or clears when none. */
    public void syncTo(Path folder) {
        currentFolder = folder == null ? null : folder.toAbsolutePath().normalize();
        String value = ProjectLabels.display(currentFolder);
        updating = true;
        try {
            if (value.isBlank()) {
                setSelectedIndex(-1);
                setToolTipText("Switch project");
            } else {
                if (model.getIndexOf(value) < 0) {
                    reloadNamesKeepingSelection(value);
                }
                setSelectedItem(value);
                setToolTipText(currentFolder.toString());
            }
        } finally {
            updating = false;
        }
    }

    private void reloadNamesKeepingSelection(String preferred) {
        model.removeAllElements();
        for (String name : ProjectCatalog.names()) {
            model.addElement(name);
        }
        if (preferred != null && model.getIndexOf(preferred) < 0) {
            model.addElement(preferred);
        }
    }

    private void commitSelection() {
        Object item = getSelectedItem();
        if (item == null) {
            return;
        }
        String typed = item.toString().trim();
        if (typed.isBlank()) {
            syncTo(currentFolder);
            return;
        }
        Path resolved = ProjectLabels.parseDirectory(typed);
        if (resolved == null) {
            syncTo(currentFolder);
            return;
        }
        Path abs = resolved.toAbsolutePath().normalize();
        if (historyKind != null) {
            SearchHistory.rememberLast(historyKind, ProjectLabels.display(abs));
        }
        if (currentFolder != null && currentFolder.equals(abs)) {
            syncTo(currentFolder);
            return;
        }
        onSelect.accept(abs);
    }

    private String currentDisplay() {
        if (currentFolder != null) {
            String value = ProjectLabels.display(currentFolder);
            if (!value.isBlank()) {
                return value;
            }
        }
        Object item = getSelectedItem();
        return item == null ? null : item.toString();
    }
}
